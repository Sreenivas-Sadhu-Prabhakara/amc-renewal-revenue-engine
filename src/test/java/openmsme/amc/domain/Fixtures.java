package openmsme.amc.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/** Shared values for the domain tests. The clock is fixed so dates are arguable. */
final class Fixtures {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    static final Instant NOW = Instant.parse("2026-12-15T06:30:00Z");
    static final ZoneId ZONE = ZoneId.of("UTC");
    static final int GRACE = Params.DEFAULT_GRACE_DAYS;

    private Fixtures() {
    }

    static Plan quarterlyYear() {
        return new Plan("Quarterly AMC", 3, 12);
    }

    static Money inr(long rupees) {
        return Money.ofMinor(rupees * 100, Currency.INR);
    }

    static Signing signing(String start, Plan plan, long rupees) {
        LocalDate s = LocalDate.parse(start);
        return new Signing(s, s, plan, inr(rupees));
    }

    /** A contract in a registry, with the customer filled in. */
    static Contract contract(Registry r, String start, Plan plan, long rupees) {
        return r.create("Acme Hotels", "+91 98450 00000", "12 MG Road, Bengaluru", "aircon", "AC-7",
                "", signing(start, plan, rupees));
    }

    static Registry registry() {
        Registry r = new Registry();
        r.params().setFirmName("CoolCare Services");
        return r;
    }
}
