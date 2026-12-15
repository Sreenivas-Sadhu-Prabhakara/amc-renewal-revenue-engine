package openmsme.amc.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import openmsme.amc.domain.Contract;
import openmsme.amc.domain.Currency;
import openmsme.amc.domain.Money;
import openmsme.amc.domain.Nudge;
import openmsme.amc.domain.Plan;
import openmsme.amc.domain.Signing;
import openmsme.amc.domain.VisitEntry;

class StoreTest {

    @TempDir
    Path dir;

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 15);
    private static final Instant NOW = Instant.parse("2026-12-15T06:30:00Z");

    private static Signing signing(String start, int interval, int term, long rupees) {
        LocalDate d = LocalDate.parse(start);
        return new Signing(d, d, new Plan("Quarterly", interval, term), Money.ofMinor(rupees * 100, Currency.INR));
    }

    @Test
    void openingAMissingFileCreatesNothing() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        assertEquals(0, (int) s.read(r -> r.size()));
        assertFalse(Files.exists(f));
    }

    @Test
    void everythingSurvivesASaveAndReload() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(r -> {
            r.params().setFirmName("CoolCare Services");
            r.params().setNudgeWindows(List.of(45, 20, 5));
            r.params().setGraceDays(10);
            r.create("Acme Hotels", "+91 98450 00000", "MG Road", "aircon", "AC-7", "lobby units",
                    signing("2026-01-01", 3, 12, 24000));
            r.record("C1", 1, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-01-06"), "Ravi", "filters",
                    0, NOW, TODAY);
            r.record("C1", 2, VisitEntry.Outcome.MISSED, LocalDate.parse("2026-04-01"), "", "site shut",
                    0, NOW, TODAY);
            r.record("C1", 2, VisitEntry.Outcome.DELIVERED, LocalDate.parse("2026-04-08"), "Anil",
                    "job card 42 found", 2, NOW, TODAY);
            r.prepareNudge("C1", 20, Nudge.Channel.WHATSAPP, TODAY, NOW);
            r.confirmNudgeSent("C1", 1, NOW);
            r.renew("C1", signing("2026-11-01", 3, 12, 26000), TODAY);   // mid-cycle: closes C1 early
        });

        Store again = Store.open(f);
        String before = s.read(r -> Json.write(Codec.registry(r)));
        String after = again.read(r -> Json.write(Codec.registry(r)));
        assertEquals(before, after);

        Contract c = again.read(r -> r.get("C1"));
        assertEquals(3, c.log().size());                       // the superseded line is still there
        assertTrue(c.superseded(c.log().get(1)));
        assertEquals("Anil", c.log().get(2).technician());
        assertEquals(NOW, c.log().get(0).recordedAt());
        assertEquals(1, c.nudges().size());
        assertTrue(c.nudges().get(0).sent());
        assertEquals("C2", c.renewedBy());                     // derived again from C2's renewalOf
        assertEquals(LocalDate.parse("2026-10-31"), c.closedOn());
        assertTrue(c.closeReason().contains("C2"), c.closeReason());
        assertEquals(List.of(45, 20, 5), again.read(r -> r.params().nudgeWindows()));
        assertEquals(10, (int) again.read(r -> r.params().graceDays()));
        assertEquals("CoolCare Services", again.read(r -> r.params().firmName()));
        assertEquals(3, (int) again.read(r -> r.nextId()));
    }

    @Test
    void moneySurvivesAsMinorUnits() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(r -> r.create("Odd Amounts", "", "", "RO plant", "RO-9", "",
                new Signing(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-01-01"),
                        new Plan("", 4, 12), Money.parse("10000.07", Currency.INR))));
        assertTrue(Files.readString(f).contains("\"valueMinor\": 1000007"), "the file holds paise, not rupees");
        assertEquals(1000007L, (long) Store.open(f).read(r -> r.get("C1").value().minor()));
    }

    @Test
    void aRefusedChangeLeavesMemoryAndDiskUntouched() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(r -> r.create("Acme", "", "", "aircon", "AC-1", "", signing("2026-01-01", 3, 12, 24000)));
        String disk = Files.readString(f);
        assertThrows(IllegalArgumentException.class, () -> s.update(r -> {
            r.create("Second", "", "", "aircon", "AC-2", "", signing("2026-01-01", 3, 12, 24000));
            r.record("C2", 99, VisitEntry.Outcome.DELIVERED, TODAY, "", "", 0, NOW, TODAY);  // rolls the lot back
        }));
        assertEquals(1, (int) s.read(r -> r.size()));
        assertEquals(disk, Files.readString(f));
        try (var files = Files.list(dir)) {
            assertEquals(1, files.count(), "no temporary file left behind");
        }
    }

    @Test
    void aCorruptFileIsReportedNotOverwritten() throws IOException {
        Path f = dir.resolve("data.json");
        Files.writeString(f, "{ not json");
        IOException e = assertThrows(IOException.class, () -> Store.open(f));
        assertTrue(e.getMessage().contains("could not be read"));
        assertEquals("{ not json", Files.readString(f));
    }

    @Test
    void aFileWhoseLogDisagreesWithItsPlanIsRefused() throws IOException {
        Path f = dir.resolve("data.json");
        Files.writeString(f, """
                {"format":1,"nextId":2,"contracts":[{"id":"C1","customer":"Acme",
                "signing":{"signedOn":"2026-01-01","startDate":"2026-01-01",
                "plan":{"label":"","intervalMonths":3,"termMonths":12},"valueMinor":100,"currency":"INR"},
                "startDate":"2026-01-01","plan":{"label":"","intervalMonths":3,"termMonths":12},
                "valueMinor":100,"currency":"INR",
                "log":[{"seq":1,"recordedAt":"2026-12-15T06:30:00Z","slot":9,"outcome":"DELIVERED",
                "visitDate":"2026-02-01","technician":"","note":"","supersedes":0}]}]}
                """);
        IOException e = assertThrows(IOException.class, () -> Store.open(f));
        assertTrue(e.getMessage().contains("disagrees with itself"), e.getMessage());
    }

    @Test
    void theFileIsOwnerOnly() throws IOException {
        Path f = dir.resolve("data.json");
        Store s = Store.open(f);
        s.update(r -> r.create("Acme", "+91 98450 00000", "12 MG Road", "aircon", "AC-1", "",
                signing("2026-01-01", 3, 12, 24000)));
        // Customer phone numbers and site addresses live here, so the file is not world-readable.
        var perms = Files.getPosixFilePermissions(f);
        assertFalse(perms.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_READ), perms.toString());
        assertFalse(perms.contains(java.nio.file.attribute.PosixFilePermission.GROUP_READ), perms.toString());
    }
}
