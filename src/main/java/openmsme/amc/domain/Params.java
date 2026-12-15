package openmsme.amc.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The settings an operator may change. None of these is a legal threshold —
 * they are this firm's own working practice — but they are kept in one place
 * and editable rather than hard-coded, because every firm nudges on a different
 * rhythm and allows a different slack on a visit date.
 *
 * <p>The 30/15/7-day renewal windows in the catalogue entry are only the
 * defaults.
 */
public final class Params {

    /** The renewal windows this tool ships with. Change them in the interface. */
    public static final List<Integer> DEFAULT_WINDOWS = List.of(30, 15, 7);

    /** Days after a visit's due date that it may still be recorded before it counts as not recorded. */
    public static final int DEFAULT_GRACE_DAYS = 7;

    private List<Integer> nudgeWindows = new ArrayList<>(DEFAULT_WINDOWS);
    private int graceDays = DEFAULT_GRACE_DAYS;
    private Currency currency = Currency.INR;
    private String firmName = "";

    public List<Integer> nudgeWindows() {
        return Collections.unmodifiableList(nudgeWindows);
    }

    /** Windows are stored widest first, de-duplicated; each is 1 to 365 days before expiry. */
    public void setNudgeWindows(List<Integer> days) {
        if (days == null || days.isEmpty()) {
            throw new IllegalArgumentException("keep at least one renewal window (the defaults are 30, 15 and 7 days)");
        }
        if (days.size() > 8) {
            throw new IllegalArgumentException("eight renewal windows is already more than anyone reads");
        }
        List<Integer> clean = new ArrayList<>();
        for (Integer d : days) {
            if (d == null || d < 1 || d > 365) {
                throw new IllegalArgumentException("a renewal window must be 1 to 365 days before expiry, not " + d);
            }
            if (!clean.contains(d)) {
                clean.add(d);
            }
        }
        clean.sort(Collections.reverseOrder());
        nudgeWindows = clean;
    }

    public int graceDays() {
        return graceDays;
    }

    public void setGraceDays(int days) {
        if (days < 0 || days > 180) {
            throw new IllegalArgumentException("the grace period must be 0 to 180 days, not " + days);
        }
        graceDays = days;
    }

    public Currency currency() {
        return currency;
    }

    public void setCurrency(Currency c) {
        if (c == null) {
            throw new IllegalArgumentException("pick a currency");
        }
        currency = c;
    }

    public String firmName() {
        return firmName;
    }

    /** Signed on the prepared nudge text, so the customer knows who is writing. */
    public void setFirmName(String name) {
        firmName = name == null ? "" : name.strip();
    }

    /**
     * The <em>narrowest</em> window {@code daysToExpiry} has entered, or 0 for
     * none. Narrowest, because it is the urgent one: a contract 7 days out is in
     * the 7-day window even though it is also inside the 30-day one.
     */
    public int windowFor(long daysToExpiry) {
        int hit = 0;
        for (int w : nudgeWindows) {
            if (daysToExpiry <= w && (hit == 0 || w < hit)) {
                hit = w;
            }
        }
        return hit;
    }

    public static List<Integer> parseWindows(String csv) {
        List<Integer> out = new ArrayList<>();
        for (String part : Arrays.asList((csv == null ? "" : csv).split(","))) {
            String t = part.strip();
            if (t.isEmpty()) {
                continue;
            }
            try {
                out.add(Integer.valueOf(t));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("\"" + t + "\" is not a number of days");
            }
        }
        return out;
    }
}
