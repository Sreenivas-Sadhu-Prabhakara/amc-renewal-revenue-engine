package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.GRACE;
import static openmsme.amc.domain.Fixtures.NOW;
import static openmsme.amc.domain.Fixtures.inr;
import static openmsme.amc.domain.Fixtures.signing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** Renewal, closure, and what happens to visits that were never delivered. */
class RegistryTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    @Test
    void idsAreSequentialAndUnknownOnesAreRefused() {
        Registry r = Fixtures.registry();
        assertEquals("C1", Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000).id());
        assertEquals("C2", Fixtures.contract(r, "2026-02-01", Fixtures.quarterlyYear(), 24000).id());
        assertThrows(IllegalArgumentException.class, () -> r.get("C9"));
        assertThrows(IllegalArgumentException.class, () -> r.get(null));
    }

    @Test
    void aContractNeedsACustomerName() {
        Registry r = Fixtures.registry();
        assertThrows(IllegalArgumentException.class, () -> r.create("", "", "", "aircon", "AC-1", "",
                signing("2026-01-01", Fixtures.quarterlyYear(), 24000)));
    }

    /**
     * The rule, stated: <b>outstanding visits do not carry over into the
     * renewal.</b> They stay on the contract they were promised under, where
     * they are still counted and still claimable.
     */
    @Test
    void aRenewalDoesNotInheritTheOldContractsUndeliveredVisits() {
        Registry r = Fixtures.registry();
        Contract old = Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);
        r.record("C1", 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-06"), "Ravi", "", 0, NOW, TODAY);

        Contract fresh = r.renew("C1", signing("2027-01-01", Fixtures.quarterlyYear(), 26000), TODAY);
        assertEquals("C2", fresh.id());
        assertEquals("C1", fresh.renewalOf());
        assertEquals("C2", old.renewedBy());
        assertEquals("Acme Hotels", fresh.customerName());      // the customer and asset come across
        assertEquals("AC-7", fresh.assetTag());

        // The renewal starts clean: four visits of its own, none delivered, none inherited.
        Delivery nd = fresh.delivery(TODAY, GRACE);
        assertEquals(4, nd.obligation());
        assertEquals(0, nd.delivered());
        assertEquals(4, nd.pending());
        assertEquals(0, nd.shortfall());

        // The old contract keeps its own shortfall. It does not disappear with the renewal.
        Delivery od = old.delivery(TODAY, GRACE);
        assertEquals(1, od.delivered());
        assertEquals(3, od.shortfall());
        assertEquals(1800000L, od.shortfallValue().minor());     // three quarters of ₹24,000
        assertEquals(Contract.State.RENEWED, old.state(TODAY, r.params()));
    }

    @Test
    void renewingMidCycleClosesTheOldContractAndLeavesTheRestVisible() {
        Registry r = Fixtures.registry();
        Contract old = Fixtures.contract(r, "2026-01-01", new Plan("Monthly", 1, 12), 24000);
        for (int i = 1; i <= 5; i++) {
            r.record("C1", i, VisitEntry.Outcome.DELIVERED,
                    LocalDate.parse("2026-0" + i + "-04"), "Ravi", "", 0, NOW, TODAY);
        }
        // The customer re-signs in July, five months early.
        r.renew("C1", signing("2026-07-01", new Plan("Monthly", 1, 12), 30000), TODAY);

        assertEquals(LocalDate.parse("2026-06-30"), old.closedOn());
        assertTrue(old.closeReason().contains("C2"));
        Delivery d = old.delivery(TODAY, GRACE);
        assertEquals(12, d.obligation());                       // still twelve, nothing erased
        assertEquals(5, d.delivered());
        assertEquals(1, d.notRecorded());                       // June, due before the close
        assertEquals(6, d.cutShort());                          // July to December, never fell due
        assertEquals(7, d.shortfall());                         // the awkward number, shown anyway
        assertFalse(d.fullyDelivered());
        // Every promised visit is still in the schedule, numbered as it always was.
        assertEquals(12, old.schedule(TODAY, GRACE).size());
    }

    @Test
    void aContractCannotBeRenewedTwiceOrBackwards() {
        Registry r = Fixtures.registry();
        Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);
        r.renew("C1", signing("2027-01-01", Fixtures.quarterlyYear(), 26000), TODAY);
        assertThrows(IllegalStateException.class,
                () -> r.renew("C1", signing("2027-01-01", Fixtures.quarterlyYear(), 26000), TODAY));
        assertThrows(IllegalArgumentException.class,
                () -> r.renew("C2", signing("2025-01-01", Fixtures.quarterlyYear(), 26000), TODAY));
    }

    @Test
    void closingNeedsADateAndAReason() {
        Registry r = Fixtures.registry();
        Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);
        assertThrows(IllegalArgumentException.class, () -> r.close("C1", null, "stopped"));
        assertThrows(IllegalArgumentException.class, () -> r.close("C1", LocalDate.parse("2026-06-30"), " "));
        assertThrows(IllegalArgumentException.class, () -> r.close("C1", LocalDate.parse("2025-06-30"), "early"));
        r.close("C1", LocalDate.parse("2026-06-30"), "customer sold the building");
        assertEquals(Contract.State.CLOSED, r.get("C1").state(TODAY, r.params()));
        assertEquals(2, r.get("C1").delivery(TODAY, GRACE).cutShort());
    }

    @Test
    void contractsWithNothingLoggedAreListedSeparately() {
        Registry r = Fixtures.registry();
        Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);   // four visits due, none logged
        Fixtures.contract(r, "2027-06-01", Fixtures.quarterlyYear(), 24000);   // nothing due yet
        r.record("C1", 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-06"), "Ravi", "", 0, NOW, TODAY);
        assertEquals(0, r.nothingRecorded(TODAY).size());

        Registry q = Fixtures.registry();
        Fixtures.contract(q, "2026-01-01", Fixtures.quarterlyYear(), 24000);
        Fixtures.contract(q, "2027-06-01", Fixtures.quarterlyYear(), 24000);
        // Only the one with visits actually due — "nothing logged" is not the same as "nothing due".
        assertEquals(1, q.nothingRecorded(TODAY).size());
        assertEquals("C1", q.nothingRecorded(TODAY).get(0).id());
    }

    @Test
    void restoreNeverReusesAnIdAndRebuildsTheRenewalLink() {
        Registry r = Fixtures.registry();
        Contract a = new Contract("C7", signing("2026-01-01", Fixtures.quarterlyYear(), 24000));
        a.setCustomer("Acme", "", "", "aircon", "AC-1", "");
        Contract b = new Contract("C8", signing("2027-01-01", Fixtures.quarterlyYear(), 24000));
        b.setCustomer("Acme", "", "", "aircon", "AC-1", "");
        b.setRenewalOf("C7");
        r.restore(java.util.List.of(a, b), 2);
        assertEquals(9, r.nextId());
        assertEquals("C8", r.get("C7").renewedBy());
        assertEquals("", r.get("C8").renewedBy());
    }

    @Test
    void aLoadedLogThatPointsPastTheScheduleIsRefused() {
        Contract c = new Contract("C1", signing("2026-01-01", Fixtures.quarterlyYear(), 24000));
        VisitEntry bad = new VisitEntry(1, NOW, 9, VisitEntry.Outcome.DELIVERED,
                LocalDate.parse("2026-02-01"), "", "", 0);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> c.restoreLog(java.util.List.of(bad)));
        assertTrue(e.getMessage().contains("disagrees with itself"), e.getMessage());
    }

    @Test
    void theContractAmountKeepsItsCurrency() {
        Registry r = Fixtures.registry();
        r.params().setCurrency(Currency.PHP);
        Contract c = r.create("Mabuhay Foods", "+63 917 000 0000", "Makati", "RO plant", "RO-2", "",
                new Signing(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01"),
                        Fixtures.quarterlyYear(), Money.parse("48000", Currency.PHP)));
        assertEquals(Currency.PHP, c.value().currency());
        assertEquals("₱48000.00", c.value().toString());
        assertEquals(1200000L, c.delivery(TODAY, GRACE).perVisit().minor());
        assertFalse(inr(1).currency() == c.value().currency());
    }
}
