package openmsme.amc.domain;

/**
 * A maintenance cadence: one visit every {@code intervalMonths}, over a term of
 * {@code termMonths}. How many visits that promises is worked out by
 * {@link Schedule} from the start date — it is not stored as a number, because
 * the number depends on the calendar.
 *
 * @param label         what the operator calls it ("Quarterly AMC", "Monthly RO")
 * @param intervalMonths months between visits, 1 or more
 * @param termMonths     how long the contract runs, 1 or more
 */
public record Plan(String label, int intervalMonths, int termMonths) {

    /** 50 years. A longer term is a typo, and generating its schedule is a waste. */
    public static final int MAX_TERM_MONTHS = 600;

    public Plan {
        label = label == null ? "" : label.strip();
        if (intervalMonths < 1) {
            throw new IllegalArgumentException("the visit interval must be at least 1 month");
        }
        if (termMonths < 1) {
            throw new IllegalArgumentException("the contract term must be at least 1 month");
        }
        if (termMonths > MAX_TERM_MONTHS) {
            throw new IllegalArgumentException("a term of " + termMonths + " months is longer than this tool allows ("
                    + MAX_TERM_MONTHS + ")");
        }
        // An interval longer than the term is allowed; Schedule reports it as a short term.
    }

    /** True when the interval divides the term exactly, so no cover is left over after the last visit. */
    public boolean dividesTerm() {
        return termMonths % intervalMonths == 0;
    }

    public String cadence() {
        String every = switch (intervalMonths) {
            case 1 -> "monthly";
            case 2 -> "every two months";
            case 3 -> "quarterly";
            case 6 -> "half-yearly";
            case 12 -> "yearly";
            default -> "every " + intervalMonths + " months";
        };
        return every + " for " + termMonths + " month" + (termMonths == 1 ? "" : "s");
    }
}
