package openmsme.amc.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ServerTest {

    @TempDir
    Path dir;

    private Server server;
    private String base;
    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void start() throws IOException {
        Clock clock = Clock.fixed(Instant.parse("2026-12-15T06:30:00Z"), ZoneOffset.UTC);
        server = new Server(Store.open(dir.resolve("data.json")), clock, new InetSocketAddress("127.0.0.1", 0));
        server.start();
        base = "http://127.0.0.1:" + server.address().getPort();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    private HttpResponse<String> call(String method, String path, String body) throws Exception {
        HttpRequest.Builder r = HttpRequest.newBuilder(URI.create(base + path));
        if (body != null) {
            r.header("Content-Type", "application/json");
        }
        r.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        return client.send(r.build(), HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> json(HttpResponse<String> r) {
        return Json.parseObject(r.body());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> sub(Map<String, Object> m, String k) {
        return (Map<String, Object>) m.get(k);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> arr(Map<String, Object> m, String k) {
        return (List<Object>) m.get(k);
    }

    private static final String CONTRACT = """
            {"customer":"Acme Hotels","phone":"+91 98450 00000","site":"12 MG Road","assetKind":"aircon",
             "assetTag":"AC-7","notes":"lobby","signedOn":"2025-12-20","startDate":"2026-01-01",
             "planLabel":"Quarterly","intervalMonths":3,"termMonths":12,"value":"24000"}""";

    @Test
    void servesTheInterface() throws Exception {
        HttpResponse<String> r = call("GET", "/", null);
        assertEquals(200, r.statusCode());
        assertTrue(r.body().contains("<title>AMC Renewal Revenue Engine"));
        assertEquals(200, call("GET", "/assets/app.js", null).statusCode());
        assertEquals(404, call("GET", "/../pom.xml", null).statusCode());
        assertEquals(404, call("GET", "/nothing.html", null).statusCode());
        assertEquals(405, call("DELETE", "/index.html", null).statusCode());
    }

    @Test
    void createsAContractAndDerivesItsSchedule() throws Exception {
        Map<String, Object> v = json(call("POST", "/api/contract", CONTRACT));
        assertEquals("C1", v.get("id"));
        assertEquals("2026-12-31", v.get("endOfCover"));
        assertEquals(4, arr(v, "slots").size());
        assertEquals("2026-04-01", ((Map<String, Object>) arr(v, "slots").get(1)).get("dueDate"));
        Map<String, Object> d = sub(v, "delivery");
        assertEquals("4", d.get("obligation").toString());
        assertEquals("0", d.get("delivered").toString());
        assertEquals("4", d.get("notRecorded").toString());     // nothing logged, four visits past due
        assertEquals("0 of 4 visits delivered", d.get("headline"));
        assertEquals("₹6000.00", sub(d, "perVisit").get("text"));
        assertEquals("EXPIRING", v.get("state"));
    }

    @Test
    void recordsAVisitAndThenRefusesToRecordItTwice() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        Map<String, Object> v = json(call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"DELIVERED\",\"visitDate\":\"2026-01-06\",\"technician\":\"Ravi\"}"));
        assertEquals("1", sub(v, "delivery").get("delivered").toString());
        Map<String, Object> line = (Map<String, Object>) arr(v, "logLines").get(0);
        assertEquals("2026-12-15T06:30:00Z", line.get("recordedAt"));   // the clock, not the request
        assertEquals("2026-01-06", line.get("visitDate"));              // what the operator asserts
        assertEquals(false, line.get("superseded"));

        HttpResponse<String> again = call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"MISSED\",\"visitDate\":\"2026-01-06\",\"note\":\"oops\"}");
        assertEquals(409, again.statusCode());
        assertTrue(json(again).get("error").toString().contains("supersede"));

        // The correction path: a new line that names the old one.
        Map<String, Object> fixed = json(call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"MISSED\",\"visitDate\":\"2026-01-06\",\"note\":\"wrong site\",\"supersedes\":1}"));
        assertEquals(2, arr(fixed, "logLines").size());
        assertEquals(true, ((Map<String, Object>) arr(fixed, "logLines").get(0)).get("superseded"));
        assertEquals("0", sub(fixed, "delivery").get("delivered").toString());
    }

    @Test
    void refusesABadVisitLoudly() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        HttpResponse<String> r = call("POST", "/api/visit?id=C1",
                "{\"slot\":9,\"outcome\":\"DELIVERED\",\"visitDate\":\"2026-01-06\"}");
        assertEquals(400, r.statusCode());
        assertTrue(json(r).get("error").toString().contains("there is no visit 9"));

        r = call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"DELIVERED\",\"visitDate\":\"2027-01-06\"}");
        assertEquals(400, r.statusCode());
        assertTrue(json(r).get("error").toString().contains("in the future"));

        r = call("POST", "/api/visit?id=C1", "{\"slot\":1,\"outcome\":\"MAYBE\",\"visitDate\":\"2026-01-06\"}");
        assertEquals(400, r.statusCode());

        assertEquals(400, call("GET", "/api/contract", null).statusCode());        // no id
        assertEquals(400, call("GET", "/api/contract?id=C9", null).statusCode());  // unknown id
        assertEquals(404, call("GET", "/api/nothing", null).statusCode());
    }

    @Test
    void preparesANudgeWithoutSendingIt() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        Map<String, Object> v = json(call("POST", "/api/nudge?id=C1", "{\"window\":30,\"channel\":\"WHATSAPP\"}"));
        Map<String, Object> n = (Map<String, Object>) arr(v, "nudgeLines").get(0);
        assertEquals(false, n.get("sent"));
        assertEquals("prepared, not sent", n.get("state"));
        assertTrue(n.get("link").toString().startsWith("https://wa.me/919845000000?text="));
        assertTrue(n.get("text").toString().contains("0 of 4 visits delivered"));
        assertTrue(n.get("text").toString().contains("short by 4 visit"));

        Map<String, Object> sent = json(call("POST", "/api/nudge/sent?id=C1", "{\"seq\":1}"));
        assertEquals(true, ((Map<String, Object>) arr(sent, "nudgeLines").get(0)).get("sent"));
        assertEquals("2026-12-15", sub(sent, "lastContact").get("on"));

        // A window that has not been reached is refused.
        assertEquals(409, call("POST", "/api/nudge?id=C1", "{\"window\":7,\"channel\":\"SMS\"}").statusCode());
    }

    @Test
    void thePipelineAndCalendarRead() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        Map<String, Object> p = json(call("GET", "/api/pipeline", null));
        assertEquals("1", p.get("count").toString());
        Map<String, Object> pos = (Map<String, Object>) arr(p, "positions").get(0);
        assertEquals("C1", pos.get("contractId"));
        assertEquals("16", pos.get("daysToExpiry").toString());
        assertTrue(pos.get("because").toString().contains("30-day renewal window"));
        assertTrue(pos.get("evidence").toString().contains("no contact recorded"));
        assertEquals("no nudge prepared", pos.get("nudgeState"));
        assertEquals("₹24000.00", sub(p, "value").get("text"));

        Map<String, Object> cal = json(call("GET", "/api/calendar?from=2026-10-01&to=2026-10-31", null));
        assertEquals("1", cal.get("total").toString());
        assertEquals("1", cal.get("notRecorded").toString());
        assertEquals("2026-10-01", ((Map<String, Object>) arr(cal, "days").get(0)).get("date"));
        // The default range is the current month.
        assertEquals("2026-12-01", json(call("GET", "/api/calendar", null)).get("from"));
        assertEquals(400, call("GET", "/api/calendar?from=2026-12-01&to=2026-11-01", null).statusCode());
    }

    @Test
    void theProofExportNamesNoCustomerInItsFilename() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"DELIVERED\",\"visitDate\":\"2026-01-06\",\"technician\":\"Ravi\"}");
        HttpResponse<String> r = call("GET", "/api/proof.csv?id=C1", null);
        assertEquals(200, r.statusCode());
        String disposition = r.headers().firstValue("Content-Disposition").orElse("");
        assertEquals("attachment; filename=\"amc-visits-C1.csv\"", disposition);
        assertFalse(disposition.contains("Acme"));
        assertTrue(r.body().contains("obligation,4"));
        assertTrue(r.body().contains("delivered,1"));
        assertTrue(r.body().contains("shortfall,3"));
        assertTrue(r.body().contains("1,2026-01-01,\"delivered\",2026-01-06"));
        assertTrue(r.body().contains("2,2026-04-01,\"nothing recorded\""));
    }

    @Test
    void parametersAreTheOperatorsToChange() throws Exception {
        Map<String, Object> s = json(call("PUT", "/api/params",
                "{\"nudgeWindows\":\"60, 30, 10\",\"graceDays\":21,\"currency\":\"PHP\",\"firmName\":\"CoolCare\"}"));
        assertEquals(List.of(java.math.BigDecimal.valueOf(60), java.math.BigDecimal.valueOf(30),
                java.math.BigDecimal.valueOf(10)), arr(sub(s, "params"), "nudgeWindows"));
        assertEquals("21", sub(s, "params").get("graceDays").toString());
        assertEquals("PHP", sub(s, "params").get("currency"));
        assertEquals(400, call("PUT", "/api/params", "{\"nudgeWindows\":\"soon\"}").statusCode());
        assertEquals(400, call("PUT", "/api/params", "{\"graceDays\":400}").statusCode());
    }

    @Test
    void renewingLeavesTheOldPositionVisible() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        Map<String, Object> fresh = json(call("POST", "/api/renew?id=C1", """
                {"signedOn":"2026-12-15","startDate":"2026-09-01","planLabel":"Quarterly",
                 "intervalMonths":3,"termMonths":12,"value":"26000"}"""));
        assertEquals("C2", fresh.get("id"));
        assertEquals("C1", fresh.get("renewalOf"));
        Map<String, Object> old = json(call("GET", "/api/contract?id=C1", null));
        assertEquals("C2", old.get("renewedBy"));
        assertEquals("RENEWED", old.get("state"));
        assertEquals("2026-08-31", old.get("closedOn"));
        // Four promised, none delivered, one never fell due: still four short, still shown.
        assertEquals("4", sub(old, "delivery").get("obligation").toString());
        assertEquals("1", sub(old, "delivery").get("cutShort").toString());
        assertEquals("4", sub(old, "delivery").get("shortfall").toString());

        // The renewal's own page must carry what the contract it replaces failed to deliver,
        // so a renewal never reads as a clean slate when the customer is still owed visits.
        Map<String, Object> pre = sub(fresh, "predecessor");
        assertEquals("C1", pre.get("id"));
        assertEquals(true, pre.get("found"));
        assertEquals("0 of 4 visits delivered", pre.get("headline"));
        assertEquals("4", pre.get("shortfall").toString());
        assertEquals("\u20b924000.00", sub(pre, "shortfallValue").get("text"));
        assertFalse(json(call("GET", "/api/contract?id=C1", null)).containsKey("predecessor"));
    }

    @Test
    void crossOriginWritesAreRefused() throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/api/contract"))
                .header("Origin", "https://evil.example")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(CONTRACT))
                .build();
        assertEquals(403, client.send(req, HttpResponse.BodyHandlers.ofString()).statusCode());
    }

    @Test
    void aContractWithNothingLoggedIsListedAsSuch() throws Exception {
        call("POST", "/api/contract", CONTRACT);
        Map<String, Object> s = json(call("GET", "/api/state", null));
        assertEquals(1, arr(s, "nothingRecorded").size());
        Map<String, Object> q = (Map<String, Object>) arr(s, "nothingRecorded").get(0);
        assertEquals("C1", q.get("id"));
        assertEquals("4", q.get("dueSoFar").toString());
        call("POST", "/api/visit?id=C1",
                "{\"slot\":1,\"outcome\":\"DELIVERED\",\"visitDate\":\"2026-01-06\",\"technician\":\"Ravi\"}");
        assertEquals(0, arr(json(call("GET", "/api/state", null)), "nothingRecorded").size());
    }
}
