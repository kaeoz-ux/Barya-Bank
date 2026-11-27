package barya;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Locale;

public final class FileStore implements Bank.Storage, AutoCloseable {

    private static final int MAGIC = 0x42595241;
    private static final int VERSION = 1;
    private static final int MAX_FILE = 64 * 1024 * 1024;

    private final Path directory;
    private final Path file;

    private final FileChannel lockChannel;
    private final FileLock lock;

    public FileStore(Path directory) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();

        Files.createDirectories(this.directory);

        file = this.directory.resolve("bank.dat");

        lockChannel = FileChannel.open(
                this.directory.resolve("bank.lock"),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE
        );

        FileLock acquired;

        try {
            acquired = lockChannel.tryLock();

        } catch (OverlappingFileLockException exception) {
            lockChannel.close();

            throw new IOException("This data folder is already open "
                            + "in another Barya Bank session.");

        } catch (IOException exception) {
            lockChannel.close();
            throw exception;
        }

        if (acquired == null) {
            lockChannel.close();

            throw new IOException("This data folder is already open "
                            + "in another Barya Bank session.");
        }

        lock = acquired;
    }

    public Path directory() {
        return directory;
    }

    public Bank.State load() throws IOException {

        if (!Files.exists(file)) {
            return new Bank.State();
        }

        long size = Files.size(file);

        if (size < 40 || size > MAX_FILE) {
            throw damaged();
        }

        byte[] all = Files.readAllBytes(file);

        byte[] payload = Arrays.copyOf(
                all,
                all.length - 32
        );

        byte[] checksum = Arrays.copyOfRange(
                all,
                all.length - 32,
                all.length
        );

        if (!MessageDigest.isEqual(digest(payload), checksum)) {
            throw damaged();
        }

        try (DataInputStream input = new DataInputStream(
                new ByteArrayInputStream(payload)
        )) {
            if (input.readInt() != MAGIC
                    || input.readInt() != VERSION) {

                throw damaged();
            }

            Bank.State state = new Bank.State();
            state.nextId = input.readLong();

            int accountCount = count(input.readInt(), 10000);

            for (int i = 0; i < accountCount; i++) {
                Bank.Account account = new Bank.Account();

                account.id = input.readUTF();
                account.name = input.readUTF();

                account.salt = input.readNBytes(16);
                account.hash = input.readNBytes(32);

                account.wallet = input.readLong();

                if (!account.id.matches("BY[0-9]{6,}")
                        || account.salt.length != 16
                        || account.hash.length != 32
                        || account.wallet < 0
                        || account.wallet > Money.MAX) {

                    throw damaged();
                }

                int pocketCount = count(input.readInt(), 8);

                for (int j = 0; j < pocketCount; j++) {
                    Bank.Pocket pocket = new Bank.Pocket();

                    pocket.name = input.readUTF();
                    pocket.target = input.readLong();
                    pocket.balance = input.readLong();

                    pocket.deadline = LocalDate.ofEpochDay(
                            input.readLong()
                    );

                    if (pocket.name.isBlank()
                            || pocket.target <= 0
                            || pocket.target > Money.MAX
                            || pocket.balance < 0
                            || pocket.balance > Money.MAX) {

                        throw damaged();
                    }

                    String key = pocket.name.toLowerCase(
                            Locale.ROOT
                    );

                    if (account.pockets.put(key, pocket) != null) {
                        throw damaged();
                    }
                }

                if (account.total() > Money.MAX) {
                    throw damaged();
                }

                int entryCount = count(
                        input.readInt(),
                        500000
                );

                for (int j = 0; j < entryCount; j++) {
                    Bank.Entry entry = new Bank.Entry(
                            input.readUTF(),
                            Instant.ofEpochMilli(input.readLong()),
                            input.readUTF(),
                            input.readLong(),
                            input.readLong(),
                            input.readLong(),
                            input.readUTF()
                    );

                    account.entries.add(entry);
                }

                if (state.accounts.put(account.id, account) != null) {
                    throw damaged();
                }
            }

            long largestId = state.accounts.keySet()
                    .stream()
                    .mapToLong(
                            id -> Long.parseLong(id.substring(2))
                    )
                    .max()
                    .orElse(100000);

            if (state.nextId <= largestId
                    || state.nextId > 110001
                    || input.available() != 0) {

                throw damaged();
            }

            return state;

        } catch (RuntimeException | EOFException exception) {
            throw damaged();
        }
    }

    @Override

    public void save(Bank.State state) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        try (DataOutputStream output = new DataOutputStream(bytes)) {

            output.writeInt(MAGIC);
            output.writeInt(VERSION);
            output.writeLong(state.nextId);

            output.writeInt(state.accounts.size());

            for (Bank.Account account : state.accounts.values()) {
                output.writeUTF(account.id);
                output.writeUTF(account.name);

                output.write(account.salt);
                output.write(account.hash);

                output.writeLong(account.wallet);
                output.writeInt(account.pockets.size());

                for (Bank.Pocket pocket : account.pockets.values()) {
                    output.writeUTF(pocket.name);
                    output.writeLong(pocket.target);
                    output.writeLong(pocket.balance);

                    output.writeLong(
                            pocket.deadline.toEpochDay()
                    );
                }

                output.writeInt(account.entries.size());

                for (Bank.Entry entry : account.entries) {
                    output.writeUTF(entry.reference());

                    output.writeLong(
                            entry.time().toEpochMilli()
                    );

                    output.writeUTF(entry.type());
                    output.writeLong(entry.amount());
                    output.writeLong(entry.walletAfter());
                    output.writeLong(entry.totalAfter());
                    output.writeUTF(entry.note());
                }
            }
        }

        byte[] payload = bytes.toByteArray();

        if (payload.length + 32 > MAX_FILE) {
            throw new IOException(
                    "Local storage limit reached. "
                            + "No changes were saved."
            );
        }

        Path temporary = Files.createTempFile(directory,
                "bank-",
                ".tmp");

        try {
            try {
                Files.setPosixFilePermissions(
                        temporary,
                        PosixFilePermissions.fromString("rw-------")
                );

            } catch (UnsupportedOperationException ignored) {

            }

            try (FileChannel channel = FileChannel.open(
                    temporary,
                    StandardOpenOption.WRITE
            )) {
                writeFully(
                        channel,
                        ByteBuffer.wrap(payload)
                );

                writeFully(
                        channel,
                        ByteBuffer.wrap(digest(payload))
                );

                channel.force(true);
            }

            Files.move(
                    temporary,
                    file,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );

        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void writeFully(
            FileChannel channel,
            ByteBuffer buffer
    ) throws IOException {

        while (buffer.hasRemaining()) {
            channel.write(buffer);
        }
    }

    private static int count(int value, int limit)
            throws IOException {

        if (value < 0 || value > limit) {
            throw damaged();
        }

        return value;
    }

    private static byte[] digest(byte[] bytes) {
        try {
            return MessageDigest
                    .getInstance("SHA-256")
                    .digest(bytes);

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static IOException damaged() {
        return new IOException("Data file is damaged or unsupported. "
                        + "Keep bank.dat for recovery; do not overwrite it.");
    }

    @Override

    public void close() throws IOException {
        try {
            lock.release();

        } finally {
            lockChannel.close();
        }
    }
}
