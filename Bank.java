package barya;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

public final class Bank {

    public interface Storage {
        void save(State state) throws IOException;
    }

    public static final class State {
        long nextId = 100001;

        final LinkedHashMap<String, Account> accounts = new LinkedHashMap<>();

        State copy() {
            State result = new State();
            result.nextId = nextId;

            accounts.forEach(
                    (id, account) ->
                            result.accounts.put(id, account.copy())
            );

            return result;
        }
    }

    public static final class Account {
        String id;
        String name;

        byte[] salt;
        byte[] hash;

        long wallet;

        final LinkedHashMap<String, Pocket> pockets = new LinkedHashMap<>();

        final ArrayList<Entry> entries = new ArrayList<>();

        Account copy() {
            Account result = new Account();

            result.id = id;
            result.name = name;
            result.salt = salt.clone();
            result.hash = hash.clone();
            result.wallet = wallet;

            pockets.forEach(
                    (key, pocket) ->
                            result.pockets.put(key, pocket.copy())
            );

            result.entries.addAll(entries);

            return result;
        }

        public String id() {
            return id;
        }

        public String name() {
            return name;
        }

        public long wallet() {
            return wallet;
        }

        public List<Pocket> pockets() {
            return pockets.values()
                    .stream()
                    .map(Pocket::copy)
                    .toList();
        }

        public List<Entry> entries() {
            return List.copyOf(entries);
        }

        public long savings() {
            return pockets.values()
                    .stream()
                    .mapToLong(pocket -> pocket.balance)
                    .sum();
        }

        public long total() {
            return wallet + savings();
        }
    }

    public static final class Pocket {
        String name;
        long target;
        long balance;
        LocalDate deadline;

        Pocket copy() {
            Pocket result = new Pocket();

            result.name = name;
            result.target = target;
            result.balance = balance;
            result.deadline = deadline;

            return result;
        }

        public String name() {
            return name;
        }

        public long target() {
            return target;
        }

        public long balance() {
            return balance;
        }

        public LocalDate deadline() {
            return deadline;
        }
    }

    public record Entry(
            String reference,
            Instant time,
            String type,
            long amount,
            long walletAfter,
            long totalAfter,
            String note) {
    }

    private State state;
    private final Storage storage;

    private final SecureRandom random = new SecureRandom();

    private final Map<String, Integer> failures = new HashMap<>();

    private final Map<String, Instant> lockedUntil = new HashMap<>();

