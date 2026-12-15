package openmsme.amc.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import openmsme.amc.domain.Contract;
import openmsme.amc.domain.Currency;
import openmsme.amc.domain.Delivery;
import openmsme.amc.domain.Money;
import openmsme.amc.domain.Nudge;
import openmsme.amc.domain.Params;
import openmsme.amc.domain.Pipeline;
import openmsme.amc.domain.Plan;
import openmsme.amc.domain.Registry;
import openmsme.amc.domain.Signing;
import openmsme.amc.domain.VisitEntry;

/**
 * The local web interface and its JSON API, on the JDK's built-in HTTP server.
 * Same-origin only: the interface is served from the jar's resources and talks
 * to /api on the same loopback address. No outbound request of any kind — the
 * WhatsApp and SMS links are printed in the page for a person to tap.
 */
final class Server {

    private static final int MAX_BODY = 1 << 20;

    private final Store store;
    private final Clock clock;
    private final HttpServer http;

    Server(Store store, Clock clock, InetSocketAddress addr) throws IOException {
        this.store = store;
        this.clock = clock;
        this.http = HttpServer.create(addr, 0);
        http.createContext("/api/", this::api);
        http.createContext("/", this::asset);
    }

    void start() {
        http.start();
    }

    void stop() {
        http.stop(0);
    }

