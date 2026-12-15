package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.GRACE;
import static openmsme.amc.domain.Fixtures.NOW;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** Prepared, not sent — and honest about what was delivered. */
class NudgeTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private static Contract shortByOne() {
        // Cover 2026-01-01 to 2026-12-31: 16 days to expiry on 15 December.
        Contract c = Fixtures.contract(Fixtures.registry(), "2026-01-01", Fixtures.quarterlyYear(), 24000);
        c.record(1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-06"), "Ravi", "", 0, NOW, TODAY, GRACE);
        c.record(2, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-04-03"), "Ravi", "", 0, NOW, TODAY, GRACE);
        c.record(3, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-07-05"), "Anil", "", 0, NOW, TODAY, GRACE);
        return c;
    }

    @Test
    void theMessageStatesTheShortfallEvenWhenThatIsAwkward() {
        Contract c = shortByOne();
        Delivery d = c.delivery(TODAY, GRACE);
        String text = Nudge.compose(c, d, 16, "CoolCare Services");
        assertTrue(text.contains("3 of 4 visits delivered"), text);
        assertTrue(text.contains("short by 1 visit"), text);
        assertTrue(text.contains("₹6,000.00") || text.contains("₹6000.00"), text);
        assertTrue(text.contains("expires on 2026-12-31"), text);
        assertTrue(text.contains("in 16 day(s)"), text);
        assertTrue(text.endsWith("CoolCare Services"), text);
    }

    @Test
    void aFullyServedContractGetsNoShortfallSentence() {
        Contract c = shortByOne();
        c.record(4, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-10-02"), "Ravi", "", 0, NOW, TODAY, GRACE);
        String text = Nudge.compose(c, c.delivery(TODAY, GRACE), 16, "CoolCare Services");
        assertTrue(text.contains("4 of 4 visits delivered"), text);
        assertFalse(text.contains("short by"), text);
    }

    @Test
    void anExpiredContractSaysSoRatherThanCountingBackwards() {
        Contract c = shortByOne();
        String text = Nudge.compose(c, c.delivery(TODAY, GRACE), -5, "CoolCare");
        assertTrue(text.contains("that was 5 day(s) ago"), text);
    }

    @Test
    void theLinkIsForAPersonToTapAndNothingIsCalled() {
        Nudge n = new Nudge(1, 30, NOW, Nudge.Channel.WHATSAPP, "Hello & welcome", null);
        String link = n.link("+91 98450-00000");
        assertEquals("https://wa.me/919845000000?text=Hello%20%26%20welcome", link);
        Nudge sms = new Nudge(1, 30, NOW, Nudge.Channel.SMS, "Hello", null);
        assertEquals("sms:919845000000?&body=Hello", sms.link("+91 98450 00000"));
        // No number on file: no WhatsApp link to offer, rather than a broken one.
        assertEquals("", n.link(""));
    }

    @Test
    void preparedIsNeverShownAsSent() {
        Nudge n = new Nudge(1, 15, NOW, Nudge.Channel.SMS, "text", null);
        assertFalse(n.sent());
        assertEquals("prepared, not sent", n.state());
        Nudge sent = n.confirmSent(NOW);
        assertTrue(sent.sent());
        assertEquals("sent, confirmed by the operator", sent.state());
        // The original record is immutable: confirming returns a new one.
        assertFalse(n.sent());
        assertThrows(IllegalStateException.class, () -> sent.confirmSent(NOW));
    }

    @Test
    void aNudgeIsOnlyPreparedOnceAWindowIsReached() {
        Registry r = Fixtures.registry();
        Fixtures.contract(r, "2026-01-01", Fixtures.quarterlyYear(), 24000);   // 16 days to expiry
        // The 15-day and 7-day windows have not been reached yet.
        assertThrows(IllegalStateException.class, () -> r.prepareNudge("C1", 15, Nudge.Channel.WHATSAPP, TODAY, NOW));
        assertThrows(IllegalStateException.class, () -> r.prepareNudge("C1", 7, Nudge.Channel.WHATSAPP, TODAY, NOW));
        Nudge n = r.prepareNudge("C1", 30, Nudge.Channel.WHATSAPP, TODAY, NOW);
        assertEquals(1, n.seq());
        assertFalse(n.sent());
        // Twice for the same window would let an operator bury an unsent one.
        assertThrows(IllegalStateException.class, () -> r.prepareNudge("C1", 30, Nudge.Channel.SMS, TODAY, NOW));
        // A window this firm does not use is refused rather than invented.
        assertThrows(IllegalArgumentException.class, () -> r.prepareNudge("C1", 21, Nudge.Channel.SMS, TODAY, NOW));
    }

    @Test
    void theWindowsAreTheOperatorsToSet() {
        Params p = new Params();
        assertEquals(java.util.List.of(30, 15, 7), p.nudgeWindows());
        p.setNudgeWindows(java.util.List.of(7, 45, 45, 21));
        assertEquals(java.util.List.of(45, 21, 7), p.nudgeWindows());   // widest first, de-duplicated
        assertEquals(45, p.windowFor(40));
        assertEquals(21, p.windowFor(21));
        assertEquals(7, p.windowFor(0));
        assertEquals(0, p.windowFor(46));
        assertThrows(IllegalArgumentException.class, () -> p.setNudgeWindows(java.util.List.of()));
        assertThrows(IllegalArgumentException.class, () -> p.setNudgeWindows(java.util.List.of(0)));
        assertThrows(IllegalArgumentException.class, () -> p.setNudgeWindows(java.util.List.of(400)));
        assertEquals(java.util.List.of(30, 15, 7), Params.parseWindows(" 30, 15 ,7 "));
        assertThrows(IllegalArgumentException.class, () -> Params.parseWindows("30,soon"));
    }
}
