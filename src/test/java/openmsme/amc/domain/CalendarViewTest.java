package openmsme.amc.domain;

import static openmsme.amc.domain.Fixtures.NOW;
import static openmsme.amc.domain.Fixtures.signing;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

/** The visit-due calendar. An empty day means no visit scheduled — never "all clear". */
class CalendarViewTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);

    private static Registry two() {
        Registry r = Fixtures.registry();
        r.create("Acme Hotels", "+91 98450 00000", "MG Road", "aircon", "AC-7", "",
                signing("2026-01-01", new Plan("Monthly", 1, 12), 24000));
        r.create("Bharat Clinic", "+91 98450 11111", "Jayanagar", "RO plant", "RO-1", "",
                signing("2026-01-15", new Plan("Quarterly", 3, 12), 12000));
        return r;
    }

    @Test
    void aMonthShowsEveryVisitDueInItFromEveryContract() {
        CalendarView v = two().calendar(LocalDate.parse("2026-04-01"), LocalDate.parse("2026-04-30"), TODAY);
        assertEquals(2, v.total());
        assertEquals(2, v.days().size());
        assertEquals(LocalDate.parse("2026-04-01"), v.days().get(0).date());
        assertEquals("Acme Hotels", v.days().get(0).items().get(0).customer());
        assertEquals(LocalDate.parse("2026-04-15"), v.days().get(1).date());
        assertEquals("Bharat Clinic", v.days().get(1).items().get(0).customer());
        assertEquals(4, v.days().get(1).items().get(0).ofSlots());
    }

    @Test
    void aDayWithTwoContractsListsBoth() {
        Registry r = Fixtures.registry();
        r.create("Acme", "", "A", "aircon", "AC-1", "", signing("2026-03-10", new Plan("", 1, 12), 1200));
        r.create("Zenith", "", "Z", "lift", "L-1", "", signing("2026-03-10", new Plan("", 1, 12), 1200));
        CalendarView v = r.calendar(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-03-31"), TODAY);
        assertEquals(1, v.days().size());
        assertEquals(2, v.days().get(0).items().size());
        assertEquals("Acme", v.days().get(0).items().get(0).customer());   // sorted, so the day reads the same twice
    }

    @Test
    void theCalendarCountsWhatWasNotRecordedRatherThanLeavingItBlank() {
        Registry r = two();
        r.record("C1", 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-02"), "Ravi", "", 0, NOW, TODAY);
        CalendarView v = r.calendar(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), TODAY);
        assertEquals(16, v.total());                                  // 12 monthly + 4 quarterly
        assertEquals(1, v.count(Schedule.Status.DELIVERED));
        assertEquals(15, v.notRecorded());                            // the loud number
        assertEquals(0, v.open());
        assertEquals(0, v.count(Schedule.Status.PENDING));
    }

    @Test
    void aRangeWithNoVisitsIsEmptyAndSaysNothingElse() {
        CalendarView v = two().calendar(LocalDate.parse("2028-01-01"), LocalDate.parse("2028-01-31"), TODAY);
        assertEquals(0, v.total());
        assertEquals(0, v.days().size());
        assertEquals(0, v.notRecorded());
        // An empty calendar is not a clean bill of health: the contracts' own pages still carry
        // their shortfall, which is why the pipeline is a separate view.
        assertTrue(v.days().isEmpty());
    }

    @Test
    void aSillyRangeIsRefusedRatherThanAnsweredSlowly() {
        Registry r = two();
        assertThrows(IllegalArgumentException.class,
                () -> r.calendar(LocalDate.parse("2026-02-01"), LocalDate.parse("2026-01-01"), TODAY));
        assertThrows(IllegalArgumentException.class,
                () -> r.calendar(LocalDate.parse("2026-01-01"), LocalDate.parse("2036-01-01"), TODAY));
        assertThrows(IllegalArgumentException.class, () -> r.calendar(null, LocalDate.parse("2026-01-01"), TODAY));
    }

    @Test
    void theCalendarShowsWhoWentAndWhen() {
        Registry r = two();
        r.record("C2", 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-17"), "Anil", "RO filter",
                0, NOW, TODAY);
        CalendarView v = r.calendar(LocalDate.parse("2026-01-15"), LocalDate.parse("2026-01-15"), TODAY);
        CalendarView.Item i = v.days().get(0).items().get(0);
        assertEquals("Anil", i.technician());
        assertEquals(LocalDate.parse("2026-01-17"), i.visitDate());     // asserted, two days after due
        assertEquals(LocalDate.parse("2026-01-15"), i.due());
        assertEquals(Schedule.Status.DELIVERED, i.status());
    }
}
