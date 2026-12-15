package openmsme.amc.domain;

import java.time.Instant;
import java.time.LocalDate;

/**
 * One line of the append-only visit log. Entries are never edited and never
 * deleted: a correction is a <em>new</em> entry whose {@link #supersedes()}
 * names the line it replaces, and the replaced line stays in the log, marked.
 *
 * <p>Two times, deliberately separate:
 * <ul>
 *   <li>{@link #recordedAt()} — when this line was written, taken from the
 *       machine clock. The operator cannot set it, so nothing can be back-dated.</li>
 *   <li>{@link #visitDate()} — the date the operator <em>asserts</em> the visit
 *       happened (or was due and missed). Typed in, and labelled as asserted
 *       everywhere it is shown.</li>
 * </ul>
 *
 * @param seq        1-based line number within one contract's log
 * @param recordedAt when the line was written (machine clock)
 * @param slot       which promised visit this is about, 1-based
 * @param outcome    delivered or missed
 * @param visitDate  the date the operator asserts
 * @param technician who attended, free text
 * @param note       job-card number, what was done, or why it was missed
 * @param supersedes the seq of the line this one corrects, or 0
 */
public record VisitEntry(int seq, Instant recordedAt, int slot, Outcome outcome, LocalDate visitDate,
                         String technician, String note, int supersedes) {

    public enum Outcome {
        DELIVERED("visit delivered"),
        MISSED("visit missed");

        private final String label;

        Outcome(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static Outcome parse(String s) {
            String t = s == null ? "" : s.strip().toUpperCase();
            for (Outcome o : values()) {
                if (o.name().equals(t)) {
                    return o;
                }
            }
            throw new IllegalArgumentException("outcome must be DELIVERED or MISSED, not \"" + s + "\"");
        }
    }

    public VisitEntry {
        technician = technician == null ? "" : technician.strip();
        note = note == null ? "" : note.strip();
        if (seq < 1) {
            throw new IllegalArgumentException("a log line needs a sequence number");
        }
        if (recordedAt == null) {
            throw new IllegalArgumentException("a log line needs the time it was recorded");
        }
        if (outcome == null) {
            throw new IllegalArgumentException("a log line needs an outcome");
        }
        if (slot < 1) {
            throw new IllegalArgumentException("a log line must say which promised visit it is about");
        }
        if (visitDate == null) {
            throw new IllegalArgumentException("a log line needs the date of the visit");
        }
        if (supersedes < 0 || supersedes >= seq) {
            throw new IllegalArgumentException("a correction must refer to an earlier line of the same log");
        }
        if (outcome == Outcome.MISSED && note.isEmpty()) {
            throw new IllegalArgumentException("a missed visit needs a reason");
        }
    }

    public boolean isCorrection() {
        return supersedes > 0;
    }
}
