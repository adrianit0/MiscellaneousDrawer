package dev.cajonsastre.apps.worklog;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.catalog.AppCatalog;
import dev.cajonsastre.catalog.AppPaths;
import dev.cajonsastre.catalog.AppRegistry;
import dev.cajonsastre.http.LocalSecurity;
import dev.cajonsastre.platform.NotificationKind;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Registrar trabajo» por su API, con el servidor real (RT-01 a RT-24, P-34). No contacta con Jira: la extensión es un
 * cliente HTTP de la prueba. Datos inventados (S-31).
 */
class WorklogAppTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/apps/worklog";
    private static final String SITE = "https://example-site.atlassian.net";
    private static final ZoneId ZONE = ZoneOffset.UTC;
    /** Domingo 29/11/2026 a mediodía. */
    private static final Instant NOW = Instant.parse("2026-11-29T12:00:00Z");

    /** Un reloj que se mueve a mano (RT-14). */
    static final class MovingClock extends Clock {
        volatile Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    record Sent(String title, String text, NotificationKind kind) {
    }

    @TempDir
    Path dir;
    final MovingClock clock = new MovingClock();
    final List<Sent> sent = new CopyOnWriteArrayList<>();
    final HttpClient client = HttpClient.newHttpClient();
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        startWith(Duration.ofMillis(300));
    }

    private void startWith(Duration longPoll) {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new WorklogApp(ZONE, longPoll))), paths, clock,
                manifest -> (title, text, kind, path) -> sent.add(new Sent(title, text, kind)));
        api = TestApi.start(List.of(registry));
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
    }

    private void restart() {
        stop();
        startWith(Duration.ofMillis(300));
    }

    // --- Ayudas ---

    private Path configFile() {
        return dir.resolve("config/apps/worklog/config.json");
    }

    private String key() throws IOException {
        return JSON.readTree(configFile().toFile()).get("extensionKey").asText();
    }

    private void site() {
        HttpResponse<String> r = api.put(BASE + "/config", JSON.createObjectNode().put("siteUrl", SITE + "/").toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private static ObjectNode entry(String ticket, String time, String date, String comment) {
        ObjectNode n = JSON.createObjectNode().put("ticket", ticket).put("timeSpent", time).put("date", date);
        return comment == null ? n : n.put("comment", comment);
    }

    private JsonNode create(ObjectNode body) {
        HttpResponse<String> r = api.post(BASE + "/entries", body.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r);
    }

    private static void assertError(HttpResponse<String> r, int status, String code) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(TestApi.json(r).get("code").asText()).isEqualTo(code);
    }

    private void assertInvalid(ObjectNode body, String field) {
        HttpResponse<String> r = api.post(BASE + "/entries", body.toString());
        assertError(r, 400, "invalid_entry");
        assertThat(TestApi.json(r).at("/details/field").asText()).as(body.toString()).isEqualTo(field);
    }

    private List<JsonNode> entries() {
        List<JsonNode> out = new ArrayList<>();
        TestApi.json(api.get(BASE + "/entries")).get("entries").forEach(out::add);
        return out;
    }

    private HttpResponse<String> external(String method, String path, String body, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + BASE + "/external" + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(b::header);
        try {
            return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private Map<String, String> extension() throws IOException {
        Map<String, String> h = new LinkedHashMap<>();
        h.put(LocalSecurity.KEY_HEADER, key());
        h.put("Origin", WorklogApp.EXTENSION_ORIGIN);
        return h;
    }

    private JsonNode next() throws IOException {
        HttpResponse<String> r = external("GET", "/next", null, extension());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r).get("entry");
    }

    private HttpResponse<String> result(long id, String body) throws IOException {
        Map<String, String> h = extension();
        h.put("Content-Type", "application/json");
        return external("POST", "/entries/" + id + "/result", body, h);
    }

    private String status(long id) {
        return entries().stream().filter(e -> e.get("id").asLong() == id).findFirst().orElseThrow().get("status").asText();
    }

    // --- Configuración (RT-01 a RT-03) ---

    @Test
    void rt01_rt02_config_starts_without_site_and_with_a_private_key() throws IOException {
        JsonNode c = TestApi.json(api.get(BASE + "/config"));
        assertThat(c.get("siteUrl").isNull()).isTrue();
        assertThat(c.get("missing")).extracting(JsonNode::asText).containsExactly("siteUrl");
        assertThat(c.has("extensionKey")).isFalse();
        assertThat(key()).matches("[A-Za-z0-9_-]{43}");
        if (Files.getFileStore(configFile()).supportsFileAttributeView("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(configFile()))).isEqualTo("rw-------");
        }
    }

    @Test
    void rt02_saves_the_site_without_the_final_slash_and_keeps_the_key() throws IOException {
        String before = key();
        site();
        JsonNode c = TestApi.json(api.get(BASE + "/config"));
        assertThat(c.get("siteUrl").asText()).isEqualTo(SITE);
        assertThat(c.get("missing")).isEmpty();
        assertThat(key()).isEqualTo(before);
        assertThat(api.get(BASE + "/config").body()).doesNotContain(before);

        HttpResponse<String> r = api.put(BASE + "/config", JSON.createObjectNode().put("siteUrl", "https://example.com/x").toString());
        assertError(r, 400, "invalid_config");
        assertThat(TestApi.json(r).at("/details/field").asText()).isEqualTo("siteUrl");

        api.put(BASE + "/config", JSON.createObjectNode().putNull("siteUrl").toString());
        assertThat(TestApi.json(api.get(BASE + "/config")).get("siteUrl").isNull()).isTrue();
    }

    @Test
    void rt01_an_unreadable_config_starts_again_with_a_new_key() throws IOException {
        String before = key();
        Files.writeString(configFile(), "{no es json");
        restart();
        assertThat(key()).isNotEqualTo(before).matches("[A-Za-z0-9_-]{43}");
        assertThat(TestApi.json(api.get(BASE + "/config")).get("siteUrl").isNull()).isTrue();
    }

    @Test
    void rt03_a_new_key_invalidates_the_old_one() throws IOException {
        site();
        Map<String, String> old = extension();
        assertThat(external("GET", "/next", null, old).statusCode()).isEqualTo(200);
        assertThat(api.post(BASE + "/extension/key", "").statusCode()).isEqualTo(204);
        assertThat(external("GET", "/next", null, old).statusCode()).isEqualTo(403);
        assertThat(external("GET", "/next", null, extension()).statusCode()).isEqualTo(200);
    }

    // --- Registros (RT-10 a RT-13) ---

    @Test
    void rt10_creates_a_pending_entry_normalized() {
        site();
        JsonNode e = create(entry(" pa-7 ", "1h30m", "2026-11-29", "  Revisión del informe  "));
        assertThat(e.get("ticket").asText()).isEqualTo("PA-7");
        assertThat(e.get("timeSpent").asText()).isEqualTo("1h 30m");
        assertThat(e.get("date").asText()).isEqualTo("2026-11-29");
        assertThat(e.get("comment").asText()).isEqualTo("Revisión del informe");
        assertThat(e.get("status").asText()).isEqualTo("pending");
        assertThat(e.get("message").isNull()).isTrue();
        assertThat(create(entry("PA-8", "45m", "2026-11-28", "   ")).get("comment").isNull()).isTrue();
        assertThat(create(entry("PA-9", "1w 2d 3h 4m", "2026-11-28", null)).get("timeSpent").asText()).isEqualTo("1w 2d 3h 4m");
        assertThat(create(entry("PA-9", "0h 15m", "2026-11-28", null)).get("timeSpent").asText()).isEqualTo("0h 15m");
    }

    @Test
    void rt10_rejects_each_invalid_field() {
        site();
        assertInvalid(entry("PA7", "1h", "2026-11-29", null), "ticket");
        assertInvalid(entry("PA-07", "1h", "2026-11-29", null), "ticket");
        assertInvalid(JSON.createObjectNode().put("timeSpent", "1h").put("date", "2026-11-29"), "ticket");
        for (String time : List.of("", "1.5h", "90", "30m 1h", "1h 1h", "1000m", "01h", "0h 0m", "1 h", "1hour")) {
            assertInvalid(entry("PA-7", time, "2026-11-29", null), "timeSpent");
        }
        for (String date : List.of("2026-11-30", "2025-11-28", "2026-02-30", "29/11/2026", "")) {
            assertInvalid(entry("PA-7", "1h", date, null), "date");
        }
        assertThat(create(entry("PA-7", "1h", "2025-11-29", null)).get("date").asText()).isEqualTo("2025-11-29");
        assertInvalid(entry("PA-7", "1h", "2026-11-29", "x".repeat(2001)), "comment");
        assertThat(create(entry("PA-7", "1h", "2026-11-29", "x".repeat(2000))).get("comment").asText()).hasSize(2000);
        assertInvalid(JSON.createObjectNode().put("ticket", 7).put("timeSpent", "1h").put("date", "2026-11-29"), "ticket");
    }

    @Test
    void rt10_without_site_answers_409() {
        HttpResponse<String> r = api.post(BASE + "/entries", entry("PA-7", "1h", "2026-11-29", null).toString());
        assertError(r, 409, "not_configured");
        assertThat(TestApi.json(r).at("/details/missing/0").asText()).isEqualTo("siteUrl");
    }

    @Test
    void rt11_lists_the_newest_100_first() {
        site();
        for (int i = 1; i <= 102; i++) {
            create(entry("PA-" + i, "1h", "2026-11-29", null));
        }
        List<JsonNode> list = entries();
        assertThat(list).hasSize(100);
        assertThat(list.get(0).get("ticket").asText()).isEqualTo("PA-102");
        assertThat(list.get(99).get("ticket").asText()).isEqualTo("PA-3");
        assertThat(list.get(0).fieldNames()).toIterable().containsExactly("id", "batchId", "ticket", "timeSpent", "date", "comment",
                "status", "message", "createdAt", "updatedAt");
    }

    @Test
    void rt12_only_a_pending_entry_can_be_cancelled() throws IOException {
        site();
        long a = create(entry("PA-1", "1h", "2026-11-29", null)).get("id").asLong();
        long b = create(entry("PA-2", "1h", "2026-11-29", null)).get("id").asLong();
        assertThat(api.send("DELETE", BASE + "/entries/" + b, null).statusCode()).isEqualTo(204);
        assertThat(entries()).extracting(e -> e.get("id").asLong()).containsExactly(a);
        assertThat(next().get("id").asLong()).isEqualTo(a);
        assertError(api.send("DELETE", BASE + "/entries/" + a, null), 409, "entry_not_pending");
        assertError(api.send("DELETE", BASE + "/entries/999", null), 404, "not_found");
    }

    @Test
    void rt13_retry_only_for_failed_or_unknown() throws IOException {
        site();
        long id = create(entry("PA-1", "1h", "2026-11-29", null)).get("id").asLong();
        assertError(api.post(BASE + "/entries/" + id + "/retry", ""), 409, "entry_not_retryable");
        next();
        assertThat(result(id, "{\"ok\": false, \"message\": \"Error de Jira\"}").statusCode()).isEqualTo(204);
        JsonNode again = TestApi.json(api.post(BASE + "/entries/" + id + "/retry", ""));
        assertThat(again.get("status").asText()).isEqualTo("pending");
        assertThat(again.get("message").isNull()).isTrue();
        assertThat(next().get("id").asLong()).isEqualTo(id);
        result(id, "{\"ok\": true}");
        assertError(api.post(BASE + "/entries/" + id + "/retry", ""), 409, "entry_not_retryable");
        assertError(api.post(BASE + "/entries/999/retry", ""), 404, "not_found");
    }

    // --- Lotes (RT-17 a RT-19, RT-25) ---

    private HttpResponse<String> postBatch(String text) {
        return api.post(BASE + "/batches", JSON.createObjectNode().put("text", text).toString());
    }

    private JsonNode batch(String text) {
        HttpResponse<String> r = postBatch(text);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r);
    }

    private static final String EXAMPLE = String.join("\n",
            "# Semana 45",
            "AT-1 1h 03/nov/26 Comentario de pruebas",
            "",
            "   ",
            "  at-2 2h 30m 04/NOV/26  ",
            "AT-3 45m 1/dic/25 Con 2h y 05/nov/26 dentro");

    @Test
    void rt17_creates_the_entries_of_a_batch_in_order_ignoring_blanks_and_comments() {
        site();
        JsonNode b = batch(EXAMPLE);
        long id = b.get("batchId").asLong();
        List<JsonNode> list = new ArrayList<>();
        b.get("entries").forEach(list::add);
        assertThat(list).extracting(e -> e.get("ticket").asText()).containsExactly("AT-1", "AT-2", "AT-3");
        assertThat(list).extracting(e -> e.get("timeSpent").asText()).containsExactly("1h", "2h 30m", "45m");
        assertThat(list).extracting(e -> e.get("date").asText()).containsExactly("2026-11-03", "2026-11-04", "2025-12-01");
        assertThat(list).extracting(e -> e.get("comment").isNull() ? null : e.get("comment").asText())
                .containsExactly("Comentario de pruebas", null, "Con 2h y 05/nov/26 dentro");
        assertThat(list).allSatisfy(e -> {
            assertThat(e.get("status").asText()).isEqualTo("pending");
            assertThat(e.get("batchId").asLong()).isEqualTo(id);
        });
        assertThat(entries()).hasSize(3);
        assertThat(create(entry("PA-9", "1h", "2026-11-29", null)).get("batchId").isNull()).isTrue();
    }

    @Test
    void rt17_a_wrong_line_creates_nothing_and_every_error_says_its_line() {
        site();
        HttpResponse<String> r = postBatch(String.join("\n",
                "AT-1 1h 03/nov/26",
                "AT-01 1h 03/nov/26",
                "# AT-02 mal pero comentado",
                "AT-3 1,5h 03/nov/26",
                "AT-4 1h 03/xyz/26",
                "AT-5 1h 30/nov/26",
                "AT-6 1h",
                "AT-7 1h 31/sep/26"));
        assertError(r, 400, "invalid_batch");
        JsonNode lines = TestApi.json(r).at("/details/lines");
        assertThat(lines).extracting(l -> l.get("line").asInt()).containsExactly(2, 4, 5, 6, 7, 8);
        assertThat(lines.get(0).get("message").asText()).isEqualTo("«Ticket» debe ser una clave de Jira, como ABC-123");
        assertThat(lines.get(1).get("message").asText()).startsWith("«Tiempo»");
        assertThat(lines.get(2).get("message").asText()).startsWith("«Fecha»");
        assertThat(lines.get(3).get("message").asText()).startsWith("«Fecha»");
        assertThat(lines.get(4).get("message").asText()).startsWith("La línea debe ser");
        assertThat(lines.get(5).get("message").asText()).startsWith("«Fecha»");
        assertThat(TestApi.json(r).get("message").asText()).isEqualTo("Hay 6 líneas con errores");
        assertThat(entries()).isEmpty();
    }

    @Test
    void rt17_rejects_an_empty_or_too_big_batch_and_needs_the_site() {
        assertError(postBatch("AT-1 1h 03/nov/26"), 409, "not_configured");
        site();
        assertError(postBatch("\n# solo comentarios\n"), 400, "invalid_batch");
        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= 101; i++) {
            many.append("AT-").append(i).append(" 1h 03/nov/26\n");
        }
        assertError(postBatch(many.toString()), 400, "invalid_batch");
        assertError(api.post(BASE + "/batches", "{\"text\": 7}"), 400, "invalid_batch");
        assertThat(entries()).isEmpty();
    }

    @Test
    void rt25_rt19_a_batch_goes_one_at_a_time_in_order_an_error_does_not_stop_it_and_notifies_once() throws IOException {
        site();
        JsonNode b = batch(EXAMPLE);
        long[] ids = new long[3];
        for (int i = 0; i < 3; i++) {
            ids[i] = b.get("entries").get(i).get("id").asLong();
        }
        assertThat(next().get("id").asLong()).isEqualTo(ids[0]);
        assertThat(next().isNull()).isTrue();
        result(ids[0], "{\"ok\": false, \"message\": \"Error de Jira\"}");
        assertThat(next().get("id").asLong()).isEqualTo(ids[1]);
        result(ids[1], "{\"ok\": true}");
        assertThat(sent).isEmpty();
        assertThat(next().get("id").asLong()).isEqualTo(ids[2]);
        result(ids[2], "{\"ok\": true}");
        assertThat(sent).containsExactly(new Sent("Lote " + b.get("batchId").asLong() + " terminado",
                "2 registrados, 1 con error", NotificationKind.ERROR));
        // Volver a intentar uno no notifica el lote otra vez.
        api.post(BASE + "/entries/" + ids[0] + "/retry", "");
        next();
        result(ids[0], "{\"ok\": true}");
        assertThat(sent).hasSize(1);
    }

    @Test
    void rt19_a_batch_all_registered_is_a_success() throws IOException {
        site();
        JsonNode b = batch("AT-1 1h 03/nov/26\nAT-2 1h 04/nov/26");
        for (int i = 0; i < 2; i++) {
            result(next().get("id").asLong(), "{\"ok\": true}");
        }
        assertThat(sent).containsExactly(new Sent("Lote " + b.get("batchId").asLong() + " terminado", "2 registrados",
                NotificationKind.SUCCESS));
    }

    @Test
    void rt18_stopping_cancels_the_waiting_ones_and_lets_the_running_one_finish() throws IOException {
        site();
        long batchId = batch(EXAMPLE).get("batchId").asLong();
        long first = next().get("id").asLong();
        JsonNode stopped = TestApi.json(api.post(BASE + "/batches/" + batchId + "/stop", ""));
        assertThat(stopped.get("cancelled").asInt()).isEqualTo(2);
        assertThat(entries()).extracting(e -> e.get("status").asText()).containsExactly("cancelled", "cancelled", "running");
        assertThat(entries().get(0).get("message").asText()).isEqualTo("Lote parado");
        assertThat(sent).isEmpty();
        assertThat(next().isNull()).isTrue();
        result(first, "{\"ok\": true}");
        assertThat(sent).containsExactly(new Sent("Lote " + batchId + " terminado", "1 registrados, 2 cancelados",
                NotificationKind.ERROR));
        assertThat(TestApi.json(api.post(BASE + "/batches/" + batchId + "/stop", "")).get("cancelled").asInt()).isZero();
        assertThat(sent).hasSize(1);
        assertError(api.post(BASE + "/entries/" + entries().get(0).get("id").asLong() + "/retry", ""), 409,
                "entry_not_retryable");
        assertError(api.post(BASE + "/batches/999/stop", ""), 404, "not_found");
    }

    @Test
    void rt19_stopping_a_batch_with_nothing_running_notifies_at_once_and_unknown_counts() throws IOException {
        site();
        long batchId = batch("AT-1 1h 03/nov/26\nAT-2 1h 04/nov/26").get("batchId").asLong();
        next();
        clock.now = NOW.plusSeconds(120);
        api.post(BASE + "/batches/" + batchId + "/stop", "");
        assertThat(sent).containsExactly(new Sent("Lote " + batchId + " terminado", "1 desconocidos, 1 cancelados",
                NotificationKind.ERROR));
    }

    // --- La extensión (RT-14, RT-15, RT-20 a RT-23) ---

    @Test
    void rt21_gives_the_oldest_pending_one_at_a_time_with_its_url() throws IOException {
        site();
        long a = create(entry("PA-1", "1h 30m", "2026-11-28", "Notas")).get("id").asLong();
        long b = create(entry("PA-2", "2h", "2026-11-29", null)).get("id").asLong();
        JsonNode first = next();
        assertThat(first.get("id").asLong()).isEqualTo(a);
        assertThat(first.get("ticket").asText()).isEqualTo("PA-1");
        assertThat(first.get("timeSpent").asText()).isEqualTo("1h 30m");
        assertThat(first.get("date").asText()).isEqualTo("2026-11-28");
        assertThat(first.get("comment").asText()).isEqualTo("Notas");
        assertThat(first.get("url").asText()).isEqualTo(SITE + "/browse/PA-1");
        assertThat(status(a)).isEqualTo("running");
        // Mientras uno está en marcha, no da otro.
        assertThat(next().isNull()).isTrue();
        assertThat(status(b)).isEqualTo("pending");
        result(a, "{\"ok\": true}");
        assertThat(next().get("id").asLong()).isEqualTo(b);
    }

    @Test
    void rt21_waits_for_a_new_entry_and_answers_null_without_one() throws Exception {
        site();
        assertThat(next().isNull()).isTrue();
        restartWithLongPoll(Duration.ofSeconds(10));
        Map<String, String> h = extension();
        CompletableFuture<HttpResponse<String>> waiting = CompletableFuture.supplyAsync(() -> external("GET", "/next", null, h));
        Thread.sleep(300);
        assertThat(waiting).isNotDone();
        long id = create(entry("PA-3", "1h", "2026-11-29", null)).get("id").asLong();
        HttpResponse<String> r = waiting.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(TestApi.json(r).at("/entry/id").asLong()).isEqualTo(id);
    }

    private void restartWithLongPoll(Duration wait) {
        stop();
        startWith(wait);
    }

    @Test
    void rt21_without_site_gives_nothing() throws IOException {
        site();
        create(entry("PA-1", "1h", "2026-11-29", null));
        api.put(BASE + "/config", "{\"siteUrl\": null}");
        assertThat(next().isNull()).isTrue();
    }

    @Test
    void rt22_rt15_results_change_the_state_and_notify() throws IOException {
        site();
        long ok = create(entry("PA-1", "1h 30m", "2026-11-28", "Comentario privado")).get("id").asLong();
        long ko = create(entry("PA-2", "2h", "2026-11-29", null)).get("id").asLong();
        next();
        assertThat(result(ok, "{\"ok\": true}").statusCode()).isEqualTo(204);
        assertThat(status(ok)).isEqualTo("done");
        next();
        assertThat(result(ko, "{\"ok\": false, \"message\": \"No se encontró «Save» en la página de Jira\"}").statusCode())
                .isEqualTo(204);
        JsonNode failed = entries().get(0);
        assertThat(failed.get("status").asText()).isEqualTo("failed");
        assertThat(failed.get("message").asText()).isEqualTo("No se encontró «Save» en la página de Jira");
        assertThat(sent).containsExactly(
                new Sent("Trabajo registrado en PA-1", "1h 30m el 28/11/2026", NotificationKind.SUCCESS),
                new Sent("No se pudo registrar el trabajo en PA-2", "No se encontró «Save» en la página de Jira",
                        NotificationKind.ERROR));
        assertThat(sent).noneMatch(s -> s.text().contains("privado"));
    }

    @Test
    void rt22_rejects_results_for_entries_not_running_and_invalid_bodies() throws IOException {
        site();
        long id = create(entry("PA-1", "1h", "2026-11-29", null)).get("id").asLong();
        assertError(result(id, "{\"ok\": true}"), 409, "entry_not_running");
        next();
        assertError(result(id, "{\"ok\": \"sí\"}"), 400, "invalid_result");
        assertError(result(id, "{\"ok\": false}"), 400, "invalid_result");
        assertError(result(id, "{\"ok\": false, \"message\": \"" + "x".repeat(301) + "\"}"), 400, "invalid_result");
        assertError(result(999, "{\"ok\": true}"), 404, "not_found");
        assertThat(status(id)).isEqualTo("running");
    }

    @Test
    void rt14_a_running_entry_without_result_becomes_unknown_and_is_never_retried_alone() throws IOException {
        site();
        long id = create(entry("PA-1", "1h", "2026-11-29", null)).get("id").asLong();
        next();
        clock.now = NOW.plusSeconds(119);
        assertThat(status(id)).isEqualTo("running");
        clock.now = NOW.plusSeconds(120);
        JsonNode e = entries().get(0);
        assertThat(e.get("status").asText()).isEqualTo("unknown");
        assertThat(e.get("message").asText()).isEqualTo(Entries.TIMEOUT_MESSAGE);
        assertThat(sent).containsExactly(new Sent("No se sabe si se registró el trabajo en PA-1", Entries.TIMEOUT_MESSAGE,
                NotificationKind.ERROR));
        assertThat(next().isNull()).isTrue();
        // RT-22: el resultado tardío dice lo que pasó.
        assertThat(result(id, "{\"ok\": true}").statusCode()).isEqualTo(204);
        assertThat(status(id)).isEqualTo("done");
    }

    @Test
    void rt20_p34_the_extension_routes_need_its_key_and_origin_and_the_token_is_not_enough() throws IOException {
        site();
        assertThat(external("GET", "/next", null, Map.of()).statusCode()).isEqualTo(403);
        assertThat(external("GET", "/next", null, Map.of(LocalSecurity.TOKEN_HEADER, TestApi.TOKEN)).statusCode())
                .isEqualTo(403);
        assertThat(external("GET", "/next", null, Map.of(LocalSecurity.KEY_HEADER, key(), "Origin",
                "chrome-extension://abcdefghijklmnopabcdefghijklmnop")).statusCode()).isEqualTo(403);
        assertThat(external("GET", "/next", null, Map.of(LocalSecurity.KEY_HEADER, key())).statusCode()).isEqualTo(200);
        // La clave no sirve para las rutas de la interfaz.
        HttpRequest r = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + api.port() + BASE + "/entries"))
                .header(LocalSecurity.KEY_HEADER, key()).GET().build();
        try {
            assertThat(client.send(r, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(403);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void rt23_reports_whether_the_extension_called_in_the_last_minute() throws IOException {
        JsonNode never = TestApi.json(api.get(BASE + "/extension/status"));
        assertThat(never.get("lastSeen").isNull()).isTrue();
        assertThat(never.get("connected").asBoolean()).isFalse();
        next();
        JsonNode now = TestApi.json(api.get(BASE + "/extension/status"));
        assertThat(now.get("lastSeen").asText()).isEqualTo(NOW.toString());
        assertThat(now.get("connected").asBoolean()).isTrue();
        clock.now = NOW.plusSeconds(61);
        assertThat(TestApi.json(api.get(BASE + "/extension/status")).get("connected").asBoolean()).isFalse();
    }

    // --- El zip (RT-24, RT-30) ---

    @Test
    void rt24_the_package_has_the_extension_files_and_its_config() throws IOException {
        JsonNode p = TestApi.json(api.get(BASE + "/extension/package"));
        assertThat(p.get("filename").asText()).isEqualTo("cajonsastre-registrar-trabajo.zip");
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(p.get("content").asText())))) {
            for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                files.put(e.getName(), zip.readAllBytes());
            }
        }
        String folder = "cajonsastre-registrar-trabajo/";
        assertThat(files.keySet()).containsExactly(folder + "manifest.json", folder + "background.js", folder + "page.js",
                folder + "config.json");
        JsonNode config = JSON.readTree(files.get(folder + "config.json"));
        assertThat(config.get("server").asText()).isEqualTo("http://127.0.0.1:" + api.port());
        assertThat(config.get("key").asText()).isEqualTo(key());
        assertThat(files.get(folder + "page.js")).isEqualTo(ExtensionPackage.resource("page.js"));
    }

    @Test
    void rt20_rt30_the_manifest_key_gives_the_declared_origin_and_asks_only_for_its_permissions() throws Exception {
        JsonNode manifest = JSON.readTree(ExtensionPackage.resource("manifest.json"));
        assertThat(manifest.get("manifest_version").asInt()).isEqualTo(3);
        assertThat(manifest.get("name").asText()).isEqualTo("Cajón de sastre · Registrar trabajo");
        assertThat(manifest.get("permissions")).extracting(JsonNode::asText).containsExactly("alarms", "scripting");
        assertThat(manifest.get("host_permissions")).extracting(JsonNode::asText)
                .containsExactly("https://*.atlassian.net/*", "http://127.0.0.1/*");
        assertThat(manifest.has("options_page")).isFalse();
        // El identificador de Chrome: los 32 primeros dígitos hexadecimales del SHA-256 de la clave, de la a a la p.
        byte[] der = Base64.getDecoder().decode(manifest.get("key").asText());
        String hex = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(der)).substring(0, 32);
        StringBuilder id = new StringBuilder();
        for (char c : hex.toCharArray()) {
            id.append((char) ('a' + Character.digit(c, 16)));
        }
        assertThat("chrome-extension://" + id).isEqualTo(WorklogApp.EXTENSION_ORIGIN);
    }

    // --- Registro del shell (RT-16) ---

    @Test
    void rt16_logs_only_entry_numbers_and_states() throws IOException {
        site();
        Logger logger = (Logger) LoggerFactory.getLogger(Entries.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        String key = key();
        try {
            long id = create(entry("PA-1", "1h 30m", "2026-11-29", "Comentario secreto")).get("id").asLong();
            next();
            result(id, "{\"ok\": true}");
        } finally {
            logger.detachAppender(logged);
        }
        assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Registro 1 creado: pendiente", "Registro 1 en marcha en la extensión", "Registro 1: done");
        assertThat(logged.list).allSatisfy(e -> assertThat(e.getFormattedMessage())
                .doesNotContain("PA-1", "1h 30m", "secreto", key, SITE));
    }
}
