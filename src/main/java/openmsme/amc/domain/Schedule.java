package openmsme.amc.domain;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The visit schedule, <strong>derived</strong> from a start date and a plan —
 * never stored as a frozen list — and then coloured in from the visit log.
 *
 * <h2>The date rules, stated so they can be argued with</h2>
 * <ol>
 *   <li><b>Visit <i>i</i> (1-based) is due on {@code start.plusMonths((i-1) ×
 *       intervalMonths)}</b>, always counted from the start date and never from
 *       the previous visit. A contract starting on the 31st therefore reads
 *       31 Jan, 28 Feb, 31 Mar, 30 Apr, 31 May …: the day of the month is
 *       clamped to the last day of a shorter month and the 31st <em>comes
 *       back</em> in the next long month. Counting from the previous visit
 *       would drift to the 28th for the rest of the contract.</li>
 *   <li><b>Cover runs from the start date to {@code start.plusMonths(term)
 *       .minusDays(1)}</b>. A visit is scheduled while its due date is on or
 *       before that last day.</li>
 *   <li><b>A term shorter than one interval still promises the visit due on
 *       the start date</b> — one visit, not none. The rest of the interval is
 *       simply not covered.</li>
 *   <li><b>An interval that does not divide the term leaves a tail</b>: a
 *       quarterly plan on a 10-month term gives visits at months 0, 3, 6 and 9
 *       and one month of cover after the last one. The tail is reported, not
 *       hidden, so the operator can lengthen the term or shorten the interval.</li>
 *   <li><b>Leap years need no special case</b>, because rule 1 uses calendar
 *       month arithmetic: 29 Feb 2024 + 12 months is 28 Feb 2025, and the 29th
 *       returns in 2028.</li>
 * </ol>
 *
 * <h2>The status rules</h2>
 * In this order, first match wins:
 * <ol>
 *   <li>a live (not superseded) log line for the slot → {@code DELIVERED} or {@code MISSED};</li>
 *   <li>the contract was closed early and this visit falls after that → {@code CUT_SHORT};</li>
 *   <li>the due date is in the future → {@code PENDING};</li>
 *   <li>today is still inside the recording window → {@code OPEN};</li>
 *   <li>otherwise → {@code NOT_RECORDED}.</li>
 * </ol>
 * The recording window runs {@code graceDays} past the due date, but never into
 * the next visit's window and never past the last day of cover: once a contract
 * has expired, an unrecorded visit is a shortfall, not an open job.
 * {@code NOT_RECORDED} is the one that matters: <strong>a contract with nothing
 * logged is not a contract with nothing due.</strong> It is counted as a
 * shortfall, never as silence.
 */
public final class Schedule {

    public enum Status {
        DELIVERED("delivered", true),
        MISSED("missed", false),
        NOT_RECORDED("nothing recorded", false),
        OPEN("due now, nothing recorded yet", false),
        PENDING("not yet due", false),
        CUT_SHORT("never fell due — contract closed early", false);

        private final String label;
        private final boolean delivered;

        Status(String label, boolean delivered) {
            this.label = label;
            this.delivered = delivered;
        }

        public String label() {
            return label;
        }

        public boolean delivered() {
            return delivered;
        }
    }

    /**
     * One promised visit.
     *
     * @param index     1-based position in the schedule; the log refers to it
     * @param dueDate   when the visit is due, by rule 1
     * @param windowEnd the last day it may still be recorded before it counts as not recorded
     * @param status    see the status rules
     * @param entry     the live log line for this slot, or null
     */
    public record Slot(int index, LocalDate dueDate, LocalDate windowEnd, Status status, VisitEntry entry) {
    }

    private final LocalDate startDate;
    private final Plan plan;
    private final LocalDate endOfCover;
    private final List<Slot> slots;
    private final Map<Status, Integer> counts = new HashMap<>();

    private Schedule(LocalDate startDate, Plan plan, LocalDate endOfCover, List<Slot> slots) {
        this.startDate = startDate;
        this.plan = plan;
        this.endOfCover = endOfCover;
        this.slots = List.copyOf(slots);
        for (Status s : Status.values()) {
            counts.put(s, 0);
        }
        for (Slot s : this.slots) {
            counts.merge(s.status(), 1, Integer::sum);
        }
    }

    // ---------- the date arithmetic, on its own ----------

    /** The last day of cover: rule 2. */
    public static LocalDate endOfCover(LocalDate start, Plan plan) {
        return start.plusMonths(plan.termMonths()).minusDays(1);
    }

    /** Every due date, by rules 1 to 3. Never empty: a term always promises at least the first visit. */
    public static List<LocalDate> dueDates(LocalDate start, Plan plan) {
        if (start == null) {
            throw new IllegalArgumentException("a schedule needs a start date");
        }
        LocalDate end = endOfCover(start, plan);
        List<LocalDate> out = new ArrayList<>();
        for (int i = 0; ; i++) {
            LocalDate due = start.plusMonths((long) i * plan.intervalMonths());
            if (due.isAfter(end)) {
                break;
            }
            out.add(due);
        }
        return out;
    }

    /** How many visits a start date and plan promise. Cheap: no log, no statuses. */
    public static int promisedCount(LocalDate start, Plan plan) {
        return dueDates(start, plan).size();
    }

    // ---------- building ----------

