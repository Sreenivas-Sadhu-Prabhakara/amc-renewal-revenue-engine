package openmsme.amc.domain;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The visit-due calendar for a date range, across every contract.
 *
 * <p>Two things are deliberately separate here, because confusing them is how a
 * firm loses a claim: a day with <b>no visit scheduled</b> is empty, and a visit
 * with <b>nothing recorded</b> is loud. An empty calendar never means "all
 * clear" — {@link #notRecorded()} and {@link #open()} are counted and shown
 * whether or not anything was logged.
 */
public final class CalendarView {

    /** One promised visit on one day. */
    public record Item(LocalDate due, String contractId, String customer, String asset, String site,
                       int slot, int ofSlots, Schedule.Status status, String technician, LocalDate visitDate) {
    }

    /** One day of the range that has at least one promised visit. */
    public record Day(LocalDate date, List<Item> items) {
    }

    private final LocalDate from;
    private final LocalDate to;
    private final List<Day> days;
    private final Map<Schedule.Status, Integer> counts = new EnumMap<>(Schedule.Status.class);

    private CalendarView(LocalDate from, LocalDate to, List<Day> days) {
        this.from = from;
        this.to = to;
        this.days = days;
        for (Schedule.Status s : Schedule.Status.values()) {
            counts.put(s, 0);
        }
        for (Day d : days) {
            for (Item i : d.items()) {
                counts.merge(i.status(), 1, Integer::sum);
            }
        }
    }

    /**
     * Builds the calendar. One pass per contract, and each contract's schedule
     * is generated once — so the cost is linear in contracts × visits in range.
     */
    public static CalendarView build(List<Contract> contracts, LocalDate from, LocalDate to, LocalDate today,
                                     Params params) {
        if (from == null || to == null) {
            throw new IllegalArgumentException("the calendar needs a from and a to date");
        }
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("the calendar's to date " + to + " is before its from date " + from);
        }
        if (from.plusYears(3).isBefore(to)) {
            throw new IllegalArgumentException("ask for at most three years of calendar at a time");
        }
        Map<LocalDate, List<Item>> byDay = new java.util.HashMap<>();
        for (Contract c : contracts) {
            Schedule s = c.schedule(today, params.graceDays());
            for (Schedule.Slot slot : s.between(from, to)) {
                VisitEntry e = slot.entry();
                byDay.computeIfAbsent(slot.dueDate(), k -> new ArrayList<>())
                        .add(new Item(slot.dueDate(), c.id(), c.customerName(), c.assetDescription(), c.site(),
                                slot.index(), s.size(), slot.status(),
                                e == null ? "" : e.technician(), e == null ? null : e.visitDate()));
            }
        }
        List<Day> days = new ArrayList<>(byDay.size());
        for (Map.Entry<LocalDate, List<Item>> e : byDay.entrySet()) {
            e.getValue().sort(Comparator.comparing(Item::customer).thenComparing(Item::contractId));
            days.add(new Day(e.getKey(), List.copyOf(e.getValue())));
        }
        days.sort(Comparator.comparing(Day::date));
        return new CalendarView(from, to, List.copyOf(days));
    }

    public LocalDate from() {
        return from;
    }

    public LocalDate to() {
        return to;
    }

    public List<Day> days() {
        return days;
    }

    public int count(Schedule.Status s) {
        return counts.getOrDefault(s, 0);
    }

    /** Visits in this range that are past their recording window with nothing logged. */
    public int notRecorded() {
        return count(Schedule.Status.NOT_RECORDED);
    }

    /** Visits in this range that are due now and may still be recorded. */
    public int open() {
        return count(Schedule.Status.OPEN);
    }

    public int total() {
        int n = 0;
        for (Day d : days) {
            n += d.items().size();
        }
        return n;
    }
}
