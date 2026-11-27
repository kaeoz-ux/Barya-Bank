package barya;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;

public final class Money {

    public static final long MAX = 99_999_999_999L;

    public static long parse(String input) {
        String value = input.trim();

        if (!value.matches("[0-9]{1,9}(\\.[0-9]{1,2})?")) {
            throw new IllegalArgumentException("Use an amount like 250 or 250.50, without commas.");
        }

        try {
            long centavos = new BigDecimal(value)
                    .setScale(2, RoundingMode.UNNECESSARY)
                    .movePointRight(2)
                    .longValueExact();

            positive(centavos);
            return centavos;

        } catch (ArithmeticException exception) {
            throw new IllegalArgumentException("Amount is too large.");
        }
    }

    public static void positive(long centavos) {
        if (centavos <= 0 || centavos > MAX) {
            throw new IllegalArgumentException("Amount must be between PHP 0.01 and PHP 999,999,999.99.");
        }
    }

    public static String format(long centavos) {
        return String.format(Locale.US,
                "%sPHP %,d.%02d",
                centavos < 0 ? "-" : "",
                Math.abs(centavos / 100),
                Math.abs(centavos % 100));
    }
}
