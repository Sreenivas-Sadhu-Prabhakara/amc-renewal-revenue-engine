package openmsme.amc.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One maintenance contract: who it is for, what asset it covers, what was
 * signed, and the append-only log of what was actually done.
 *
 * <p>The contract's own fields may be corrected by the operator (a mistyped
 * phone number, a plan recorded wrongly). The <b>visit log cannot</b>: it only
 * grows, and a correction is a new line superseding an old one. The
 * {@link Signing} snapshot cannot be touched at all once the contract exists,
 * so no later edit reduces what was promised.
 */
public final class Contract {

    /** Where a contract sits, by rule rather than by judgement. */
    public enum State {
        ACTIVE("running"),
        EXPIRING("inside a renewal window"),
        EXPIRED("past its last day of cover"),
        CLOSED("closed early"),
        RENEWED("replaced by a renewal");

        private final String label;

        State(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    /** The most recent thing the firm can prove it said or did, with what it rests on. */
    public record LastContact(LocalDate on, String what) {
    }

    private final String id;
    private final Signing signing;

    private String customerName = "";
    private String phone = "";
    private String site = "";
    private String assetKind = "";
    private String assetTag = "";
    private String notes = "";

    private LocalDate startDate;
    private Plan plan;
    private Money value;

    private LocalDate closedOn;
    private String closeReason = "";
    private String renewalOf = "";
    private String renewedBy = "";

    private final List<VisitEntry> log = new ArrayList<>();
    private final List<Nudge> nudges = new ArrayList<>();

    public Contract(String id, Signing signing) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("a contract needs an id");
        }
        if (signing == null) {
            throw new IllegalArgumentException("a contract needs its signing details");
        }
        this.id = id.strip();
        this.signing = signing;
        this.startDate = signing.startDate();
        this.plan = signing.plan();
        this.value = signing.value();
    }

    // ---------- identity ----------

    public String id() {
        return id;
    }

    public Signing signing() {
        return signing;
    }

    public String customerName() {
        return customerName;
    }

    public String phone() {
        return phone;
    }

    public String site() {
        return site;
    }

    public String assetKind() {
        return assetKind;
    }

    public String assetTag() {
        return assetTag;
    }

    public String notes() {
        return notes;
    }

    public String assetDescription() {
        if (assetKind.isEmpty() && assetTag.isEmpty()) {
            return "the equipment";
        }
        if (assetTag.isEmpty()) {
            return assetKind;
        }
        return (assetKind.isEmpty() ? "asset" : assetKind) + " " + assetTag;
    }

