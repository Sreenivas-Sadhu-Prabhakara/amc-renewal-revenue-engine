package openmsme.amc.domain;

/** The two currencies this tool is built for. Both have 100 minor units to the major. */
public enum Currency {
    INR("₹", "paise"),
    PHP("₱", "centavos");

    /** Both currencies here have two decimal places; {@link Money} assumes it. */
    public static final int MINOR_DIGITS = 2;

    private final String symbol;
    private final String minorName;

    Currency(String symbol, String minorName) {
        this.symbol = symbol;
        this.minorName = minorName;
    }

    public String symbol() {
        return symbol;
    }

    public String minorName() {
        return minorName;
    }

    public static Currency parse(String s) {
        String t = s == null ? "" : s.strip().toUpperCase();
        if (t.isEmpty()) {
            return INR;
        }
        for (Currency c : values()) {
            if (c.name().equals(t)) {
                return c;
            }
        }
        throw new IllegalArgumentException("unknown currency \"" + s + "\" (INR or PHP)");
    }
}
