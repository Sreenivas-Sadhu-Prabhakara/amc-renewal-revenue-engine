package openmsme.amc.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MoneyTest {

    @Test
    void readsWhatAPersonTypes() {
        assertEquals(1250000L, Money.parse("12500", Currency.INR).minor());
        assertEquals(1250050L, Money.parse("12,500.50", Currency.INR).minor());
        assertEquals(1250000L, Money.parse(" ₹ 12500 ", Currency.INR).minor());
        assertEquals(0L, Money.parse("", Currency.PHP).minor());
        assertEquals("12500.50", Money.parse("12500.50", Currency.PHP).major());
    }

    @Test
    void refusesWhatIsNotAnAmount() {
        assertThrows(IllegalArgumentException.class, () -> Money.parse("twelve", Currency.INR));
        // Finer than one paisa is a typo, not a rounding problem to solve silently.
        assertThrows(IllegalArgumentException.class, () -> Money.parse("100.005", Currency.INR));
        assertThrows(IllegalArgumentException.class, () -> Money.parse("1e30", Currency.INR));
    }

    @Test
    void willNotMixCurrencies() {
        Money inr = Money.ofMinor(100, Currency.INR);
        Money php = Money.ofMinor(100, Currency.PHP);
        assertThrows(IllegalArgumentException.class, () -> inr.plus(php));
    }

    @Test
    void perUnitRoundsHalfUp() {
        // 100.00 over 3 visits = 33.333... -> 33.33
        assertEquals(3333L, Money.ofMinor(10000, Currency.INR).perUnit(3).minor());
        // 10.00 over 8 = 1.25 exactly
        assertEquals(125L, Money.ofMinor(1000, Currency.INR).perUnit(8).minor());
        // 0.05 over 2 = 0.025 -> half up -> 0.03
        assertEquals(3L, Money.ofMinor(5, Currency.INR).perUnit(2).minor());
        assertThrows(IllegalArgumentException.class, () -> Money.ofMinor(100, Currency.INR).perUnit(0));
    }

    @Test
    void allocationAlwaysAddsBackToTheWhole() {
        long[] parts = Money.ofMinor(10000, Currency.INR).allocate(3);
        assertEquals(3, parts.length);
        assertEquals(10000L, parts[0] + parts[1] + parts[2]);
        assertEquals(3334L, parts[0]);
        assertEquals(3333L, parts[1]);
        assertEquals(3333L, parts[2]);
        // The awkward sizes too: every split sums back exactly.
        for (int n = 1; n <= 37; n++) {
            long sum = 0;
            for (long p : Money.ofMinor(1234567, Currency.INR).allocate(n)) {
                sum += p;
            }
            assertEquals(1234567L, sum, "allocation of " + n + " parts must sum back");
        }
    }

    @Test
    void shareOfIsExactSoAClaimIsNeverRoundedUp() {
        Money year = Money.ofMinor(10000, Currency.INR);     // 100.00 for 3 visits
        // 1 visit short: 33.34, not 33.33 x 1 and not 33.34 rounded from a float
        assertEquals(3334L, year.shareOf(3, 1).minor());
        assertEquals(6667L, year.shareOf(3, 2).minor());
        assertEquals(10000L, year.shareOf(3, 3).minor());
        assertEquals(0L, year.shareOf(3, 0).minor());
        assertThrows(IllegalArgumentException.class, () -> year.shareOf(3, 4));
    }

    @Test
    void formatsWithTheUnitVisible() {
        assertEquals("₹125.00", Money.ofMinor(12500, Currency.INR).toString());
        assertEquals("₱125.00", Money.ofMinor(12500, Currency.PHP).toString());
        assertEquals("0.07", Money.ofMinor(7, Currency.INR).major());
        assertTrue(Money.zero(Currency.INR).isZero());
    }
}