    public void setCustomer(String name, String phone, String site, String assetKind, String assetTag, String notes) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("a contract needs the customer's name");
        }
        this.customerName = name.strip();
        this.phone = phone == null ? "" : phone.strip();
        this.site = site == null ? "" : site.strip();
        this.assetKind = assetKind == null ? "" : assetKind.strip();
        this.assetTag = assetTag == null ? "" : assetTag.strip();
        this.notes = notes == null ? "" : notes.strip();
    }

    // ---------- the live plan ----------

    public LocalDate startDate() {
        return startDate;
    }

    public Plan plan() {
        return plan;
    }

    public Money value() {
        return value;
    }

    /**
     * Corrects the live start date, plan or amount. The signing snapshot is
     * untouched, so the obligation cannot fall; and a change that would leave a
     * recorded visit pointing at a visit that no longer exists is refused.
     */
    public void correctPlan(LocalDate newStart, Plan newPlan, Money newValue) {
        if (newStart == null || newPlan == null || newValue == null) {
            throw new IllegalArgumentException("a correction needs a start date, a plan and an amount");
        }
        if (newValue.isNegative()) {
            throw new IllegalArgumentException("the contract amount cannot be negative");
        }
        int slots = Schedule.promisedCount(newStart, newPlan);
        int highest = 0;
        for (VisitEntry e : log) {
            highest = Math.max(highest, e.slot());
        }
        if (highest > slots) {
            throw new IllegalStateException("visit " + highest + " is already in the log; a plan with only " + slots
                    + " visit(s) would orphan it. Close this contract and raise a new one instead.");
        }
        this.startDate = newStart;
        this.plan = newPlan;
        this.value = newValue;
    }

    public LocalDate endOfCover() {
        return Schedule.endOfCover(startDate, plan);
    }

    /** Negative once cover has ended. */
    public long daysToExpiry(LocalDate today) {
        return ChronoUnit.DAYS.between(today, endOfCover());
    }

    // ---------- closure and renewal ----------

    public LocalDate closedOn() {
        return closedOn;
    }

    public String closeReason() {
        return closeReason;
    }

    public String renewalOf() {
        return renewalOf;
    }

    public String renewedBy() {
        return renewedBy;
    }

    public void setRenewalOf(String predecessorId) {
        renewalOf = predecessorId == null ? "" : predecessorId.strip();
    }

    void setRenewedBy(String successorId) {
        renewedBy = successorId == null ? "" : successorId.strip();
    }

    /**
     * Stops the contract before its term ends. Visits still to fall due become
     * {@code CUT_SHORT} — visible, counted in the shortfall, never deleted.
     */
    void close(LocalDate on, String reason) {
        if (on == null) {
            throw new IllegalArgumentException("closing a contract needs the date");
        }
        if (on.isBefore(startDate)) {
            throw new IllegalArgumentException("cannot close " + id + " on " + on + ", before cover started on "
                    + startDate);
        }
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("closing a contract needs a reason");
        }
        closedOn = on;
        closeReason = reason.strip();
    }

    public State state(LocalDate today, Params params) {
        if (!renewedBy.isEmpty()) {
            return State.RENEWED;
        }
        if (closedOn != null && !closedOn.isAfter(today)) {
            return State.CLOSED;
        }
        long days = daysToExpiry(today);
        if (days < 0) {
            return State.EXPIRED;
        }
        return params.windowFor(days) > 0 ? State.EXPIRING : State.ACTIVE;
    }

    // ---------- the append-only visit log ----------

    public List<VisitEntry> log() {
        return Collections.unmodifiableList(log);
    }

    /** True for a line a later correction has replaced. It stays in the log, marked. */
    public boolean superseded(VisitEntry e) {
        return Schedule.supersededSeqs(log).contains(e.seq());
    }

    /**
     * Appends one line. Nothing is ever edited or removed: to correct a line,
     * pass its seq as {@code supersedes} and a new line is written that
     * references it.
     *
     * @param recordedAt the machine clock, not the operator's choice
     */
    public VisitEntry record(int slot, VisitEntry.Outcome outcome, LocalDate visitDate, String technician,
                            String note, int supersedes, Instant recordedAt, LocalDate today, int graceDays) {
        Schedule s = schedule(today, graceDays);
        if (slot < 1 || slot > s.size()) {
            throw new IllegalArgumentException("this contract promises " + s.size()
                    + " visit(s); there is no visit " + slot);
        }
        if (visitDate == null) {
            throw new IllegalArgumentException("a log line needs the date of the visit");
        }
        if (visitDate.isAfter(today)) {
            throw new IllegalArgumentException("the visit date " + visitDate + " is in the future");
        }
        if (visitDate.isBefore(startDate)) {
            throw new IllegalArgumentException("the visit date " + visitDate + " is before cover started on "
                    + startDate);
        }
        VisitEntry existing = Schedule.liveBySlot(log).get(slot);
        if (supersedes == 0 && existing != null) {
            throw new IllegalStateException("visit " + slot + " is already recorded as " + existing.outcome().label()
                    + " on line " + existing.seq() + ". Correct it with a new line that supersedes line "
                    + existing.seq() + "; the original stays in the log.");
        }
        if (supersedes != 0) {
            if (existing == null || existing.seq() != supersedes) {
                throw new IllegalArgumentException("line " + supersedes
                        + " is not the line currently standing for visit " + slot);
            }
        }
        VisitEntry e = new VisitEntry(log.size() + 1, recordedAt, slot, outcome, visitDate, technician, note,
                supersedes);
        log.add(e);
        return e;
    }

    /**
     * For loading a saved file only. A file whose log points at a visit the
     * plan does not generate is refused rather than loaded quietly: a silently
     * dropped log line is exactly the failure this tool must not have.
     */
    public void restoreLog(List<VisitEntry> entries) {
        int slots = Schedule.promisedCount(startDate, plan);
        for (VisitEntry e : entries) {
            if (e.slot() > slots) {
                throw new IllegalArgumentException("contract " + id + " has a log line for visit " + e.slot()
                        + " but its plan only promises " + slots + " visit(s) — the data file disagrees with itself");
            }
        }
        log.clear();
        log.addAll(entries);
    }

    /** For loading a saved file only: the closure as it was saved, without re-running the renewal checks. */
    public void restoreClosure(LocalDate on, String reason) {
        closedOn = on;
        closeReason = reason == null ? "" : reason.strip();
    }

    // ---------- the schedule and the delivery position ----------

    public Schedule schedule(LocalDate today, int graceDays) {
        return Schedule.of(startDate, plan, closedOn, log, today, graceDays);
    }

    /** What was promised at signing — fixed, whatever the live plan now says. */
    public int promisedAtSigning() {
        return Schedule.promisedCount(signing.startDate(), signing.plan());
    }

    public Delivery delivery(LocalDate today, int graceDays) {
        return Delivery.of(schedule(today, graceDays), promisedAtSigning(), value);
    }

    /** True when the live plan no longer matches what was signed. Shown, not hidden. */
    public boolean planChangedSinceSigning() {
        return !startDate.equals(signing.startDate()) || !plan.equals(signing.plan())
                || !value.equals(signing.value());
    }

    // ---------- nudges ----------

    public List<Nudge> nudges() {
        return Collections.unmodifiableList(nudges);
    }

    public boolean nudgePrepared(int window) {
        for (Nudge n : nudges) {
            if (n.window() == window) {
                return true;
            }
        }
        return false;
    }

    /** Writes the message and returns it. Sends nothing: see {@link Nudge}. */
    Nudge prepareNudge(int window, Nudge.Channel channel, Delivery d, long daysToExpiry, String firmName,
                       Instant at) {
        String text = Nudge.compose(this, d, daysToExpiry, firmName);
        Nudge n = new Nudge(nudges.size() + 1, window, at, channel, text, null);
        nudges.add(n);
        return n;
    }

    Nudge confirmNudgeSent(int seq, Instant at) {
        for (int i = 0; i < nudges.size(); i++) {
            if (nudges.get(i).seq() == seq) {
                Nudge updated = nudges.get(i).confirmSent(at);
                nudges.set(i, updated);
                return updated;
            }
        }
        throw new IllegalArgumentException("contract " + id + " has no nudge " + seq);
    }

    public void restoreNudges(List<Nudge> loaded) {
        nudges.clear();
        nudges.addAll(loaded);
    }

    /**
     * The last thing the firm can prove: a visit it recorded as delivered, or a
     * nudge the operator confirmed sending. A prepared-but-unsent nudge is not
     * contact, and is not counted here.
     */
    public LastContact lastContact(java.time.ZoneId zone) {
        LocalDate best = null;
        String what = "";
        for (VisitEntry e : log) {
            if (e.outcome() == VisitEntry.Outcome.DELIVERED && !superseded(e)
                    && (best == null || e.visitDate().isAfter(best))) {
                best = e.visitDate();
                what = "visit " + e.slot() + " delivered (asserted date)";
            }
        }
        for (Nudge n : nudges) {
            if (n.sent()) {
                LocalDate on = LocalDate.ofInstant(n.sentConfirmedAt(), zone);
                if (best == null || on.isAfter(best)) {
                    best = on;
                    what = n.channel().label() + " nudge " + n.seq() + " marked sent by the operator";
                }
            }
        }
        return best == null ? new LastContact(null, "nothing recorded") : new LastContact(best, what);
    }
}
