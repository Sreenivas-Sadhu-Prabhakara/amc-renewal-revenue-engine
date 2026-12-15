package openmsme.amc.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The catalogue entry says 50 to 2000 contracts, so the calendar and the
 * pipeline are built at 2000 and timed. The bounds here are loose on purpose —
 * they are there to catch an accidental quadratic, not to measure this machine.
 */
class ScaleTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final int N = 2000;

    private static Registry big() {
        Registry r = Fixtures.registry();
        for (int i = 0; i < N; i++) {
            // A spread of start dates, cadences and terms, so the schedules differ in length.
            LocalDate start = LocalDate.of(2025, 1, 1).plusDays(i % 700);
            int interval = switch (i % 4) {
                case 0 -> 1;
                case 1 -> 3;
                case 2 -> 6;
                default -> 12;
            };
            Contract c = r.create("Customer " + i, "+91 98450 " + String.format("%05d", i % 100000),
                    "Site " + i, i % 2 == 0 ? "aircon" : "RO plant", "A-" + i, "",
                    new Signing(start, start, new Plan("", interval, 12 + (i % 13)),
                            Money.ofMinor(1200000 + i, Currency.INR)));
            // Log a visit on roughly half of them, including a correction on every tenth.
            if (i % 2 == 0) {
                c.record(1, VisitEntry.Outcome.DELIVERED, start, "Tech " + (i % 7), "", 0,
                        Fixtures.NOW, TODAY, r.params().graceDays());
                if (i % 10 == 0) {
                    c.record(1, VisitEntry.Outcome.MISSED, start, "", "logged against the wrong site", 1,
                            Fixtures.NOW, TODAY, r.params().graceDays());
                }
            }
        }
        return r;
    }

    @Test
    void twoThousandContractsBuildTheirCalendarAndPipelineQuickly() {
        Registry r = big();
        assertEquals(N, r.size());

        long t0 = System.nanoTime();
        CalendarView month = r.calendar(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-31"), TODAY);
        long calendarMs = (System.nanoTime() - t0) / 1_000_000;

        t0 = System.nanoTime();
        List<Pipeline.Position> ps = r.pipeline(TODAY, Fixtures.ZONE);
        long pipelineMs = (System.nanoTime() - t0) / 1_000_000;

        t0 = System.nanoTime();
        CalendarView year = r.calendar(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), TODAY);
        long yearMs = (System.nanoTime() - t0) / 1_000_000;

        assertTrue(month.total() > 0, "December 2026 should have visits due");
        assertTrue(ps.size() > 0, "some of 2000 contracts must need attention");
        assertTrue(year.total() > month.total());
        assertTrue(calendarMs < 2000, "one month of calendar took " + calendarMs + " ms");
        assertTrue(pipelineMs < 2000, "the pipeline took " + pipelineMs + " ms");
        assertTrue(yearMs < 4000, "one year of calendar took " + yearMs + " ms");
    }

    @Test
    void theShortfallArithmeticHoldsAcrossAllOfThem() {
        Registry r = big();
        int grace = r.params().graceDays();
        for (Contract c : r.contracts()) {
            Delivery d = c.delivery(TODAY, grace);
            assertEquals(d.obligation(), d.delivered() + d.missed() + d.notRecorded() + d.open() + d.pending()
                    + d.cutShort() + d.reducedByPlanChange(), "columns must add up on " + c.id());
            assertEquals(d.shortfall(), d.missed() + d.notRecorded() + d.cutShort() + d.reducedByPlanChange(),
                    "shortfall must add up on " + c.id());
            // The claim value never exceeds the contract value, and is zero only when nothing is short.
            assertTrue(d.shortfallValue().compareTo(c.value()) <= 0, "claim above contract value on " + c.id());
            assertEquals(d.shortfall() == 0, d.shortfallValue().isZero(), "value/shortfall disagree on " + c.id());
        }
    }
}
