package openmsme.amc.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every contract the firm is keeping, and the operations on them. All the rules
 * are enforced here so there is one place to read them.
 */
public final class Registry {

    private final Map<String, Contract> contracts = new LinkedHashMap<>();
    private final Params params = new Params();
    private int nextId = 1;

    public Params params() {
        return params;
    }

    public List<Contract> contracts() {
        return List.copyOf(contracts.values());
    }

    public int nextId() {
        return nextId;
    }

    public int size() {
        return contracts.size();
    }

    public Contract get(String id) {
        Contract c = contracts.get(id == null ? "" : id.strip());
        if (c == null) {
            throw new IllegalArgumentException("no contract " + id);
        }
        return c;
    }

    /** Raises a contract. The signing snapshot is fixed here and never changes again. */
    public Contract create(String customer, String phone, String site, String assetKind, String assetTag,
                           String notes, Signing signing) {
        String id = "C" + nextId;
        Contract c = new Contract(id, signing);
        c.setCustomer(customer, phone, site, assetKind, assetTag, notes);
        nextId++;
        contracts.put(id, c);
        return c;
    }

    public Contract updateCustomer(String id, String customer, String phone, String site, String assetKind,
                                   String assetTag, String notes) {
        Contract c = get(id);
        c.setCustomer(customer, phone, site, assetKind, assetTag, notes);
        return c;
    }

    public Contract correctPlan(String id, LocalDate start, Plan plan, Money value) {
        Contract c = get(id);
        c.correctPlan(start, plan, value);
        return c;
    }

    public VisitEntry record(String id, int slot, VisitEntry.Outcome outcome, LocalDate visitDate,
                             String technician, String note, int supersedes, Instant recordedAt, LocalDate today) {
        return get(id).record(slot, outcome, visitDate, technician, note, supersedes, recordedAt, today,
                params.graceDays());
    }

    /**
     * Prepares a nudge — writes the text, sends nothing. One per window per
     * contract: asking again for a window already prepared is refused, so the
     * operator cannot paper over an unsent nudge with a fresh one.
     */
    public Nudge prepareNudge(String id, int window, Nudge.Channel channel, LocalDate today, Instant at) {
        Contract c = get(id);
        if (!params.nudgeWindows().contains(window)) {
            throw new IllegalArgumentException("the " + window + "-day window is not one of this firm's renewal windows "
                    + params.nudgeWindows());
        }
        long days = c.daysToExpiry(today);
        if (days > window) {
            throw new IllegalStateException("contract " + id + " expires in " + days + " days, which has not reached the "
                    + window + "-day window yet");
        }
        if (c.nudgePrepared(window)) {
            throw new IllegalStateException("a nudge for the " + window + "-day window is already prepared on "
                    + id + "; mark it sent or use it as it stands");
        }
        return c.prepareNudge(window, channel, c.delivery(today, params.graceDays()), days, params.firmName(), at);
    }

    /** The only way a nudge becomes "sent": the operator says so after tapping the link. */
    public Nudge confirmNudgeSent(String id, int seq, Instant at) {
        return get(id).confirmNudgeSent(seq, at);
    }

    public void close(String id, LocalDate on, String reason) {
        Contract c = get(id);
        if (!c.renewedBy().isEmpty()) {
            throw new IllegalStateException("contract " + id + " was already replaced by renewal " + c.renewedBy());
        }
        c.close(on, reason);
    }

    /**
     * Renews a contract into a new one.
     *
     * <p><b>Outstanding visits do not carry over.</b> The renewal gets its own
     * schedule from its own start date; whatever the old contract failed to
     * deliver stays on the old contract, where it is still counted and still
     * claimable. The renewal view shows the predecessor's shortfall precisely so
     * that the decision to make it good — or to discount it — is a decision
     * somebody takes, not something the tool quietly forgets.
     *
     * <p>If the renewal starts before the old contract's cover ends, the old one
     * is closed the day before. Its remaining visits become {@code CUT_SHORT}:
     * still promised, still undelivered, still in the shortfall.
     */
    public Contract renew(String predecessorId, Signing signing, LocalDate today) {
        Contract old = get(predecessorId);
        if (!old.renewedBy().isEmpty()) {
            throw new IllegalStateException("contract " + predecessorId + " was already renewed as " + old.renewedBy());
        }
        if (signing.startDate().isBefore(old.startDate())) {
            throw new IllegalArgumentException("a renewal cannot start on " + signing.startDate()
                    + ", before the contract it renews started on " + old.startDate());
        }
        Contract fresh = create(old.customerName(), old.phone(), old.site(), old.assetKind(), old.assetTag(),
                old.notes(), signing);
        fresh.setRenewalOf(old.id());
        old.setRenewedBy(fresh.id());
        if (!signing.startDate().isAfter(old.endOfCover()) && old.closedOn() == null) {
            old.close(signing.startDate().minusDays(1), "renewed early as " + fresh.id());
        }
        return fresh;
    }

    // ---------- views ----------

    public List<Pipeline.Position> pipeline(LocalDate today, ZoneId zone) {
        return Pipeline.build(contracts(), today, params, zone);
    }

    public CalendarView calendar(LocalDate from, LocalDate to, LocalDate today) {
        return CalendarView.build(contracts(), from, to, today, params);
    }

    /**
     * Contracts with nothing at all in the visit log. Kept as its own list
     * because "no visits logged" is the easiest thing in this tool to mistake
     * for "no visits due", and the answer is almost always the opposite.
     */
    public List<Contract> nothingRecorded(LocalDate today) {
        List<Contract> out = new ArrayList<>();
        for (Contract c : contracts.values()) {
            if (c.log().isEmpty() && c.schedule(today, params.graceDays()).dueSoFar(today) > 0) {
                out.add(c);
            }
        }
        return out;
    }

    /** For loading a saved file only. */
    public void restore(List<Contract> loaded, int next) {
        contracts.clear();
        int floor = 1;
        for (Contract c : loaded) {
            contracts.put(c.id(), c);
            if (c.id().matches("C\\d+")) {
                floor = Math.max(floor, Integer.parseInt(c.id().substring(1)) + 1);
            }
        }
        // renewedBy is derived, so a hand-edited file cannot leave it disagreeing with renewalOf.
        for (Contract c : loaded) {
            c.setRenewedBy("");
        }
        for (Contract c : loaded) {
            if (!c.renewalOf().isEmpty()) {
                Contract old = contracts.get(c.renewalOf());
                if (old != null) {
                    old.setRenewedBy(c.id());
                }
            }
        }
        nextId = Math.max(next, floor);
    }

    public List<String> ids() {
        return Collections.unmodifiableList(new ArrayList<>(contracts.keySet()));
    }
}
