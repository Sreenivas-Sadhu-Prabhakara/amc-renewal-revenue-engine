package openmsme.amc.domain;

/**
 * Visits promised against visits delivered — the number the whole tool exists
 * to produce, and the one that stays honest when that is commercially awkward.
 *
 * <p>The obligation is <b>the larger of</b> what the contract was signed for and
 * what the current plan generates, so correcting the plan downwards can never
 * reduce what the customer is owed. The difference, when the plan now generates
 * fewer visits than the signed term did, is {@code reducedByPlanChange} and it
 * counts as a shortfall.
 *
 * <p>Invariant, asserted in the tests:
 * {@code delivered + missed + notRecorded + open + pending + cutShort + reducedByPlanChange == obligation}
 * and {@code shortfall == missed + notRecorded + cutShort + reducedByPlanChange}.
 *
 * @param promisedAtSigning  visits the signed start date and plan promised
 * @param scheduled          visits the current start date and plan generate
 * @param obligation         the larger of the two — what the customer is owed
 * @param delivered          visits with a live log line saying they happened
 * @param missed             visits logged as missed, with a reason
 * @param notRecorded        visits past their recording window with nothing logged — not the same as not due
 * @param open               visits due now, still inside the recording window
 * @param pending            visits not yet due
 * @param cutShort           visits that never fell due because the contract was closed early
 * @param reducedByPlanChange visits the signed plan promised that the current plan no longer generates
 * @param shortfall          everything promised, not delivered and not still ahead
 * @param perVisit           contract value ÷ obligation, rounded half up — a display figure
 * @param shortfallValue     the exact share of the contract value sitting behind the shortfall
 */
public record Delivery(int promisedAtSigning, int scheduled, int obligation, int delivered, int missed,
                       int notRecorded, int open, int pending, int cutShort, int reducedByPlanChange,
                       int shortfall, Money perVisit, Money shortfallValue) {

    /** True only when every promised visit has a log line saying it happened. */
    public boolean fullyDelivered() {
        return delivered == obligation;
    }

    /** True when something promised is already not deliverable. */
    public boolean hasShortfall() {
        return shortfall > 0;
    }

    /** "3 of 4 visits delivered" — the phrase that goes on every pipeline row and every nudge. */
    public String headline() {
        return delivered + " of " + obligation + " visit" + (obligation == 1 ? "" : "s") + " delivered";
    }

    static Delivery of(Schedule schedule, int promisedAtSigning, Money value) {
        int scheduled = schedule.size();
        int reduced = Math.max(0, promisedAtSigning - scheduled);
        int obligation = scheduled + reduced;
        int delivered = schedule.count(Schedule.Status.DELIVERED);
        int missed = schedule.count(Schedule.Status.MISSED);
        int notRecorded = schedule.count(Schedule.Status.NOT_RECORDED);
        int open = schedule.count(Schedule.Status.OPEN);
        int pending = schedule.count(Schedule.Status.PENDING);
        int cutShort = schedule.count(Schedule.Status.CUT_SHORT);
        int shortfall = missed + notRecorded + cutShort + reduced;
        Money perVisit = obligation > 0 ? value.perUnit(obligation) : Money.zero(value.currency());
        Money shortfallValue = obligation > 0 ? value.shareOf(obligation, shortfall) : Money.zero(value.currency());
        return new Delivery(promisedAtSigning, scheduled, obligation, delivered, missed, notRecorded, open,
                pending, cutShort, reduced, shortfall, perVisit, shortfallValue);
    }
}
