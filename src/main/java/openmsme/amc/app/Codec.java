package openmsme.amc.app;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import openmsme.amc.domain.CalendarView;
import openmsme.amc.domain.Contract;
import openmsme.amc.domain.Currency;
import openmsme.amc.domain.Delivery;
import openmsme.amc.domain.Money;
import openmsme.amc.domain.Nudge;
import openmsme.amc.domain.Params;
import openmsme.amc.domain.Pipeline;
import openmsme.amc.domain.Plan;
import openmsme.amc.domain.Registry;
import openmsme.amc.domain.Schedule;
import openmsme.amc.domain.Signing;
import openmsme.amc.domain.VisitEntry;

/** Converts the domain to and from the plain maps and lists {@link Json} reads and writes. */
final class Codec {

    static final int FORMAT = 1;

    private Codec() {
    }

    // ---------- the data file ----------

    static Map<String, Object> registry(Registry r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", FORMAT);
        m.put("nextId", r.nextId());
        m.put("params", params(r.params()));
        List<Object> list = new ArrayList<>();
        for (Contract c : r.contracts()) {
            list.add(contract(c));
        }
        m.put("contracts", list);
        return m;
    }

    static Registry registry(Map<String, Object> m) {
        Registry r = new Registry();
        params(r.params(), m.get("params") == null ? Map.of() : asMap(m.get("params")));
        List<Contract> loaded = new ArrayList<>();
        for (Object o : list(m, "contracts")) {
            loaded.add(contract(asMap(o)));
        }
        r.restore(loaded, integer(m, "nextId", 1));
        return r;
    }

    static Map<String, Object> params(Params p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("nudgeWindows", new ArrayList<Object>(p.nudgeWindows()));
        m.put("graceDays", p.graceDays());
        m.put("currency", p.currency().name());
        m.put("firmName", p.firmName());
        return m;
    }

    static void params(Params p, Map<String, Object> m) {
        List<Integer> windows = new ArrayList<>();
        for (Object o : list(m, "nudgeWindows")) {
            if (o instanceof BigDecimal d) {
                windows.add(d.intValueExact());
            } else {
                throw new IllegalArgumentException("nudgeWindows must be whole numbers of days");
            }
        }
        if (!windows.isEmpty()) {
            p.setNudgeWindows(windows);
        }
        if (m.get("graceDays") != null) {
            p.setGraceDays(integer(m, "graceDays", Params.DEFAULT_GRACE_DAYS));
        }
        p.setCurrency(Currency.parse(str(m, "currency")));
        p.setFirmName(str(m, "firmName"));
    }

    static Map<String, Object> contract(Contract c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("customer", c.customerName());
        m.put("phone", c.phone());
        m.put("site", c.site());
        m.put("assetKind", c.assetKind());
        m.put("assetTag", c.assetTag());
        m.put("notes", c.notes());
        m.put("signing", signing(c.signing()));
        m.put("startDate", c.startDate().toString());
        m.put("plan", plan(c.plan()));
        m.put("valueMinor", c.value().minor());
        m.put("currency", c.value().currency().name());
        m.put("closedOn", c.closedOn() == null ? "" : c.closedOn().toString());
        m.put("closeReason", c.closeReason());
        m.put("renewalOf", c.renewalOf());
        List<Object> entries = new ArrayList<>();
        for (VisitEntry e : c.log()) {
            entries.add(entry(e));
        }
        m.put("log", entries);
        List<Object> ns = new ArrayList<>();
        for (Nudge n : c.nudges()) {
            ns.add(nudge(n));
        }
        m.put("nudges", ns);
        return m;
    }

