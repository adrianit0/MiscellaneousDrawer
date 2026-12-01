package dev.cajonsastre.apps.prchecks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.catalog.AppCatalog;
import dev.cajonsastre.catalog.AppPaths;
import dev.cajonsastre.catalog.AppRegistry;
import dev.cajonsastre.catalog.CatalogApi;
import dev.cajonsastre.consoles.ConsoleCenter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * La mini app por su API, con el servidor real y Bitbucket simulado (SP-01 a SP-31): no contacta con ningún servidor.
 * La actualización se llama con {@code POST /refresh} o directamente, sin hilo. Datos inventados (S-31).
 */
class PrChecksAppTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/apps/prchecks";
    private static final Instant NOW = Instant.parse("2026-03-10T10:00:00Z");

    /** Un reloj que las pruebas mueven. */
    static final class MovingClock extends Clock {
        volatile Instant now = NOW;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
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

    @TempDir
    Path dir;
    final FakeBitbucket bitbucket = new FakeBitbucket();
    final MovingClock clock = new MovingClock();
    final List<String> notifications = new CopyOnWriteArrayList<>();
    final ConsoleCenter consoles = new ConsoleCenter(Clock.systemUTC(), id -> true);
    PrChecksApp app;
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        boot();
    }

    @AfterEach
    void stop() {
        shutdown();
    }

    private void boot() {
        app = new PrChecksApp(bitbucket);
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(app)), paths, clock,
                manifest -> (title, text, kind, path) -> notifications.add(title), consoles::forApp);
        api = TestApi.start(List.of(new CatalogApi(registry), registry));
    }

    private void shutdown() {
        api.close();
        registry.close();
    }

    private Path file() {
        return dir.resolve("config/apps/prchecks/config.json");
    }

    static ObjectNode config(String... repositories) {
        ObjectNode body = JSON.createObjectNode().put("token", FakeBitbucket.TOKEN);
        var list = body.putArray("repositories");
        for (String r : repositories) {
            list.add(r);
        }
        return body;
    }

    private JsonNode save(ObjectNode body) {
        HttpResponse<String> r = api.put(BASE + "/config", body.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r);
    }

    private static void assertError(HttpResponse<String> r, int status, String code) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(TestApi.json(r).get("code").asText()).isEqualTo(code);
    }

    private void assertInvalid(ObjectNode body, String field) {
        HttpResponse<String> r = api.put(BASE + "/config", body.toString());
        assertError(r, 400, "invalid_config");
        assertThat(TestApi.json(r).get("details").get("field").asText()).as(body.toString()).isEqualTo(field);
    }

    private JsonNode refresh() {
        HttpResponse<String> r = api.post(BASE + "/refresh", null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r);
    }

    private JsonNode pulls() {
        return TestApi.json(api.get(BASE + "/pulls"));
    }

    private HttpResponse<String> mark(long id, String check, String status) {
        return api.put(BASE + "/pulls/" + id + "/checks/" + check, JSON.createObjectNode().put("status", status).toString());
    }

    private void mine(String repository, long id, Instant created) {
        bitbucket.add(repository, id, "OPEN", created, created, FakeBitbucket.USER_UUID);
    }

    // --- Conexión ---

    @Test
    void sp01_sp03_sp04_the_connection_starts_empty_and_the_token_never_comes_back() throws Exception {
        JsonNode empty = TestApi.json(api.get(BASE + "/config"));
        assertThat(empty.get("tokenSet").asBoolean()).isFalse();
        assertThat(empty.get("repositories")).isEmpty();
        assertThat(empty.get("missing")).extracting(JsonNode::asText).containsExactly("token", "repositories");
        assertThat(file()).doesNotExist();

        JsonNode saved = save(config(FakeBitbucket.REPO_A, " espacio/otro "));
        assertThat(saved.get("tokenSet").asBoolean()).isTrue();
        assertThat(saved.has("token")).isFalse();
        assertThat(saved.get("missing")).isEmpty();
        assertThat(saved.get("repositories")).extracting(JsonNode::asText).containsExactly("espacio/demo", "espacio/otro");
        assertThat(TestApi.json(api.get(BASE + "/config")).toString()).doesNotContain(FakeBitbucket.TOKEN);
        if (file().getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file()))).isEqualTo("rw-------");
        }

        // SP-03: sin token en el cuerpo se conserva; vacío, se borra.
        ObjectNode keep = config(FakeBitbucket.REPO_A);
        keep.remove("token");
        assertThat(save(keep).get("tokenSet").asBoolean()).isTrue();
        ObjectNode clear = config(FakeBitbucket.REPO_A).put("token", "");
        JsonNode cleared = save(clear);
        assertThat(cleared.get("tokenSet").asBoolean()).isFalse();
        assertThat(cleared.get("missing")).extracting(JsonNode::asText).containsExactly("token");

        // SP-04: sin conexión completa, lo que contacta con Bitbucket responde 409.
        HttpResponse<String> r = api.post(BASE + "/refresh", null);
        assertError(r, 409, "not_configured");
        assertThat(TestApi.json(r).get("details").get("missing")).extracting(JsonNode::asText).containsExactly("token");
        assertError(api.post(BASE + "/connection/test", null), 409, "not_configured");
        assertThat(bitbucket.requests).isEmpty();
    }

    @Test
    void sp01_the_connection_survives_a_restart_and_a_broken_file_is_ignored() throws Exception {
        save(config(FakeBitbucket.REPO_A));
        shutdown();
        boot();
        assertThat(TestApi.json(api.get(BASE + "/config")).get("tokenSet").asBoolean()).isTrue();

        shutdown();
        Files.writeString(file(), "{\"token\": \"con espacios\", \"repositories\": [\"mal\"]}");
        boot();
        JsonNode config = TestApi.json(api.get(BASE + "/config"));
        assertThat(config.get("tokenSet").asBoolean()).isFalse();
        assertThat(config.get("repositories")).isEmpty();
    }

    @Test
    void sp02_saving_checks_the_format_of_each_value_and_does_not_contact_bitbucket() {
        assertInvalid(config(FakeBitbucket.REPO_A).put("token", "con espacios"), "token");
        assertInvalid(config("sin-barra"), "repositories");
        assertInvalid(config("espacio/demo/mas"), "repositories");
        assertInvalid(config("espacio/de mo"), "repositories");
        assertInvalid(config("espacio/demo", "ESPACIO/Demo"), "repositories");
        String[] many = new String[21];
        for (int i = 0; i < many.length; i++) {
            many[i] = "espacio/repo" + i;
        }
        assertInvalid(config(many), "repositories");
        ObjectNode notList = config().put("repositories", "espacio/demo");
        assertInvalid(notList, "repositories");
        assertError(api.put(BASE + "/config", "no es json"), 400, "invalid_config");

        // SP-02, SP-41: a medias se guarda, y las líneas en blanco se ignoran.
        JsonNode half = save(JSON.createObjectNode().set("repositories", JSON.createArrayNode().add("  ").add(FakeBitbucket.REPO_A)));
        assertThat(half.get("repositories")).extracting(JsonNode::asText).containsExactly("espacio/demo");
        assertThat(half.get("missing")).extracting(JsonNode::asText).containsExactly("token");
        assertThat(bitbucket.requests).isEmpty();
    }

    @Test
    void sp05_sp06_the_connection_test_reads_the_user_and_each_repository_with_bearer() {
        save(config(FakeBitbucket.REPO_A, FakeBitbucket.REPO_B));
        HttpResponse<String> r = api.post(BASE + "/connection/test", null);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        JsonNode body = TestApi.json(r);
        assertThat(body.get("ok").asBoolean()).isTrue();
        assertThat(body.get("user").asText()).isEqualTo(FakeBitbucket.USER_NAME);
        assertThat(body.get("repositories")).extracting(JsonNode::asText).containsExactly("espacio/demo", "espacio/otro");
        assertThat(bitbucket.requests).extracting(q -> q.uri().getPath())
                .containsExactly("/2.0/user", "/2.0/repositories/espacio/demo", "/2.0/repositories/espacio/otro");
        assertThat(bitbucket.requests).allSatisfy(q -> {
            assertThat(q.headers()).containsEntry("Authorization", "Bearer " + FakeBitbucket.TOKEN)
                    .containsEntry("Accept", "application/json");
            assertThat(q.uri().toString()).startsWith(Bitbucket.API + "/");
        });

        // SP-06: un repositorio que no existe se nombra en el error.
        save(config(FakeBitbucket.REPO_A, "espacio/no-existe"));
        HttpResponse<String> missing = api.post(BASE + "/connection/test", null);
        assertError(missing, 502, "bitbucket_error");
        assertThat(TestApi.json(missing).get("message").asText()).isEqualTo("No existe el repositorio espacio/no-existe");
    }

    @Test
    void sp06_bitbucket_errors_are_explained_to_the_user() {
        save(config(FakeBitbucket.REPO_A).put("token", "otro-token-inventado"));
        HttpResponse<String> bad = api.post(BASE + "/connection/test", null);
        assertError(bad, 502, "bitbucket_error");
        assertThat(TestApi.json(bad).get("message").asText()).isEqualTo("El token no es válido o ha caducado");
        assertThat(Bitbucket.message(new Transport.Reply(403, "{}"), null))
                .isEqualTo("Al token le faltan permisos de lectura del usuario, los repositorios o sus PR");
        assertThat(Bitbucket.message(new Transport.Reply(500, "{\"type\":\"error\",\"error\":{\"message\":\"Algo inventado\"}}"), null))
                .isEqualTo("Algo inventado");
        assertThat(Bitbucket.message(new Transport.Reply(503, "no json"), null))
                .isEqualTo("Bitbucket respondió con el error HTTP 503");

        save(config(FakeBitbucket.REPO_A));
        bitbucket.offline = true;
        HttpResponse<String> off = api.post(BASE + "/refresh", null);
        assertError(off, 502, "bitbucket_unreachable");
        assertThat(TestApi.json(off).get("message").asText()).isEqualTo("No hay contacto con Bitbucket");
    }

    // --- Actualización ---

    @Test
    void sp10_sp11_sp20_a_refresh_saves_only_my_open_pull_requests_with_every_check_not_done() {
        mine(FakeBitbucket.REPO_A, 12, NOW.minus(Duration.ofDays(2)));
        mine(FakeBitbucket.REPO_B, 3, NOW.minus(Duration.ofDays(5)));
        bitbucket.add(FakeBitbucket.REPO_A, 13, "OPEN", NOW, NOW, FakeBitbucket.OTHER_UUID);
        bitbucket.add(FakeBitbucket.REPO_A, 14, "MERGED", NOW, NOW, FakeBitbucket.USER_UUID);
        save(config(FakeBitbucket.REPO_A, FakeBitbucket.REPO_B));

        JsonNode list = refresh();
        assertThat(list.get("open")).hasSize(2);
        assertThat(list.get("closed")).isEmpty();
        assertThat(list.get("refreshedAt").asText()).isEqualTo(NOW.toString());
        assertThat(list.get("error").isNull()).isTrue();
        // SP-30: del más antiguo al más reciente.
        JsonNode first = list.get("open").get(0);
        assertThat(first.get("repository").asText()).isEqualTo("espacio/otro");
        assertThat(first.get("number").asLong()).isEqualTo(3);
        assertThat(first.get("title").asText()).isEqualTo("Corrige el caso 3");
        assertThat(first.get("sourceBranch").asText()).isEqualTo("bug/TICKET-3");
        assertThat(first.get("destinationBranch").asText()).isEqualTo("develop");
        assertThat(first.get("link").asText()).isEqualTo(FakeBitbucket.link("espacio/otro", 3));
        assertThat(first.get("createdOn").asText()).isEqualTo(NOW.minus(Duration.ofDays(5)).toString());
        assertThat(first.get("state").asText()).isEqualTo("OPEN");
        assertThat(first.get("closedAt").isNull()).isTrue();
        assertThat(first.get("ready").asBoolean()).isFalse();
        // SP-20: las cinco, en su orden y en «No hecho».
        assertThat(first.get("checks").fieldNames()).toIterable()
                .containsExactly("autoReview", "sonar", "manualReview", "qa", "demo");
        assertThat(first.get("checks")).extracting(JsonNode::asText).containsOnly("todo");
        assertThat(list.get("open").get(1).get("number").asLong()).isEqualTo(12);

        // SP-10: la lista pide solo los abiertos del dueño del token.
        FakeBitbucket.Request query = bitbucket.requests.stream()
                .filter(q -> q.uri().getPath().endsWith("/pullrequests")).findFirst().orElseThrow();
        assertThat(query.query()).containsEntry("state", "OPEN")
                .containsEntry("q", "author.uuid=\"" + FakeBitbucket.USER_UUID + "\"").containsEntry("pagelen", "50");
        // SP-30: GET /pulls no contacta con Bitbucket.
        int before = bitbucket.requests.size();
        assertThat(pulls().get("open")).hasSize(2);
        assertThat(bitbucket.requests).hasSize(before);
    }

    @Test
    void sp10_a_pull_request_from_another_author_in_the_reply_is_discarded() {
        save(config(FakeBitbucket.REPO_A));
        mine(FakeBitbucket.REPO_A, 12, NOW);
        // Bitbucket no filtra: el FakeBitbucket sin filtro de autor.
        bitbucket.add(FakeBitbucket.REPO_A, 13, "OPEN", NOW, NOW, FakeBitbucket.OTHER_UUID);
        Bitbucket client = new Bitbucket((uri, headers) -> {
            URI unfiltered = URI.create(uri.toString().replaceAll("&q=[^&]*", ""));
            return bitbucket.get(unfiltered, headers);
        });
        PrChecksConfig config = new PrChecksConfig(FakeBitbucket.TOKEN, List.of(FakeBitbucket.REPO_A));
        assertThat(callOpen(client, config)).extracting(Bitbucket.Remote::number).containsExactly(12L);
    }

    private static List<Bitbucket.Remote> callOpen(Bitbucket client, PrChecksConfig config) {
        try {
            return client.openPulls(config, FakeBitbucket.REPO_A, client.user(config));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void sp10_pages_follow_next_only_inside_the_same_api_path() {
        for (long id = 1; id <= 5; id++) {
            mine(FakeBitbucket.REPO_A, id, NOW.minus(Duration.ofHours(id)));
        }
        bitbucket.pageSize = 2;
        save(config(FakeBitbucket.REPO_A));
        assertThat(refresh().get("open")).hasSize(5);

        // Un next a otra dirección no se sigue: el token no sale de la API.
        bitbucket.forcedNext = "https://otro.example.test/2.0/repositories/espacio/demo/pullrequests?page=2";
        refresh();
        assertThat(bitbucket.requests).allSatisfy(q -> assertThat(q.uri().getHost()).isEqualTo("api.bitbucket.org"));
        assertThat(Bitbucket.nextPage("espacio/demo", "https://api.bitbucket.org/2.0/repositories/espacio/demo/pullrequests?page=2"))
                .isNotNull();
        assertThat(Bitbucket.nextPage("espacio/demo", "https://api.bitbucket.org/2.0/repositories/espacio/otro/pullrequests?page=2"))
                .isNull();
        assertThat(Bitbucket.nextPage("espacio/demo", "http://api.bitbucket.org/2.0/repositories/espacio/demo/pullrequests"))
                .isNull();
        assertThat(Bitbucket.nextPage("espacio/demo", "https://user@api.bitbucket.org/2.0/repositories/espacio/demo/pullrequests"))
                .isNull();
        assertThat(Bitbucket.nextPage("espacio/demo", "https://api.bitbucket.org:8443/2.0/repositories/espacio/demo/pullrequests"))
                .isNull();
        assertThat(Bitbucket.nextPage("espacio/demo", null)).isNull();
    }

    @Test
    void sp11_sp21_a_refresh_updates_the_data_and_keeps_the_marks() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        long id = refresh().get("open").get(0).get("id").asLong();
        assertThat(mark(id, "sonar", "done").statusCode()).isEqualTo(200);

        bitbucket.stored(FakeBitbucket.REPO_A, 12).put("title", "Título cambiado");
        JsonNode again = refresh().get("open").get(0);
        assertThat(again.get("id").asLong()).isEqualTo(id);
        assertThat(again.get("title").asText()).isEqualTo("Título cambiado");
        assertThat(again.get("checks").get("sonar").asText()).isEqualTo("done");
    }

    @Test
    void sp12_a_pull_request_that_is_no_longer_open_moves_to_the_history_with_its_marks() {
        mine(FakeBitbucket.REPO_A, 12, NOW.minus(Duration.ofDays(3)));
        mine(FakeBitbucket.REPO_A, 13, NOW.minus(Duration.ofDays(2)));
        mine(FakeBitbucket.REPO_A, 14, NOW.minus(Duration.ofDays(1)));
        mine(FakeBitbucket.REPO_A, 15, NOW);
        save(config(FakeBitbucket.REPO_A));
        JsonNode open = refresh().get("open");
        long merged = open.get(0).get("id").asLong();
        mark(merged, "qa", "rework");

        bitbucket.setState(FakeBitbucket.REPO_A, 12, "MERGED", NOW.plus(Duration.ofHours(1)));
        bitbucket.setState(FakeBitbucket.REPO_A, 13, "DECLINED", NOW.plus(Duration.ofHours(2)));
        bitbucket.setState(FakeBitbucket.REPO_A, 14, "SUPERSEDED", NOW.plus(Duration.ofHours(3)));
        bitbucket.pullRequests.get(FakeBitbucket.REPO_A).remove(bitbucket.stored(FakeBitbucket.REPO_A, 15));
        clock.now = NOW.plus(Duration.ofHours(4));

        JsonNode list = refresh();
        assertThat(list.get("open")).isEmpty();
        // SP-30: del cierre más reciente al más antiguo.
        assertThat(list.get("closed")).extracting(n -> n.get("number").asLong() + ":" + n.get("state").asText()
                + ":" + n.get("closedAt").asText())
                .containsExactly(
                        "15:MISSING:" + NOW.plus(Duration.ofHours(4)),
                        "14:SUPERSEDED:" + NOW.plus(Duration.ofHours(3)),
                        "13:DECLINED:" + NOW.plus(Duration.ofHours(2)),
                        "12:MERGED:" + NOW.plus(Duration.ofHours(1)));
        assertThat(list.get("closed").get(3).get("checks").get("qa").asText()).isEqualTo("rework");
        // SP-12: solo se piden por su número los que dejaron de llegar.
        assertThat(bitbucket.details()).hasSize(4);
    }

    @Test
    void sp12_one_still_open_that_is_not_listed_stays_open() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        refresh();
        // La lista no lo trae (más de 200, por ejemplo), pero sigue abierto.
        bitbucket.detailReply = new Transport.Reply(200, bitbucket.stored(FakeBitbucket.REPO_A, 12).toString());
        bitbucket.stored(FakeBitbucket.REPO_A, 12).put("state", "PENDING_LIST");
        JsonNode list = refresh();
        assertThat(list.get("open")).hasSize(1);
        assertThat(list.get("closed")).isEmpty();
    }

    @Test
    void sp13_a_failed_call_changes_nothing_and_its_error_is_kept_until_the_next_good_refresh() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        mine(FakeBitbucket.REPO_B, 3, NOW);
        save(config(FakeBitbucket.REPO_A, FakeBitbucket.REPO_B));
        refresh();

        // El primero dejó de llegar y el segundo repositorio falla: no se cierra nada ni se añade nada.
        bitbucket.setState(FakeBitbucket.REPO_A, 12, "MERGED", NOW);
        mine(FakeBitbucket.REPO_A, 20, NOW);
        bitbucket.failingRepository = FakeBitbucket.REPO_B;
        bitbucket.failingReply = new Transport.Reply(500, "{\"type\":\"error\",\"error\":{\"message\":\"Fallo inventado\"}}");
        clock.now = NOW.plus(Duration.ofMinutes(5));
        HttpResponse<String> r = api.post(BASE + "/refresh", null);
        assertError(r, 502, "bitbucket_error");
        JsonNode list = pulls();
        assertThat(list.get("open")).extracting(n -> n.get("number").asLong()).containsExactlyInAnyOrder(12L, 3L);
        assertThat(list.get("closed")).isEmpty();
        assertThat(list.get("error").asText()).isEqualTo("Fallo inventado");
        assertThat(list.get("refreshedAt").asText()).isEqualTo(NOW.toString());

        bitbucket.failingRepository = null;
        JsonNode good = refresh();
        assertThat(good.get("error").isNull()).isTrue();
        assertThat(good.get("refreshedAt").asText()).isEqualTo(NOW.plus(Duration.ofMinutes(5)).toString());
        assertThat(good.get("closed")).extracting(n -> n.get("number").asLong()).containsExactly(12L);
    }

    @Test
    void sp14_the_thread_does_nothing_without_a_connection_and_survives_a_failure() {
        app.refresher().run();
        assertThat(bitbucket.requests).isEmpty();

        save(config(FakeBitbucket.REPO_A));
        bitbucket.offline = true;
        app.refresher().run();
        assertThat(pulls().get("error").asText()).isEqualTo("No hay contacto con Bitbucket");

        bitbucket.offline = false;
        mine(FakeBitbucket.REPO_A, 12, NOW);
        app.refresher().run();
        assertThat(pulls().get("open")).hasSize(1);
        assertThat(PrChecksApp.interval(null)).isEqualTo(Duration.ofMinutes(5));
        assertThat(PrChecksApp.interval("30")).isEqualTo(Duration.ofSeconds(30));
        assertThat(PrChecksApp.interval("0")).isEqualTo(Duration.ofMinutes(5));
        assertThat(PrChecksApp.interval("x")).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void sp15_no_notifications_and_no_consoles() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        refresh();
        bitbucket.setState(FakeBitbucket.REPO_A, 12, "MERGED", NOW);
        refresh();
        assertThat(notifications).isEmpty();
        assertThat(consoles.list()).isEmpty();
    }

    @Test
    void sp07_removing_a_repository_moves_its_open_pull_requests_to_the_history_and_adding_it_back_restores_them() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        mine(FakeBitbucket.REPO_B, 3, NOW);
        save(config(FakeBitbucket.REPO_A, FakeBitbucket.REPO_B));
        long id = refresh().get("open").get(1).get("id").asLong();
        mark(id, "demo", "na");

        clock.now = NOW.plus(Duration.ofHours(1));
        save(config(FakeBitbucket.REPO_A));
        JsonNode list = pulls();
        assertThat(list.get("open")).extracting(n -> n.get("repository").asText()).containsExactly("espacio/demo");
        assertThat(list.get("closed")).hasSize(1);
        JsonNode untracked = list.get("closed").get(0);
        assertThat(untracked.get("state").asText()).isEqualTo("UNTRACKED");
        assertThat(untracked.get("closedAt").asText()).isEqualTo(NOW.plus(Duration.ofHours(1)).toString());
        assertThat(untracked.get("checks").get("demo").asText()).isEqualTo("na");
        // No vuelve con la conexión sin su repositorio.
        refresh();
        assertThat(pulls().get("closed")).hasSize(1);

        save(config(FakeBitbucket.REPO_A, "ESPACIO/otro"));
        JsonNode back = refresh();
        assertThat(back.get("closed")).isEmpty();
        JsonNode restored = back.get("open").findParents("repository").stream()
                .filter(n -> n.get("repository").asText().equals("espacio/otro")).findFirst().orElseThrow();
        assertThat(restored.get("id").asLong()).isEqualTo(id);
        assertThat(restored.get("closedAt").isNull()).isTrue();
        assertThat(restored.get("checks").get("demo").asText()).isEqualTo("na");
    }

    // --- Comprobaciones ---

    @Test
    void sp21_sp22_a_mark_is_saved_at_once_survives_a_restart_and_five_greens_make_it_ready() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        long id = refresh().get("open").get(0).get("id").asLong();

        HttpResponse<String> r = mark(id, "autoReview", "done");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(r).get("checks").get("autoReview").asText()).isEqualTo("done");
        mark(id, "sonar", "done");
        mark(id, "manualReview", "done");
        mark(id, "qa", "rework");
        JsonNode demo = TestApi.json(mark(id, "demo", "na"));
        assertThat(demo.get("ready").asBoolean()).isFalse();
        JsonNode ready = TestApi.json(mark(id, "qa", "done"));
        assertThat(ready.get("ready").asBoolean()).isTrue();

        shutdown();
        boot();
        JsonNode after = pulls().get("open").get(0);
        assertThat(after.get("checks")).extracting(JsonNode::asText).containsExactly("done", "done", "done", "done", "na");
        assertThat(after.get("ready").asBoolean()).isTrue();
        assertThat(bitbucket.requests.stream().filter(q -> q.uri().getPath().contains("/checks"))).isEmpty();
    }

    @Test
    void sp21_unknown_checks_statuses_and_pull_requests_are_rejected() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        long id = refresh().get("open").get(0).get("id").asLong();
        assertError(mark(id, "deploy", "done"), 400, "invalid_check");
        assertError(mark(id, "sonar", "ok"), 400, "invalid_status");
        assertError(api.put(BASE + "/pulls/" + id + "/checks/sonar", "no json"), 400, "invalid_status");
        assertError(api.put(BASE + "/pulls/" + id + "/checks/sonar", "{}"), 400, "invalid_status");
        assertError(mark(9999, "sonar", "done"), 404, "not_found");
        assertError(mark(-1, "sonar", "done"), 404, "not_found");
        assertError(api.put(BASE + "/pulls/abc/checks/sonar", "{\"status\":\"done\"}"), 404, "not_found");
    }

    @Test
    void sp21_a_closed_pull_request_can_still_be_marked() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        save(config(FakeBitbucket.REPO_A));
        long id = refresh().get("open").get(0).get("id").asLong();
        bitbucket.setState(FakeBitbucket.REPO_A, 12, "MERGED", NOW);
        refresh();
        HttpResponse<String> r = mark(id, "demo", "done");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(r).get("state").asText()).isEqualTo("MERGED");
    }

    // --- Historial ---

    @Test
    void sp31_the_history_is_cleared_only_on_request() {
        mine(FakeBitbucket.REPO_A, 12, NOW);
        mine(FakeBitbucket.REPO_A, 13, NOW);
        mine(FakeBitbucket.REPO_A, 14, NOW);
        save(config(FakeBitbucket.REPO_A));
        JsonNode open = refresh().get("open");
        long stillOpen = open.get(2).get("id").asLong();
        bitbucket.setState(FakeBitbucket.REPO_A, 12, "MERGED", NOW);
        bitbucket.setState(FakeBitbucket.REPO_A, 13, "DECLINED", NOW);
        JsonNode closed = refresh().get("closed");
        assertThat(closed).hasSize(2);

        assertError(api.send("DELETE", BASE + "/closed/" + stillOpen, null), 409, "pull_open");
        assertError(api.send("DELETE", BASE + "/closed/9999", null), 404, "not_found");
        HttpResponse<String> one = api.send("DELETE", BASE + "/closed/" + closed.get(0).get("id").asLong(), null);
        assertThat(one.statusCode()).isEqualTo(204);
        assertThat(pulls().get("closed")).hasSize(1);

        HttpResponse<String> all = api.send("DELETE", BASE + "/closed", null);
        assertThat(all.statusCode()).isEqualTo(200);
        assertThat(TestApi.json(all).get("deleted").asInt()).isEqualTo(1);
        JsonNode after = pulls();
        assertThat(after.get("closed")).isEmpty();
        assertThat(after.get("open")).hasSize(1);
    }
}
