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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * «Tableros Jira» por su API, con el servidor real y Jira simulado (JR-01 a JR-29): no contacta con ningún servidor.
 * Datos inventados (S-31).
 */
class JiraAppTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BASE = "/api/apps/jira";
    private static final FakeJira.Status START = new FakeJira.Status("10001", "start", "new");
    private static final FakeJira.Status DOING = new FakeJira.Status("10002", "doing", "indeterminate");
    /** Un estado compartido por los dos proyectos (gestionados por la empresa). */
    private static final FakeJira.Status TESTING = new FakeJira.Status("10003", "testing", "indeterminate");
    private static final FakeJira.Status FINISHED = new FakeJira.Status("10004", "finished", "done");
    private static final FakeJira.Status CREATED = new FakeJira.Status("20001", "created", "new");
    private static final FakeJira.Status ANALIZED = new FakeJira.Status("20002", "analized", "new");
    private static final FakeJira.Status INPROGRESS = new FakeJira.Status("20003", "inprogress", "indeterminate");
    private static final FakeJira.Status CLOSED = new FakeJira.Status("20005", "closed", "done");

    @TempDir
    Path dir;
    final FakeJira jira = new FakeJira();
    AppRegistry registry;
    TestApi api;

    @BeforeEach
    void start() {
        AppPaths paths = new AppPaths(dir.resolve("data"), dir.resolve("config"), dir.resolve("data/backups"));
        registry = AppRegistry.start(new AppCatalog(List.of(new JiraApp(jira))), paths, Clock.fixed(FakeJira.NOW, ZoneOffset.UTC));
        api = TestApi.start(List.of(new CatalogApi(registry), registry));
    }

    @AfterEach
    void stop() {
        api.close();
        registry.close();
    }

    // --- Ayudas ---

    static ObjectNode config() {
        return JSON.createObjectNode().put("siteUrl", FakeJira.SITE + "/").put("email", FakeJira.EMAIL)
                .put("token", FakeJira.TOKEN);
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

    private void assertInvalidConfig(ObjectNode body, String field) {
        HttpResponse<String> r = api.put(BASE + "/config", body.toString());
        assertError(r, 400, "invalid_config");
        assertThat(TestApi.json(r).get("details").get("field").asText()).as(body.toString()).isEqualTo(field);
    }

    /** Los dos proyectos del ejemplo del usuario (ADR-0027), con claves inventadas. */
    private void example() {
        jira.project("PA", "Proyecto A", START, DOING, TESTING, FINISHED);
        jira.project("PB", "Proyecto B", CREATED, ANALIZED, INPROGRESS, TESTING, CLOSED);
    }

    private static ObjectNode status(String project, FakeJira.Status s) {
        return JSON.createObjectNode().put("project", project).put("id", s.id()).put("name", s.name());
    }

    private static ObjectNode column(String name, ObjectNode... statuses) {
        ObjectNode c = JSON.createObjectNode().put("name", name);
        ArrayNode list = c.putArray("statuses");
        for (ObjectNode s : statuses) {
            list.add(s);
        }
        return c;
    }

    /** El tablero del ejemplo: To do, In progress, Testing y Closed. */
    static ObjectNode exampleBoard(String name) {
        ObjectNode b = JSON.createObjectNode().put("name", name);
        b.putArray("projects").add("PA").add("PB");
        b.putArray("columns")
                .add(column("To do", status("PA", START), status("PB", CREATED), status("PB", ANALIZED)))
                .add(column("In progress", status("PA", DOING), status("PB", INPROGRESS)))
                .add(column("Testing", status("PA", TESTING), status("PB", TESTING)))
                .add(column("Closed", status("PA", FINISHED), status("PB", CLOSED)));
        return b;
    }

    private long create(ObjectNode board) {
        HttpResponse<String> r = api.post(BASE + "/boards", board.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r).get("id").asLong();
    }

    private void assertInvalidBoard(ObjectNode board, String field) {
        HttpResponse<String> r = api.post(BASE + "/boards", board.toString());
        assertError(r, 400, "invalid_board");
        assertThat(TestApi.json(r).get("details").get("field").asText()).as(board.toString()).isEqualTo(field);
    }

    private JsonNode issues(long id) {
        HttpResponse<String> r = api.get(BASE + "/boards/" + id + "/issues");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r);
    }

    private static List<String> column(JsonNode result, int index) {
        return FakeJira.keys(result.get("columns").get(index).get("issues"));
    }

    // --- Conexión ---

    @Test
    void jr01_jr03_jr04_the_connection_starts_empty_and_the_token_never_comes_back() throws Exception {
        Path file = dir.resolve("config/apps/jira/config.json");
        JsonNode empty = TestApi.json(api.get(BASE + "/config"));
        assertThat(empty.get("tokenSet").asBoolean()).isFalse();
        assertThat(empty.get("missing")).extracting(JsonNode::asText).containsExactly("siteUrl", "email", "token");
        assertThat(file).doesNotExist();

        JsonNode saved = save(config());
        assertThat(saved.get("siteUrl").asText()).isEqualTo(FakeJira.SITE);
        assertThat(saved.get("email").asText()).isEqualTo(FakeJira.EMAIL);
        assertThat(saved.get("tokenSet").asBoolean()).isTrue();
        assertThat(saved.has("token")).isFalse();
        assertThat(saved.get("missing")).isEmpty();
        assertThat(api.get(BASE + "/config").body()).doesNotContain(FakeJira.TOKEN);
        assertThat(Files.readString(file)).contains(FakeJira.TOKEN);
        if (file.getFileSystem().supportedFileAttributeViews().contains("posix")) {
            assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(file))).isEqualTo("rw-------");
        }

        // JR-03: sin token en el cuerpo, se conserva; vacío, se borra.
        ObjectNode again = config();
        again.remove("token");
        assertThat(save(again).get("tokenSet").asBoolean()).isTrue();
        ObjectNode erase = config().put("token", "");
        JsonNode erased = save(erase);
        assertThat(erased.get("tokenSet").asBoolean()).isFalse();
        assertThat(erased.get("missing")).extracting(JsonNode::asText).containsExactly("token");
    }

    @Test
    void jr01_an_unreadable_file_is_ignored() throws Exception {
        stop();
        Path file = dir.resolve("config/apps/jira/config.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "{\"siteUrl\": \"https://evil.example.test\", \"email\": \"a@b\", \"token\": \"t\"}");
        start();
        assertThat(TestApi.json(api.get(BASE + "/config")).get("missing")).hasSize(3);
    }

    @Test
    void jr02_each_written_value_is_validated_and_saving_never_contacts_jira() {
        assertInvalidConfig(config().put("siteUrl", "https://evil.example.test"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "http://empresa.atlassian.net"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "https://empresa.atlassian.net/jira"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "https://empresa.atlassian.net?x=1"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "https://user@empresa.atlassian.net"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "https://empresa.atlassian.net.evil.test"), "siteUrl");
        assertInvalidConfig(config().put("siteUrl", "http://example.test:8080"), "siteUrl");
        assertInvalidConfig(config().put("email", "sin-arroba"), "email");
        assertInvalidConfig(config().put("email", "con espacio@example.test"), "email");
        assertInvalidConfig(config().put("token", "con espacio"), "token");
        // A medias y en local para las pruebas.
        assertThat(save(JSON.createObjectNode().put("siteUrl", "http://127.0.0.1:8089")).get("missing"))
                .extracting(JsonNode::asText).containsExactly("email", "token");
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr04_without_a_complete_connection_nothing_contacts_jira() {
        save(JSON.createObjectNode().put("siteUrl", FakeJira.SITE));
        HttpResponse<String> r = api.post(BASE + "/connection/test", "");
        assertError(r, 409, "not_configured");
        assertThat(TestApi.json(r).get("details").get("missing")).extracting(JsonNode::asText).containsExactly("email", "token");
        assertError(api.get(BASE + "/projects?query=x"), 409, "not_configured");
        assertError(api.get(BASE + "/projects/PA/statuses"), 409, "not_configured");
        long id = create(exampleBoard("Equipo"));
        assertError(api.get(BASE + "/boards/" + id + "/issues"), 409, "not_configured");
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr05_jr06_the_test_calls_myself_with_basic_authentication() {
        save(config());
        HttpResponse<String> r = api.post(BASE + "/connection/test", "");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(r).get("user").asText()).isEqualTo("Persona Inventada");
        FakeJira.Request request = jira.requests.get(0);
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri().toString()).isEqualTo(FakeJira.SITE + "/rest/api/3/myself");
        String basic = Base64.getEncoder().encodeToString((FakeJira.EMAIL + ":" + FakeJira.TOKEN).getBytes(StandardCharsets.UTF_8));
        assertThat(request.headers()).containsEntry("Authorization", "Basic " + basic).containsEntry("Accept", "application/json");
    }

    @Test
    void jr07_jira_errors_are_explained_to_the_user() {
        save(config());
        String[][] cases = {
                {"401", "El email o el token no son válidos"},
                {"403", "Tu cuenta no tiene permiso para ver esto"},
                {"404", "No existe en Jira"},
                {"429", "Jira limita las peticiones: prueba de nuevo en un minuto"},
        };
        for (String[] c : cases) {
            jira.forced = new Transport.Reply(Integer.parseInt(c[0]), "");
            HttpResponse<String> r = api.post(BASE + "/connection/test", "");
            assertError(r, 502, "jira_error");
            assertThat(TestApi.json(r).get("message").asText()).isEqualTo(c[1]);
        }
        jira.forced = new Transport.Reply(400, "{\"errorMessages\":[\"El JQL no es válido\"]}");
        assertThat(TestApi.json(api.post(BASE + "/connection/test", "")).get("message").asText()).isEqualTo("El JQL no es válido");
        jira.forced = new Transport.Reply(500, "<html>");
        assertThat(TestApi.json(api.post(BASE + "/connection/test", "")).get("message").asText())
                .isEqualTo("Jira respondió con el error HTTP 500");
        jira.forced = null;
        jira.offline = true;
        HttpResponse<String> r = api.post(BASE + "/connection/test", "");
        assertError(r, 502, "jira_unreachable");
        assertThat(TestApi.json(r).get("message").asText()).isEqualTo("No hay contacto con Jira");

        // El token caducado se ve igual que uno incorrecto.
        jira.offline = false;
        save(config().put("token", "otro-token"));
        assertThat(TestApi.json(api.post(BASE + "/connection/test", "")).get("message").asText())
                .isEqualTo("El email o el token no son válidos");
    }

    // --- Campo del cliente (ADR-0033) ---

    @Test
    void jr02_jr03_jr04_the_customer_field_is_optional_and_validated() {
        assertThat(save(config()).get("customerField").isNull()).isTrue();
        assertInvalidConfig(config().put("customerField", "cf_10050"), "customerField");
        assertInvalidConfig(config().put("customerField", "customfield_"), "customerField");
        assertInvalidConfig(config().put("customerField", "customfield_1 OR 1"), "customerField");
        assertInvalidConfig(config().put("customerField", "customfield_1234567890123456789"), "customerField");

        JsonNode saved = save(config().put("customerField", " customfield_10050 "));
        assertThat(saved.get("customerField").asText()).isEqualTo("customfield_10050");
        assertThat(saved.get("missing")).isEmpty();
        stop();
        start();
        assertThat(TestApi.json(api.get(BASE + "/config")).get("customerField").asText()).isEqualTo("customfield_10050");

        // JR-04: no cuenta como pendiente. El token guardado se conserva (JR-03).
        assertThat(save(JSON.createObjectNode().put("customerField", "customfield_1")).get("missing"))
                .extracting(JsonNode::asText).containsExactly("siteUrl", "email");
        // Guardar sin él lo deja vacío: el formulario lo manda siempre.
        assertThat(save(config()).get("customerField").isNull()).isTrue();
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr08_custom_fields_are_listed_by_name_then_by_id() {
        assertError(api.get(BASE + "/fields"), 409, "not_configured");
        assertThat(jira.requests).isEmpty();
        save(config());
        jira.fields.addObject().put("id", "summary").put("name", "Resumen").put("custom", false);
        jira.fields.addObject().put("id", "customfield_10050").put("name", "Cliente Portal").put("custom", true);
        jira.fields.addObject().put("id", "customfield_10010").put("name", "área").put("custom", true);
        jira.fields.addObject().put("id", "customfield_10011").put("name", "Ambito").put("custom", true);
        jira.fields.addObject().put("id", "customfield_10002").put("name", "cliente portal").put("custom", true);
        jira.fields.addObject().put("id", "com.plugin:raro").put("name", "Raro").put("custom", true);
        jira.fields.addObject().put("id", "customfield_10003").put("name", "Sin marca");

        JsonNode fields = TestApi.json(api.get(BASE + "/fields")).get("fields");
        assertThat(fields).extracting(f -> f.get("id").asText())
                .containsExactly("customfield_10011", "customfield_10010", "customfield_10002", "customfield_10050");
        assertThat(fields.get(0).get("name").asText()).isEqualTo("Ambito");
        assertThat(jira.requests).hasSize(1);
        assertThat(jira.requests.get(0).method()).isEqualTo("GET");
        assertThat(jira.requests.get(0).uri().toString()).isEqualTo(FakeJira.SITE + "/rest/api/3/field");

        jira.forced = new Transport.Reply(401, "");
        assertError(api.get(BASE + "/fields"), 502, "jira_error");
    }

    @Test
    void jr20_jr21_jr28_the_customer_comes_as_text_whatever_the_field_type() {
        save(config().put("customerField", "customfield_10050"));
        example();
        Object[][] cases = {
                {"PA-1", JSON.getNodeFactory().textNode("  Persona Cliente  "), "Persona Cliente"},
                {"PA-2", JSON.createObjectNode().put("displayName", "Ana Cliente").put("accountId", "x1"), "Ana Cliente"},
                {"PA-3", JSON.createObjectNode().put("value", "Empresa Inventada").put("id", "1"), "Empresa Inventada"},
                {"PA-4", JSON.createObjectNode().put("name", "Por nombre"), "Por nombre"},
                {"PA-5", JSON.createArrayNode().add(JSON.createObjectNode().put("displayName", "Ana"))
                        .add("Luis").add(JSON.createObjectNode().put("otro", 1)).add(" "), "Ana, Luis"},
                {"PA-6", JSON.getNodeFactory().numberNode(42), "42"},
                {"PA-7", JSON.getNodeFactory().textNode("   "), null},
                {"PA-8", null, null},
                {"PA-9", JSON.createObjectNode().put("displayName", 123).put("value", "Opción"), "Opción"},
                {"PA-10", JSON.createArrayNode(), null},
                {"PA-11", JSON.getNodeFactory().booleanNode(true), null},
        };
        for (int i = 0; i < cases.length; i++) {
            String key = (String) cases[i][0];
            jira.issue(key, "PA", START.id(), "Ticket " + i, null, Duration.ofHours(i + 1));
            if (cases[i][1] != null) {
                jira.issueCustomer.put(key, (JsonNode) cases[i][1]);
            }
        }
        long id = create(exampleBoard("Equipo"));

        JsonNode todo = issues(id).get("columns").get(0).get("issues");
        assertThat(FakeJira.keys(todo)).hasSize(cases.length);
        for (int i = 0; i < cases.length; i++) {
            JsonNode customer = todo.get(i).get("customer");
            assertThat(customer.isNull() ? null : customer.asText()).as((String) cases[i][0]).isEqualTo(cases[i][2]);
        }
        assertThat(jira.searches().get(0).json().get("fields")).extracting(JsonNode::asText).containsExactly(
                "summary", "status", "assignee", "project", "priority", "created", "updated", "issuetype", "parent",
                "customfield_10050");

        // Sin campo del cliente configurado, no se pide y no hay cliente.
        save(config());
        JsonNode without = issues(id).get("columns").get(0).get("issues");
        assertThat(without).allSatisfy(i -> assertThat(i.get("customer").isNull()).isTrue());
        assertThat(jira.searches().get(1).json().get("fields")).extracting(JsonNode::asText)
                .doesNotContain("customfield_10050");
    }

    // --- Tipo y su icono (ADR-0034) ---

    @Test
    void jr20_jr21_each_ticket_has_its_type_with_its_level() {
        save(config());
        example();
        jira.type("10100", "Tarea", 0, null);
        jira.type("10000", "Épica", 1, null);
        jira.issueTypes.put("raro", JSON.createObjectNode().put("id", "no-es-un-id").put("name", "Raro"));
        jira.issueTypes.put("sin-nivel", JSON.createObjectNode().put("id", "10200").put("name", "Petición de soporte"));
        jira.issue("PA-1", "PA", START.id(), "Una tarea", null, Duration.ofHours(1));
        jira.issue("PA-2", "PA", START.id(), "Una épica", null, Duration.ofHours(2));
        jira.issue("PA-3", "PA", START.id(), "Sin tipo", null, Duration.ofHours(3));
        jira.issue("PA-4", "PA", START.id(), "Tipo con id raro", null, Duration.ofHours(4));
        jira.issue("PA-5", "PA", START.id(), "Tipo sin nivel", null, Duration.ofHours(5));
        jira.issueType.put("PA-1", "10100");
        jira.issueType.put("PA-2", "10000");
        jira.issueType.put("PA-4", "raro");
        jira.issueType.put("PA-5", "sin-nivel");
        long id = create(exampleBoard("Equipo"));

        JsonNode todo = issues(id).get("columns").get(0).get("issues");
        assertThat(FakeJira.keys(todo)).containsExactly("PA-1", "PA-2", "PA-3", "PA-4", "PA-5");
        assertThat(todo.get(0).get("type").get("id").asText()).isEqualTo("10100");
        assertThat(todo.get(0).get("type").get("name").asText()).isEqualTo("Tarea");
        assertThat(todo.get(0).get("type").get("hierarchyLevel").asInt()).isEqualTo(0);
        assertThat(todo.get(1).get("type").get("name").asText()).isEqualTo("Épica");
        assertThat(todo.get(1).get("type").get("hierarchyLevel").asInt()).isEqualTo(1);
        assertThat(todo.get(2).get("type").isNull()).isTrue();
        assertThat(todo.get(3).get("type").isNull()).isTrue();
        assertThat(todo.get(4).get("type").get("hierarchyLevel").asInt()).isEqualTo(0);
        assertThat(jira.searches().get(0).json().get("fields")).extracting(JsonNode::asText).contains("issuetype");
    }

    // --- Padre (ADR-0035) ---

    @Test
    void jr20_jr21_each_ticket_has_the_key_of_its_parent_or_null() {
        save(config());
        example();
        jira.issue("PA-1", "PA", START.id(), "Una épica", null, Duration.ofHours(1));
        jira.issue("PA-2", "PA", START.id(), "Una historia", null, Duration.ofHours(2));
        jira.issue("PA-3", "PA", START.id(), "Una subtarea", null, Duration.ofHours(3));
        jira.issue("PA-4", "PA", START.id(), "Padre de otro proyecto", null, Duration.ofHours(4));
        jira.issue("PA-5", "PA", START.id(), "Padre con clave rara", null, Duration.ofHours(5));
        jira.issueParent.put("PA-2", "PA-1");
        jira.issueParent.put("PA-3", "PA-2");
        jira.issueParent.put("PA-4", "OTRO-77");
        jira.issueParent.put("PA-5", "pa-1\" OR 1=1");
        long id = create(exampleBoard("Equipo"));

        JsonNode todo = issues(id).get("columns").get(0).get("issues");
        assertThat(FakeJira.keys(todo)).containsExactly("PA-1", "PA-2", "PA-3", "PA-4", "PA-5");
        assertThat(todo.get(0).get("parent").isNull()).isTrue();
        assertThat(todo.get(1).get("parent").asText()).isEqualTo("PA-1");
        assertThat(todo.get(2).get("parent").asText()).isEqualTo("PA-2");
        assertThat(todo.get(3).get("parent").asText()).isEqualTo("OTRO-77");
        // JR-63: una clave que no cumple el formato no se devuelve.
        assertThat(todo.get(4).get("parent").isNull()).isTrue();
        assertThat(jira.searches().get(0).json().get("fields")).extracting(JsonNode::asText).contains("parent");
    }

    @Test
    void jr14_jr39_the_board_keeps_whether_it_groups_children_and_old_boards_do_not() throws Exception {
        ObjectNode grouped = exampleBoard("Desarrollo");
        grouped.put("groupChildren", true);
        long id = create(grouped);
        create(exampleBoard("Incidencias"));
        JsonNode boards = TestApi.json(api.get(BASE + "/boards")).get("boards");
        assertThat(boards.get(0).get("groupChildren").asBoolean()).isTrue();
        assertThat(boards.get(1).get("groupChildren").isBoolean()).isTrue();
        assertThat(boards.get(1).get("groupChildren").asBoolean()).isFalse();

        grouped.put("groupChildren", false);
        HttpResponse<String> r = api.put(BASE + "/boards/" + id, grouped.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(api.get(BASE + "/boards")).get("boards").get(0).get("groupChildren").asBoolean()).isFalse();

        ObjectNode nullValue = exampleBoard("Nulo");
        nullValue.putNull("groupChildren");
        create(nullValue);
        ObjectNode text = exampleBoard("Texto");
        text.put("groupChildren", "true");
        assertInvalidBoard(text, "groupChildren");
        ObjectNode number = exampleBoard("Número");
        number.put("groupChildren", 1);
        assertInvalidBoard(number, "groupChildren");

        // Una definición guardada antes de JR-39 no agrupa.
        JsonNode stored = JSON.readTree("""
                {"name": "Antiguo", "projects": ["PA"],
                 "columns": [{"name": "To do", "statuses": [{"project": "PA", "id": "10001", "name": "start"}]}]}
                """);
        assertThat(Board.from(7, stored).groupChildren()).isFalse();
        assertThat(Board.from(7, stored).view().get("groupChildren")).isEqualTo(false);
    }

    private JsonNode icon(String typeId) {
        HttpResponse<String> r = api.get(BASE + "/issue-types/" + typeId + "/icon");
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        return TestApi.json(r).get("icon");
    }

    private void iconAt(String typeId, String path, Transport.Binary reply) {
        jira.type(typeId, "Tipo " + typeId, 0, FakeJira.SITE + path);
        jira.icons.put(FakeJira.SITE + path, reply);
    }

    @Test
    void jr29_the_icon_of_a_type_comes_from_the_site_as_a_data_url() {
        assertError(api.get(BASE + "/issue-types/1/icon"), 409, "not_configured");
        save(config());
        assertError(api.get(BASE + "/issue-types/abc/icon"), 400, "invalid_issue_type");
        assertError(api.get(BASE + "/issue-types/1234567890123456789/icon"), 400, "invalid_issue_type");
        assertThat(jira.requests).isEmpty();

        String avatar = "/rest/api/2/universal_avatar/view/type/issuetype/avatar/10318?size=medium";
        iconAt("1", avatar, new Transport.Binary(200, "image/png", new byte[]{1, 2, 3}));
        assertThat(icon("1").asText()).isEqualTo("data:image/png;base64,AQID");
        FakeJira.Request download = jira.requests.get(1);
        assertThat(jira.requests.get(0).uri().toString()).isEqualTo(FakeJira.SITE + "/rest/api/3/issuetype/1");
        assertThat(download.uri().toString()).isEqualTo(FakeJira.SITE + avatar);
        String basic = Base64.getEncoder().encodeToString((FakeJira.EMAIL + ":" + FakeJira.TOKEN).getBytes(StandardCharsets.UTF_8));
        assertThat(download.headers()).containsEntry("Authorization", "Basic " + basic).containsEntry("Accept", "image/*");

        // Se guarda en memoria: la segunda vez no se pregunta a Jira.
        assertThat(icon("1").asText()).isEqualTo("data:image/png;base64,AQID");
        assertThat(jira.requests).hasSize(2);

        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8);
        iconAt("2", "/images/icons/issuetypes/bug.svg", new Transport.Binary(200, "Image/SVG+XML; charset=UTF-8", svg));
        assertThat(icon("2").asText()).isEqualTo("data:image/svg+xml;base64," + Base64.getEncoder().encodeToString(svg));

        // Justo 64 KB vale; uno más, no.
        iconAt("3", "/icon/3", new Transport.Binary(200, "image/gif", new byte[TypeIcons.MAX_BYTES]));
        assertThat(icon("3").asText()).startsWith("data:image/gif;base64,");
        iconAt("4", "/icon/4", new Transport.Binary(200, "image/png", new byte[TypeIcons.MAX_BYTES + 1]));
        assertThat(icon("4").isNull()).isTrue();
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.method()).isEqualTo("GET"));
    }

    @Test
    void jr29_an_icon_that_does_not_follow_the_rules_is_null() {
        save(config());
        // De otro servidor: no se descarga.
        jira.type("1", "Fuera", 0, "https://otro.example.test/icon.png");
        jira.icons.put("https://otro.example.test/icon.png", new Transport.Binary(200, "image/png", new byte[]{1}));
        assertThat(icon("1").isNull()).isTrue();
        // Mismo host con otro esquema u otro puerto, o con usuario.
        jira.type("2", "Esquema", 0, FakeJira.SITE.replace("https:", "http:") + "/icon.png");
        jira.type("3", "Puerto", 0, FakeJira.SITE + ":8443/icon.png");
        jira.type("4", "Usuario", 0, FakeJira.SITE.replace("https://", "https://alguien@") + "/icon.png");
        jira.type("5", "Sin icono", 0, null);
        for (String id : List.of("2", "3", "4", "5")) {
            assertThat(icon(id).isNull()).as(id).isTrue();
        }
        // Solo se preguntó por los tipos: ninguna descarga.
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.uri().getPath()).startsWith("/rest/api/3/issuetype/"));

        // Del sitio, pero con otro tipo MIME, otro estado, una redirección, vacío o sin contacto.
        iconAt("6", "/icon/6", new Transport.Binary(200, "text/html", "<html>".getBytes(StandardCharsets.UTF_8)));
        iconAt("7", "/icon/7", new Transport.Binary(200, null, new byte[]{1}));
        iconAt("8", "/icon/8", new Transport.Binary(302, "image/png", new byte[]{1}));
        iconAt("9", "/icon/9", new Transport.Binary(200, "image/png", new byte[0]));
        jira.type("10", "Sin respuesta", 0, FakeJira.SITE + "/icon/10");
        for (String id : List.of("6", "7", "8", "9", "10")) {
            assertThat(icon(id).isNull()).as(id).isTrue();
        }
        jira.type("11", "Sin contacto", 0, FakeJira.SITE + "/icon/11");
        jira.iconsOffline = true;
        assertThat(icon("11").isNull()).isTrue();
    }

    @Test
    void jr29_errors_asking_for_the_type_are_not_kept() {
        save(config());
        HttpResponse<String> r = api.get(BASE + "/issue-types/77/icon");
        assertError(r, 502, "jira_error");
        assertThat(TestApi.json(r).get("message").asText()).isEqualTo("No existe en Jira");
        iconAt("77", "/icon/77", new Transport.Binary(200, "image/webp", new byte[]{9}));
        assertThat(icon("77").asText()).isEqualTo("data:image/webp;base64,CQ==");
    }

    // --- Proyectos y estados ---

    @Test
    void jr10_projects_are_searched_by_text_in_pages() {
        save(config());
        for (int i = 0; i < 120; i++) {
            jira.project("P" + String.format("%03d", i), "Proyecto " + i);
        }
        JsonNode all = TestApi.json(api.get(BASE + "/projects?query="));
        assertThat(all.get("projects")).hasSize(120);
        assertThat(all.get("projects").get(0).get("key").asText()).isEqualTo("P000");
        assertThat(all.get("projects").get(0).get("name").asText()).isEqualTo("Proyecto 0");
        assertThat(jira.requests).hasSize(3);
        assertThat(jira.requests.get(1).query()).containsEntry("startAt", "50").containsEntry("maxResults", "50")
                .containsEntry("orderBy", "key");

        JsonNode some = TestApi.json(api.get(BASE + "/projects?query=P11"));
        assertThat(some.get("projects")).extracting(p -> p.get("key").asText()).containsExactly(
                "P110", "P111", "P112", "P113", "P114", "P115", "P116", "P117", "P118", "P119");
    }

    @Test
    void jr11_jr12_statuses_of_a_project_without_repeats_and_keys_are_validated() {
        save(config());
        example();
        JsonNode r = TestApi.json(api.get(BASE + "/projects/PB/statuses"));
        assertThat(r.get("statuses")).extracting(s -> s.get("name").asText())
                .containsExactly("created", "analized", "inprogress", "testing", "closed");
        assertThat(r.get("statuses").get(0).get("id").asText()).isEqualTo("20001");
        assertThat(r.get("statuses").get(4).get("category").asText()).isEqualTo("done");

        int before = jira.requests.size();
        assertThat(api.get(BASE + "/projects/pb/statuses").statusCode()).isEqualTo(400);
        assertThat(api.get(BASE + "/projects/P%20OR%201/statuses").statusCode()).isEqualTo(400);
        assertThat(jira.requests).hasSize(before);
    }

    // --- Tableros ---

    @Test
    void jr13_jr14_jr15_jr16_boards_are_created_listed_replaced_and_deleted_without_contacting_jira() {
        assertThat(TestApi.json(api.get(BASE + "/boards")).get("boards")).isEmpty();
        long first = create(exampleBoard("Equipo"));
        long second = create(exampleBoard("Soporte"));
        JsonNode boards = TestApi.json(api.get(BASE + "/boards")).get("boards");
        assertThat(boards).extracting(b -> b.get("name").asText()).containsExactly("Equipo", "Soporte");
        JsonNode board = boards.get(0);
        assertThat(board.get("id").asLong()).isEqualTo(first);
        assertThat(board.get("projects")).extracting(JsonNode::asText).containsExactly("PA", "PB");
        assertThat(board.get("columns")).extracting(c -> c.get("name").asText())
                .containsExactly("To do", "In progress", "Testing", "Closed");
        assertThat(board.get("columns").get(2).get("statuses")).hasSize(2);
        assertThat(board.get("columns").get(0).get("statuses").get(1).get("name").asText()).isEqualTo("created");

        ObjectNode changed = exampleBoard("Equipo 2");
        ((ArrayNode) changed.get("columns")).remove(2);
        HttpResponse<String> r = api.put(BASE + "/boards/" + first, changed.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(200);
        assertThat(TestApi.json(api.get(BASE + "/boards")).get("boards").get(0).get("columns")).hasSize(3);

        assertError(api.put(BASE + "/boards/" + second, exampleBoard("equipo 2").toString()), 400, "invalid_board");
        assertThat(api.put(BASE + "/boards/" + second, exampleBoard("Soporte").toString()).statusCode()).isEqualTo(200);
        assertThat(api.send("DELETE", BASE + "/boards/" + first, null).statusCode()).isEqualTo(204);
        assertError(api.send("DELETE", BASE + "/boards/" + first, null), 404, "not_found");
        assertError(api.put(BASE + "/boards/" + first, exampleBoard("X").toString()), 404, "not_found");
        assertError(api.get(BASE + "/boards/abc/issues"), 404, "not_found");
        assertThat(TestApi.json(api.get(BASE + "/boards")).get("boards")).extracting(b -> b.get("name").asText())
                .containsExactly("Soporte");
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr13_boards_survive_a_restart() {
        long id = create(exampleBoard("Equipo"));
        stop();
        start();
        JsonNode boards = TestApi.json(api.get(BASE + "/boards")).get("boards");
        assertThat(boards).hasSize(1);
        assertThat(boards.get(0).get("id").asLong()).isEqualTo(id);
        assertThat(boards.get(0).get("columns").get(3).get("statuses").get(1).get("id").asText()).isEqualTo("20005");
    }

    @Test
    void jr13_there_can_be_twenty_boards_at_most() {
        for (int i = 0; i < 20; i++) {
            create(exampleBoard("Tablero " + i));
        }
        assertError(api.post(BASE + "/boards", exampleBoard("Uno más").toString()), 409, "too_many_boards");
    }

    @Test
    void jr14_a_board_that_does_not_follow_the_rules_is_rejected() {
        create(exampleBoard("Equipo"));
        assertInvalidBoard(exampleBoard("EQUIPO"), "name");
        assertInvalidBoard(exampleBoard(""), "name");
        assertInvalidBoard(exampleBoard("x".repeat(61)), "name");

        ObjectNode noProjects = exampleBoard("A");
        noProjects.putArray("projects");
        assertInvalidBoard(noProjects, "projects");
        ObjectNode badKey = exampleBoard("B");
        ((ArrayNode) badKey.get("projects")).add("p\" OR 1=1");
        assertInvalidBoard(badKey, "projects");
        ObjectNode repeated = exampleBoard("C");
        ((ArrayNode) repeated.get("projects")).add("PA");
        assertInvalidBoard(repeated, "projects");
        ObjectNode many = exampleBoard("D");
        ArrayNode list = many.putArray("projects");
        for (int i = 0; i < 11; i++) {
            list.add("P" + i + "X");
        }
        assertInvalidBoard(many, "projects");

        ObjectNode noColumns = exampleBoard("E");
        noColumns.putArray("columns");
        assertInvalidBoard(noColumns, "columns");
        ObjectNode sameColumn = exampleBoard("F");
        ((ArrayNode) sameColumn.get("columns")).add(column("to do"));
        assertInvalidBoard(sameColumn, "columns");
        ObjectNode twice = exampleBoard("G");
        ((ArrayNode) twice.get("columns")).add(column("Otra", status("PA", START)));
        assertInvalidBoard(twice, "columns");
        ObjectNode foreign = exampleBoard("H");
        ((ArrayNode) foreign.get("columns")).add(column("Otra", status("PC", START)));
        assertInvalidBoard(foreign, "columns");
        ObjectNode badId = exampleBoard("I");
        ((ArrayNode) badId.get("columns")).add(column("Otra",
                JSON.createObjectNode().put("project", "PA").put("id", "1) OR (1").put("name", "x")));
        assertInvalidBoard(badId, "columns");

        // Una columna sin estados vale.
        ObjectNode emptyColumn = exampleBoard("J");
        ((ArrayNode) emptyColumn.get("columns")).insert(0, column("Ideas"));
        create(emptyColumn);
    }

    /** El tablero del ejemplo con colores en sus estados y las prioridades del usuario (ADR-0028). */
    private static ObjectNode colorfulBoard(String name) {
        ObjectNode b = exampleBoard(name);
        b.get("columns").forEach(c -> c.get("statuses").forEach(st -> ((ObjectNode) st).put("color", "blue")));
        ((ObjectNode) b.get("columns").get(2).get("statuses").get(1)).put("color", "violet");
        b.putArray("priorities")
                .add(priority("1", "Supone un impedimento", "red"))
                .add(priority("2", "Crítica", "orange"))
                .add(priority("3", "Importante", "gold"));
        return b;
    }

    private static ObjectNode priority(String id, String name, String color) {
        return JSON.createObjectNode().put("id", id).put("name", name).put("color", color);
    }

    @Test
    void jr17_jr18_status_colors_and_priorities_are_saved_with_the_board() {
        long id = create(colorfulBoard("Equipo"));
        stop();
        start();
        JsonNode board = TestApi.json(api.get(BASE + "/boards")).get("boards").get(0);
        assertThat(board.get("id").asLong()).isEqualTo(id);
        assertThat(board.get("columns").get(2).get("statuses")).extracting(st -> st.get("color").asText())
                .containsExactly("blue", "violet");
        assertThat(board.get("priorities")).extracting(pr -> pr.get("id").asText() + " " + pr.get("name").asText()
                + " " + pr.get("color").asText())
                .containsExactly("1 Supone un impedimento red", "2 Crítica orange", "3 Importante gold");
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr17_jr18_colors_outside_the_palette_and_bad_priorities_are_rejected() {
        ObjectNode badStatusColor = colorfulBoard("A");
        ((ObjectNode) badStatusColor.get("columns").get(0).get("statuses").get(0)).put("color", "#ff0000");
        assertInvalidBoard(badStatusColor, "columns");
        ObjectNode badPriorityColor = colorfulBoard("B");
        ((ArrayNode) badPriorityColor.get("priorities")).add(priority("4", "Trivial", "pink"));
        assertInvalidBoard(badPriorityColor, "priorities");
        ObjectNode repeated = colorfulBoard("C");
        ((ArrayNode) repeated.get("priorities")).add(priority("1", "Otra vez", "gray"));
        assertInvalidBoard(repeated, "priorities");
        ObjectNode badId = colorfulBoard("D");
        ((ArrayNode) badId.get("priorities")).add(priority("1) OR (1", "Rara", "gray"));
        assertInvalidBoard(badId, "priorities");
        ObjectNode noName = colorfulBoard("E");
        ((ArrayNode) noName.get("priorities")).add(priority("9", " ", "gray"));
        assertInvalidBoard(noName, "priorities");
        ObjectNode many = colorfulBoard("F");
        ArrayNode list = many.putArray("priorities");
        for (int i = 1; i <= 21; i++) {
            list.add(priority(String.valueOf(i), "P" + i, "gray"));
        }
        assertInvalidBoard(many, "priorities");
        ObjectNode notList = colorfulBoard("G");
        notList.put("priorities", "Importante");
        assertInvalidBoard(notList, "priorities");

        // Veinte valen, y un color null es el gris.
        list.remove(20);
        ((ObjectNode) many.get("columns").get(0).get("statuses").get(0)).putNull("color");
        create(many);
        JsonNode saved = TestApi.json(api.get(BASE + "/boards")).get("boards").get(0);
        assertThat(saved.get("priorities")).hasSize(20);
        assertThat(saved.get("columns").get(0).get("statuses").get(0).get("color").asText()).isEqualTo("gray");
    }

    @Test
    void jr18_a_board_saved_before_colors_and_priorities_reads_in_gray_and_without_priorities() throws Exception {
        // La definición tal como la guardaba el sprint 13.
        JsonNode stored = JSON.readTree("""
                {"name": "Antiguo", "projects": ["PA"],
                 "columns": [{"name": "To do", "statuses": [{"project": "PA", "id": "10001", "name": "start"}]},
                             {"name": "Closed", "statuses": [{"project": "PA", "id": "10004", "name": "finished"}]}]}
                """);
        Board board = Board.from(7, stored);
        assertThat(board.columns()).allSatisfy(c -> assertThat(c.statuses())
                .allSatisfy(st -> assertThat(st.color()).isEqualTo("gray")));
        assertThat(board.priorities()).isEmpty();
        assertThat(board.view().get("priorities")).isEqualTo(List.of());
    }

    @Test
    void jr19_priorities_are_listed_in_pages_in_jiras_order() {
        assertError(api.get(BASE + "/priorities"), 409, "not_configured");
        assertThat(jira.requests).isEmpty();
        save(config());
        for (int i = 1; i <= 60; i++) {
            jira.priorities.put(String.valueOf(1000 - i), "Prioridad " + i);
        }
        jira.priorities.put("no-es-un-id", "Rara");
        JsonNode list = TestApi.json(api.get(BASE + "/priorities")).get("priorities");
        assertThat(list).hasSize(60);
        assertThat(list.get(0).get("id").asText()).isEqualTo("999");
        assertThat(list.get(0).get("name").asText()).isEqualTo("Prioridad 1");
        assertThat(list.get(59).get("name").asText()).isEqualTo("Prioridad 60");
        assertThat(jira.requests).extracting(r -> r.uri().getPath()).containsOnly("/rest/api/3/priority/search");
        assertThat(jira.requests).extracting(r -> r.query().get("startAt")).containsExactly("0", "50");
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.query().get("maxResults")).isEqualTo("50"));
    }

    // --- Tickets ---

    @Test
    void jr20_each_ticket_has_its_status_color_and_its_priority_with_the_boards_color() {
        save(config());
        example();
        jira.priorities.put("1", "Supone un impedimento");
        jira.priorities.put("3", "Importante");
        jira.priorities.put("4", "Trivial");
        jira.issue("PA-6", "PA", TESTING.id(), "Validar importación", "Luis", Duration.ofHours(1));
        jira.issue("PB-2", "PB", TESTING.id(), "Exportar a CSV", "Ana", Duration.ofHours(2));
        jira.issue("PB-3", "PB", TESTING.id(), "Sin prioridad", null, Duration.ofHours(3));
        jira.issuePriority.put("PA-6", "3");
        jira.issuePriority.put("PB-2", "4");
        long id = create(colorfulBoard("Equipo"));

        JsonNode testing = issues(id).get("columns").get(2).get("issues");
        assertThat(FakeJira.keys(testing)).containsExactly("PA-6", "PB-2", "PB-3");
        // El mismo estado tiene el color de su par: azul en PA y violeta en PB.
        assertThat(testing).extracting(i -> i.get("statusColor").asText()).containsExactly("blue", "violet", "violet");
        JsonNode configured = testing.get(0).get("priority");
        assertThat(configured.get("id").asText()).isEqualTo("3");
        assertThat(configured.get("name").asText()).isEqualTo("Importante");
        assertThat(configured.get("color").asText()).isEqualTo("gold");
        // Trivial no está en el tablero: llega con su nombre y sin color.
        JsonNode unconfigured = testing.get(1).get("priority");
        assertThat(unconfigured.get("name").asText()).isEqualTo("Trivial");
        assertThat(unconfigured.get("color").isNull()).isTrue();
        assertThat(testing.get(2).get("priority").isNull()).isTrue();
    }

    @Test
    void jr20_jr21_jr22_the_example_board_puts_each_ticket_in_its_column() {
        save(config());
        example();
        jira.issue("PA-7", "PA", DOING.id(), "Pantalla de alta", "Ana", Duration.ofHours(1));
        jira.issue("PB-3", "PB", ANALIZED.id(), "Informe mensual", null, Duration.ofHours(2));
        jira.issue("PA-6", "PA", TESTING.id(), "Validar importación", "Luis", Duration.ofHours(3));
        jira.issue("PB-2", "PB", TESTING.id(), "Exportar a CSV", "Ana", Duration.ofHours(4));
        jira.issue("PA-5", "PA", START.id(), "Nuevo filtro", "Luis", Duration.ofDays(1));
        jira.issue("PB-1", "PB", CLOSED.id(), "Cerrado hace poco", "Ana", Duration.ofDays(13));
        jira.issue("PA-1", "PA", FINISHED.id(), "Cerrado hace mucho", "Luis", Duration.ofDays(15));
        jira.issue("PA-4", "PA", START.id(), "Antiguo pero abierto", null, Duration.ofDays(200));
        long id = create(exampleBoard("Equipo"));

        JsonNode result = issues(id);
        assertThat(result.get("board").get("name").asText()).isEqualTo("Equipo");
        assertThat(result.get("columns")).extracting(c -> c.get("name").asText())
                .containsExactly("To do", "In progress", "Testing", "Closed");
        assertThat(column(result, 0)).containsExactly("PB-3", "PA-5", "PA-4");
        assertThat(column(result, 1)).containsExactly("PA-7");
        assertThat(column(result, 2)).containsExactly("PA-6", "PB-2");
        // JR-21: en la columna final, solo lo actualizado en los últimos 14 días.
        assertThat(column(result, 3)).containsExactly("PB-1");

        JsonNode ticket = result.get("columns").get(0).get("issues").get(0);
        assertThat(ticket.get("key").asText()).isEqualTo("PB-3");
        assertThat(ticket.get("summary").asText()).isEqualTo("Informe mensual");
        assertThat(ticket.get("project").asText()).isEqualTo("PB");
        assertThat(ticket.get("status").asText()).isEqualTo("analized");
        assertThat(ticket.get("assignee").isNull()).isTrue();
        // JR-20: las dos fechas, tal como las da Jira.
        assertThat(ticket.get("updated").asText()).isEqualTo(FakeJira.NOW.minus(Duration.ofHours(2)).toString());
        assertThat(ticket.get("created").asText()).isEqualTo(FakeJira.NOW.minus(Duration.ofHours(2)).minus(Duration.ofDays(10)).toString());
        assertThat(result.get("columns").get(1).get("issues").get(0).get("assignee").asText()).isEqualTo("Ana");
        assertThat(result.get("fetchedAt").asText()).isEqualTo(FakeJira.NOW.toString());
        assertThat(result.get("truncated").asBoolean()).isFalse();
        assertThat(result.get("missingStatuses")).isEmpty();

        FakeJira.Request search = jira.searches().get(0);
        assertThat(search.json().get("jql").asText()).isEqualTo(
                "(project = \"PA\" AND (status in (10001, 10002, 10003) OR (status in (10004) AND updated >= -14d)))"
                        + " OR (project = \"PB\" AND (status in (20001, 20002, 20003, 10003) OR (status in (20005) AND updated >= -14d)))"
                        + " ORDER BY updated DESC");
        assertThat(search.json().get("fields")).extracting(JsonNode::asText)
                .containsExactly("summary", "status", "assignee", "project", "priority", "created", "updated", "issuetype",
                        "parent");
        assertThat(search.json().get("maxResults").asInt()).isEqualTo(100);
    }

    @Test
    void jr21_jr22_the_same_status_id_can_go_to_different_columns_in_each_project() {
        save(config());
        example();
        jira.issue("PA-1", "PA", TESTING.id(), "En pruebas", null, Duration.ofDays(30));
        jira.issue("PB-1", "PB", TESTING.id(), "Para PB es cerrado", null, Duration.ofDays(30));
        jira.issue("PB-2", "PB", TESTING.id(), "Para PB es cerrado y reciente", null, Duration.ofDays(1));
        ObjectNode board = JSON.createObjectNode().put("name", "Mixto");
        board.putArray("projects").add("PA").add("PB");
        board.putArray("columns").add(column("Testing", status("PA", TESTING))).add(column("Closed", status("PB", TESTING)));
        JsonNode result = issues(create(board));
        assertThat(column(result, 0)).containsExactly("PA-1");
        assertThat(column(result, 1)).containsExactly("PB-2");
    }

    @Test
    void jr21_only_one_part_or_none_when_a_list_is_empty() {
        save(config());
        example();
        jira.issue("PA-1", "PA", FINISHED.id(), "Hecho", null, Duration.ofDays(1));
        ObjectNode onlyClosed = JSON.createObjectNode().put("name", "Cerrados");
        onlyClosed.putArray("projects").add("PA");
        onlyClosed.putArray("columns").add(column("Abiertos")).add(column("Cerrados", status("PA", FINISHED)));
        JsonNode result = issues(create(onlyClosed));
        assertThat(column(result, 1)).containsExactly("PA-1");
        assertThat(jira.searches().get(0).json().get("jql").asText())
                .isEqualTo("(project = \"PA\" AND ((status in (10004) AND updated >= -14d))) ORDER BY updated DESC");

        ObjectNode onlyOpen = JSON.createObjectNode().put("name", "Abiertos");
        onlyOpen.putArray("projects").add("PA").add("PB");
        onlyOpen.putArray("columns").add(column("Abiertos", status("PA", START))).add(column("Cerrados"));
        issues(create(onlyOpen));
        assertThat(jira.searches().get(1).json().get("jql").asText())
                .isEqualTo("(project = \"PA\" AND (status in (10001))) ORDER BY updated DESC");

        ObjectNode none = JSON.createObjectNode().put("name", "Vacío");
        none.putArray("projects").add("PA");
        none.putArray("columns").add(column("Una"));
        JsonNode empty = issues(create(none));
        assertThat(empty.get("columns").get(0).get("issues")).isEmpty();
        assertThat(jira.searches()).hasSize(2);
    }

    @Test
    void jr20_statuses_that_jira_no_longer_has_are_reported_and_left_out_of_the_query() {
        save(config());
        example();
        jira.issue("PB-1", "PB", CREATED.id(), "Sigue", null, Duration.ofDays(1));
        ObjectNode board = exampleBoard("Equipo");
        ((ArrayNode) board.get("projects")).add("PGONE");
        ((ArrayNode) board.get("columns").get(0).get("statuses"))
                .add(JSON.createObjectNode().put("project", "PB").put("id", "29999").put("name", "borrado"))
                .add(JSON.createObjectNode().put("project", "PGONE").put("id", "30001").put("name", "nuevo"));
        JsonNode result = issues(create(board));
        assertThat(result.get("missingStatuses")).hasSize(2);
        JsonNode first = result.get("missingStatuses").get(0);
        assertThat(first.get("project").asText()).isEqualTo("PB");
        assertThat(first.get("id").asText()).isEqualTo("29999");
        assertThat(first.get("name").asText()).isEqualTo("borrado");
        assertThat(first.get("column").asText()).isEqualTo("To do");
        assertThat(result.get("missingStatuses").get(1).get("project").asText()).isEqualTo("PGONE");
        String jql = jira.searches().get(0).json().get("jql").asText();
        assertThat(jql).doesNotContain("29999").doesNotContain("PGONE");
        assertThat(column(result, 0)).containsExactly("PB-1");
    }

    @Test
    void jr23_at_most_a_thousand_tickets_are_read() {
        save(config());
        example();
        for (int i = 0; i < 1050; i++) {
            jira.issue("PA-" + (2000 - i), "PA", START.id(), "Ticket " + i, null, Duration.ofMinutes(i));
        }
        JsonNode result = issues(create(exampleBoard("Grande")));
        assertThat(result.get("columns").get(0).get("issues")).hasSize(1000);
        assertThat(column(result, 0).get(0)).isEqualTo("PA-2000");
        assertThat(result.get("truncated").asBoolean()).isTrue();
        assertThat(jira.searches()).hasSize(10);
        assertThat(jira.searches().get(1).json().get("nextPageToken").asText()).isEqualTo("100");

        jira.issues.subList(1000, 1050).clear();
        jira.requests.clear();
        JsonNode exact = issues(TestApi.json(api.get(BASE + "/boards")).get("boards").get(0).get("id").asLong());
        assertThat(exact.get("truncated").asBoolean()).isFalse();
    }

    @Test
    void jr24_jr25_only_reads_from_jira_and_logs_no_user_data() {
        save(config());
        example();
        jira.issue("PA-7", "PA", DOING.id(), "Resumen secreto", "Ana", Duration.ofHours(1));
        long id = create(exampleBoard("Equipo"));
        Logger logger = (Logger) LoggerFactory.getLogger(JiraApp.class);
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        logged.start();
        logger.addAppender(logged);
        try {
            api.post(BASE + "/connection/test", "");
            api.get(BASE + "/projects?query=P");
            api.get(BASE + "/projects/PA/statuses");
            api.get(BASE + "/priorities");
            issues(id);
        } finally {
            logger.detachAppender(logged);
        }
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.method().equals("GET")
                || (r.method().equals("POST") && r.uri().getPath().equals("/rest/api/3/search/jql"))).isTrue());
        assertThat(jira.requests).allSatisfy(r -> assertThat(r.uri().toString()).startsWith(FakeJira.SITE + "/rest/api/3/"));
        assertThat(logged.list).extracting(ILoggingEvent::getFormattedMessage)
                .containsExactly("Tablero " + id + " consultado: 1 tickets");
    }

    // --- Filtros (JR-26, JR-27) ---

    /** Un filtro con todos los criterios, con valores inventados. */
    private static ObjectNode fullFilter(String name) {
        ObjectNode f = JSON.createObjectNode().put("name", name);
        ObjectNode statuses = f.putObject("statuses").put("mode", "include");
        statuses.putArray("values").add("doing").add("testing");
        ObjectNode priorities = f.putObject("priorities").put("mode", "exclude").put("none", true);
        priorities.putArray("values").add("Trivial");
        ObjectNode assignees = f.putObject("assignees").put("mode", "include").put("none", false);
        assignees.putArray("values").add("Ana");
        f.putObject("created").put("moreThanDays", 30).putNull("lessThanDays").putNull("from").putNull("to");
        f.putObject("updated").putNull("moreThanDays").put("lessThanDays", 7).put("from", "2026-11-01").put("to", "2026-11-30");
        return f;
    }

    private long createFilter(ObjectNode filter) {
        HttpResponse<String> r = api.post(BASE + "/filters", filter.toString());
        assertThat(r.statusCode()).as(r.body()).isEqualTo(201);
        return TestApi.json(r).get("id").asLong();
    }

    private void assertInvalidFilter(ObjectNode filter, String field) {
        HttpResponse<String> r = api.post(BASE + "/filters", filter.toString());
        assertError(r, 400, "invalid_filter");
        assertThat(TestApi.json(r).get("details").get("field").asText()).as(filter.toString()).isEqualTo(field);
    }

    @Test
    void jr26_jr27_filters_are_created_listed_replaced_and_deleted_without_contacting_jira() {
        assertThat(TestApi.json(api.get(BASE + "/filters")).get("filters")).isEmpty();
        long id = createFilter(fullFilter("Míos"));
        ObjectNode onlyAge = JSON.createObjectNode().put("name", "Viejos");
        onlyAge.putObject("created").put("moreThanDays", 90);
        long second = createFilter(onlyAge);

        JsonNode list = TestApi.json(api.get(BASE + "/filters")).get("filters");
        assertThat(list).extracting(f -> f.get("name").asText()).containsExactly("Míos", "Viejos");
        JsonNode first = list.get(0);
        assertThat(first.get("id").asLong()).isEqualTo(id);
        assertThat(first.get("statuses").get("mode").asText()).isEqualTo("include");
        assertThat(first.get("statuses").get("values")).extracting(JsonNode::asText).containsExactly("doing", "testing");
        assertThat(first.get("priorities").get("none").asBoolean()).isTrue();
        assertThat(first.get("created").get("moreThanDays").asInt()).isEqualTo(30);
        assertThat(first.get("created").get("from").isNull()).isTrue();
        assertThat(first.get("updated").get("to").asText()).isEqualTo("2026-11-30");
        // JR-27: un criterio que no viene se guarda como null.
        JsonNode viejos = list.get(1);
        assertThat(viejos.get("statuses").isNull()).isTrue();
        assertThat(viejos.get("created").get("lessThanDays").isNull()).isTrue();

        ObjectNode renamed = fullFilter("Solo Ana");
        renamed.putNull("statuses");
        HttpResponse<String> put = api.put(BASE + "/filters/" + id, renamed.toString());
        assertThat(put.statusCode()).as(put.body()).isEqualTo(200);
        JsonNode after = TestApi.json(api.get(BASE + "/filters")).get("filters").get(0);
        assertThat(after.get("name").asText()).isEqualTo("Solo Ana");
        assertThat(after.get("statuses").isNull()).isTrue();
        // El mismo nombre que otro, sin distinguir mayúsculas.
        HttpResponse<String> repeated = api.put(BASE + "/filters/" + id, fullFilter("VIEJOS").toString());
        assertError(repeated, 400, "invalid_filter");
        assertError(api.put(BASE + "/filters/999", fullFilter("Otro").toString()), 404, "not_found");

        assertThat(api.send("DELETE", BASE + "/filters/" + second, null).statusCode()).isEqualTo(204);
        assertError(api.send("DELETE", BASE + "/filters/" + second, null), 404, "not_found");
        assertError(api.send("DELETE", BASE + "/filters/abc", null), 404, "not_found");
        assertThat(TestApi.json(api.get(BASE + "/filters")).get("filters")).hasSize(1);
        assertThat(jira.requests).isEmpty();
    }

    @Test
    void jr26_filters_survive_a_restart_and_there_can_be_thirty_at_most() {
        for (int i = 1; i <= 30; i++) {
            createFilter(fullFilter("Filtro " + i));
        }
        assertError(api.post(BASE + "/filters", fullFilter("Uno más").toString()), 409, "too_many_filters");
        stop();
        start();
        JsonNode list = TestApi.json(api.get(BASE + "/filters")).get("filters");
        assertThat(list).hasSize(30);
        assertThat(list.get(0).get("assignees").get("values").get(0).asText()).isEqualTo("Ana");
    }

    @Test
    void jr27_a_filter_that_does_not_follow_the_rules_is_rejected() {
        assertInvalidFilter(fullFilter(""), "name");
        assertInvalidFilter(fullFilter("x".repeat(41)), "name");
        assertInvalidFilter(JSON.createObjectNode().put("name", "Vacío"), "criteria");

        ObjectNode badMode = fullFilter("Modo");
        ((ObjectNode) badMode.get("statuses")).put("mode", "maybe");
        assertInvalidFilter(badMode, "statuses");
        ObjectNode noValues = fullFilter("Sin valores");
        ((ObjectNode) noValues.get("assignees")).putArray("values");
        assertInvalidFilter(noValues, "assignees");
        // «Sin prioridad» basta, pero los estados no tienen «ninguno».
        ObjectNode onlyNone = JSON.createObjectNode().put("name", "Sin prioridad");
        onlyNone.putObject("priorities").put("mode", "include").put("none", true).putArray("values");
        createFilter(onlyNone);
        ObjectNode statusNone = fullFilter("Estado ninguno");
        ((ObjectNode) statusNone.get("statuses")).put("none", true);
        assertInvalidFilter(statusNone, "statuses");
        ObjectNode repeated = fullFilter("Repetido");
        ((ArrayNode) repeated.get("statuses").get("values")).add("DOING");
        assertInvalidFilter(repeated, "statuses");
        ObjectNode tooMany = fullFilter("Muchos");
        ArrayNode values = ((ObjectNode) tooMany.get("assignees")).putArray("values");
        for (int i = 0; i < 101; i++) {
            values.add("Persona " + i);
        }
        assertInvalidFilter(tooMany, "assignees");

        ObjectNode emptyDates = fullFilter("Fechas vacías");
        emptyDates.putObject("created");
        assertInvalidFilter(emptyDates, "created");
        ObjectNode negative = fullFilter("Negativo");
        ((ObjectNode) negative.get("created")).put("moreThanDays", -1);
        assertInvalidFilter(negative, "created");
        ObjectNode tooOld = fullFilter("Demasiado");
        ((ObjectNode) tooOld.get("created")).put("moreThanDays", 3651);
        assertInvalidFilter(tooOld, "created");
        ObjectNode fraction = fullFilter("Fracción");
        ((ObjectNode) fraction.get("created")).put("moreThanDays", 1.5);
        assertInvalidFilter(fraction, "created");
        ObjectNode crossed = fullFilter("Cruzado");
        ((ObjectNode) crossed.get("updated")).put("moreThanDays", 7);
        assertInvalidFilter(crossed, "updated");
        ObjectNode badDate = fullFilter("Fecha");
        ((ObjectNode) badDate.get("updated")).put("from", "2026-02-30");
        assertInvalidFilter(badDate, "updated");
        ObjectNode reversed = fullFilter("Al revés");
        ((ObjectNode) reversed.get("updated")).put("from", "2026-12-01");
        assertInvalidFilter(reversed, "updated");
        assertThat(TestApi.json(api.get(BASE + "/filters")).get("filters")).hasSize(1);
    }
}
