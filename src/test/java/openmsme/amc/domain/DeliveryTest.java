package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.GRACE;
import static openmsme.amc.domain.Fixtures.NOW;
import static openmsme.amc.domain.Fixtures.inr;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/**
 * Promised against delivered. The numbers here are the ones an operator shows a
 * customer, so every one of them has to add up.
 */
class DeliveryTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    /** Four quarterly visits, ₹24,000, three delivered — the case in the brief. */
    private static Contract threeOfFour() {
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", Fixtures.quarterlyYear(), 24000);
        c.record(1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-06"), "Ravi", "", 0, NOW, TODAY, GRACE);
        c.record(2, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-04-03"), "Ravi", "", 0, NOW, TODAY, GRACE);
        c.record(3, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-07-05"), "Anil", "", 0, NOW, TODAY, GRACE);
        return c;
    }

    private static void assertAddsUp(Delivery d) {
        assertEquals(d.obligation(), d.delivered() + d.missed() + d.notRecorded() + d.open() + d.pending()
                + d.cutShort() + d.reducedByPlanChange(), "every promised visit must be in exactly one column");
        assertEquals(d.shortfall(), d.missed() + d.notRecorded() + d.cutShort() + d.reducedByPlanChange(),
                "the shortfall is everything promised, not delivered and not still ahead");
    }

    @Test
    void threeOfFourIsAShortfallAndSaysSo() {
        Delivery d = threeOfFour().delivery(TODAY, GRACE);
        assertEquals(4, d.obligation());
        assertEquals(3, d.delivered());
        assertEquals(1, d.notRecorded());        // the October visit, past its window
        assertEquals(1, d.shortfall());
        assertTrue(d.hasShortfall());
        assertFalse(d.fullyDelivered());
        assertEquals("3 of 4 visits delivered", d.headline());
        assertAddsUp(d);
    }

    @Test
    void theShortfallCarriesAnExactValue() {
        Delivery d = threeOfFour().delivery(TODAY, GRACE);
        // ₹24,000 over four visits: ₹6,000 each, so one short is ₹6,000 exactly.
        assertEquals(600000L, d.perVisit().minor());
        assertEquals(600000L, d.shortfallValue().minor());
        assertEquals(Currency.INR, d.shortfallValue().currency());
    }

    @Test
    void anAwkwardDivisionStillAddsBackToTheContractValue() {
        // ₹10,000 over three visits does not divide: 3333.34 + 3333.33 + 3333.33.
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", new Plan("", 4, 12), 10000);
        assertEquals(3, c.schedule(TODAY, GRACE).size());
        c.record(1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-02"), "", "", 0, NOW, TODAY, GRACE);
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(2, d.shortfall());
        assertEquals(333333L, d.perVisit().minor());                 // half up from 3333.333
        // Two shares of three, taken as the two largest, so the figure is never rounded
        // down against the customer: 3333.34 + 3333.33, and the remaining share makes it whole.
        assertEquals(666667L, d.shortfallValue().minor());
        assertEquals(1000000L, d.shortfallValue().plus(Money.ofMinor(333333, Currency.INR)).minor());
        assertAddsUp(d);
    }

    @Test
    void nothingRecordedIsCountedNotIgnored() {
        // The dangerous case: a contract nobody has logged anything against.
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", Fixtures.quarterlyYear(), 24000);
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(0, d.delivered());
        assertEquals(4, d.notRecorded());
        assertEquals(4, d.shortfall());                              // not zero, not "all clear"
        assertEquals(2400000L, d.shortfallValue().minor());           // the whole contract value
        assertFalse(d.fullyDelivered());
        assertAddsUp(d);
    }

    @Test
    void aContractNotYetUnderWayOwesNothingYet() {
        Contract c = Fixtures.contract(Fixtures.registry(), "2027-03-01", Fixtures.quarterlyYear(), 24000);
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(4, d.obligation());
        assertEquals(4, d.pending());
        assertEquals(0, d.shortfall());
        assertFalse(d.hasShortfall());
        assertFalse(d.fullyDelivered());        // pending is not delivered either
        assertAddsUp(d);
    }

    @Test
    void everyVisitDeliveredReadsAsFullyDelivered() {
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", Fixtures.quarterlyYear(), 24000);
        String[] dates = {"2026-01-06", "2026-04-03", "2026-07-05", "2026-10-02"};
        for (int i = 0; i < 4; i++) {
            c.record(i + 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse(dates[i]), "Ravi", "", 0, NOW, TODAY, GRACE);
        }
        Delivery d = c.delivery(TODAY, GRACE);
        assertTrue(d.fullyDelivered());
        assertEquals(0, d.shortfall());
        assertTrue(d.shortfallValue().isZero());
        assertAddsUp(d);
    }

    @Test
    void aMissedVisitAndAnUnrecordedOneAreDifferentNumbers() {
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", Fixtures.quarterlyYear(), 24000);
        c.record(1, VisitEntry.Outcome.MISSED, LocalDate.parse("2026-01-01"), "", "customer postponed",
                0, NOW, TODAY, GRACE);
        Delivery d = c.delivery(TODAY, GRACE);
        assertEquals(1, d.missed());
        assertEquals(3, d.notRecorded());
        assertEquals(4, d.shortfall());
        assertAddsUp(d);
    }
}
