package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.GRACE;
import static openmsme.amc.domain.Fixtures.NOW;
import static openmsme.amc.domain.Fixtures.TODAY;
import static openmsme.amc.domain.Fixtures.inr;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** The append-only log, and the promise a later edit must not be able to shrink. */
class ContractTest {

    private static Contract quarterly() {
        Registry r = Fixtures.registry();
        return Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);
    }

    private static VisitEntry done(Contract c, int slot, String on) {
        return c.record(slot, VisitEntry.Outcome.DELIVERED, LocalDate.parse(on), "Ravi", "service done",
                0, NOW, TODAY, GRACE);
    }

    @Test
    void theLogOnlyGrows() {
        Contract c = quarterly();
        done(c, 1, "2026-01-05");
        done(c, 2, "2026-04-04");
        assertEquals(2, c.log().size());
        assertEquals(1, c.log().get(0).seq());
        // Recording the same visit again is refused: the way to change it is a correction.
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> done(c, 2, "2026-04-06"));
        assertTrue(e.getMessage().contains("supersede"), e.getMessage());
        assertEquals(2, c.log().size());
    }

    @Test
    void recordingTimeIsSeparateFromTheAssertedVisitDate() {
        Contract c = quarterly();
        VisitEntry e = done(c, 1, "2026-01-05");
        assertEquals(NOW, e.recordedAt());                       // the machine clock
        assertEquals(LocalDate.parse("2026-01-05"), e.visitDate());   // what the operator asserts
        // A visit cannot be asserted in the future, nor before cover started.
        assertThrows(IllegalArgumentException.class,
                () -> done(c, 4, TODAY.plusDays(1).toString()));
        assertThrows(IllegalArgumentException.class, () -> done(c, 2, "2025-12-31"));
    }

    @Test
    void aMissedVisitNeedsAReasonAndStaysMissed() {
        Contract c = quarterly();
        assertThrows(IllegalArgumentException.class, () -> c.record(2, VisitEntry.Outcome.MISSED,
                LocalDate.parse("2026-04-01"), "", "", 0, NOW, TODAY, GRACE));
        c.record(2, VisitEntry.Outcome.MISSED, LocalDate.parse("2026-04-01"), "", "site shut", 0, NOW, TODAY, GRACE);
        Schedule s = c.schedule(TODAY, GRACE);
        assertEquals(Schedule.Status.MISSED, s.slot(2).status());
        // Visit 2 is still in the schedule, still numbered 2, with its due date intact.
        assertEquals(LocalDate.parse("2026-04-01"), s.slot(2).dueDate());
        assertEquals(4, s.size());
    }

    @Test
    void aCorrectionIsANewLineAndTheOriginalStays() {
        Contract c = quarterly();
        c.record(2, VisitEntry.Outcome.MISSED, LocalDate.parse("2026-04-01"), "", "thought nobody went",
                0, NOW, TODAY, GRACE);
        c.record(2, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-04-02"), "Ravi", "job card 331 found",
                1, NOW, TODAY, GRACE);
        assertEquals(2, c.log().size());
        assertTrue(c.superseded(c.log().get(0)));
        assertFalse(c.superseded(c.log().get(1)));
        assertEquals(Schedule.Status.DELIVERED, c.schedule(TODAY, GRACE).slot(2).status());
        // A correction must name the line that currently stands for that visit.
        assertThrows(IllegalArgumentException.class, () -> c.record(2, VisitEntry.Outcome.MISSED,
                LocalDate.parse("2026-04-01"), "", "x", 1, NOW, TODAY, GRACE));
    }

    @Test
    void aVisitThatDoesNotExistCannotBeRecorded() {
        Contract c = quarterly();
        assertThrows(IllegalArgumentException.class, () -> done(c, 5, "2026-06-01"));
        assertThrows(IllegalArgumentException.class, () -> done(c, 0, "2026-06-01"));
    }

    @Test
    void aLaterPlanChangeCannotReduceWhatWasPromised() {
        Contract c = quarterly();
        assertEquals(4, c.promisedAtSigning());

        // The operator "corrects" the plan to one visit a year. The schedule follows ...
        c.correctPlan(LocalDate.parse("2026-01-01"), new Plan("Yearly", 12, 12), inr(24000));
        assertEquals(1, c.schedule(TODAY, GRACE).size());
        assertTrue(c.planChangedSinceSigning());

        // ... but the obligation does not. Three visits move into the shortfall, named.
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(4, d.promisedAtSigning());
        assertEquals(1, d.scheduled());
        assertEquals(4, d.obligation());
        assertEquals(3, d.reducedByPlanChange());
        assertEquals(4, d.shortfall());
        assertFalse(d.fullyDelivered());
        assertEquals("0 of 4 visits delivered", d.headline());
    }

    @Test
    void aPlanChangeThatWouldOrphanARecordedVisitIsRefused() {
        Contract c = quarterly();
        done(c, 4, "2026-10-05");
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> c.correctPlan(LocalDate.parse("2026-01-01"), new Plan("Yearly", 12, 12), inr(24000)));
        assertTrue(e.getMessage().contains("orphan"), e.getMessage());
        assertEquals(4, c.schedule(TODAY, GRACE).size());
    }

    @Test
    void aLongerPlanRaisesTheObligation() {
        Contract c = quarterly();
        c.correctPlan(LocalDate.parse("2026-01-01"), new Plan("Monthly", 1, 12), inr(24000));
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(4, d.promisedAtSigning());
        assertEquals(12, d.scheduled());
        assertEquals(12, d.obligation());           // the bigger of the two, always
        assertEquals(0, d.reducedByPlanChange());
    }

    @Test
    void lastContactRestsOnSomethingTheFirmCanProve() {
        Contract c = quarterly();
        assertEquals(null, c.lastContact(Fixtures.ZONE).on());
        assertEquals("nothing recorded", c.lastContact(Fixtures.ZONE).what());
        done(c, 1, "2026-01-05");
        done(c, 3, "2026-07-02");
        assertEquals(LocalDate.parse("2026-07-02"), c.lastContact(Fixtures.ZONE).on());
        assertTrue(c.lastContact(Fixtures.ZONE).what().contains("visit 3"));

        // A prepared nudge is not contact. Only the operator's confirmation is.
        c.prepareNudge(30, Nudge.Channel.WHATSAPP, c.delivery(TODAY, GRACE), 16, "CoolCare", NOW);
        assertEquals(LocalDate.parse("2026-07-02"), c.lastContact(Fixtures.ZONE).on());
        c.confirmNudgeSent(1, NOW);
        assertEquals(LocalDate.parse("2026-12-15"), c.lastContact(Fixtures.ZONE).on());
        assertTrue(c.lastContact(Fixtures.ZONE).what().contains("marked sent"));
    }

    @Test
    void stateFollowsTheWindowsNotAJudgement() {
        Params p = new Params();
        Registry r = Fixtures.registry();
        // Cover to 2027-06-30: well clear of any window on 2026-12-15.
        Contract far = Fixtures.contract(r, "2026-07-01", new Plan("", 3, 12), 24000);
        assertEquals(Contract.State.ACTIVE, far.state(LocalDate.parse("2026-12-15"), p));
        assertEquals(Contract.State.EXPIRING, far.state(LocalDate.parse("2027-06-10"), p));
        assertEquals(Contract.State.EXPIRED, far.state(LocalDate.parse("2027-07-01"), p));
        // Widen the window and the same contract reads as expiring earlier — the rule is the operator's.
        p.setNudgeWindows(java.util.List.of(120));
        assertEquals(Contract.State.EXPIRING, far.state(LocalDate.parse("2027-03-20"), p));
    }
}
