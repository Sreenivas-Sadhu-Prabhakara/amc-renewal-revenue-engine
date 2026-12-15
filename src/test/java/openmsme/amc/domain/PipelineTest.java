package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.NOW;
import static openmsme.amc.domain.Fixtures.ZONE;
import static openmsme.amc.domain.Fixtures.signing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Every position shows what it rests on, and no position claims more than that. */
class PipelineTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private static Contract add(Registry r, String name, String start, int interval, int term, long rupees) {
        return r.create(name, "+91 98450 00000", name + " site", "aircon", "AC-" + name.charAt(0), "",
                signing(start, new Plan("", interval, term), rupees));
    }

    @Test
    void positionsAreOrderedBySoonestExpiryAndCarryTheirEvidence() {
        Registry r = Fixtures.registry();
        add(r, "Alpha", "2026-01-01", 3, 12, 24000);      // expires 2026-12-31, 16 days
        add(r, "Bravo", "2025-12-20", 3, 12, 12000);      // expires 2026-12-19, 4 days out
        add(r, "Delta", "2027-06-01", 3, 12, 40000);      // cover has not started: nothing owed, no window

        List<Pipeline.Position> ps = r.pipeline(TODAY, ZONE);
        // Delta is not in a window and owes nothing yet, so it is not on the list at all.
        assertEquals(2, ps.size());
        assertEquals("C2", ps.get(0).contractId());       // 4 days out
        assertEquals("C1", ps.get(1).contractId());       // 16 days out
        assertEquals(4, ps.get(0).daysToExpiry());
        assertEquals(7, ps.get(0).band());
        assertEquals(30, ps.get(1).band());
        assertTrue(ps.get(0).because().contains("7-day renewal window"), ps.get(0).because());
        assertTrue(ps.get(0).evidence().contains("expires in 4 day(s)"), ps.get(0).evidence());
        assertTrue(ps.get(0).evidence().contains("0 of 4 visits delivered"), ps.get(0).evidence());
        assertTrue(ps.get(0).evidence().contains("no contact recorded"), ps.get(0).evidence());
        assertEquals("no nudge prepared", ps.get(0).nudgeState());
    }

    @Test
    void aShortfallPutsAContractOnTheListEvenOutsideEveryWindow() {
        Registry r = Fixtures.registry();
        add(r, "Delta", "2026-06-01", 1, 12, 40000);      // expires 2027-05-31: no window reached
        List<Pipeline.Position> ps = r.pipeline(TODAY, ZONE);
        assertEquals(1, ps.size());
        assertEquals(0, ps.get(0).band());
        assertTrue(ps.get(0).because().contains("not in a renewal window"), ps.get(0).because());
        assertTrue(ps.get(0).because().contains("not delivered"), ps.get(0).because());
        assertEquals(7, ps.get(0).delivery().shortfall());   // June to December, nothing logged
    }

    @Test
    void anExpiredContractSaysWhenCoverEnded() {
        Registry r = Fixtures.registry();
        add(r, "Echo", "2025-01-01", 3, 12, 24000);       // cover ended 2025-12-31
        Pipeline.Position p = r.pipeline(TODAY, ZONE).get(0);
        assertEquals(Contract.State.EXPIRED, p.state());
        assertTrue(p.daysToExpiry() < 0);
        assertTrue(p.because().contains("cover ended on 2025-12-31"), p.because());
        assertTrue(p.evidence().contains("expired 349 day(s) ago"), p.evidence());
    }

    @Test
    void aRenewedContractLeavesThePipeline() {
        Registry r = Fixtures.registry();
        add(r, "Alpha", "2026-01-01", 3, 12, 24000);
        assertEquals(1, r.pipeline(TODAY, ZONE).size());
        r.renew("C1", signing("2027-01-01", Fixtures.quarterlyYear(), 26000), TODAY);
        List<Pipeline.Position> ps = r.pipeline(TODAY, ZONE);
        // The old one is gone from the list; the renewal is not in a window yet and owes nothing.
        assertEquals(0, ps.size());
    }

    @Test
    void theNudgeStateNeverOverstatesWhatWasDone() {
        Registry r = Fixtures.registry();
        add(r, "Alpha", "2026-01-01", 3, 12, 24000);      // 16 days out: inside the 30-day window
        r.prepareNudge("C1", 30, Nudge.Channel.WHATSAPP, TODAY, NOW);
        Pipeline.Position p = r.pipeline(TODAY, ZONE).get(0);
        assertTrue(p.nudgeState().contains("prepared, not sent"), p.nudgeState());
        assertFalse(p.nudgeState().contains("marked sent"));

        r.confirmNudgeSent("C1", 1, NOW);
        p = r.pipeline(TODAY, ZONE).get(0);
        assertTrue(p.nudgeState().contains("marked sent"), p.nudgeState());
        assertEquals(0, p.daysSinceContact());
        assertTrue(p.lastContact().what().contains("marked sent"), p.lastContact().what());
    }

    @Test
    void aNarrowerWindowReachedWithNothingPreparedIsCalledOut() {
        Registry r = Fixtures.registry();
        add(r, "Bravo", "2025-12-20", 3, 12, 12000);      // 4 days out: the 7-day window
        r.params().setNudgeWindows(List.of(30, 15, 7));
        // A nudge was prepared in the 30-day window; the 7-day one has not been.
        Contract c = r.get("C1");
        c.prepareNudge(30, Nudge.Channel.SMS, c.delivery(TODAY, r.params().graceDays()), 19, "CoolCare", NOW);
        Pipeline.Position p = r.pipeline(TODAY, ZONE).get(0);
        assertEquals(7, p.band());
        assertTrue(p.nudgeState().contains("nothing prepared for the 7-day window"), p.nudgeState());
    }

    @Test
    void pipelineValueIsTheSumOfWhatIsListedAndSaysNothingMore() {
        Registry r = Fixtures.registry();
        add(r, "Alpha", "2026-01-01", 3, 12, 24000);
        add(r, "Bravo", "2025-12-20", 3, 12, 12000);
        List<Pipeline.Position> ps = r.pipeline(TODAY, ZONE);
        assertEquals(3600000L, Pipeline.value(ps, Currency.INR).minor());
        // Nothing delivered on either, so the whole of both sits behind the shortfall.
        assertEquals(3600000L, Pipeline.shortfallValue(ps, Currency.INR).minor());
        assertEquals(0L, Pipeline.value(ps, Currency.PHP).minor());   // a different currency is not folded in
    }

    @Test
    void anEmptyRegistryGivesAnEmptyPipelineNotAnError() {
        assertEquals(0, Fixtures.registry().pipeline(TODAY, ZONE).size());
    }
}
