package openmsme.amc.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * An amount in whole minor units — paise for INR, centavos for PHP. Never a
 * binary float: the value is a {@code long} count of minor units and the unit
 * is part of the type, so a figure cannot be mistaken for rupees or pesos.
 *
 * <p>Two rounding rules, both used on purpose:
 * <ul>
 *   <li>{@link #perUnit(int)} divides and rounds <strong>half up</strong> to
 *       the nearest minor unit. It is a display figure (a per-visit price) and
 *       the parts may not add back to the whole.</li>
 *   <li>{@link #allocate(int)} splits into parts that <strong>always add back
 *       to the whole</strong>: every part gets the floor, and the remainder is
 *       handed out one minor unit at a time from the first part. Any figure a
 *       customer could claim on is computed this way.</li>
 * </ul>
 */
public record Money(long minor, Currency currency) implements Comparable<Money> {

    public Money {
        if (currency == null) {
            throw new IllegalArgumentException("an amount needs a currency");
        }
    }

    public static Money zero(Currency c) {
        return new Money(0, c);
    }

    public static Money ofMinor(long minor, Currency c) {
        return new Money(minor, c);
    }

    /** Reads what a person types — "12500", "12,500.50", "₹ 12500" — as minor units. */
    public static Money parse(String text, Currency c) {
        if (c == null) {
            throw new IllegalArgumentException("an amount needs a currency");
        }
        String s = text == null ? "" : text.replace(",", "").replace("₹", "").replace("₱", "").strip();
        if (s.isEmpty()) {
            return zero(c);
        }
        BigDecimal major;
        try {
            major = new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("\"" + text + "\" is not an amount");
        }
        BigDecimal scaled = major.movePointRight(Currency.MINOR_DIGITS);
        if (scaled.stripTrailingZeros().scale() > 0) {
            throw new IllegalArgumentException("\"" + text + "\" is finer than one " + c.minorName());
        }
        try {
            return new Money(scaled.longValueExact(), c);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("\"" + text + "\" is too large");
        }
    }

    public Money plus(Money other) {
        return new Money(Math.addExact(minor, same(other)), currency);
    }

    public Money minus(Money other) {
        return new Money(Math.subtractExact(minor, same(other)), currency);
    }

    public Money times(long n) {
        return new Money(Math.multiplyExact(minor, n), currency);
    }

    public boolean isZero() {
        return minor == 0;
    }

    public boolean isNegative() {
        return minor < 0;
    }

    /** Half-up division, for a display figure such as the price of one visit. */
    public Money perUnit(int parts) {
        if (parts <= 0) {
            throw new IllegalArgumentException("cannot divide an amount into " + parts + " parts");
        }
        return new Money(BigDecimal.valueOf(minor)
                .divide(BigDecimal.valueOf(parts), 0, RoundingMode.HALF_UP).longValueExact(), currency);
    }

    /**
     * Splits into {@code parts} amounts that sum back to this one exactly. The
     * remainder goes one minor unit at a time to the earliest parts, so part 1
     * is never smaller than part n.
     */
    public long[] allocate(int parts) {
        if (parts <= 0) {
            throw new IllegalArgumentException("cannot divide an amount into " + parts + " parts");
        }
        long[] out = new long[parts];
        long base = minor / parts;
        long rest = minor - base * parts;             // keeps the sign of minor
        long step = rest < 0 ? -1 : 1;
        for (int i = 0; i < parts; i++) {
            out[i] = base;
            if (rest != 0) {
                out[i] += step;
                rest -= step;
            }
        }
        return out;
    }

    /**
     * The sum of {@code n} of this amount's {@code parts} shares, exact. It takes
     * the <em>largest</em> shares first, so a figure a customer could claim on is
     * never rounded down against them.
     */
    public Money shareOf(int parts, int n) {
        if (n < 0 || n > parts) {
            throw new IllegalArgumentException("cannot take " + n + " of " + parts + " shares");
        }
        long[] all = allocate(parts);
        long sum = 0;
        for (int i = 0; i < n; i++) {
            sum += all[i];
        }
        return new Money(sum, currency);
    }

    /** "12,500.00" — digits only, so the caller puts the symbol where it wants it. */
    public String major() {
        return BigDecimal.valueOf(minor, Currency.MINOR_DIGITS).toPlainString();
    }

    @Override
    public String toString() {
        return currency.symbol() + major();
    }

    @Override
    public int compareTo(Money other) {
        return Long.compare(minor, same(other));
    }

    private long same(Money other) {
        if (other.currency != currency) {
            throw new IllegalArgumentException("cannot mix " + currency + " and " + other.currency);
        }
        return other.minor;
    }
}