    static Contract contract(Map<String, Object> m) {
        Contract c = new Contract(str(m, "id"), signing(asMap(m.get("signing"))));
        c.setCustomer(str(m, "customer"), str(m, "phone"), str(m, "site"), str(m, "assetKind"),
                str(m, "assetTag"), str(m, "notes"));
        Currency cur = Currency.parse(str(m, "currency"));
        LocalDate start = date(m, "startDate");
        if (start != null) {
            c.correctPlan(start, plan(asMap(m.get("plan"))), Money.ofMinor(longOf(m, "valueMinor"), cur));
        }
        c.setRenewalOf(str(m, "renewalOf"));
        List<VisitEntry> log = new ArrayList<>();
        for (Object o : list(m, "log")) {
            log.add(entry(asMap(o)));
        }
        c.restoreLog(log);
        List<Nudge> nudges = new ArrayList<>();
        for (Object o : list(m, "nudges")) {
            nudges.add(nudge(asMap(o)));
        }
        c.restoreNudges(nudges);
        LocalDate closed = date(m, "closedOn");
        if (closed != null) {
            c.restoreClosure(closed, str(m, "closeReason"));
        }
        return c;
    }

    static Map<String, Object> signing(Signing s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("signedOn", s.signedOn() == null ? "" : s.signedOn().toString());
        m.put("startDate", s.startDate().toString());
        m.put("plan", plan(s.plan()));
        m.put("valueMinor", s.value().minor());
        m.put("currency", s.value().currency().name());
        return m;
    }

    static Signing signing(Map<String, Object> m) {
        Currency cur = Currency.parse(str(m, "currency"));
        return new Signing(date(m, "signedOn"), date(m, "startDate"), plan(asMap(m.get("plan"))),
                Money.ofMinor(longOf(m, "valueMinor"), cur));
    }

    static Map<String, Object> plan(Plan p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("label", p.label());
        m.put("intervalMonths", p.intervalMonths());
        m.put("termMonths", p.termMonths());
        return m;
    }

    static Plan plan(Map<String, Object> m) {
        return new Plan(str(m, "label"), integer(m, "intervalMonths", 0), integer(m, "termMonths", 0));
    }

    static Map<String, Object> entry(VisitEntry e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", e.seq());
        m.put("recordedAt", e.recordedAt().toString());
        m.put("slot", e.slot());
        m.put("outcome", e.outcome().name());
        m.put("visitDate", e.visitDate().toString());
        m.put("technician", e.technician());
        m.put("note", e.note());
        m.put("supersedes", e.supersedes());
        return m;
    }

    static VisitEntry entry(Map<String, Object> m) {
        return new VisitEntry(integer(m, "seq", 0), instant(m, "recordedAt"), integer(m, "slot", 0),
                VisitEntry.Outcome.parse(str(m, "outcome")), date(m, "visitDate"), str(m, "technician"),
                str(m, "note"), integer(m, "supersedes", 0));
    }

    static Map<String, Object> nudge(Nudge n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("seq", n.seq());
        m.put("window", n.window());
        m.put("preparedAt", n.preparedAt().toString());
        m.put("channel", n.channel().name());
        m.put("text", n.text());
        m.put("sentConfirmedAt", n.sentConfirmedAt() == null ? "" : n.sentConfirmedAt().toString());
        return m;
    }

    static Nudge nudge(Map<String, Object> m) {
        return new Nudge(integer(m, "seq", 0), integer(m, "window", 0), instant(m, "preparedAt"),
                Nudge.Channel.parse(str(m, "channel")), str(m, "text"), instant(m, "sentConfirmedAt"));
    }

    // ---------- API views ----------

