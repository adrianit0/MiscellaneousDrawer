package dev.cajonsastre.apps.jira;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.TestApi;
import dev.cajonsastre.catalog.AppCatalog;
import dev.cajonsastre.catalog.AppPaths;
import dev.cajonsastre.catalog.AppRegistry;
import dev.cajonsastre.catalog.CatalogApi;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Métricas de flujo de «Tableros Jira» por su API (JR-14, JR-24, JR-80 a JR-85, ADR-0041), con el servidor real y Jira
 * simulado: no contacta con ningún servidor. Datos inventados (S-31).
 */
class JiraMetricsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/apps/jira";
    private static final Instant NOW = FakeJira.NOW;
    private static final FakeJira.Status START = new FakeJira.Status("10001", "start", "new");
    private static final FakeJira.Status DOING = new FakeJira.Status("10002", "doing", "indeterminate");
    private static final FakeJira.Status TESTING = new FakeJira.Status("10003", "testing", "indeterminate");
    private static final FakeJira.Status FINISHED = new FakeJira.Status("10004", "finished", "done");
    private static final FakeJira.Status CREATED = new FakeJira.Status("20001", "created", "new");
    private static final FakeJira.Status INPROGRESS = new FakeJira.Status("20003", "inprogress", "indeterminate");
    private static final FakeJira.Status CLOSED = new FakeJira.Status("20005", "closed", "done");
    /** Un estado de PB que no está en ninguna columna del tablero. */
    private static final FakeJira.Status REJECTED = new FakeJira.Status("20009", "rejected", "done");

    @TempDir
    Path dir;
    final FakeJira jira = new FakeJira();
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new JiraApp(jira))), paths, Clock.fixed(NOW, ZoneOffset.UTC));
        api = TestApi.start(List.of(new CatalogApi(registry), registry));
        jira.project("PA", "Proyecto A", START, DOING, TESTING, FINISHED);
        jira.project("PB", "Proyecto B", CREATED, INPROGRESS, TESTING, CLOSED, REJECTED);
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
    }

    // --- Ayudas ---

    private void configure() {
        HttpResponse<String> r = api.put(BASE + "/config", JiraAppTest.config().toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
    }

    private static ObjectNode status(String project, FakeJira.Status s) {
        return JSON.createObjectNode().put("project", project).put("id", s.id()).put("name", s.name());
    }

    private static ObjectNode column(String name, boolean start, ObjectNode... statuses) {
        ObjectNode c = JSON.createObjectNode().put("name", name);
        if (start) {
            c.put("start", true);
        }
        ArrayNode list = c.putArray("statuses");
        for (ObjectNode s : statuses) {
            list.add(s);
        }
        return c;
    }

    /** To do, In progress (la de inicio si start), Testing y Closed, con los dos proyectos. */
    private static ObjectNode board(boolean start) {
        ObjectNode b = JSON.createObjectNode().put("name", "Equipo");
        b.putArray("projects").add("PA").add("PB");
        b.putArray("columns")
                .add(column("To do", false, status("PA", START), status("PB", CREATED)))
                .add(column("In progress", start, status("PA", DOING), status("PB", INPROGRESS)))
                .add(column("Testing", false, status("PA", TESTING), status("PB", TESTING)))
                .add(column("Closed", false, status("PA", FINISHED), status("PB", CLOSED)));
        return b;
    }

    private long create(ObjectNode board) {
        HttpResponse<String> r = api.post(BASE + "/boards", board.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r).get("id").asLong();
    }

    private JsonNode metrics(long id, int weeks) {
        HttpResponse<String> r = api.get(BASE + "/boards/" + id + "/metrics?weeks=" + weeks);
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r);
    }

    private static Map<String, JsonNode> byKey(JsonNode result) {
        Map<String, JsonNode> out = new HashMap<>();
        result.get("issues").forEach(i -> out.put(i.get("key").asText(), i));
        return out;
    }

    private static Instant ago(long days) {
        return NOW.minus(Duration.ofDays(days));
    }

    private static long days(long n) {
        return Duration.ofDays(n).toMillis();
    }

    private static List<Long> times(JsonNode issue) {
        return List.of(issue.get("timeInColumns").get(0).asLong(), issue.get("timeInColumns").get(1).asLong(),
                issue.get("timeInColumns").get(2).asLong(), issue.get("timeInColumns").get(3).asLong());
    }

    private static void assertError(HttpResponse<String> r, int status, String code) {
        assertThat(r.statusCode()).as(r.body()).isEqualTo(status);
        assertThat(TestApi.json(r).get("code").asText()).isEqualTo(code);
    }

    // --- Columna de inicio (JR-14) ---

    @Test
    void jr14_a_board_has_at_most_one_start_column_and_never_the_final_one() {
        long id = create(board(true));
        JsonNode saved = TestApi.json(api.get(BASE + "/boards")).get("boards").get(0);
        assertThat(saved.get("id").asLong()).isEqualTo(id);
        assertThat(saved.get("columns")).extracting(c -> c.get("start").asBoolean()).containsExactly(false, true, false, false);

        ObjectNode two = board(true);
        ((ObjectNode) two.get("columns").get(2)).put("start", true);
        assertError(api.post(BASE + "/boards", two.toString()), 400, "invalid_board");
        assertThat(TestApi.json(api.post(BASE + "/boards", two.toString())).get("details").get("field").asText())
                .isEqualTo("columns");

        ObjectNode last = board(false);
        ((ObjectNode) last.get("columns").get(3)).put("start", true);
        assertError(api.post(BASE + "/boards", last.toString()), 400, "invalid_board");

        ObjectNode text = board(false);
        ((ObjectNode) text.get("columns").get(1)).put("start", "sí");
        assertError(api.post(BASE + "/boards", text.toString()), 400, "invalid_board");
    }

    @Test
    void jr14_a_board_saved_without_start_has_no_start_column() {
        ObjectNode old = board(false);
        ((ObjectNode) old.get("columns").get(1)).putNull("start");
        create(old);
        JsonNode saved = TestApi.json(api.get(BASE + "/boards")).get("boards").get(0);
        assertThat(saved.get("columns")).extracting(c -> c.get("start").asBoolean()).containsOnly(false);
    }

    // --- Consulta (JR-80) ---

    @Test
    void jr80_the_period_must_be_2_4_or_12_weeks_and_is_checked_before_contacting_jira() {
        configure();
        long id = create(board(true));
        for (String weeks : List.of("", "3", "abc", "-4", "4.0")) {
            assertError(api.get(BASE + "/boards/" + id + "/metrics?weeks=" + weeks), 400, "invalid_period");
        }
        assertError(api.get(BASE + "/boards/" + id + "/metrics"), 400, "invalid_period");
        assertThat(jira.requests).isEmpty();
        assertError(api.get(BASE + "/boards/999/metrics?weeks=4"), 404, "not_found");
        for (int weeks : List.of(2, 4, 12)) {
            assertThat(metrics(id, weeks).get("weeks").asInt()).isEqualTo(weeks);
        }
    }

    @Test
    void jr80_the_query_asks_for_the_work_columns_and_the_final_one_in_the_period() {
        configure();
        long id = create(board(true));
        metrics(id, 4);
        assertThat(jira.searches().get(jira.searches().size() - 1).json().get("jql").asText()).isEqualTo(
                "(project = \"PA\" AND (status in (10002, 10003) OR (status in (10004) AND updated >= -28d)))"
                        + " OR (project = \"PB\" AND (status in (20003, 10003) OR (status in (20005) AND updated >= -28d)))"
                        + " ORDER BY updated DESC");

        // Sin columna de inicio, solo la columna final; con 12 semanas, 84 días.
        long plain = create(board(false).put("name", "Sin inicio"));
        metrics(plain, 12);
        assertThat(jira.searches().get(jira.searches().size() - 1).json().get("jql").asText()).isEqualTo(
                "(project = \"PA\" AND ((status in (10004) AND updated >= -84d)))"
                        + " OR (project = \"PB\" AND ((status in (20005) AND updated >= -84d)))"
                        + " ORDER BY updated DESC");
    }

    @Test
    void jr80_jr83_epics_are_left_out_and_subtasks_count() {
        configure();
        jira.type("1", "Tarea", 0, null);
        jira.type("2", "Épica", 1, null);
        jira.type("3", "Subtarea", -1, null);
        jira.issue("PA-1", "PA", DOING.id(), "Tarea", null, Duration.ofDays(1));
        jira.issue("PA-2", "PA", DOING.id(), "Épica", null, Duration.ofDays(1));
        jira.issue("PA-3", "PA", DOING.id(), "Subtarea", null, Duration.ofDays(1));
        jira.issueType.put("PA-1", "1");
        jira.issueType.put("PA-2", "2");
        jira.issueType.put("PA-3", "3");
        long id = create(board(true));

        JsonNode result = metrics(id, 4);
        assertThat(FakeJira.keys(result.get("issues"))).containsExactly("PA-1", "PA-3");
        // El historial solo se pide de los que se incluyen.
        assertThat(jira.bulkfetches()).hasSize(1);
        assertThat(jira.bulkfetches().get(0).json().get("issueIdsOrKeys")).extracting(JsonNode::asText)
                .containsExactly(jira.idOf("PA-1"), jira.idOf("PA-3"));
    }

    // --- Historia (JR-81 a JR-84) ---

    @Test
    void jr81_jr82_jr83_jr84_each_ticket_has_its_history_by_columns() {
        configure();
        // Reabierto: empieza a los 15 días, vuelve de Testing, se cierra, se reabre y se cierra de nuevo.
        jira.issue("PA-3", "PA", FINISHED.id(), "Reabierto", "Ana", Duration.ofDays(2));
        jira.issueCreated.put("PA-3", ago(20).toString());
        jira.change("PA-3", ago(15), START.id(), DOING.id());
        jira.change("PA-3", ago(10), DOING.id(), TESTING.id());
        jira.change("PA-3", ago(8), TESTING.id(), DOING.id());
        jira.change("PA-3", ago(5), DOING.id(), FINISHED.id());
        jira.change("PA-3", ago(4), FINISHED.id(), DOING.id());
        jira.change("PA-3", ago(2), DOING.id(), FINISHED.id());
        // En curso desde hace 3 días.
        jira.issue("PA-2", "PA", DOING.id(), "En curso", null, Duration.ofDays(3));
        jira.issueCreated.put("PA-2", ago(6).toString());
        jira.change("PA-2", ago(3), START.id(), DOING.id());
        // Creado ya cerrado, sin cambios: terminó al crearse y nunca empezó.
        jira.issue("PB-1", "PB", CLOSED.id(), "Directo", null, Duration.ofDays(3));
        jira.issueCreated.put("PB-1", ago(3).toString());
        // Pasa 3 días en un estado fuera de las columnas y dos cambios en la misma columna no son dos entradas.
        jira.issue("PB-2", "PB", TESTING.id(), "Rechazado y vuelto", null, Duration.ofDays(1));
        jira.issueCreated.put("PB-2", ago(9).toString());
        jira.change("PB-2", ago(6), REJECTED.id(), INPROGRESS.id());
        jira.change("PB-2", ago(1), INPROGRESS.id(), TESTING.id());
        // Cerrado hace 40 días y tocado hace 3: la consulta lo trae, pero no terminó en el periodo.
        jira.issue("PA-5", "PA", FINISHED.id(), "Viejo", null, Duration.ofDays(3));
        jira.issueCreated.put("PA-5", ago(50).toString());
        jira.change("PA-5", ago(40), DOING.id(), FINISHED.id());
        // En To do: la consulta no lo pide.
        jira.issue("PA-9", "PA", START.id(), "Sin empezar", null, Duration.ofDays(1));
        long id = create(board(true));

        JsonNode result = metrics(id, 4);
        assertThat(result.get("board").get("name").asText()).isEqualTo("Equipo");
        assertThat(result.get("from").asText()).isEqualTo(ago(28).toString());
        assertThat(result.get("fetchedAt").asText()).isEqualTo(NOW.toString());
        assertThat(result.get("truncated").asBoolean()).isFalse();
        assertThat(result.get("columns")).extracting(JsonNode::asText).containsExactly("To do", "In progress", "Testing", "Closed");
        assertThat(result.get("startColumn").asInt()).isEqualTo(1);
        Map<String, JsonNode> issues = byKey(result);
        assertThat(issues).containsOnlyKeys("PA-3", "PA-2", "PB-1", "PB-2");

        JsonNode reopened = issues.get("PA-3");
        assertThat(reopened.get("summary").asText()).isEqualTo("Reabierto");
        assertThat(reopened.get("assignee").asText()).isEqualTo("Ana");
        assertThat(reopened.get("column").asInt()).isEqualTo(3);
        assertThat(reopened.get("doneAt").asText()).isEqualTo(ago(2).toString());
        assertThat(reopened.get("startedAt").asText()).isEqualTo(ago(15).toString());
        assertThat(reopened.get("enteredAt").asText()).isEqualTo(ago(2).toString());
        assertThat(times(reopened)).containsExactly(days(5), days(5 + 3 + 2), days(2), days(1 + 2));
        assertThat(reopened.get("outsideColumns").asLong()).isZero();

        JsonNode working = issues.get("PA-2");
        assertThat(working.get("doneAt").isNull()).isTrue();
        assertThat(working.get("startedAt").asText()).isEqualTo(ago(3).toString());
        assertThat(working.get("enteredAt").asText()).isEqualTo(ago(3).toString());
        assertThat(times(working)).containsExactly(days(3), days(3), 0L, 0L);

        JsonNode direct = issues.get("PB-1");
        assertThat(direct.get("doneAt").asText()).isEqualTo(ago(3).toString());
        assertThat(direct.get("startedAt").isNull()).isTrue();
        assertThat(times(direct)).containsExactly(0L, 0L, 0L, days(3));

        JsonNode back = issues.get("PB-2");
        assertThat(back.get("column").asInt()).isEqualTo(2);
        assertThat(back.get("startedAt").asText()).isEqualTo(ago(6).toString());
        assertThat(back.get("enteredAt").asText()).isEqualTo(ago(1).toString());
        assertThat(back.get("outsideColumns").asLong()).isEqualTo(days(3));
        assertThat(times(back)).containsExactly(0L, days(5), days(1), 0L);
    }

    @Test
    void jr83_without_a_start_column_nothing_is_working_and_nothing_started() {
        configure();
        jira.issue("PA-1", "PA", FINISHED.id(), "Cerrado", null, Duration.ofDays(1));
        jira.issueCreated.put("PA-1", ago(5).toString());
        jira.change("PA-1", ago(4), START.id(), DOING.id());
        jira.change("PA-1", ago(1), DOING.id(), FINISHED.id());
        jira.issue("PA-2", "PA", DOING.id(), "En curso", null, Duration.ofDays(1));
        long id = create(board(false));

        JsonNode result = metrics(id, 2);
        assertThat(result.get("startColumn").isNull()).isTrue();
        assertThat(FakeJira.keys(result.get("issues"))).containsExactly("PA-1");
        JsonNode done = result.get("issues").get(0);
        assertThat(done.get("startedAt").isNull()).isTrue();
        assertThat(done.get("doneAt").asText()).isEqualTo(ago(1).toString());
        assertThat(times(done)).containsExactly(days(1), days(3), 0L, days(1));
    }

    @Test
    void jr81_the_history_is_asked_by_pages_with_dates_in_any_of_the_three_forms() {
        configure();
        jira.changePage = 2;
        jira.issue("PA-1", "PA", FINISHED.id(), "Fechas", null, Duration.ofDays(1));
        jira.issueCreated.put("PA-1", "2026-11-03T11:00:00.000+0100");
        // En segundos, en milisegundos, en texto con +01:00, una fecha que no se entiende y el cierre en +0000.
        jira.change("PA-1", JSON.getNodeFactory().numberNode(ago(16).getEpochSecond()), START.id(), DOING.id());
        jira.change("PA-1", JSON.getNodeFactory().numberNode(ago(12).toEpochMilli()), DOING.id(), TESTING.id());
        jira.change("PA-1", JSON.getNodeFactory().textNode("2026-11-15T11:00:00.000+01:00"), TESTING.id(), DOING.id());
        jira.change("PA-1", JSON.getNodeFactory().textNode("ayer"), DOING.id(), START.id());
        jira.change("PA-1", ago(2), DOING.id(), FINISHED.id());
        long id = create(board(true));

        JsonNode issue = metrics(id, 4).get("issues").get(0);
        assertThat(issue.get("startedAt").asText()).isEqualTo(ago(16).toString());
        assertThat(issue.get("doneAt").asText()).isEqualTo(ago(2).toString());
        // Creado hace 20 días: 4 en To do, 4 + 6 en In progress, 4 en Testing y 2 en Closed.
        assertThat(times(issue)).containsExactly(days(4), days(10), days(4), days(2));

        List<FakeJira.Request> pages = jira.bulkfetches();
        assertThat(pages).hasSize(3);
        JsonNode first = pages.get(0).json();
        assertThat(first.get("fieldIds")).extracting(JsonNode::asText).containsExactly("status");
        assertThat(first.get("maxResults").asInt()).isEqualTo(1000);
        assertThat(first.has("nextPageToken")).isFalse();
        assertThat(pages.get(1).json().get("nextPageToken").asText()).isEqualTo("2");
        assertThat(pages.get(2).json().get("nextPageToken").asText()).isEqualTo("4");
    }

    @Test
    void jr81_after_100_pages_the_result_is_truncated() {
        configure();
        jira.changePage = 1;
        jira.issue("PA-1", "PA", DOING.id(), "Muchos cambios", null, Duration.ofDays(1));
        jira.issueCreated.put("PA-1", ago(27).toString());
        for (int i = 0; i < 101; i++) {
            Instant at = ago(26).plus(Duration.ofHours(i));
            jira.change("PA-1", at, i % 2 == 0 ? START.id() : DOING.id(), i % 2 == 0 ? DOING.id() : START.id());
        }
        long id = create(board(true));

        JsonNode result = metrics(id, 4);
        assertThat(jira.bulkfetches()).hasSize(100);
        assertThat(result.get("truncated").asBoolean()).isTrue();
        assertThat(FakeJira.keys(result.get("issues"))).containsExactly("PA-1");
    }

    @Test
    void jr81_without_tickets_the_history_is_not_asked() {
        configure();
        long id = create(board(true));
        assertThat(metrics(id, 4).get("issues")).isEmpty();
        assertThat(jira.bulkfetches()).isEmpty();
    }

    @Test
    void jr82_a_ticket_without_a_creation_date_is_left_out() {
        configure();
        jira.issue("PA-1", "PA", DOING.id(), "Sin fecha", null, Duration.ofDays(1));
        jira.issueCreated.put("PA-1", "no es una fecha");
        jira.issue("PA-2", "PA", DOING.id(), "Con fecha", null, Duration.ofDays(1));
        long id = create(board(true));
        assertThat(FakeJira.keys(metrics(id, 4).get("issues"))).containsExactly("PA-2");
    }

    @Test
    void jr80_errors_are_those_of_the_connection_and_of_jira() {
        long id = create(board(true));
        assertError(api.get(BASE + "/boards/" + id + "/metrics?weeks=4"), 409, "not_configured");
        configure();
        jira.forced = new Transport.Reply(401, "");
        assertError(api.get(BASE + "/boards/" + id + "/metrics?weeks=4"), 502, "jira_error");
        jira.forced = null;
        jira.offline = true;
        assertError(api.get(BASE + "/boards/" + id + "/metrics?weeks=4"), 502, "jira_unreachable");
    }

    @Test
    void jr24_jr85_only_reads_from_jira_and_logs_no_user_data() {
        configure();
        jira.issue("PA-7", "PA", DOING.id(), "Resumen secreto", "Ana", Duration.ofHours(1));
        jira.change("PA-7", ago(1), START.id(), DOING.id());
        long id = create(board(true));
        Logger logger = (Logger) LoggerFactory.getLogger(JiraApp.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        try {
            metrics(id, 4);
        } finally {
            logger.detachAppender(logged);
        }
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.method().equals("GET")
                || (r.method().equals("POST") && (r.uri().getPath().equals("/rest/api/3/search/jql")
                || r.uri().getPath().equals("/rest/api/3/changelog/bulkfetch")))).isTrue());
        assertThat(jira.bulkfetches()).hasSize(1);
        assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Métricas del tablero " + id + " consultadas: 1 tickets");
    }
}
