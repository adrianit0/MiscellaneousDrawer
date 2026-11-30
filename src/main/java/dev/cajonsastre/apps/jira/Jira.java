package dev.cajonsastre.apps.jira;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.platform.ApiError;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * JR-05 a JR-11, JR-19, JR-21, JR-24, JR-28, JR-29, JR-60, JR-62, JR-81: la API REST 3 de Jira Cloud. Solo estas
 * llamadas, todas de lectura: el usuario, los campos, los proyectos, los estados de un proyecto, las prioridades, la
 * búsqueda de tickets, el historial de estados, el icono de un tipo y el detalle de un ticket con sus comentarios.
 */
final class Jira {

    /** JR-10 */
    static final int PROJECT_PAGE = 50;
    static final int MAX_PROJECTS = 200;
    /** JR-21, JR-23 */
    static final int ISSUE_PAGE = 100;
    static final List<String> FIELDS = List.of("summary", "status", "assignee", "project", "priority", "created", "updated",
            "issuetype", "parent");
    /** JR-19 */
    static final int PRIORITY_PAGE = 50;
    static final int MAX_PRIORITIES = 200;
    /** JR-60: los campos del detalle de un ticket. */
    static final String DETAIL_FIELDS = "summary,status,issuetype,priority,assignee,reporter,created,updated,description,"
            + "parent,subtasks,issuelinks,attachment,labels,components";
    /** JR-62 */
    static final int COMMENT_PAGE = 100;
    static final int MAX_COMMENTS = 200;
    /** JR-81 */
    static final int CHANGE_PAGE = 1000;
    static final int MAX_CHANGE_PAGES = 100;
    /** JR-81: la fecha de Jira con la zona sin dos puntos, como +0100. */
    private static final DateTimeFormatter COMPACT_OFFSET = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss[.SSS]Z");

    private static final ObjectMapper JSON = new ObjectMapper();

    record Project(String key, String name) {
    }

    /** JR-11: category es new, indeterminate o done. */
    record Status(String id, String name, String category) {
    }

    /** JR-19 */
    record Priority(String id, String name) {
    }

    /** JR-08 */
    record Field(String id, String name) {
    }

    /** JR-20: el tipo de un ticket; hierarchyLevel es 0 si Jira no lo da. */
    record IssueType(String id, String name, int hierarchyLevel) {
    }

    /**
     * JR-20: customer es el texto del campo del cliente (JR-28) o null; priorityId y priorityName son null si el ticket
     * no tiene prioridad; created y updated, como los da Jira; type es null si no tiene un tipo válido; parent es la
     * clave del padre si cumple JR-63, o null; id es el identificador numérico de Jira (JR-81), o null si no lo es;
     * creatorId es el accountId de quien lo creó, si se pidió el campo creator y lo tiene (JR-101), o null.
     */
    record Issue(String key, String summary, String project, String statusId, String status, String assignee,
                 String customer, String priorityId, String priorityName, String created, String updated,
                 IssueType type, String parent, String id, String creatorId) {
    }

    /** JR-81: un cambio de estado, con su fecha y los identificadores del estado de antes y del de después. */
    record Change(Instant at, String from, String to) {
    }

    /** JR-81: los cambios de estado de cada ticket por su identificador, por fecha; truncated si había más páginas. */
    record History(Map<String, List<Change>> changes, boolean truncated) {
    }

    /**
     * JR-81, JR-103: un elemento del historial: su fecha, su campo (fieldId, o field si no lo tiene), el accountId de
     * quien lo hizo (o null), los valores de antes y de después (from, to) y el nombre del de después (toString).
     */
    record FieldChange(Instant at, String field, String authorId, String from, String to, String toName) {
    }

    /** JR-81, JR-101: los elementos del historial de cada ticket por su identificador, por fecha. */
    record FieldHistory(Map<String, List<FieldChange>> changes, boolean truncated) {
    }

    /** JR-23: truncated si Jira tiene más de los devueltos. */
    record Search(List<Issue> issues, boolean truncated) {
    }

    /** JR-62: los comentarios tal como los da Jira, del más reciente al más antiguo; truncated si hay más. */
    record Comments(List<JsonNode> comments, boolean truncated) {
    }

    private final Transport transport;