    /**
     * Builds the schedule and colours it in.
     *
     * @param closedOn the day the contract stopped early (renewed mid-cycle or
     *                 terminated), or null if it runs its term
     * @param log      the whole append-only log; superseded lines are ignored here
     *                 but stay in the log for anyone reading it
     */
    public static Schedule of(LocalDate start, Plan plan, LocalDate closedOn, List<VisitEntry> log,
                              LocalDate today, int graceDays) {
        List<LocalDate> dues = dueDates(start, plan);
        LocalDate end = endOfCover(start, plan);
        Map<Integer, VisitEntry> live = liveBySlot(log);
        List<Slot> slots = new ArrayList<>(dues.size());
        for (int i = 0; i < dues.size(); i++) {
            LocalDate due = dues.get(i);
            LocalDate nextDue = i + 1 < dues.size() ? dues.get(i + 1) : null;
            LocalDate windowEnd = due.plusDays(graceDays);
            if (nextDue != null && !windowEnd.isBefore(nextDue)) {
                windowEnd = nextDue.minusDays(1);      // one open window at a time
            }
            if (windowEnd.isAfter(end)) {
                windowEnd = end;                       // once cover has ended, nothing is still "open"
            }
            VisitEntry e = live.get(i + 1);
            Status status;
            if (e != null) {
                status = e.outcome() == VisitEntry.Outcome.DELIVERED ? Status.DELIVERED : Status.MISSED;
            } else if (closedOn != null && due.isAfter(closedOn)) {
                status = Status.CUT_SHORT;
            } else if (today == null || due.isAfter(today)) {
                status = Status.PENDING;
            } else if (!today.isAfter(windowEnd)) {
                status = Status.OPEN;
            } else {
                status = Status.NOT_RECORDED;
            }
            slots.add(new Slot(i + 1, due, windowEnd, status, e));
        }
        return new Schedule(start, plan, endOfCover(start, plan), slots);
    }

    /**
     * The live line per slot: the last line for that slot that no later line
     * supersedes. A correction therefore wins, and the line it replaced is not
     * silently dropped — it is still in the log, flagged as superseded.
     */
    public static Map<Integer, VisitEntry> liveBySlot(List<VisitEntry> log) {
        Map<Integer, VisitEntry> out = new HashMap<>();
        if (log == null) {
            return out;
        }
        Set<Integer> dead = supersededSeqs(log);
        for (VisitEntry e : log) {
            if (!dead.contains(e.seq())) {
                out.put(e.slot(), e);
            }
        }
        return out;
    }

    /** The seq numbers that a later line has superseded. */
    public static Set<Integer> supersededSeqs(List<VisitEntry> log) {
        Set<Integer> dead = new HashSet<>();
        if (log != null) {
            for (VisitEntry e : log) {
                if (e.isCorrection()) {
                    dead.add(e.supersedes());
                }
            }
        }
        return dead;
    }

    // ---------- reading ----------

    public List<Slot> slots() {
        return slots;
    }

    public int size() {
        return slots.size();
    }

    public LocalDate startDate() {
        return startDate;
    }

    public Plan plan() {
        return plan;
    }

    public LocalDate endOfCover() {
        return endOfCover;
    }

    public int count(Status s) {
        return counts.getOrDefault(s, 0);
    }

    public int delivered() {
        return count(Status.DELIVERED);
    }

    /** Visits whose due date has passed, whatever was or was not recorded. */
    public int dueSoFar(LocalDate today) {
        int n = 0;
        for (Slot s : slots) {
            if (!s.dueDate().isAfter(today)) {
                n++;
            }
        }
        return n;
    }

    /** The slots an operator can still record against: due, or due within the next week. */
    public List<Slot> recordable(LocalDate today) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : slots) {
            if (!s.status().delivered() && s.status() != Status.MISSED
                    && !s.dueDate().isAfter(today.plusDays(7))) {
                out.add(s);
            }
        }
        return out;
    }

    /** True when the plan's interval does not divide the term: rule 4. */
    public boolean hasTail() {
        return !plan.dividesTerm();
    }

    /** Days of cover after the last promised visit. One interval or less, by construction. */
    public long tailDays() {
        if (slots.isEmpty()) {
            return 0;
        }
        return ChronoUnit.DAYS.between(slots.get(slots.size() - 1).dueDate(), endOfCover);
    }

    /** True when the whole term is shorter than one visit interval: rule 3. */
    public boolean shorterThanOneInterval() {
        return plan.termMonths() < plan.intervalMonths();
    }

    public Slot slot(int index) {
        if (index < 1 || index > slots.size()) {
            throw new IllegalArgumentException("this contract promises " + slots.size()
                    + " visit(s); there is no visit " + index);
        }
        return slots.get(index - 1);
    }

    /** The slots due between two dates inclusive, for the calendar. */
    public List<Slot> between(LocalDate from, LocalDate to) {
        if (slots.isEmpty() || from.isAfter(to)
                || slots.get(0).dueDate().isAfter(to)
                || slots.get(slots.size() - 1).dueDate().isBefore(from)) {
            return Collections.emptyList();
        }
        List<Slot> out = new ArrayList<>();
        for (Slot s : slots) {
            if (!s.dueDate().isBefore(from) && !s.dueDate().isAfter(to)) {
                out.add(s);
            }
        }
        return out;
    }
}