    static Map<String, Object> money(Money m) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("minor", m.minor());
        o.put("currency", m.currency().name());
        o.put("unit", m.currency().minorName());
        o.put("text", m.toString());
        return o;
    }

    static Map<String, Object> delivery(Delivery d) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("promisedAtSigning", d.promisedAtSigning());
        m.put("scheduled", d.scheduled());
        m.put("obligation", d.obligation());
        m.put("delivered", d.delivered());
        m.put("missed", d.missed());
        m.put("notRecorded", d.notRecorded());
        m.put("open", d.open());
        m.put("pending", d.pending());
        m.put("cutShort", d.cutShort());
        m.put("reducedByPlanChange", d.reducedByPlanChange());
        m.put("shortfall", d.shortfall());
        m.put("fullyDelivered", d.fullyDelivered());
        m.put("headline", d.headline());
        m.put("perVisit", money(d.perVisit()));
        m.put("shortfallValue", money(d.shortfallValue()));
        return m;
    }

    static Map<String, Object> slot(Schedule.Slot s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("index", s.index());
        m.put("dueDate", s.dueDate().toString());
        m.put("windowEnd", s.windowEnd().toString());
        m.put("status", s.status().name());
        m.put("statusLabel", s.status().label());
        if (s.entry() != null) {
            m.put("entry", entry(s.entry()));
        } else {
            m.put("entry", null);
        }
        return m;
    }

    /** The whole picture for one contract: schedule, log, delivery, nudges. */
    static Map<String, Object> view(Contract c, Registry r, LocalDate today, java.time.ZoneId zone) {
        Params p = r.params();
        Schedule s = c.schedule(today, p.graceDays());
        Delivery d = c.delivery(today, p.graceDays());
        Map<String, Object> m = contract(c);
        m.put("value", money(c.value()));
        m.put("signedValue", money(c.signing().value()));
        m.put("endOfCover", c.endOfCover().toString());
        m.put("daysToExpiry", c.daysToExpiry(today));
        m.put("state", c.state(today, p).name());
        m.put("stateLabel", c.state(today, p).label());
        m.put("renewedBy", c.renewedBy());
        m.put("cadence", c.plan().cadence());
        m.put("planChangedSinceSigning", c.planChangedSinceSigning());
        m.put("promisedAtSigning", c.promisedAtSigning());
        m.put("hasTail", s.hasTail());
        m.put("tailDays", s.tailDays());
        m.put("shorterThanOneInterval", s.shorterThanOneInterval());
        m.put("delivery", delivery(d));
        List<Object> slots = new ArrayList<>();
        for (Schedule.Slot x : s.slots()) {
            slots.add(slot(x));
        }
        m.put("slots", slots);
        List<Object> recordable = new ArrayList<>();
        for (Schedule.Slot x : s.recordable(today)) {
            recordable.add(x.index());
        }
        m.put("recordable", recordable);
        List<Object> lines = new ArrayList<>();
        for (VisitEntry e : c.log()) {
            Map<String, Object> em = entry(e);
            em.put("superseded", c.superseded(e));
            em.put("outcomeLabel", e.outcome().label());
            lines.add(em);
        }
        m.put("logLines", lines);
        List<Object> ns = new ArrayList<>();
        for (Nudge n : c.nudges()) {
            Map<String, Object> nm = nudge(n);
            nm.put("state", n.state());
            nm.put("sent", n.sent());
            nm.put("link", n.link(c.phone()));
            ns.add(nm);
        }
        m.put("nudgeLines", ns);
        List<Object> windows = new ArrayList<>();
        for (int w : p.nudgeWindows()) {
            Map<String, Object> wm = new LinkedHashMap<>();
            wm.put("days", w);
            wm.put("prepared", c.nudgePrepared(w));
            wm.put("reached", c.daysToExpiry(today) <= w);
            windows.add(wm);
        }
        m.put("windows", windows);
        // What the contract this one renews failed to deliver. A renewal must never read as a
        // clean slate when the customer is still owed visits on the contract it replaces.
        if (!c.renewalOf().isEmpty()) {
            Map<String, Object> pm = new LinkedHashMap<>();
            pm.put("id", c.renewalOf());
            try {
                Contract old = r.get(c.renewalOf());
                Delivery od = old.delivery(today, p.graceDays());
                pm.put("found", true);
                pm.put("headline", od.headline());
                pm.put("shortfall", od.shortfall());
                pm.put("shortfallValue", money(od.shortfallValue()));
                pm.put("endOfCover", old.endOfCover().toString());
            } catch (IllegalArgumentException e) {
                // Say so rather than quietly showing a renewal with no history behind it.
                pm.put("found", false);
                pm.put("headline", "contract " + c.renewalOf() + " is not in this register");
                pm.put("shortfall", 0);
            }
            m.put("predecessor", pm);
        }
        Contract.LastContact lc = c.lastContact(zone);
        Map<String, Object> lcm = new LinkedHashMap<>();
        lcm.put("on", lc.on() == null ? "" : lc.on().toString());
        lcm.put("what", lc.what());
        m.put("lastContact", lcm);
        return m;
    }

    static Map<String, Object> position(Pipeline.Position p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("contractId", p.contractId());
        m.put("customer", p.customer());
        m.put("asset", p.asset());
        m.put("site", p.site());
        m.put("state", p.state().name());
        m.put("stateLabel", p.state().label());
        m.put("endOfCover", p.endOfCover().toString());
        m.put("daysToExpiry", p.daysToExpiry());
        m.put("band", p.band());
        m.put("because", p.because());
        m.put("nudgeState", p.nudgeState());
        m.put("evidence", p.evidence());
        m.put("daysSinceContact", p.daysSinceContact());
        m.put("lastContactWhat", p.lastContact().what());
        m.put("lastContactOn", p.lastContact().on() == null ? "" : p.lastContact().on().toString());
        m.put("value", money(p.value()));
        m.put("delivery", delivery(p.delivery()));
        return m;
    }

    static Map<String, Object> calendar(CalendarView v) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", v.from().toString());
        m.put("to", v.to().toString());
        m.put("total", v.total());
        m.put("notRecorded", v.notRecorded());
        m.put("open", v.open());
        Map<String, Object> counts = new LinkedHashMap<>();
        for (Schedule.Status s : Schedule.Status.values()) {
            counts.put(s.name(), v.count(s));
        }
        m.put("counts", counts);
        List<Object> days = new ArrayList<>();
        for (CalendarView.Day d : v.days()) {
            Map<String, Object> dm = new LinkedHashMap<>();
            dm.put("date", d.date().toString());
            List<Object> items = new ArrayList<>();
            for (CalendarView.Item i : d.items()) {
                Map<String, Object> im = new LinkedHashMap<>();
                im.put("contractId", i.contractId());
                im.put("customer", i.customer());
                im.put("asset", i.asset());
                im.put("site", i.site());
                im.put("slot", i.slot());
                im.put("ofSlots", i.ofSlots());
                im.put("status", i.status().name());
                im.put("statusLabel", i.status().label());
                im.put("technician", i.technician());
                im.put("visitDate", i.visitDate() == null ? "" : i.visitDate().toString());
                items.add(im);
            }
            dm.put("items", items);
            days.add(dm);
        }
        m.put("days", days);
        return m;
    }

    // ---------- field helpers ----------

    @SuppressWarnings("unchecked")
    static Map<String, Object> asMap(Object o) {
        if (o instanceof Map) {
            return (Map<String, Object>) o;
        }
        throw new IllegalArgumentException("expected a JSON object");
    }

    static List<Object> list(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) {
            return List.of();
        }
        if (v instanceof List<?> l) {
            return new ArrayList<>(l);
        }
        throw new IllegalArgumentException(k + " must be a list");
    }

    static String str(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null) {
            return "";
        }
        if (v instanceof String s) {
            return s;
        }
        if (v instanceof BigDecimal || v instanceof Boolean) {
            return v.toString();
        }
        throw new IllegalArgumentException(k + " must be text");
    }

    static int integer(Map<String, Object> m, String k, int fallback) {
        Object v = m.get(k);
        if (v == null || (v instanceof String s && s.isBlank())) {
            return fallback;
        }
        try {
            if (v instanceof BigDecimal d) {
                return d.intValueExact();
            }
            if (v instanceof String s) {
                return Integer.parseInt(s.trim());
            }
        } catch (ArithmeticException | NumberFormatException e) {
            // fall through to the error below
        }
        throw new IllegalArgumentException(k + " must be a whole number");
    }

    /** Minor units, so a contract amount never goes through a double. */
    static long longOf(Map<String, Object> m, String k) {
        Object v = m.get(k);
        if (v == null || (v instanceof String s && s.isBlank())) {
            return 0L;
        }
        try {
            if (v instanceof BigDecimal d) {
                return d.longValueExact();
            }
            if (v instanceof String s) {
                return Long.parseLong(s.trim());
            }
        } catch (ArithmeticException | NumberFormatException e) {
            // fall through
        }
        throw new IllegalArgumentException(k + " must be a whole number of minor units");
    }

    static LocalDate date(Map<String, Object> m, String k) {
        String s = str(m, k).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(k + " \"" + s + "\" is not a date (use YYYY-MM-DD)");
        }
    }

    static Instant instant(Map<String, Object> m, String k) {
        String s = str(m, k).trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(k + " \"" + s + "\" is not a time");
        }
    }
}
