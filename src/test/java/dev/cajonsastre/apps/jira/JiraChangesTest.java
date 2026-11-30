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
import dev.cajonsastre.platform.NotificationKind;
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
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Avisos de cambios de «Tableros Jira» (JR-14, JR-24, JR-100 a JR-107, ADR-0042), con el servidor real y Jira
 * simulado: no contacta con ningún servidor. Cada vuelta se lanza con {@link ChangeWatcher#check()}, sin hilo. Datos
 * inventados (S-31).
 */
class JiraChangesTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/apps/jira";
    private static final Instant NOW = FakeJira.NOW;
    private static final String ME = FakeJira.ME;
    private static final String ANA = "cuenta-de-ana";
    private static final FakeJira.Status TODO = new FakeJira.Status("10001", "todo", "new");
    private static final FakeJira.Status DOING = new FakeJira.Status("10002", "doing", "indeterminate");
    private static final FakeJira.Status DONE = new FakeJira.Status("10004", "done", "done");
    private static final FakeJira.Status OTHER = new FakeJira.Status("10009", "other", "indeterminate");

    /** Un reloj que las pruebas mueven: la hora de cada vuelta. */
    static final class MovingClock extends Clock {
        volatile Instant now = NOW.minus(Duration.ofMinutes(10));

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

    record Sent(String title, String text, NotificationKind kind, String path) {
    }

    @TempDir
    Path dir;
    final FakeJira jira = new FakeJira();
    final MovingClock clock = new MovingClock();
    final List<Sent> sent = new CopyOnWriteArrayList<>();
    final JiraApp app = new JiraApp(jira);
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(app)), paths, clock,
                manifest -> (title, text, kind, path) -> sent.add(new Sent(title, text, kind, path)));
        api = TestApi.start(List.of(new CatalogApi(registry), registry));
        jira.project("PA", "Proyecto A", TODO, DOING, DONE, OTHER);
        jira.issue("PA-1", "PA", TODO.id(), "Primer ticket", "Ana", Duration.ofDays(2));
        jira.issue("PA-2", "PA", DOING.id(), "Segundo ticket", null, Duration.ofDays(3));
        jira.issue("PA-3", "PA", OTHER.id(), "Tercer ticket", null, Duration.ofDays(4));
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

    private static ObjectNode status(FakeJira.Status s) {
        return JSON.createObjectNode().put("project", "PA").put("id", s.id()).put("name", s.name());
    }

    private static ObjectNode board(String name, Boolean watch) {
        ObjectNode b = JSON.createObjectNode().put("name", name);
        b.putArray("projects").add("PA");
        ArrayNode columns = b.putArray("columns");
        columns.addObject().put("name", "Por hacer").putArray("statuses").add(status(TODO));
        columns.addObject().put("name", "En curso").putArray("statuses").add(status(DOING));
        columns.addObject().put("name", "Hecho").putArray("statuses").add(status(DONE));
        if (watch != null) {
            b.put("watchChanges", watch);
        }
        return b;
    }

    private long create(ObjectNode board) {
        HttpResponse<String> r = api.post(BASE + "/boards", board.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r).get("id").asLong();
    }

    /** Una vuelta, con el reloj en at. */
    private void check(Instant at) throws InterruptedException {
        clock.now = at;
        app.watcher().check();
    }

    /** La primera vuelta, que toma la referencia; después el reloj queda en NOW para la siguiente. */
    private void reference() throws InterruptedException {
        check(NOW.minus(Duration.ofMinutes(10)));
        assertThat(sent).isEmpty();
    }

    private static Instant ago(long minutes) {
        return NOW.minus(Duration.ofMinutes(minutes));
    }

    private List<String> titles() {
        return sent.stream().map(Sent::title).toList();
    }

    // --- Casilla (JR-14) ---

    @Test
    void jr14_watch_changes_is_saved_and_boards_saved_before_do_not_watch() {
        create(board("Con avisos", true));
        create(board("Antiguo", null));
        JsonNode boards = TestApi.json(api.get(BASE + "/boards")).get("boards");
        assertThat(boards.get(0).get("watchChanges").asBoolean()).isTrue();
        assertThat(boards.get(1).get("watchChanges").asBoolean()).isFalse();

        ObjectNode wrong = board("Mal", null).put("watchChanges", "sí");
        HttpResponse<String> r = api.post(BASE + "/boards", wrong.toString());
        assertThat(r.statusCode()).isEqualTo(400);
        assertThat(TestApi.json(r).get("details").get("field").asText()).isEqualTo("watchChanges");
    }

    // --- Cuándo contacta (JR-100, JR-102) ---

    @Test
    void jr100_without_connection_or_without_watched_boards_it_does_not_contact_jira() throws Exception {
        create(board("Con avisos", true));
        check(NOW);
        assertThat(jira.requests).isEmpty();

        configure();
        api.put(BASE + "/boards/1", board("Con avisos", false).toString());
        check(NOW);
        assertThat(jira.requests).isEmpty();
        assertThat(sent).isEmpty();
    }

    @Test
    void jr100_the_interval_is_5_minutes_unless_the_property_says_1_to_3600_seconds() {
        assertThat(JiraApp.interval(null)).isEqualTo(Duration.ofMinutes(5));
        assertThat(JiraApp.interval("30")).isEqualTo(Duration.ofSeconds(30));
        assertThat(JiraApp.interval("3600")).isEqualTo(Duration.ofHours(1));
        for (String wrong : List.of("", "0", "-5", "3601", "abc", "1.5")) {
            assertThat(JiraApp.interval(wrong)).as(wrong).isEqualTo(Duration.ofMinutes(5));
        }
    }

    @Test
    void jr100_the_thread_starts_with_the_mini_app_and_stops_with_it() throws Exception {
        AppPaths paths = new AppPaths(dir.resolve("data2"), dir.resolve("config2"), dir.resolve("data2/backups"));
        AppRegistry other = AppRegistry.start(new AppCatalog(List.of(new JiraApp(jira, Duration.ofMinutes(5)))), paths,
                clock);
        try {
            assertThat(threads()).isPositive();
        } finally {
            other.close();
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (threads() > 0 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(threads()).isZero();
    }

    private static long threads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> t.getName().equals("jira-changes") && t.isAlive()).count();
    }

    @Test
    void jr102_the_first_check_only_takes_the_reference() throws Exception {
        configure();
        create(board("Equipo", true));
        jira.change("PA-1", ago(1), ANA, "status", DOING.id(), "doing");
        reference();
        assertThat(jira.searches()).hasSize(1);
        assertThat(jira.searches().get(0).json().get("fields")).extracting(JsonNode::asText).contains("creator");
        assertThat(jira.bulkfetches()).isEmpty();

        // Sin cambios, la segunda vuelta tampoco avisa ni pide historial.
        check(NOW);
        assertThat(sent).isEmpty();
        assertThat(jira.bulkfetches()).isEmpty();
    }

    @Test
    void jr102_changing_the_board_or_the_connection_takes_the_reference_again() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();

        api.put(BASE + "/boards/1", board("Equipo nuevo", true).toString());
        jira.update("PA-1", DOING.id(), "Ana", ago(5));
        jira.change("PA-1", ago(5), ANA, "status", DOING.id(), "doing");
        check(NOW);
        assertThat(sent).isEmpty();

        api.put(BASE + "/config", JiraAppTest.config().put("customerField", "customfield_10050").toString());
        jira.update("PA-2", DONE.id(), null, ago(1));
        jira.change("PA-2", ago(1), ANA, "status", DONE.id(), "done");
        check(NOW.plusSeconds(60));
        assertThat(sent).isEmpty();

        jira.update("PA-1", TODO.id(), "Ana", NOW.plusSeconds(90));
        jira.change("PA-1", NOW.plusSeconds(90), ANA, "status", TODO.id(), "todo");
        check(NOW.plusSeconds(120));
        assertThat(titles()).containsExactly("PA-1 pasó a todo");
    }

    // --- Cambios (JR-103, JR-104) ---

    @Test
    void jr103_jr104_a_status_change_by_someone_else_is_notified_with_its_ticket() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.update("PA-1", DOING.id(), "Ana", ago(2));
        jira.change("PA-1", ago(2), ANA, "status", DOING.id(), "En curso");
        check(NOW);
        assertThat(sent).containsExactly(new Sent("PA-1 pasó a En curso", "Primer ticket", NotificationKind.INFO,
                "/ticket/PA-1"));
    }

    @Test
    void jr103_a_ticket_entering_from_a_status_without_column_is_a_status_change() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.update("PA-3", DOING.id(), null, ago(2));
        jira.change("PA-3", ago(2), ANA, "status", DOING.id(), "doing");
        check(NOW);
        assertThat(titles()).containsExactly("PA-3 pasó a doing");
    }

    @Test
    void jr103_what_the_user_does_is_not_notified() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.update("PA-1", DOING.id(), "Persona Inventada", ago(3));
        jira.change("PA-1", ago(3), ME, "status", DOING.id(), "doing");
        jira.change("PA-1", ago(3), ME, "assignee", ME, "Persona Inventada");
        jira.comment("PA-1", ME, "Persona Inventada", ago(3));
        jira.issue("PA-9", "PA", TODO.id(), "Creado por mí", null, Duration.ofMinutes(4));
        jira.issueCreated.put("PA-9", ago(4).toString());
        jira.issueCreator.put("PA-9", ME);
        check(NOW);
        assertThat(sent).isEmpty();
    }

    @Test
    void jr103_changes_before_the_previous_check_are_not_notified() throws Exception {
        configure();
        create(board("Equipo", true));
        jira.change("PA-1", ago(60 * 24 * 3), ANA, "status", TODO.id(), "todo");
        jira.comment("PA-1", ANA, "Ana", ago(60 * 24 * 3));
        reference();
        jira.update("PA-1", TODO.id(), "Ana", ago(1));
        check(NOW);
        assertThat(sent).isEmpty();
    }

    @Test
    void jr103_jr104_a_new_ticket_with_its_other_changes_is_one_notification() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.issue("PA-4", "PA", DOING.id(), "Ticket nuevo", "Persona Inventada", Duration.ofMinutes(1));
        jira.issueCreated.put("PA-4", ago(5).toString());
        jira.issueCreator.put("PA-4", ANA);
        jira.change("PA-4", ago(4), ANA, "status", DOING.id(), "En curso");
        jira.change("PA-4", ago(3), ANA, "assignee", ME, "Persona Inventada");
        jira.comment("PA-4", ANA, "Ana", ago(2));
        check(NOW);
        assertThat(sent).containsExactly(new Sent("Nuevo en Equipo: PA-4",
                "Ticket nuevo · Pasó a En curso · Se te asignó · Comentario de Ana", NotificationKind.INFO, "/ticket/PA-4"));
    }

    @Test
    void jr104_assignee_and_comment_titles() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.update("PA-1", TODO.id(), "Bea", ago(3));
        jira.change("PA-1", ago(3), ANA, "assignee", "cuenta-de-bea", "Bea");
        jira.update("PA-2", DOING.id(), null, ago(4));
        jira.change("PA-2", ago(4), null, "assignee", null, null);
        jira.comment("PA-2", ANA, "Ana", ago(60 * 24 * 4));
        jira.comment("PA-2", "cuenta-de-bea", "Bea", ago(3));
        check(NOW);
        assertThat(sent).containsExactly(
                new Sent("PA-1 se asignó a Bea", "Primer ticket", NotificationKind.INFO, "/ticket/PA-1"),
                new Sent("PA-2 se quedó sin asignar", "Segundo ticket · Comentario de Bea", NotificationKind.INFO,
                        "/ticket/PA-2"));

        sent.clear();
        jira.update("PA-1", TODO.id(), "Bea", ago(1));
        jira.comment("PA-1", ANA, "Ana", ago(2));
        jira.comment("PA-1", "cuenta-de-bea", "Bea", ago(1));
        check(NOW.plusSeconds(1));
        assertThat(sent).containsExactly(new Sent("2 comentarios nuevos en PA-1", "Primer ticket", NotificationKind.INFO,
                "/ticket/PA-1"));
    }

    @Test
    void jr104_titles_and_texts_are_cut_with_an_ellipsis() {
        Jira.Issue issue = new Jira.Issue("PA-1", "x".repeat(400), "PA", "1", "todo", null, null, null, null,
                null, null, null, null, "1", null);
        ChangeWatcher.Notice n = ChangeWatcher.notice("T".repeat(78), issue, true, null, null, 0, null, ME);
        assertThat(n.title()).hasSize(80).endsWith("…").startsWith("Nuevo en TTT");
        assertThat(n.text()).hasSize(300).endsWith("…");
        assertThat(ChangeWatcher.cut("corto", 80)).isEqualTo("corto");
        // Sin partir un emoji en dos.
        assertThat(ChangeWatcher.cut("ab😀cd", 4)).isEqualTo("ab…");
        assertThat(ChangeWatcher.notice("T", issue, false, null, null, 0, null, ME)).isNull();
    }

    @Test
    void jr104_a_ticket_in_two_watched_boards_is_notified_once_with_the_first() throws Exception {
        configure();
        create(board("Uno", true));
        create(board("Dos", true));
        reference();
        jira.issue("PA-5", "PA", TODO.id(), "En los dos", null, Duration.ofMinutes(1));
        jira.issueCreated.put("PA-5", ago(2).toString());
        check(NOW);
        assertThat(titles()).containsExactly("Nuevo en Uno: PA-5");
    }

    // --- Topes (JR-105) ---

    @Test
    void jr105_more_than_10_changes_send_9_and_a_summary_and_comments_are_checked_in_20_tickets() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        for (int i = 10; i < 35; i++) {
            jira.issue("PA-" + i, "PA", TODO.id(), "Ticket " + i, null, Duration.ofMinutes(1));
            jira.issueCreated.put("PA-" + i, ago(2).toString());
            jira.issueCreator.put("PA-" + i, ANA);
        }
        check(NOW);
        assertThat(sent).hasSize(10);
        assertThat(titles().subList(0, 9)).allSatisfy(t -> assertThat(t).startsWith("Nuevo en Equipo: PA-"));
        assertThat(sent.get(9)).isEqualTo(new Sent("16 cambios más en Jira", "Abre Tableros Jira para verlos",
                NotificationKind.INFO, "/"));
        assertThat(jira.requests.stream().filter(r -> r.uri().getPath().endsWith("/comment"))).hasSize(20);
    }

    // --- Errores (JR-106) ---

    @Test
    void jr106_after_3_failed_checks_one_error_notification_and_the_reference_is_kept() throws Exception {
        configure();
        create(board("Equipo", true));
        reference();
        jira.update("PA-1", DOING.id(), "Ana", ago(9));
        jira.change("PA-1", ago(9), ANA, "status", DOING.id(), "doing");

        jira.offline = true;
        for (int i = 0; i < 5; i++) {
            check(NOW.plusSeconds(i));
        }
        assertThat(sent).containsExactly(new Sent("No se pueden comprobar los cambios de Jira", "No hay contacto con Jira",
                NotificationKind.ERROR, "/connection"));

        // Al volver, avisa de lo que cambió mientras fallaba, y el error se puede volver a avisar.
        jira.offline = false;
        sent.clear();
        check(NOW.plusSeconds(10));
        assertThat(titles()).containsExactly("PA-1 pasó a doing");

        sent.clear();
        jira.forced = new Transport.Reply(401, "");
        for (int i = 0; i < 3; i++) {
            check(NOW.plusSeconds(20 + i));
        }
        assertThat(sent).containsExactly(new Sent("No se pueden comprobar los cambios de Jira",
                "El email o el token no son válidos", NotificationKind.ERROR, "/connection"));
    }

    // --- Llamadas y registro (JR-24, JR-101, JR-107) ---

    @Test
    void jr101_jr24_jr107_only_reads_and_the_log_has_no_ticket_data() throws Exception {
        configure();
        create(board("Equipo", true));
        Logger logger = (Logger) LoggerFactory.getLogger(ChangeWatcher.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        try {
            reference();
            jira.update("PA-1", DOING.id(), "Ana", ago(2));
            jira.change("PA-1", ago(2), ANA, "status", DOING.id(), "doing");
            check(NOW);
            jira.offline = true;
            check(NOW.plusSeconds(1));
        } finally {
            logger.detachAppender(logged);
        }
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.method().equals("GET")
                || (r.method().equals("POST") && (r.uri().getPath().equals("/rest/api/3/search/jql")
                || r.uri().getPath().equals("/rest/api/3/changelog/bulkfetch")))).isTrue());
        assertThat(jira.requests.stream().filter(r -> r.uri().getPath().equals("/rest/api/3/myself"))).hasSize(1);
        assertThat(jira.bulkfetches()).hasSize(1);
        assertThat(jira.bulkfetches().get(0).json().get("fieldIds")).extracting(JsonNode::asText)
                .containsExactly("status", "assignee");
        FakeJira.Request comments = jira.requests.stream().filter(r -> r.uri().getPath().endsWith("/comment"))
                .findFirst().orElseThrow();
        assertThat(comments.uri().getPath()).isEqualTo("/rest/api/3/issue/PA-1/comment");
        assertThat(comments.query()).containsEntry("orderBy", "-created").containsEntry("maxResults", "20");

        List<String> messages = logged.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        assertThat(messages).contains("Cambios de Jira comprobados: 1 tableros, 0 avisos",
                "Cambios de Jira comprobados: 1 tableros, 1 avisos",
                "No se pudieron comprobar los cambios de Jira: jira_unreachable");
        assertThat(String.join("\n", messages)).doesNotContain("PA-1", "Primer ticket", "doing", FakeJira.TOKEN,
                FakeJira.SITE, "status in");
    }
}
