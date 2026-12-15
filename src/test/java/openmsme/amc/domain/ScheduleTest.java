package openmsme.amc.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The date arithmetic, edge case by edge case. These rules are the product. */
class ScheduleTest {

    private static List<LocalDate> dues(String start, int interval, int term) {
        return Schedule.dueDates(LocalDate.parse(start), new Plan("", interval, term));
    }

    @Test
    void coverRunsToTheDayBeforeTheAnniversary() {
        assertEquals(LocalDate.parse("2026-12-31"),
                Schedule.endOfCover(LocalDate.parse("2026-01-01"), new Plan("", 3, 12)));
        // A term from the 15th ends on the 14th a year later, not the 15th.
        assertEquals(LocalDate.parse("2027-04-14"),
                Schedule.endOfCover(LocalDate.parse("2026-04-15"), new Plan("", 1, 12)));
    }

    @Test
    void monthlyFromTheThirtyFirstClampsInFebruaryAndComesBack() {
        List<LocalDate> d = dues("2026-01-31", 1, 12);
        assertEquals(12, d.size());
        assertEquals(LocalDate.parse("2026-01-31"), d.get(0));
        // The rule: the day of the month is clamped to the last day of a shorter month ...
        assertEquals(LocalDate.parse("2026-02-28"), d.get(1));
        // ... and the 31st comes back, because every date is counted from the start date,
        // not from the previous visit. Chaining would leave the whole year on the 28th.
        assertEquals(LocalDate.parse("2026-03-31"), d.get(2));
        assertEquals(LocalDate.parse("2026-04-30"), d.get(3));
        assertEquals(LocalDate.parse("2026-05-31"), d.get(4));
        assertEquals(LocalDate.parse("2026-12-31"), d.get(11));

        // In a leap year the same contract reads 29 February.
        assertEquals(LocalDate.parse("2028-02-29"), dues("2028-01-31", 1, 12).get(1));
    }

    @Test
    void quarterlyAcrossALeapYear() {
        // Signed on a 29 February: the 29th survives where the month has one and clamps where it does not.
        List<LocalDate> d = dues("2024-02-29", 3, 24);
        assertEquals(8, d.size());
        assertEquals(LocalDate.parse("2024-02-29"), d.get(0));
        assertEquals(LocalDate.parse("2024-05-29"), d.get(1));
        assertEquals(LocalDate.parse("2024-11-29"), d.get(3));
        assertEquals(LocalDate.parse("2025-02-28"), d.get(4));   // 2025 has no 29 February
        assertEquals(LocalDate.parse("2025-11-29"), d.get(7));

        // A quarter that lands inside a leap February keeps the 29th.
        List<LocalDate> e = dues("2023-11-29", 3, 12);
        assertEquals(4, e.size());
        assertEquals(LocalDate.parse("2024-02-29"), e.get(1));
    }