    Jira(Transport transport) {
        this.transport = transport;
    }

    /** JR-06: el nombre visible de la cuenta del token. */
    String myself(JiraConfig config) throws InterruptedException {
        JsonNode me = ok(call(config, "GET", uri(config, "/myself"), null));
        return me.path("displayName").asText(config.email());
    }

    /** JR-101: el accountId de la cuenta del token, o null si Jira no lo da. */
    String accountId(JiraConfig config) throws InterruptedException {
        JsonNode me = ok(call(config, "GET", uri(config, "/myself"), null));
        String id = me.path("accountId").asText("");
        return id.isBlank() ? null : id;
    }

    /** JR-08: los campos personalizados con un identificador válido, por nombre y después por identificador. */
    List<Field> fields(JiraConfig config) throws InterruptedException {
        Collator byName = Collator.getInstance(Locale.forLanguageTag("es"));
        byName.setStrength(Collator.PRIMARY);
        List<Field> out = new ArrayList<>();
        for (JsonNode f : ok(call(config, "GET", uri(config, "/field"), null))) {
            String id = f.path("id").asText("");
            if (f.path("custom").asBoolean(false) && JiraConfig.CUSTOM_FIELD.matcher(id).matches()) {
                out.add(new Field(id, f.path("name").asText(id)));
            }
        }
        out.sort(Comparator.comparing(Field::name, byName).thenComparing(Field::id));
        return out;
    }

    /** JR-10: los proyectos que contienen query en la clave o el nombre, por clave, hasta 200. */
    List<Project> projects(JiraConfig config, String query) throws InterruptedException {
        List<Project> out = new ArrayList<>();
        int start = 0;
        while (out.size() < MAX_PROJECTS) {
            String q = "query=" + enc(query == null ? "" : query) + "&orderBy=key&maxResults=" + PROJECT_PAGE
                    + "&startAt=" + start;
            JsonNode page = ok(call(config, "GET", uri(config, "/project/search?" + q), null));
            JsonNode values = page.path("values");
            for (JsonNode p : values) {
                if (out.size() < MAX_PROJECTS && p.hasNonNull("key")) {
                    out.add(new Project(p.path("key").asText(), p.path("name").asText(p.path("key").asText())));
                }
            }
            if (values.isEmpty() || page.path("isLast").asBoolean(true)) {
                break;
            }
            start += values.size();
        }
        return out;
    }

    /** JR-19: las prioridades del sitio, en el orden de Jira, hasta 200. */
    List<Priority> priorities(JiraConfig config) throws InterruptedException {
        List<Priority> out = new ArrayList<>();
        int start = 0;
        while (out.size() < MAX_PRIORITIES) {
            String q = "maxResults=" + PRIORITY_PAGE + "&startAt=" + start;
            JsonNode page = ok(call(config, "GET", uri(config, "/priority/search?" + q), null));
            JsonNode values = page.path("values");
            for (JsonNode p : values) {
                String id = p.path("id").asText("");
                if (out.size() < MAX_PRIORITIES && Board.PRIORITY_ID.matcher(id).matches()) {
                    out.add(new Priority(id, p.path("name").asText(id)));
                }
            }
            if (values.isEmpty() || page.path("isLast").asBoolean(true)) {
                break;
            }
            start += values.size();
        }
        return out;
    }

    /** JR-11: los estados del proyecto, sin repetir los que comparten sus tipos de incidencia. */
    List<Status> statuses(JiraConfig config, String projectKey) throws InterruptedException {
        return parseStatuses(ok(call(config, "GET", uri(config, "/project/" + enc(projectKey) + "/statuses"), null)));
    }

    /** JR-20: como {@link #statuses}, pero vacío si el proyecto ya no existe o no se puede ver (404). */
    Optional<List<Status>> statusesIfExists(JiraConfig config, String projectKey) throws InterruptedException {
        Transport.Reply reply = call(config, "GET", uri(config, "/project/" + enc(projectKey) + "/statuses"), null);
        if (reply.status() == 404) {
            return Optional.empty();
        }
        return Optional.of(parseStatuses(ok(reply)));
    }

