package openmsme.amc.domain;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The renewal pipeline: the contracts worth a phone call, in the order worth
 * calling them, with <strong>what each position rests on printed next to it</strong>
 * — days to expiry, visits delivered against visits promised, and the last
 * contact the firm can prove. There is no score and no "likely to renew"
 * verdict: the tool has no basis for one, so it shows the facts and names the
 * rule that put each row where it is.
 */
public final class Pipeline {

    /**
     * One position.
     *
     * @param band        the renewal window this contract has entered, in days, or 0 for none
     * @param because     the rule that put it in this band, in words
     * @param nudgeState  prepared / sent / none, for the band's window
     */
    public record Position(String contractId, String customer, String asset, String site, Contract.State state,
                           LocalDate endOfCover, long daysToExpiry, Delivery delivery,
                           Contract.LastContact lastContact, long daysSinceContact,
                           int band, String because, String nudgeState, Money value) {

        /** The one line an operator reads before dialling. */
        public String evidence() {
            String expiry = daysToExpiry < 0
                    ? "expired " + -daysToExpiry + " day(s) ago"
                    : "expires in " + daysToExpiry + " day(s)";
            String contact = lastContact.on() == null
                    ? "no contact recorded"
                    : "last contact " + daysSinceContact + " day(s) ago";
            return expiry + " · " + delivery.headline() + " · " + contact;
        }
    }

    private Pipeline() {
    }

    /**
     * Builds the pipeline. Contracts already replaced by a renewal are left out;
     * everything else that is inside a window, expired, or short on visits is in.
     */
    public static List<Position> build(List<Contract> contracts, LocalDate today, Params params, ZoneId zone) {
        List<Position> out = new ArrayList<>();
        for (Contract c : contracts) {
            Contract.State state = c.state(today, params);
            if (state == Contract.State.RENEWED) {
                continue;
            }
            long days = c.daysToExpiry(today);
            Delivery d = c.delivery(today, params.graceDays());
            int band = days < 0 ? 0 : params.windowFor(days);
            boolean expired = days < 0;
            if (!expired && band == 0 && !d.hasShortfall()) {
                continue;                                   // nothing to act on yet
            }
            String because;
            if (expired) {
                because = "cover ended on " + c.endOfCover();
            } else if (band > 0) {
                because = "inside the " + band + "-day renewal window (expires in " + days + " days)";
            } else {
                because = "not in a renewal window, but " + d.shortfall() + " promised visit(s) are not delivered";
            }
            Contract.LastContact lc = c.lastContact(zone);
            long sinceContact = lc.on() == null ? Long.MAX_VALUE
                    : java.time.temporal.ChronoUnit.DAYS.between(lc.on(), today);
            out.add(new Position(c.id(), c.customerName(), c.assetDescription(), c.site(), state, c.endOfCover(),
                    days, d, lc, sinceContact == Long.MAX_VALUE ? -1 : sinceContact, band, because,
                    nudgeState(c, band), c.value()));
        }
        // Soonest to expire first; among equals, the bigger shortfall first.
        out.sort(Comparator.comparingLong(Position::daysToExpiry)
                .thenComparing(Comparator.comparingInt((Position p) -> p.delivery().shortfall()).reversed())
                .thenComparing(Position::contractId));
        return out;
    }

    /** What the tool has actually done about this position — never "sent" unless the operator said so. */
    private static String nudgeState(Contract c, int band) {
        Nudge latest = null;
        for (Nudge n : c.nudges()) {
            if (latest == null || n.seq() > latest.seq()) {
                latest = n;
            }
        }
        if (latest == null) {
            return "no nudge prepared";
        }
        String base = latest.sent()
                ? latest.channel().label() + " nudge " + latest.seq() + " marked sent"
                : latest.channel().label() + " nudge " + latest.seq() + " prepared, not sent";
        if (band > 0 && !c.nudgePrepared(band)) {
            return base + "; nothing prepared for the " + band + "-day window";
        }
        return base;
    }

    /**
     * What renewing every listed position at the same amount would be worth.
     * Not a forecast and not weighted by any chance of renewal — the tool has
     * no basis for one.
     */
    public static Money value(List<Position> positions, Currency currency) {
        Money total = Money.zero(currency);
        for (Position p : positions) {
            if (p.value().currency() == currency) {
                total = total.plus(p.value());
            }
        }
        return total;
    }

    /** The money sitting behind undelivered visits across the listed positions. */
    public static Money shortfallValue(List<Position> positions, Currency currency) {
        Money total = Money.zero(currency);
        for (Position p : positions) {
            if (p.delivery().shortfallValue().currency() == currency) {
                total = total.plus(p.delivery().shortfallValue());
            }
        }
        return total;
    }
}