    @Test
    void aTermShorterThanOneIntervalStillPromisesOneVisit() {
        // Two months of cover on a quarterly plan: one visit, due on the start date.
        List<LocalDate> d = dues("2026-01-01", 3, 2);
        assertEquals(1, d.size());
        assertEquals(LocalDate.parse("2026-01-01"), d.get(0));
        Schedule s = Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 3, 2), null, List.of(),
                LocalDate.parse("2026-01-01"), Fixtures.GRACE);
        assertTrue(s.shorterThanOneInterval());
        assertEquals(1, s.size());
        // One month is the shortest contract the tool will take.
        assertEquals(1, dues("2026-01-01", 12, 1).size());
    }

    @Test
    void anIntervalThatDoesNotDivideTheTermLeavesAVisibleTail() {
        // Quarterly over ten months: four visits, then a month of cover with no visit in it.
        List<LocalDate> d = dues("2026-01-01", 3, 10);
        assertEquals(4, d.size());
        assertEquals(LocalDate.parse("2026-10-01"), d.get(3));
        Schedule s = Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 3, 10), null, List.of(),
                LocalDate.parse("2026-01-01"), Fixtures.GRACE);
        assertTrue(s.hasTail());
        assertEquals(30, s.tailDays());                      // 1 October to 31 October
        assertEquals(LocalDate.parse("2026-10-31"), s.endOfCover());

        Schedule even = Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 3, 12), null, List.of(),
                LocalDate.parse("2026-01-01"), Fixtures.GRACE);
        assertFalse(even.hasTail());
        assertEquals(4, even.size());
    }

    @Test
    void commonCadencesCountAsAnOperatorWouldExpect() {
        assertEquals(12, dues("2026-04-15", 1, 12).size());
        assertEquals(4, dues("2026-04-15", 3, 12).size());
        assertEquals(2, dues("2026-04-15", 6, 12).size());
        assertEquals(1, dues("2026-04-15", 12, 12).size());
        assertEquals(8, dues("2026-04-15", 3, 24).size());
        assertEquals(24, dues("2026-04-15", 1, 24).size());
    }

    @Test
    void refusesAPlanThatIsNotAPlan() {
        assertThrows(IllegalArgumentException.class, () -> new Plan("", 0, 12));
        assertThrows(IllegalArgumentException.class, () -> new Plan("", 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new Plan("", 1, Plan.MAX_TERM_MONTHS + 1));
        assertThrows(IllegalArgumentException.class, () -> Schedule.dueDates(null, new Plan("", 1, 12)));
    }

    // ---------- statuses ----------

    private static Schedule year(String today, List<VisitEntry> log) {
        return Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 1, 12), null, log,
                LocalDate.parse(today), Fixtures.GRACE);
    }

    @Test
    void nothingLoggedIsNotNothingDue() {
        // Mid-June: six visits have fallen due and nothing at all is recorded.
        Schedule s = year("2026-06-15", List.of());
        assertEquals(12, s.size());
        assertEquals(6, s.dueSoFar(LocalDate.parse("2026-06-15")));
        assertEquals(6, s.count(Schedule.Status.NOT_RECORDED));
        assertEquals(6, s.count(Schedule.Status.PENDING));
        assertEquals(0, s.delivered());
        // The label must read as a gap, never as a clear result.
        assertEquals("nothing recorded", s.slot(1).status().label());
        assertFalse(s.slot(1).status().delivered());
    }

    @Test
    void aVisitDueNowIsOpenUntilItsWindowCloses() {
        // 1 December's visit, grace 7 days: open on the 5th, not recorded from the 9th.
        assertEquals(Schedule.Status.OPEN, year("2026-12-05", List.of()).slot(12).status());
        assertEquals(LocalDate.parse("2026-12-08"), year("2026-12-05", List.of()).slot(12).windowEnd());
        assertEquals(Schedule.Status.OPEN, year("2026-12-08", List.of()).slot(12).status());
        assertEquals(Schedule.Status.NOT_RECORDED, year("2026-12-09", List.of()).slot(12).status());
        assertEquals(Schedule.Status.PENDING, year("2026-11-30", List.of()).slot(12).status());
    }

    @Test
    void onlyOneRecordingWindowIsOpenAtATime() {
        // A grace period longer than the interval would overlap the next visit; it is capped.
        Schedule s = Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 1, 12), null, List.of(),
                LocalDate.parse("2026-06-15"), 60);
        assertEquals(LocalDate.parse("2026-01-31"), s.slot(1).windowEnd());   // not 2 March
        assertEquals(LocalDate.parse("2026-12-31"), s.slot(12).windowEnd());  // the last one is not capped
    }

    @Test
    void aLoggedVisitColoursItsOwnSlotOnly() {
        VisitEntry done = new VisitEntry(1, Fixtures.NOW, 2, VisitEntry.Outcome.DELIVERED,
                LocalDate.parse("2026-02-03"), "Ravi", "filter change", 0);
        VisitEntry missed = new VisitEntry(2, Fixtures.NOW, 3, VisitEntry.Outcome.MISSED,
                LocalDate.parse("2026-03-01"), "", "site closed for Holi", 0);
        Schedule s = year("2026-06-15", List.of(done, missed));
        assertEquals(Schedule.Status.NOT_RECORDED, s.slot(1).status());
        assertEquals(Schedule.Status.DELIVERED, s.slot(2).status());
        assertEquals(Schedule.Status.MISSED, s.slot(3).status());
        assertEquals("Ravi", s.slot(2).entry().technician());
        // A missed visit stays missed; it is not quietly rolled into the next one.
        assertEquals(1, s.count(Schedule.Status.MISSED));
        assertEquals(4, s.count(Schedule.Status.NOT_RECORDED));
    }

    @Test
    void aCorrectionSupersedesWithoutErasing() {
        VisitEntry missed = new VisitEntry(1, Fixtures.NOW, 2, VisitEntry.Outcome.MISSED,
                LocalDate.parse("2026-02-01"), "", "no technician free", 0);
        VisitEntry found = new VisitEntry(2, Fixtures.NOW, 2, VisitEntry.Outcome.DELIVERED,
                LocalDate.parse("2026-02-04"), "Ravi", "job card 221 found", 1);
        List<VisitEntry> log = List.of(missed, found);
        Schedule s = year("2026-06-15", log);
        assertEquals(Schedule.Status.DELIVERED, s.slot(2).status());
        assertEquals(2, s.slot(2).entry().seq());
        // The original is still in the log, flagged, not deleted.
        assertTrue(Schedule.supersededSeqs(log).contains(1));
        assertEquals(1, Schedule.liveBySlot(log).size());
    }

    @Test
    void closingEarlyLeavesTheRestVisibleAsNeverDue() {
        Schedule s = Schedule.of(LocalDate.parse("2026-01-01"), new Plan("", 1, 12),
                LocalDate.parse("2026-06-30"), List.of(), LocalDate.parse("2026-12-15"), Fixtures.GRACE);
        assertEquals(6, s.count(Schedule.Status.NOT_RECORDED));   // January to June
        assertEquals(6, s.count(Schedule.Status.CUT_SHORT));      // July to December
        assertEquals(12, s.size());                               // nothing vanished from the schedule
    }

    @Test
    void betweenPicksOnlyTheDaysAsked() {
        Schedule s = year("2026-06-15", List.of());
        assertEquals(3, s.between(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-05-31")).size());
        assertEquals(0, s.between(LocalDate.parse("2027-01-01"), LocalDate.parse("2027-12-31")).size());
        assertEquals(12, s.between(LocalDate.parse("2020-01-01"), LocalDate.parse("2030-01-01")).size());
        assertEquals(0, s.between(LocalDate.parse("2026-05-02"), LocalDate.parse("2026-05-31")).size());
    }

    @Test
    void slotLookupRefusesAVisitThatDoesNotExist() {
        Schedule s = year("2026-06-15", List.of());
        assertThrows(IllegalArgumentException.class, () -> s.slot(0));
        assertThrows(IllegalArgumentException.class, () -> s.slot(13));
    }
}
