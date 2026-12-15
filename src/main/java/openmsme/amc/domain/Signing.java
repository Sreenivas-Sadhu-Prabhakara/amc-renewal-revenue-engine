package openmsme.amc.domain;

import java.time.LocalDate;

/**
 * What was promised when the contract was signed, frozen. The live contract
 * carries its own start date and plan, which an operator may correct; this
 * snapshot never changes, so <strong>a later plan change cannot retroactively
 * reduce the obligation</strong>. Everything the customer can hold the firm to
 * is measured against the schedule derived from here.
 *
 * @param signedOn  the date on the contract paper
 * @param startDate the date cover starts, as signed
 * @param plan      the cadence and term, as signed
 * @param value     the contract amount, as signed, in minor units
 */
public record Signing(LocalDate signedOn, LocalDate startDate, Plan plan, Money value) {

    public Signing {
        if (startDate == null) {
            throw new IllegalArgumentException("a contract needs the date cover starts");
        }
        if (plan == null) {
            throw new IllegalArgumentException("a contract needs a plan");
        }
        if (value == null) {
            throw new IllegalArgumentException("a contract needs an amount");
        }
        if (value.isNegative()) {
            throw new IllegalArgumentException("the contract amount cannot be negative");
        }
        if (signedOn != null && signedOn.isAfter(startDate.plusYears(1))) {
            throw new IllegalArgumentException("signed on " + signedOn + ", more than a year after cover started on "
                    + startDate + " — check the dates");
        }
    }
}