    private static List<Status> parseStatuses(JsonNode types) {
        List<Status> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode type : types) {
            for (JsonNode s : type.path("statuses")) {
                String id = s.path("id").asText(null);
                if (id != null && seen.add(id)) {
                    out.add(new Status(id, s.path("name").asText(id),
                            s.path("statusCategory").path("key").asText("indeterminate")));
                }
            }
        }
        return out;
    }

    /** JR-21, JR-23: los tickets del JQL siguiendo nextPageToken, hasta max, con el campo del cliente si lo hay. */
    Search search(JiraConfig config, String jql, int max) throws InterruptedException {
        return search(config, jql, max, List.of());
    }

    /** JR-101: como {@link #search(JiraConfig, String, int)}, pidiendo además los campos extra, como creator. */
    Search search(JiraConfig config, String jql, int max, List<String> extra) throws InterruptedException {
        String customerField = config.customerField();
        List<String> fields = new ArrayList<>(FIELDS);
        if (customerField != null) {
            fields.add(customerField);
        }
        fields.addAll(extra);
        List<Issue> out = new ArrayList<>();
        String token = null;
        while (true) {
            ObjectNode body = JSON.createObjectNode();
            body.put("jql", jql);
            body.putPOJO("fields", fields);
            body.put("maxResults", ISSUE_PAGE);
            if (token != null) {
                body.put("nextPageToken", token);
            }
            JsonNode page = ok(call(config, "POST", uri(config, "/search/jql"), body.toString()));
            JsonNode issues = page.path("issues");
            for (JsonNode i : issues) {
                if (out.size() == max) {
                    return new Search(out, true);
                }
                out.add(parse(i, customerField));
            }
            token = page.path("nextPageToken").asText(null);
            boolean last = page.path("isLast").asBoolean(token == null) || token == null || issues.isEmpty();
            if (last) {
                return new Search(out, false);
            }
            if (out.size() == max) {
                return new Search(out, true);
            }
        }
    }

    /**
     * JR-81: los cambios de estado de los tickets, por su identificador numérico (como mucho 1000), siguiendo
     * nextPageToken hasta 100 páginas. Los de cada ticket, por su fecha; a igual fecha, en el orden de Jira.
     */
    History statusChanges(JiraConfig config, List<String> ids) throws InterruptedException {
        FieldHistory history = changes(config, ids, List.of("status"));
        Map<String, List<Change>> out = new HashMap<>();
        history.changes().forEach((id, list) -> out.put(id, list.stream()
                .map(c -> new Change(c.at(), c.from(), c.to())).toList()));
        return new History(out, history.truncated());
    }

    /**
     * JR-81, JR-101: los elementos del historial de los campos fieldIds de los tickets, por su identificador numérico
     * (como mucho 1000), siguiendo nextPageToken hasta 100 páginas. Los de cada ticket, por su fecha; a igual fecha,
     * en el orden de Jira. Los de otros campos o con una fecha que no se entiende no se devuelven.
     */
    FieldHistory changes(JiraConfig config, List<String> ids, List<String> fieldIds) throws InterruptedException {
        Map<String, List<FieldChange>> out = new HashMap<>();
        if (ids.isEmpty()) {
            return new FieldHistory(out, false);
        }
        Set<String> asked = new HashSet<>(ids);
        String token = null;
        for (int page = 0; page < MAX_CHANGE_PAGES; page++) {
            ObjectNode body = JSON.createObjectNode();
            body.putPOJO("issueIdsOrKeys", ids);
            body.putPOJO("fieldIds", fieldIds);
            body.put("maxResults", CHANGE_PAGE);
            if (token != null) {
                body.put("nextPageToken", token);
            }
            JsonNode reply = ok(call(config, "POST", uri(config, "/changelog/bulkfetch"), body.toString()));
            for (JsonNode log : reply.path("issueChangeLogs")) {
                String issueId = log.path("issueId").asText("");
                if (!asked.contains(issueId)) {
                    continue;
                }
                for (JsonNode history : log.path("changeHistories")) {
                    Instant at = instant(history.get("created"));
                    if (at == null) {
                        continue;
                    }
                    String author = history.path("author").path("accountId").asText("");
                    for (JsonNode item : history.path("items")) {
                        String field = item.hasNonNull("fieldId") ? item.path("fieldId").asText() : item.path("field").asText("");
                        if (fieldIds.contains(field)) {
                            out.computeIfAbsent(issueId, k -> new ArrayList<>()).add(new FieldChange(at, field,
                                    author.isBlank() ? null : author, item.path("from").asText(null),
                                    item.path("to").asText(null), item.path("toString").asText(null)));
                        }
                    }
                }
            }
            token = reply.path("nextPageToken").asText(null);
            if (token == null || token.isEmpty()) {
                out.values().forEach(list -> list.sort(Comparator.comparing(FieldChange::at)));
                return new FieldHistory(out, false);
            }
        }
        out.values().forEach(list -> list.sort(Comparator.comparing(FieldChange::at)));
        return new FieldHistory(out, true);
    }

    /**
     * JR-81, JR-82: una fecha de Jira: un texto ISO 8601 con la zona como +01:00, +0100 o Z, o un número de segundos
     * (menor que 10^11) o de milisegundos. null si no se entiende.
     */
    static Instant instant(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isNumber()) {
            long n = value.asLong();
            return n < 100_000_000_000L ? Instant.ofEpochSecond(n) : Instant.ofEpochMilli(n);
        }
        return value.isTextual() ? instant(value.asText()) : null;
    }

    /** JR-82: una fecha de Jira en texto, o null si no se entiende. */
    static Instant instant(String text) {
        if (text == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeException e) {
            try {
                return OffsetDateTime.parse(text, COMPACT_OFFSET).toInstant();
            } catch (DateTimeException again) {
                return null;
            }
        }
    }

    /** JR-60: el ticket con los campos del detalle, tal como lo da Jira. La clave ya cumple JR-63. */
    JsonNode issue(JiraConfig config, String key) throws InterruptedException {
        return ok(call(config, "GET", uri(config, "/issue/" + enc(key) + "?fields=" + DETAIL_FIELDS), null));
    }

    /** JR-29: la URL del icono del tipo, tal como la da Jira, o null. El identificador ya es válido. */
    String issueTypeIconUrl(JiraConfig config, String id) throws InterruptedException {
        return ok(call(config, "GET", uri(config, "/issuetype/" + enc(id)), null)).path("iconUrl").asText(null);
    }

    /** JR-05, JR-29: un GET binario a una URL del sitio, o null si no hay contacto. */
    Transport.Binary download(JiraConfig config, URI uri, int max) throws InterruptedException {
        try {
            return transport.fetch(uri, Map.of("Authorization", config.authorization(), "Accept", "image/*"), max);
        } catch (IOException e) {
            return null;
        }
    }

    /** JR-101: los max comentarios más recientes del ticket, tal como los da Jira, del más reciente al más antiguo. */
    List<JsonNode> latestComments(JiraConfig config, String key, int max) throws InterruptedException {
        String q = "orderBy=-created&maxResults=" + max;
        List<JsonNode> out = new ArrayList<>();
        ok(call(config, "GET", uri(config, "/issue/" + enc(key) + "/comment?" + q), null)).path("comments").forEach(out::add);
        return out;
    }

    /** JR-62: los comentarios más recientes, hasta 200. */
    Comments comments(JiraConfig config, String key) throws InterruptedException {
        List<JsonNode> out = new ArrayList<>();
        int start = 0;
        while (true) {
            String q = "orderBy=-created&maxResults=" + COMMENT_PAGE + "&startAt=" + start;
            JsonNode page = ok(call(config, "GET", uri(config, "/issue/" + enc(key) + "/comment?" + q), null));
            JsonNode values = page.path("comments");
            for (JsonNode c : values) {
                if (out.size() == MAX_COMMENTS) {
                    return new Comments(out, true);
                }
                out.add(c);
            }
            start += values.size();
            int total = page.path("total").asInt(start);
            if (values.isEmpty() || start >= total) {
                return new Comments(out, false);
            }
            if (out.size() == MAX_COMMENTS) {
                return new Comments(out, true);
            }
        }
    }

    private static Issue parse(JsonNode issue, String customerField) {
        JsonNode f = issue.path("fields");
        JsonNode assignee = f.get("assignee");
        JsonNode priority = f.get("priority");
        boolean hasPriority = priority != null && priority.hasNonNull("id");
        JsonNode type = f.path("issuetype");
        String typeId = type.path("id").asText("");
        IssueType issueType = Board.STATUS_ID.matcher(typeId).matches()
                ? new IssueType(typeId, type.path("name").asText(typeId), type.path("hierarchyLevel").asInt(0))
                : null;
        // JR-20: la clave del padre, solo si cumple JR-63.
        String parent = f.path("parent").path("key").asText("");
        return new Issue(issue.path("key").asText(), f.path("summary").asText(""), f.path("project").path("key").asText(""),
                f.path("status").path("id").asText(""), f.path("status").path("name").asText(""),
                assignee == null || assignee.isNull() ? null : assignee.path("displayName").asText(null),
                customerField == null ? null : customer(f.get(customerField)),
                hasPriority ? priority.path("id").asText() : null,
                hasPriority ? priority.path("name").asText(priority.path("id").asText()) : null,
                f.path("created").asText(null), f.path("updated").asText(null), issueType,
                IssueDetail.ISSUE_KEY.matcher(parent).matches() ? parent : null,
                Board.STATUS_ID.matcher(issue.path("id").asText("")).matches() ? issue.path("id").asText() : null,
                f.path("creator").path("accountId").asText(null));
    }

    /** JR-28: el texto del valor del campo del cliente, según su tipo en Jira, o null. */
    static String customer(JsonNode value) {
        if (value != null && value.isArray()) {
            List<String> parts = new ArrayList<>();
            for (JsonNode element : value) {
                String text = single(element);
                if (text != null) {
                    parts.add(text);
                }
            }
            return parts.isEmpty() ? null : String.join(", ", parts);
        }
        return single(value);
    }

    /** JR-28: un texto o un número tal cual; de un objeto, displayName, value o name, el primero que sea un texto. */
    private static String single(JsonNode value) {
        String text = null;
        if (value == null) {
            return null;
        } else if (value.isTextual() || value.isNumber()) {
            text = value.asText();
        } else if (value.isObject()) {
            for (String key : List.of("displayName", "value", "name")) {
                JsonNode n = value.get(key);
                if (n != null && n.isTextual()) {
                    text = n.asText();
                    break;
                }
            }
        }
        if (text == null || text.isBlank()) {
            return null;
        }
        return text.strip();
    }

    // --- Llamadas ---

    private static URI uri(JiraConfig config, String tail) {
        return URI.create(config.siteUrl() + "/rest/api/3" + tail);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** JR-05, JR-07: sin respuesta, 502 «No hay contacto con Jira». */
    private Transport.Reply call(JiraConfig config, String method, URI uri, String body) throws InterruptedException {
        Map<String, String> headers = body == null
                ? Map.of("Authorization", config.authorization(), "Accept", "application/json")
                : Map.of("Authorization", config.authorization(), "Accept", "application/json",
                "Content-Type", "application/json");
        try {
            return transport.send(method, uri, headers, body);
        } catch (IOException e) {
            throw new ApiError(502, "jira_unreachable", "No hay contacto con Jira");
        }
    }

    /** JR-07: el cuerpo de una respuesta 2xx, o el error para el usuario. */
    private static JsonNode ok(Transport.Reply reply) {
        if (reply.status() >= 200 && reply.status() < 300) {
            try {
                return JSON.readTree(reply.body() == null || reply.body().isBlank() ? "{}" : reply.body());
            } catch (IOException e) {
                throw new ApiError(502, "jira_error", "Jira respondió algo que no es JSON");
            }
        }
        throw new ApiError(502, "jira_error", message(reply));
    }

    /** JR-07 */
    static String message(Transport.Reply reply) {
        return switch (reply.status()) {
            case 401 -> "El email o el token no son válidos";
            case 403 -> "Tu cuenta no tiene permiso para ver esto";
            case 404 -> "No existe en Jira";
            case 429 -> "Jira limita las peticiones: prueba de nuevo en un minuto";
            default -> {
                String first = null;
                try {
                    first = JSON.readTree(reply.body() == null ? "{}" : reply.body()).path("errorMessages").path(0).asText(null);
                } catch (IOException e) {
                    // Sin cuerpo JSON: se dice el estado.
                }
                yield first == null || first.isBlank() ? "Jira respondió con el error HTTP " + reply.status() : first;
            }
        };
    }
}
