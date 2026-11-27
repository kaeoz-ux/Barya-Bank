package barya;

import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.*;

public final class Main {

    private final Bank bank;
    private final FileStore store;
    private final boolean color;

    private final Console console = System.console();

    private final BufferedReader input = new BufferedReader(
            new InputStreamReader(
                    System.in,
                    StandardCharsets.UTF_8
            )
    );

    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("MMM dd HH:mm")
            .withZone(MANILA);

    private static final class Back extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private static final class EndInput extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    private Main(Bank bank, FileStore store, boolean color) {
        this.bank = bank;
        this.store = store;
        this.color = color;
    }

    public static void main(String[] args) {
        Path directory = null;
        boolean noColor = false;

        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--no-color" -> noColor = true;

                    case "--data" -> {
                        if (++i == args.length) {
                            throw new IllegalArgumentException(
                                    "--data needs a folder path."
                            );
                        }

                        directory = Path.of(args[i]);
                    }

                    case "--help" -> {
                        System.out.println("Barya Bank | Java 17+\n"
                                        + "Options:\n"
                                        + "  --data PATH  Choose a data folder\n"
                                        + "  --no-color   Disable terminal color\n"
                                        + "\nDefault data folder: ./data\n"
                                        + "Type :back to cancel a prompt.");

                        return;
                    }

                    default -> throw new IllegalArgumentException(
                            "Unknown option: " + args[i]
                    );
                }
            }

            if (directory == null) {
                directory = Path.of("data");
            }

            try (FileStore store = new FileStore(directory)) {
                Bank.State state = store.load();
                Bank bank = new Bank(state, store);

                boolean color = !noColor
                        && System.console() != null
                        && System.getenv("NO_COLOR") == null
                        && !"dumb".equals(System.getenv("TERM"));

                Main app = new Main(bank, store, color);

                try {
                    app.home();

                } catch (EndInput exception) {
                    System.out.println("\nSession closed. "
                                    + "Completed transactions are saved.");
                }
            }

        } catch (IOException | IllegalArgumentException exception) {
            System.err.println("Barya Bank could not start: "
                            + exception.getMessage());

            System.exit(1);
        }
    }

    private void home() {
        while (true) {
            printBoxWithSubtitle("WELCOME TO BARYA BANK",
                    "A local banking app that makes every barya matter.",
                    "",
                    "[1] Create an account",
                    "[2] Sign in to your account",
                    "[0] Exit",
                    "");

            try {
                switch (ask("Choose")) {
                    case "1" -> register();
                    case "2" -> login();

                    case "0" -> {
                        System.out.println("  Ingat! Your completed transactions are saved.");

                        return;
                    }

                    default -> warn(
                            "Choose one of the numbers shown."
                    );
                }

            } catch (Back ignored) {
                info("Cancelled. No pending form was submitted.");

            } catch (IllegalArgumentException exception) {
                warn(exception.getMessage());

            } catch (IOException exception) {
                warn(
                        "Could not save: "
                                + exception.getMessage()
                                + " No banking change was applied."
                );
            }
        }
    }

    private void register() throws IOException {
        title(
                "OPEN AN ACCOUNT",
                "Start at zero. Build your own pace."
        );

        String name = ask("Your name (up to 40 characters)");

        while (true) {
            char[] first = pin("Create a six-digit PIN");
            char[] second = null;

            try {
                second = pin("Repeat PIN");

                if (!Arrays.equals(first, second)) {
                    warn("PINs do not match. Please try again.");
                    continue;
                }

                String id = bank.register(name, first);

                info(
                        "Account created: " + id
                                + ". Write this number down "
                                + "before signing in."
                );

                return;

            } finally {
                Arrays.fill(first, '\0');

                if (second != null) {
                    Arrays.fill(second, '\0');
                }
            }
        }
    }

    private void login() throws IOException {
        String id = ask("Account number")
                .toUpperCase(Locale.ROOT);

        int attempts = 0;

        while (true) {
            char[] secret = pin("Six-digit PIN");
            boolean valid;

            try {
                valid = bank.login(id, secret);

            } finally {
                Arrays.fill(secret, '\0');
            }

            if (valid) {
                dashboard(id);
                return;
            }

            attempts++;

            if (attempts >= 3) {
                warn("Account number or PIN is incorrect. "
                        + "Please wait 30 seconds before trying again.");

                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    warn("Login pause was interrupted. Returning to main menu.");
                    return;
                }

                attempts = 0;
            } else {
                warn("Account number or PIN is incorrect.");
            }

            while (true) {
                String choice = ask(
                        "Choose: [1] Try PIN again  [0] Back to main menu"
                );

                if (choice.equals("1")) {
                    break;
                }

                if (choice.equals("0")) {
                    info("Returning to the main menu.");
                    return;
                }

                warn("Choose 1 to try again or 0 to return to the main menu.");
            }
        }
    }

    private void dashboard(String id) {
        while (true) {
            Bank.Account account = bank.account(id);

            title(
                    "YOUR MONEY, AT A GLANCE",
                    account.name() + "  /  " + account.id()
            );

            System.out.printf(
                    "  %-24s %s%n",
                    "Spendable wallet",
                    ink(Money.format(account.wallet()), "32")
            );

            System.out.printf(
                    "  %-24s %s%n",
                    "Tucked into pockets",
                    Money.format(account.savings())
            );

            System.out.printf(
                    "  %-24s %s%n",
                    "Total owned",
                    Money.format(account.total())
            );

            if (!account.pockets().isEmpty()) {
                System.out.println();

                for (Bank.Pocket pocket : account.pockets()) {
                    showPocket(pocket, false);
                }

            } else {
                System.out.println(
                        "\n  Give your savings a name: "
                                + "try an Ipon Pocket."
                );
            }

            printBox(
                    "ACCOUNT ACTIONS",
                    "[1] Deposit money",
                    "[2] Withdraw money",
                    "[3] Transfer money",
                    "[4] Savings goals (Ipon Pockets)",
                    "[5] View transaction history",
                    "[6] Export transaction history to CSV",
                    "[7] Change PIN",
                    "",
                    "[0] Sign out"
            );

            try {
                switch (ask("Choose")) {
                    case "1" -> cash(id, true);
                    case "2" -> cash(id, false);
                    case "3" -> send(id);
                    case "4" -> pockets(id);
                    case "5" -> passbook(id);
                    case "6" -> export(id);
                    case "7" -> changePin(id);

                    case "0" -> {
                        info("Signed out.");
                        return;
                    }

                    default -> warn(
                            "Choose one of the numbers shown."
                    );
                }

            } catch (Back ignored) {
                info(
                        "Cancelled. Completed transactions remain saved."
                );

            } catch (IllegalArgumentException exception) {
                warn(exception.getMessage());

            } catch (IOException exception) {
                warn(
                        "File operation failed: "
                                + exception.getMessage()
                                + " Banking changes were not applied."
                );
            }
        }
    }

    private void cash(String id, boolean deposit)
            throws IOException {

        title(
                deposit ? "CASH IN" : "CASH OUT",
                "Simulated cash only; no bank "
                        + "or payment service is connected."
        );

        long amount = amount("Amount in PHP");
        String action = deposit ? "Add " : "Withdraw ";

        if (!confirm(action + Money.format(amount) + "?")) {
            return;
        }

        if (deposit) {
            bank.deposit(id, amount);

        } else {
            bank.withdraw(id, amount);
        }

        receipt(id);
    }

    private void send(String id) throws IOException {
        title(
                "PASALOAD, BUT FOR YOUR WALLET",
                "Send to another account in this local app."
        );

        String recipient = ask("Recipient account number")
                .toUpperCase(Locale.ROOT);

        if (recipient.equals(id)) {
            throw new IllegalArgumentException(
                    "Choose a different recipient."
            );
        }

        Bank.Account to = bank.account(recipient);

        System.out.println(
                "  Recipient: " + to.name() + " / " + to.id()
        );

        long amount = amount("Amount in PHP");
        String note = ask("Short note (up to 60 characters)");

        if (confirm(
                "Send " + Money.format(amount)
                        + " to " + to.name()
                        + " (" + to.id() + ")?"
        )) {
            bank.transfer(id, recipient, amount, note);
            receipt(id);
        }
    }

    private void pockets(String id) throws IOException {
        while (true) {
            title(
                    "IPON POCKETS",
                    "Money with a purpose. "
                            + "Yours to move back whenever needed."
            );

            List<Bank.Pocket> list = bank.account(id).pockets();

            if (list.isEmpty()) {
                System.out.println(
                        "  No pockets yet. Start with "
                                + "a goal that matters to you."
                );
            }

            for (int i = 0; i < list.size(); i++) {
                System.out.println("  #" + (i + 1));
                showPocket(list.get(i), true);
            }

            printBox(
                    "SAVINGS GOAL ACTIONS",
                    "[1] Create a savings goal",
                    "[2] Add money to a savings goal",
                    "[3] Move savings back to your wallet",
                    "[4] Save loose centavos (Barya sweep)",
                    "[5] Close a savings goal",
                    "",
                    "[0] Back to account dashboard"
            );

            String choice = ask("Choose");

            switch (choice) {
                case "1" -> {
                    String name = ask(
                            "Pocket name (up to 24 characters)"
                    );

                    long target = amount("Target in PHP");
                    LocalDate date;

                    try {
                        date = LocalDate.parse(
                                ask("Target date (YYYY-MM-DD)")
                        );

                    } catch (
                            java.time.format.DateTimeParseException
                                    exception
                    ) {
                        throw new IllegalArgumentException(
                                "Use a valid date like 2027-06-30."
                        );
                    }

                    if (confirm(
                            "Create '" + name
                                    + "' with target "
                                    + Money.format(target)
                                    + " by " + date + "?"
                    )) {
                        bank.createPocket(id, name, target, date);
                        receipt(id);
                    }
                }

                case "2", "3" -> {
                    Bank.Pocket pocket = choosePocket(list);

                    long amount = amount("Amount in PHP");
                    boolean into = choice.equals("2");

                    String direction = into ? " into " : " out of ";

                    if (confirm(
                            "Move " + Money.format(amount)
                                    + direction
                                    + pocket.name() + "?"
                    )) {
                        bank.movePocket(
                                id,
                                pocket.name(),
                                amount,
                                into
                        );

                        receipt(id);
                    }
                }

                case "4" -> {
                    Bank.Pocket pocket = choosePocket(list);

                    long change = bank.account(id).wallet() % 100;

                    if (change == 0) {
                        info(
                                "No loose centavos today. "
                                        + "Your wallet is already "
                                        + "on a whole peso."
                        );

                        break;
                    }

                    if (confirm(
                            "Sweep " + Money.format(change)
                                    + " into "
                                    + pocket.name() + "?"
                    )) {
                        bank.sweep(id, pocket.name());
                        receipt(id);
                    }
                }

                case "5" -> {
                    Bank.Pocket pocket = choosePocket(list);

                    if (confirm(
                            "Close " + pocket.name()
                                    + " and return "
                                    + Money.format(pocket.balance())
                                    + " to your wallet?"
                    )) {
                        bank.closePocket(id, pocket.name());
                        receipt(id);
                    }
                }

                case "0" -> {
                    return;
                }

                default -> warn(
                        "Choose one of the numbers shown."
                );
            }
        }
    }

    private Bank.Pocket choosePocket(
            List<Bank.Pocket> pockets
    ) throws IOException {

        if (pockets.isEmpty()) {
            throw new IllegalArgumentException(
                    "Create a pocket first."
            );
        }

        int index;

        try {
            index = Integer.parseInt(
                    ask("Pocket number")
            ) - 1;

        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Use the number beside the pocket."
            );
        }

        if (index < 0 || index >= pockets.size()) {
            throw new IllegalArgumentException(
                    "That pocket number is not on the list."
            );
        }

        return pockets.get(index);
    }

    private void showPocket(
            Bank.Pocket pocket,
            boolean detail
    ) {
        int filled = (int) Math.min(
                18,
                pocket.balance() * 18 / pocket.target()
        );

        String bar = "#".repeat(filled)
                + ".".repeat(18 - filled);

        long percent = Math.min(
                100,
                pocket.balance() * 100 / pocket.target()
        );

        System.out.printf(
                "  %-24s [%s] %3d%%%n",
                pocket.name(),
                ink(bar, "36"),
                percent
        );

        if (detail) {
            System.out.println(
                    "     " + Money.format(pocket.balance())
                            + " / " + Money.format(pocket.target())
                            + " | by " + pocket.deadline()
            );

            long remaining = Math.max(
                    0,
                    pocket.target() - pocket.balance()
            );

            long days = ChronoUnit.DAYS.between(
                    Bank.today(),
                    pocket.deadline()
            );

            if (remaining == 0) {
                System.out.println(
                        ink(
                                "     Goal reached. "
                                        + "That took real discipline!",
                                "32"
                        )
                );

            } else if (days <= 0) {
                System.out.println(
                        "     Target date reached. "
                                + "You can keep saving "
                                + "at your own pace."
                );

            } else {
                long dailyAmount = (remaining + days - 1) / days;

                System.out.println(
                        "     Pace guide: "
                                + Money.format(dailyAmount)
                                + " / day for " + days
                                + " days (no interest assumed)."
                );
            }
        }
    }

    private void passbook(String id) throws IOException {
        String filter = ask(
                "Filter: all / cash / transfers / savings"
        ).toLowerCase(Locale.ROOT);

        if (!Set.of(
                "all",
                "cash",
                "transfers",
                "savings"
        ).contains(filter)) {
            throw new IllegalArgumentException(
                    "Use all, cash, transfers, or savings."
            );
        }

        List<Bank.Entry> entries = bank.account(id)
                .entries()
                .stream()
                .filter(entry -> switch (filter) {
                    case "cash" -> Set.of(
                            "DEPOSIT",
                            "WITHDRAW"
                    ).contains(entry.type());

                    case "transfers" -> Set.of(
                            "SEND",
                            "RECEIVE"
                    ).contains(entry.type());

                    case "savings" -> Set.of(
                            "GOAL",
                            "SAVE",
                            "UNSAVE",
                            "CLOSE_GOAL"
                    ).contains(entry.type());

                    default -> true;
                })
                .sorted(
                        Comparator.comparing(
                                Bank.Entry::time
                        ).reversed()
                )
                .toList();

        title(
                "YOUR PASSBOOK",
                "Newest first | times in Asia/Manila"
                        + " | internal moves are not spending"
        );

        if (entries.isEmpty()) {
            info("No entries match this filter yet.");
            return;
        }

        for (int i = 0; i < entries.size(); i++) {
            Bank.Entry entry = entries.get(i);

            System.out.printf(
                    "  %s  %-10s %s%n",
                    STAMP.format(entry.time()),
                    entry.type(),
                    Money.format(entry.amount())
            );

            System.out.println(
                    "    " + entry.note()
            );

            System.out.println(
                    "    Wallet "
                            + Money.format(entry.walletAfter())
                            + " | Total "
                            + Money.format(entry.totalAfter())
            );

            System.out.println(
                    "    Ref " + entry.reference()
            );

            if ((i + 1) % 5 == 0
                    && i + 1 < entries.size()) {

                if (!ask(
                        "Enter for more, q to return"
                ).isEmpty()) {
                    return;
                }
            }
        }
    }

    private void export(String id) throws IOException {
        Bank.Account account = bank.account(id);

        Path folder = store.directory().resolve("exports");
        Files.createDirectories(folder);

        String suffix = UUID.randomUUID()
                .toString()
                .substring(0, 8);

        Path file = folder.resolve(
                id + "-" + suffix + ".csv"
        );

        try (BufferedWriter writer = Files.newBufferedWriter(
                file,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW
        )) {
            writer.write(
                    "reference,time_utc,type,"
                            + "wallet_change_php,"
                            + "wallet_after_php,"
                            + "total_after_php,note\n"
            );

            for (Bank.Entry entry : account.entries()) {
                writer.write(
                        csv(entry.reference()) + ","
                                + csv(entry.time().toString()) + ","
                                + csv(entry.type()) + ","
                                + decimal(entry.amount()) + ","
                                + decimal(entry.walletAfter()) + ","
                                + decimal(entry.totalAfter()) + ","
                                + csv(entry.note()) + "\n"
                );
            }
        }

        info(
                "Exported " + account.entries().size()
                        + " entries to " + file
        );
    }

    private static String decimal(long centavos) {
        return BigDecimal.valueOf(
                centavos,
                2
        ).toPlainString();
    }

    private static String csv(String value) {

        if (!value.isEmpty()
                && " = +-@\t\r".indexOf(value.charAt(0)) >= 0) {

            value = "'" + value;
        }

        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private void changePin(String id) throws IOException {
        char[] current = pin("Current PIN");

        char[] next = null;
        char[] repeat = null;

        try {
            next = pin("New six-digit PIN");
            repeat = pin("Repeat new PIN");

            if (!Arrays.equals(next, repeat)) {
                throw new IllegalArgumentException(
                        "New PINs do not match."
                );
            }

            if (confirm("Change your PIN?")) {
                bank.changePin(id, current, next);
                info("PIN updated and saved.");
            }

        } finally {
            Arrays.fill(current, '\0');

            if (next != null) {
                Arrays.fill(next, '\0');
            }

            if (repeat != null) {
                Arrays.fill(repeat, '\0');
            }
        }
    }

    private void receipt(String id) {
        Bank.Account account = bank.account(id);

        Bank.Entry entry = account.entries().get(
                account.entries().size() - 1
        );

        System.out.println(
                ink(
                        "\n  +--- SAVED TO YOUR PASSBOOK "
                                + "------------------------------------+",
                        "32"
                )
        );

        System.out.println(
                "  " + entry.type() + " | " + entry.note()
        );

        System.out.println(
                "  Ref: " + entry.reference()
        );

        System.out.println(
                "  Wallet: " + Money.format(account.wallet())
                        + " | Total: "
                        + Money.format(account.total())
        );
    }

    private boolean confirm(String message)
            throws IOException {

        boolean yes = ask(
                message + " [yes/no]"
        ).equalsIgnoreCase("yes");

        if (!yes) {
            info("Cancelled. Nothing changed.");
        }

        return yes;
    }

    private long amount(String label) throws IOException {
        return Money.parse(ask(label));
    }

    private String ask(String label) throws IOException {
        String line;

        if (console != null) {
            line = console.readLine(
                    "  > %s: ",
                    label
            );

        } else {
            System.out.print("  > " + label + ": ");
            System.out.flush();

            line = input.readLine();
        }

        if (line == null) {
            throw new EndInput();
        }

        if (line.trim().equals(":back")) {
            throw new Back();
        }

        return line.trim();
    }

    private char[] pin(String label) throws IOException {
        if (console == null) {
            return ask(label).toCharArray();
        }

        char[] value = console.readPassword(
                "  > %s: ",
                label
        );

        if (value == null) {
            throw new EndInput();
        }

        if (Arrays.equals(
                value,
                ":back".toCharArray()
        )) {
            Arrays.fill(value, '\0');
            throw new Back();
        }

        return value;
    }

    private void title(String heading, String subtitle) {
        printBox(heading, subtitle);
    }

    private void printBox(String heading, String... lines) {
        printBoxWithSubtitle(heading, "", lines);
    }

    private void printBoxWithSubtitle(
            String heading,
            String subtitle,
            String... lines
    ) {
        int width = 64;

        String border = "+" + "=".repeat(width + 2) + "+";
        String divider = "+" + "-".repeat(width + 2) + "+";

        System.out.println();
        System.out.println(ink(border, "36"));

        int headingPadding = Math.max(
                0,
                (width - heading.length()) / 2
        );

        printBoxRow(
                " ".repeat(headingPadding) + heading,
                width
        );

        if (!subtitle.isBlank()) {
            int subtitlePadding = Math.max(
                    0,
                    (width - subtitle.length()) / 2
            );

            printBoxRow(
                    " ".repeat(subtitlePadding) + subtitle,
                    width
            );
        }

        System.out.println(ink(divider, "36"));

        for (String line : lines) {
            printBoxRow(line, width);
        }

        System.out.println(ink(border, "36"));
    }

    private void printBoxRow(String text, int width) {

        while (text.length() > width) {
            int split = text.lastIndexOf(' ', width);

            if (split <= 0) {
                split = width;
            }

            System.out.printf(
                    "| %-" + width + "s |%n",
                    text.substring(0, split)
            );

            text = text.substring(split).stripLeading();
        }

        System.out.printf(
                "| %-" + width + "s |%n",
                text
        );
    }

    private String ink(String text, String code) {
        if (color) {
            return "\033[" + code + "m"
                    + text + "\033[0m";
        }

        return text;
    }

    private void info(String text) {
        System.out.println(
                ink("\n  + " + text, "32")
        );
    }

    private void warn(String text) {
        System.out.println(
                ink("\n  ! " + text, "33")
        );
    }
}