    InetSocketAddress address() {
        return http.getAddress();
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private Instant now() {
        return clock.instant();
    }

    private ZoneId zone() {
        return clock.getZone();
    }

    // ---------- static files ----------

    private static final Map<String, String> TYPES = Map.of(
            "html", "text/html; charset=utf-8", "css", "text/css; charset=utf-8",
            "js", "text/javascript; charset=utf-8", "svg", "image/svg+xml");

    private void asset(HttpExchange ex) throws IOException {
        try (ex) {
            if (!"GET".equals(ex.getRequestMethod()) && !"HEAD".equals(ex.getRequestMethod())) {
                send(ex, 405, "text/plain; charset=utf-8", "method not allowed");
                return;
            }
            String p = ex.getRequestURI().getPath();
            if (p.equals("/")) {
                p = "/index.html";
            }
            // Only plain names under web/ are served; nothing with .. or a backslash.
            if (p.contains("..") || p.contains("\\") || !p.matches("/[A-Za-z0-9_./-]+")) {
                send(ex, 404, "text/plain; charset=utf-8", "not found");
                return;
            }
            String ext = p.substring(p.lastIndexOf('.') + 1);
            String type = TYPES.get(ext);
            try (InputStream in = Server.class.getResourceAsStream("/web" + p)) {
                if (in == null || type == null) {
                    send(ex, 404, "text/plain; charset=utf-8", "not found");
                    return;
                }
                send(ex, 200, type, in.readAllBytes());
            }
        }
    }

    // ---------- API ----------

    private void api(HttpExchange ex) throws IOException {
        try (ex) {
            String method = ex.getRequestMethod();
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            try {
                if (!"GET".equals(method) && !sameOrigin(ex)) {
                    sendError(ex, 403, "cross-origin request refused");
                    return;
                }
                route(ex, method, path, q);
            } catch (IllegalArgumentException e) {
                sendError(ex, 400, e.getMessage());
            } catch (IllegalStateException e) {
                sendError(ex, 409, e.getMessage());
            }
        }
    }

    private void route(HttpExchange ex, String method, String path, Map<String, String> q) throws IOException {
        String key = method + " " + path;
        switch (key) {
            case "GET /api/state" -> sendJson(ex, 200, state());
            case "GET /api/contract" -> sendJson(ex, 200, view(id(q)));
            case "POST /api/contract" -> {
                Map<String, Object> b = body(ex);
                String id = store.write(r -> r.create(Codec.str(b, "customer"), Codec.str(b, "phone"),
                        Codec.str(b, "site"), Codec.str(b, "assetKind"), Codec.str(b, "assetTag"),
                        Codec.str(b, "notes"), signingFrom(b, r.params())).id());
                sendJson(ex, 200, view(id));
            }
            case "PUT /api/contract" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                store.update(r -> r.updateCustomer(id, Codec.str(b, "customer"), Codec.str(b, "phone"),
                        Codec.str(b, "site"), Codec.str(b, "assetKind"), Codec.str(b, "assetTag"),
                        Codec.str(b, "notes")));
                sendJson(ex, 200, view(id));
            }
            case "PUT /api/plan" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                store.update(r -> r.correctPlan(id, Codec.date(b, "startDate"), planFrom(b),
                        moneyFrom(b, r.params().currency())));
                sendJson(ex, 200, view(id));
            }
            case "POST /api/visit" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                // recordedAt comes from the clock, never from the request: nothing can be back-dated.
                store.update(r -> r.record(id, Codec.integer(b, "slot", 0),
                        VisitEntry.Outcome.parse(Codec.str(b, "outcome")), Codec.date(b, "visitDate"),
                        Codec.str(b, "technician"), Codec.str(b, "note"), Codec.integer(b, "supersedes", 0),
                        now(), today()));
                sendJson(ex, 200, view(id));
            }
            case "POST /api/nudge" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                store.update(r -> r.prepareNudge(id, Codec.integer(b, "window", 0),
                        Nudge.Channel.parse(Codec.str(b, "channel")), today(), now()));
                sendJson(ex, 200, view(id));
            }
            case "POST /api/nudge/sent" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                store.update(r -> r.confirmNudgeSent(id, Codec.integer(b, "seq", 0), now()));
                sendJson(ex, 200, view(id));
            }
            case "POST /api/close" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                store.update(r -> r.close(id, Codec.date(b, "date"), Codec.str(b, "reason")));
                sendJson(ex, 200, view(id));
            }
            case "POST /api/renew" -> {
                Map<String, Object> b = body(ex);
                String id = id(q);
                String fresh = store.write(r -> r.renew(id, signingFrom(b, r.params()), today()).id());
                sendJson(ex, 200, view(fresh));
            }
            case "GET /api/pipeline" -> sendJson(ex, 200, pipeline());
            case "GET /api/calendar" -> sendJson(ex, 200, calendar(q));
            case "PUT /api/params" -> {
                Map<String, Object> b = body(ex);
                store.update(r -> {
                    Params p = r.params();
                    if (b.containsKey("nudgeWindows")) {
                        p.setNudgeWindows(Params.parseWindows(Codec.str(b, "nudgeWindows")));
                    }
                    if (b.containsKey("graceDays")) {
                        p.setGraceDays(Codec.integer(b, "graceDays", Params.DEFAULT_GRACE_DAYS));
                    }
                    if (b.containsKey("currency")) {
                        p.setCurrency(Currency.parse(Codec.str(b, "currency")));
                    }
                    if (b.containsKey("firmName")) {
                        p.setFirmName(Codec.str(b, "firmName"));
                    }
                });
                sendJson(ex, 200, state());
            }
            case "GET /api/proof.csv" -> {
                String id = id(q);
                String csv = store.read(r -> proofCsv(r.get(id), r));
                // Only the contract id in the filename: no customer name, no phone number, no address.
                ex.getResponseHeaders().set("Content-Disposition",
                        "attachment; filename=\"amc-visits-" + id.replaceAll("[^A-Za-z0-9]", "") + ".csv\"");
                send(ex, 200, "text/csv; charset=utf-8", csv);
            }
            default -> sendError(ex, 404, "no such endpoint: " + key);
        }
    }

    private static String id(Map<String, String> q) {
        String id = q.getOrDefault("id", "").strip();
        if (id.isEmpty()) {
            throw new IllegalArgumentException("which contract? pass ?id=C1");
        }
        return id;
    }

    private static Plan planFrom(Map<String, Object> b) {
        return new Plan(Codec.str(b, "planLabel"), Codec.integer(b, "intervalMonths", 0),
                Codec.integer(b, "termMonths", 0));
    }

    private static Money moneyFrom(Map<String, Object> b, Currency fallback) {
        Currency c = b.containsKey("currency") && !Codec.str(b, "currency").isBlank()
                ? Currency.parse(Codec.str(b, "currency")) : fallback;
        return Money.parse(Codec.str(b, "value"), c);
    }

    private static Signing signingFrom(Map<String, Object> b, Params params) {
        return new Signing(Codec.date(b, "signedOn"), Codec.date(b, "startDate"), planFrom(b),
                moneyFrom(b, params.currency()));
    }

    // ---------- views ----------

    private Map<String, Object> state() {
        LocalDate today = today();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("today", today.toString());
        m.put("dataFile", store.path().toString());
        return store.read(r -> {
            Params p = r.params();
            m.put("params", Codec.params(p));
            m.put("graceDaysDefault", Params.DEFAULT_GRACE_DAYS);
            m.put("windowsDefault", new ArrayList<Object>(Params.DEFAULT_WINDOWS));
            List<Object> list = new ArrayList<>();
            for (Contract c : r.contracts()) {
                Delivery d = c.delivery(today, p.graceDays());
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("id", c.id());
                cm.put("customer", c.customerName());
                cm.put("asset", c.assetDescription());
                cm.put("site", c.site());
                cm.put("startDate", c.startDate().toString());
                cm.put("endOfCover", c.endOfCover().toString());
                cm.put("daysToExpiry", c.daysToExpiry(today));
                cm.put("cadence", c.plan().cadence());
                cm.put("state", c.state(today, p).name());
                cm.put("stateLabel", c.state(today, p).label());
                cm.put("renewalOf", c.renewalOf());
                cm.put("renewedBy", c.renewedBy());
                cm.put("value", Codec.money(c.value()));
                cm.put("delivery", Codec.delivery(d));
                cm.put("logLines", c.log().size());
                list.add(cm);
            }
            m.put("contracts", list);
            List<Object> quiet = new ArrayList<>();
            for (Contract c : r.nothingRecorded(today)) {
                Map<String, Object> cm = new LinkedHashMap<>();
                cm.put("id", c.id());
                cm.put("customer", c.customerName());
                cm.put("asset", c.assetDescription());
                cm.put("dueSoFar", c.schedule(today, p.graceDays()).dueSoFar(today));
                quiet.add(cm);
            }
            m.put("nothingRecorded", quiet);
            return m;
        });
    }

    private Map<String, Object> view(String id) {
        LocalDate today = today();
        return store.read(r -> Codec.view(r.get(id), r, today, zone()));
    }

    private Map<String, Object> pipeline() {
        LocalDate today = today();
        return store.read(r -> {
            List<Pipeline.Position> positions = r.pipeline(today, zone());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("today", today.toString());
            m.put("count", positions.size());
            m.put("value", Codec.money(Pipeline.value(positions, r.params().currency())));
            m.put("shortfallValue", Codec.money(Pipeline.shortfallValue(positions, r.params().currency())));
            List<Object> list = new ArrayList<>();
            for (Pipeline.Position p : positions) {
                list.add(Codec.position(p));
            }
            m.put("positions", list);
            return m;
        });
    }

    private Map<String, Object> calendar(Map<String, String> q) {
        LocalDate today = today();
        LocalDate from = q.containsKey("from") ? LocalDate.parse(q.get("from")) : today.withDayOfMonth(1);
        LocalDate to = q.containsKey("to") ? LocalDate.parse(q.get("to"))
                : from.plusMonths(1).minusDays(1);
        return store.read(r -> Codec.calendar(r.calendar(from, to, today)));
    }

    /**
     * The proof an operator hands a customer: every promised visit, its due
     * date, its status, and the log line behind it — including the lines a
     * correction superseded, so nothing looks tidier than it is.
     */
    private String proofCsv(Contract c, Registry r) {
        LocalDate today = today();
        Delivery d = c.delivery(today, r.params().graceDays());
        StringBuilder b = new StringBuilder();
        b.append("contract,").append(csv(c.id())).append('\n');
        b.append("asset,").append(csv(c.assetDescription())).append('\n');
        b.append("cover,").append(c.startDate()).append(" to ").append(c.endOfCover()).append('\n');
        b.append("plan,").append(csv(c.plan().cadence())).append('\n');
        b.append("promised at signing,").append(d.promisedAtSigning()).append('\n');
        b.append("obligation,").append(d.obligation()).append('\n');
        b.append("delivered,").append(d.delivered()).append('\n');
        b.append("missed,").append(d.missed()).append('\n');
        b.append("nothing recorded,").append(d.notRecorded()).append('\n');
        b.append("due now not yet recorded,").append(d.open()).append('\n');
        b.append("not yet due,").append(d.pending()).append('\n');
        b.append("never fell due (closed early),").append(d.cutShort()).append('\n');
        b.append("shortfall,").append(d.shortfall()).append('\n');
        b.append("value behind the shortfall,").append(csv(d.shortfallValue().major())).append(',')
                .append(d.shortfallValue().currency()).append('\n');
        b.append('\n');
        b.append("visit,due date,status,asserted visit date,technician,recorded at,log line,note\n");
        for (var s : c.schedule(today, r.params().graceDays()).slots()) {
            VisitEntry e = s.entry();
            b.append(s.index()).append(',').append(s.dueDate()).append(',').append(csv(s.status().label())).append(',')
                    .append(e == null ? "" : e.visitDate().toString()).append(',')
                    .append(e == null ? "" : csv(e.technician())).append(',')
                    .append(e == null ? "" : e.recordedAt().toString()).append(',')
                    .append(e == null ? "" : String.valueOf(e.seq())).append(',')
                    .append(e == null ? "" : csv(e.note())).append('\n');
        }
        b.append('\n');
        b.append("log line,recorded at,visit,outcome,asserted visit date,technician,note,supersedes,superseded by a later line\n");
        for (VisitEntry e : c.log()) {
            b.append(e.seq()).append(',').append(e.recordedAt()).append(',').append(e.slot()).append(',')
                    .append(e.outcome().name()).append(',').append(e.visitDate()).append(',')
                    .append(csv(e.technician())).append(',').append(csv(e.note())).append(',')
                    .append(e.supersedes() == 0 ? "" : String.valueOf(e.supersedes())).append(',')
                    .append(c.superseded(e) ? "yes" : "no").append('\n');
        }
        return b.toString();
    }

    /** A leading =, + or @ is prefixed with ' so a spreadsheet shows it instead of running it. */
    private static String csv(String s) {
        String v = s == null ? "" : s;
        if (!v.isEmpty() && "=+-@\t\r".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        return "\"" + v.replace("\"", "\"\"") + "\"";
    }

    // A page on another site could otherwise POST to this loopback port from the owner's browser.
    private static boolean sameOrigin(HttpExchange ex) {
        String origin = ex.getRequestHeaders().getFirst("Origin");
        String host = ex.getRequestHeaders().getFirst("Host");
        if (origin == null) {
            return true;
        }
        return host != null && (origin.equals("http://" + host) || origin.equals("https://" + host));
    }

    private static Map<String, Object> body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY) {
                    throw new IllegalArgumentException("request body too large");
                }
            }
            String s = out.toString(StandardCharsets.UTF_8);
            return s.isBlank() ? new HashMap<>() : Json.parseObject(s);
        }
    }

    static Map<String, String> query(String raw) {
        Map<String, String> q = new HashMap<>();
        if (raw == null || raw.isEmpty()) {
            return q;
        }
        for (String part : raw.split("&")) {
            int eq = part.indexOf('=');
            String k = eq < 0 ? part : part.substring(0, eq);
            String v = eq < 0 ? "" : part.substring(eq + 1);
            q.put(URLDecoder.decode(k, StandardCharsets.UTF_8), URLDecoder.decode(v, StandardCharsets.UTF_8));
        }
        return q;
    }

    private static void sendJson(HttpExchange ex, int status, Object body) throws IOException {
        send(ex, status, "application/json; charset=utf-8", Json.write(body));
    }

    private static void sendError(HttpExchange ex, int status, String message) throws IOException {
        sendJson(ex, status, Map.of("error", message == null ? "error" : message));
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        send(ex, status, type, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int status, String type, byte[] body) throws IOException {
        var h = ex.getResponseHeaders();
        h.set("Content-Type", type);
        h.set("X-Content-Type-Options", "nosniff");
        h.set("Referrer-Policy", "no-referrer");
        h.set("Cache-Control", "no-store");
        h.set("X-Frame-Options", "DENY");
        boolean head = "HEAD".equals(ex.getRequestMethod());
        ex.sendResponseHeaders(status, head ? -1 : body.length);
        if (!head) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