    public Bank(State state, Storage storage) {
        this.state = state.copy();
        this.storage = storage;
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneId.of("Asia/Manila"));
    }

    public synchronized Account account(String id) {
        return require(state, id).copy();
    }

    public synchronized String register(String name, char[] pin)
            throws IOException {

        String cleanName = text(name, 40, "Name");
        validatePin(pin);

        if (state.accounts.size() >= 10000) {
            throw new IllegalArgumentException("Account limit reached.");
        }

        State next = state.copy();
        Account account = new Account();

        account.id = "BY" + next.nextId++;
        account.name = cleanName;

        account.salt = new byte[16];
        random.nextBytes(account.salt);

        account.hash = hash(pin, account.salt);

        record(account,
                ref(),
                "OPEN",
                0,
                "Account opened");

        next.accounts.put(account.id, account);
        commit(next);

        return account.id;
    }

    public synchronized boolean login(String id, char[] pin) {
        id = id.trim().toUpperCase(Locale.ROOT);
        Instant now = Instant.now();

        Instant unlockTime = lockedUntil.getOrDefault(id, Instant.EPOCH);

        if (unlockTime.isAfter(now)) {
            throw new IllegalArgumentException("Too many attempts. Wait 30 seconds before trying again.");
        }

        Account account = state.accounts.get(id);

        boolean valid = account != null
                && MessageDigest.isEqual(
                account.hash,
                hash(pin, account.salt));

        if (valid) {
            failures.remove(id);
            lockedUntil.remove(id);
            return true;
        }

        int count = failures.merge(id, 1, Integer::sum);

        if (count >= 3) {
            lockedUntil.put(id, now.plusSeconds(30));
            failures.remove(id);
        }

        return false;
    }

    public synchronized void deposit(String id, long amount)
            throws IOException {

        Money.positive(amount);

        State next = state.copy();
        Account account = require(next, id);

        room(account, amount);
        account.wallet += amount;

        record(account,
                ref(),
                "DEPOSIT",
                amount,
                "Cash-in simulation");

        commit(next);
    }

    public synchronized void withdraw(String id, long amount)
            throws IOException {

        Money.positive(amount);

        State next = state.copy();
        Account account = require(next, id);

        funds(account.wallet, amount);
        account.wallet -= amount;

        record(account,
                ref(),
                "WITHDRAW",
                -amount,
                "Cash-out simulation");

        commit(next);
    }

    public synchronized void transfer(
            String from,
            String to,
            long amount,
            String note
    ) throws IOException {

        Money.positive(amount);
        note = text(note, 60, "Transfer note");

        if (from.equals(to)) {
            throw new IllegalArgumentException("Choose a different recipient.");
        }

        State next = state.copy();

        Account sender = require(next, from);
        Account recipient = require(next, to);

        funds(sender.wallet, amount);
        room(recipient, amount);

        sender.wallet -= amount;
        recipient.wallet += amount;

        String reference = ref();

        record(sender,
                reference,
                "SEND",
                -amount,
                "To " + recipient.id + ": " + note);

        record(recipient,
                reference,
                "RECEIVE",
                amount,
                "From " + sender.id + ": " + note);

        commit(next);
    }

    public synchronized void createPocket(
            String id,
            String name,
            long target,
            LocalDate deadline
    ) throws IOException {

        name = text(name, 24, "Pocket name");
        Money.positive(target);

        if (deadline == null || !deadline.isAfter(today())) {
            throw new IllegalArgumentException("Choose a future target date.");
        }

        State next = state.copy();
        Account account = require(next, id);

        if (account.pockets.size() >= 8) {
            throw new IllegalArgumentException("You can have up to eight pockets.");
        }

        String key = name.toLowerCase(Locale.ROOT);

        if (account.pockets.containsKey(key)) {
            throw new IllegalArgumentException("That pocket name is already used.");
        }

        Pocket pocket = new Pocket();
        pocket.name = name;
        pocket.target = target;
        pocket.deadline = deadline;

        account.pockets.put(key, pocket);

        record(
                account,
                ref(),
                "GOAL",
                0,
                "Created pocket: " + name);

        commit(next);
    }

    public synchronized void movePocket(
            String id,
            String name,
            long amount,
            boolean into
    ) throws IOException {

        Money.positive(amount);

        State next = state.copy();
        Account account = require(next, id);
        Pocket pocket = pocket(account, name);

        if (into) {
            funds(account.wallet, amount);

            account.wallet -= amount;
            pocket.balance += amount;
        } else {
            funds(pocket.balance, amount);

            pocket.balance -= amount;
            account.wallet += amount;
        }

        record(
                account,
                ref(),
                into ? "SAVE" : "UNSAVE",
                into ? -amount : amount,
                (into ? "Into " : "Out of ")
                        + pocket.name
                        + " (internal move)");

        commit(next);
    }

    public synchronized long sweep(String id, String name)
            throws IOException {

        long change = require(state, id).wallet % 100;

        if (change == 0) {
            throw new IllegalArgumentException("Your wallet has no loose centavos to sweep.");
        }

        movePocket(id, name, change, true);

        return change;
    }

    public synchronized void closePocket(String id, String name)
            throws IOException {

        State next = state.copy();

        Account account = require(next, id);
        Pocket pocket = pocket(account, name);

        account.wallet += pocket.balance;

        account.pockets.remove(name.toLowerCase(Locale.ROOT));

        record(
                account,
                ref(),
                "CLOSE_GOAL",
                pocket.balance,
                "Returned savings from " + pocket.name
        );

        commit(next);
    }

    public synchronized void changePin(
            String id,
            char[] oldPin,
            char[] newPin
    ) throws IOException {

        if (!login(id, oldPin)) {
            throw new IllegalArgumentException("Current PIN is incorrect.");
        }

        validatePin(newPin);

        State next = state.copy();
        Account account = require(next, id);

        random.nextBytes(account.salt);
        account.hash = hash(newPin, account.salt);

        record(
                account,
                ref(),
                "PIN",
                0,
                "PIN changed"
        );

        commit(next);
    }

    private void commit(State next) throws IOException {

        storage.save(next);
        state = next;
    }

    private static Account require(State state, String id) {
        Account account = state.accounts.get(id);

        if (account == null) {
            throw new IllegalArgumentException("Account number was not found.");
        }

        return account;
    }

    private static Pocket pocket(Account account, String name) {
        Pocket pocket = account.pockets.get(
                name.toLowerCase(Locale.ROOT)
        );

        if (pocket == null) {
            throw new IllegalArgumentException("Pocket was not found.");
        }

        return pocket;
    }

    private static void funds(long balance, long amount) {
        if (balance < amount) {
            throw new IllegalArgumentException("Not enough available funds. " + "Savings must be moved back first.");
        }
    }

    private static void room(Account account, long amount) {
        if (account.total() > Money.MAX- amount) {
            throw new IllegalArgumentException("Recipient/account balance limit would be exceeded.");
        }
    }

    private static String ref() {
        return UUID.randomUUID().toString();
    }

    private static void record(
            Account account,
            String reference,
            String type,
            long amount,
            String note
    ) {
        account.entries.add(
                new Entry(
                        reference,
                        Instant.now(),
                        type,
                        amount,
                        account.wallet,
                        account.total(),
                        note
                )
        );
    }

    private static String text(
            String input,
            int max,
            String label
    ) {
        String clean = input == null ? "" : input.trim();

        if (clean.isEmpty()
                || clean.length() > max
                || clean.chars().anyMatch(Character::isISOControl)) {

            throw new IllegalArgumentException(
                    label + " must contain 1-"
                            + max + " printable characters.");
        }

        return clean;
    }

    private static void validatePin(char[] pin) {
        if (pin.length != 6) {
            throw new IllegalArgumentException("Use exactly six digits for your PIN.");
        }

        for (char digit : pin) {
            if (digit < '0' || digit > '9') {
                throw new IllegalArgumentException("PIN must contain digits only.");
            }
        }
    }

    private static byte[] hash(char[] pin, byte[] salt) {
        PBEKeySpec specification = new PBEKeySpec(pin, salt, 120000, 256);

        try {
            return SecretKeyFactory
                    .getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(specification)
                    .getEncoded();

        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(
                    "PIN hashing is unavailable.",
                    exception);

        } finally {
            specification.clearPassword();
        }
    }
}
