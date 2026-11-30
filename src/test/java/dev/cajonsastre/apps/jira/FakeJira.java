package dev.cajonsastre.apps.jira;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Jira Cloud simulado, para probar la mini app sin contactar con ningún servidor (ADR-0027). Entiende las llamadas de
 * {@link Jira} y evalúa el JQL que arma {@link IssueQuery}. Todos los datos son inventados (S-31).
 */
final class FakeJira implements Transport {

    static final String SITE = "https://empresa-inventada.atlassian.net";
    static final String EMAIL = "persona@example.test";
    static final String TOKEN = "token-inventado-0123456789";
    static final Instant NOW = Instant.parse("2026-11-23T10:00:00Z");
    /** JR-101: el accountId de la cuenta del token. */
    static final String ME = "cuenta-del-usuario";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern CLAUSE = Pattern.compile("\\(project = \"([A-Z0-9_]+)\" AND \\((.*?)\\)\\)(?= OR \\(project| ORDER BY)");
    private static final Pattern CLOSED = Pattern.compile("\\(status in \\(([^)]*)\\) AND updated >= -(\\d+)d\\)");
    private static final Pattern OPEN = Pattern.compile("status in \\(([^)]*)\\)");

    record Request(String method, URI uri, Map<String, String> headers, String body) {
        Map<String, String> query() {
            Map<String, String> out = new HashMap<>();
            String raw = uri.getRawQuery();
            if (raw != null) {
                for (String pair : raw.split("&")) {
                    int eq = pair.indexOf('=');
                    out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            return out;
        }

        JsonNode json() {
            try {
                return JSON.readTree(body);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    record Status(String id, String name, String category) {
    }

    record Issue(String key, String project, String statusId, String summary, String assignee, Instant updated) {
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    final Map<String, String> projects = new LinkedHashMap<>();
    /** Los estados de cada proyecto, por tipo de incidencia. */
    final Map<String, List<List<Status>>> statuses = new LinkedHashMap<>();
    /** Del actualizado más recientemente al más antiguo. */
    final List<Issue> issues = new CopyOnWriteArrayList<>();
    /** JR-19: las prioridades del sitio, por identificador, en orden. */
    final Map<String, String> priorities = new LinkedHashMap<>();
    /** JR-20: la prioridad de cada ticket, por su clave; el que no está no tiene prioridad. */
    final Map<String, String> issuePriority = new HashMap<>();
    /** JR-08: lo que devuelve GET /field, tal cual. */
    final ArrayNode fields = JSON.createArrayNode();
    /** JR-28: el valor del campo del cliente de cada ticket, por su clave; el que no está no tiene valor. */
    final Map<String, JsonNode> issueCustomer = new HashMap<>();
    /** JR-20, JR-29: los tipos del sitio, por identificador, como los da GET /issuetype/{id}. */
    final Map<String, ObjectNode> issueTypes = new LinkedHashMap<>();
    /** JR-20: el tipo de cada ticket, por su clave; el que no está no tiene tipo. */
    final Map<String, String> issueType = new HashMap<>();
    /** JR-20, JR-21: la clave del padre de cada ticket, por su clave; el que no está no tiene padre. */
    final Map<String, String> issueParent = new HashMap<>();
    /** JR-29: lo que responde cada URL de icono; la que no está responde 404. */
    final Map<String, Binary> icons = new HashMap<>();
    /** JR-29: si es true, las descargas binarias no tienen contacto. */
    volatile boolean iconsOffline;
    /** JR-60: el ticket que devuelve GET /issue/{clave}, por su clave, con su key y sus fields. */
    final Map<String, ObjectNode> details = new HashMap<>();
    /** JR-62: los comentarios de cada ticket, del más antiguo al más reciente. */
    final Map<String, List<ObjectNode>> comments = new HashMap<>();
    /** JR-82: la fecha de creación de cada ticket, por su clave; el que no está se creó diez días antes de actualizarse. */
    final Map<String, String> issueCreated = new HashMap<>();
    /** JR-81: los cambios de estado de cada ticket, por su clave, como los da bulkfetch (del más antiguo al más reciente). */
    final Map<String, List<ObjectNode>> histories = new HashMap<>();
    /** JR-101: el accountId de quien creó cada ticket, por su clave; el que no está no lo da. */
    final Map<String, String> issueCreator = new HashMap<>();
    /** JR-81: cuántos cambios da bulkfetch por página, como mucho; null, los que pida maxResults. */
    volatile Integer changePage;
    volatile boolean offline;
    /** Si no es null, la respuesta a todas las llamadas. */
    volatile Reply forced;

    void project(String key, String name, Status... list) {
        projects.put(key, name);
        // Dos tipos de incidencia con los mismos estados: JR-11 no los repite.
        statuses.put(key, List.of(List.of(list), List.of(list)));
    }

    void issue(String key, String project, String statusId, String summary, String assignee, Duration age) {
        issues.add(new Issue(key, project, statusId, summary, assignee, NOW.minus(age)));
    }

    /** JR-20, JR-29: un tipo con su icono en el sitio simulado. */
    ObjectNode type(String id, String name, int level, String iconUrl) {
        ObjectNode t = JSON.createObjectNode().put("id", id).put("name", name).put("hierarchyLevel", level);
        if (iconUrl != null) {
            t.put("iconUrl", iconUrl);
        }
        issueTypes.put(id, t);
        return t;
    }

    /** JR-81: el identificador numérico de un ticket, el que da la búsqueda. */
    String idOf(String key) {
        for (int i = 0; i < issues.size(); i++) {
            if (issues.get(i).key().equals(key)) {
                return String.valueOf(10_000 + i);
            }
        }
        return "0";
    }

    /** JR-81: un cambio de estado del ticket en at, con su fecha como texto ISO de Jira (+0000). */
    ObjectNode change(String key, Instant at, String from, String to) {
        String created = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ")
                .format(at.atOffset(java.time.ZoneOffset.UTC));
        return change(key, JSON.getNodeFactory().textNode(created), from, to);
    }

    /** JR-81: un cambio de estado con la fecha tal cual la dé Jira. */
    ObjectNode change(String key, JsonNode created, String from, String to) {
        List<ObjectNode> list = histories.computeIfAbsent(key, k -> new ArrayList<>());
        ObjectNode h = JSON.createObjectNode().put("id", String.valueOf(50_000 + list.size()));
        h.set("created", created);
        h.putObject("author").put("displayName", "Persona Inventada");
        ArrayNode items = h.putArray("items");
        items.addObject().put("field", "status").put("fieldtype", "jira").put("fieldId", "status")
                .put("from", from).put("fromString", "?").put("to", to).put("toString", "?");
        list.add(h);
        return h;
    }

    /**
     * JR-101: un cambio del campo field (status o assignee) del ticket en at, hecho por authorId (null: sin
     * accountId), como lo da bulkfetch.
     */
    ObjectNode change(String key, Instant at, String authorId, String field, String to, String toName) {
        List<ObjectNode> list = histories.computeIfAbsent(key, k -> new ArrayList<>());
        ObjectNode h = JSON.createObjectNode().put("id", String.valueOf(50_000 + list.size()));
        h.put("created", java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ")
                .format(at.atOffset(java.time.ZoneOffset.UTC)));
        ObjectNode author = h.putObject("author").put("displayName", "Otra Persona");
        if (authorId != null) {
            author.put("accountId", authorId);
        }
        ObjectNode item = h.putArray("items").addObject().put("field", field).put("fieldtype", "jira").put("fieldId", field)
                .putNull("from").putNull("fromString");
        if (to == null) {
            item.putNull("to").putNull("toString");
        } else {
            item.put("to", to).put("toString", toName);
        }
        list.add(h);
        return h;
    }

    /** JR-101: un comentario del ticket, hecho por authorId en at, al final de los suyos. */
    void comment(String key, String authorId, String authorName, Instant at) {
        List<ObjectNode> list = comments.computeIfAbsent(key, k -> new ArrayList<>());
        ObjectNode c = JSON.createObjectNode().put("id", String.valueOf(70_000 + list.size()))
                .put("created", at.toString()).put("updated", at.toString());
        c.putObject("author").put("accountId", authorId).put("displayName", authorName);
        c.putObject("body").put("type", "doc").put("version", 1).putArray("content");
        list.add(c);
    }

    /** Sustituye el ticket en su sitio, así conserva su identificador (JR-81). */
    void update(String key, String statusId, String assignee, Instant updated) {
        for (int i = 0; i < issues.size(); i++) {
            Issue old = issues.get(i);
            if (old.key().equals(key)) {
                issues.set(i, new Issue(key, old.project(), statusId, old.summary(), assignee, updated));
                return;
            }
        }
        throw new IllegalArgumentException(key);
    }

    List<Request> bulkfetches() {
        return requests.stream().filter(r -> r.uri().getPath().endsWith("/changelog/bulkfetch")).toList();
    }

    List<Request> searches() {
        return requests.stream().filter(r -> r.uri().getPath().endsWith("/search/jql")).toList();
    }

    @Override
    public Reply send(String method, URI uri, Map<String, String> headers, String body) throws IOException {
        Request request = new Request(method, uri, headers, body);
        requests.add(request);
        if (offline) {
            throw new IOException("sin contacto");
        }
        if (forced != null) {
            return forced;
        }
        String expected = "Basic " + java.util.Base64.getEncoder()
                .encodeToString((EMAIL + ":" + TOKEN).getBytes(StandardCharsets.UTF_8));
        if (!expected.equals(headers.get("Authorization"))) {
            return new Reply(401, "");
        }
        String path = uri.getPath();
        if (!path.startsWith("/rest/api/3/")) {
            return new Reply(404, "{}");
        }
        String tail = path.substring("/rest/api/3".length());
        if (method.equals("GET") && tail.equals("/myself")) {
            return ok(JSON.createObjectNode().put("accountId", ME).put("displayName", "Persona Inventada"));
        }
        if (method.equals("GET") && tail.equals("/field")) {
            return ok(fields);
        }
        if (method.equals("GET") && tail.equals("/project/search")) {
            return projectSearch(request.query());
        }
        Matcher m = Pattern.compile("/project/([^/]+)/statuses").matcher(tail);
        if (method.equals("GET") && m.matches()) {
            List<List<Status>> types = statuses.get(m.group(1));
            if (types == null) {
                return new Reply(404, "{\"errorMessages\":[\"No project could be found\"]}");
            }
            ArrayNode out = JSON.createArrayNode();
            for (List<Status> type : types) {
                ObjectNode t = out.addObject().put("id", "1").put("name", "Tarea");
                ArrayNode list = t.putArray("statuses");
                type.forEach(s -> list.addObject().put("id", s.id()).put("name", s.name())
                        .putObject("statusCategory").put("key", s.category()));
            }
            return ok(out);
        }
        Matcher type = Pattern.compile("/issuetype/([^/]+)").matcher(tail);
        if (method.equals("GET") && type.matches()) {
            ObjectNode t = issueTypes.get(type.group(1));
            return t == null ? new Reply(404, "{\"errorMessages\":[\"No existe\"]}") : ok(t);
        }
        if (method.equals("GET") && tail.equals("/priority/search")) {
            return prioritySearch(request.query());
        }
        if (method.equals("POST") && tail.equals("/search/jql")) {
            return search(request.json());
        }
        if (method.equals("POST") && tail.equals("/changelog/bulkfetch")) {
            return bulkfetch(request.json());
        }
        Matcher detail = Pattern.compile("/issue/([^/]+)").matcher(tail);
        if (method.equals("GET") && detail.matches()) {
            ObjectNode issue = details.get(detail.group(1));
            return issue == null ? new Reply(404, "{\"errorMessages\":[\"Issue does not exist\"]}") : ok(issue);
        }
        Matcher comment = Pattern.compile("/issue/([^/]+)/comment").matcher(tail);
        if (method.equals("GET") && comment.matches()) {
            return commentPage(comment.group(1), request.query());
        }
        return new Reply(405, "{}");
    }

    @Override
    public Binary fetch(URI uri, Map<String, String> headers, int max) throws IOException {
        requests.add(new Request("GET", uri, headers, null));
        if (offline || iconsOffline) {
            throw new IOException("sin contacto");
        }
        Binary icon = icons.get(uri.toString());
        if (icon == null) {
            return new Binary(404, "application/json", "{}".getBytes(StandardCharsets.UTF_8));
        }
        byte[] body = icon.body().length > max + 1 ? Arrays.copyOf(icon.body(), max + 1) : icon.body();
        return new Binary(icon.status(), icon.contentType(), body);
    }

    private Reply projectSearch(Map<String, String> query) {
        String text = query.getOrDefault("query", "").toLowerCase();
        int start = Integer.parseInt(query.getOrDefault("startAt", "0"));
        int max = Integer.parseInt(query.getOrDefault("maxResults", "50"));
        List<Map.Entry<String, String>> matching = projects.entrySet().stream()
                .filter(e -> e.getKey().toLowerCase().contains(text) || e.getValue().toLowerCase().contains(text)).toList();
        ObjectNode page = JSON.createObjectNode();
        ArrayNode values = page.putArray("values");
        matching.stream().skip(start).limit(max).forEach(e -> values.addObject().put("key", e.getKey()).put("name", e.getValue()));
        page.put("isLast", start + max >= matching.size());
        return ok(page);
    }

    private Reply prioritySearch(Map<String, String> query) {
        int start = Integer.parseInt(query.getOrDefault("startAt", "0"));
        int max = Integer.parseInt(query.getOrDefault("maxResults", "50"));
        ObjectNode page = JSON.createObjectNode();
        ArrayNode values = page.putArray("values");
        priorities.entrySet().stream().skip(start).limit(max).forEach(e -> values.addObject().put("id", e.getKey())
                .put("name", e.getValue()).put("statusColor", "#ff0000").put("iconUrl", SITE + "/icon.svg"));
        page.put("isLast", start + max >= priorities.size());
        return ok(page);
    }

    /** JR-62: los comentarios por páginas, del más reciente al más antiguo con orderBy=-created. */
    private Reply commentPage(String key, Map<String, String> query) {
        if (!details.containsKey(key) && issues.stream().noneMatch(i -> i.key().equals(key))) {
            return new Reply(404, "{\"errorMessages\":[\"Issue does not exist\"]}");
        }
        List<ObjectNode> all = new ArrayList<>(comments.getOrDefault(key, List.of()));
        if ("-created".equals(query.get("orderBy"))) {
            java.util.Collections.reverse(all);
        }
        int start = Integer.parseInt(query.getOrDefault("startAt", "0"));
        int max = Integer.parseInt(query.getOrDefault("maxResults", "50"));
        ObjectNode page = JSON.createObjectNode().put("startAt", start).put("maxResults", max).put("total", all.size());
        ArrayNode values = page.putArray("comments");
        all.stream().skip(start).limit(max).forEach(values::add);
        return ok(page);
    }

    /** Evalúa el JQL de JR-21: por proyecto, sus estados abiertos y sus cerrados recientes. */
    private Reply search(JsonNode body) {
        String jql = body.path("jql").asText();
        if (!jql.endsWith(" ORDER BY updated DESC")) {
            return new Reply(400, "{\"errorMessages\":[\"JQL no esperado\"]}");
        }
        Map<String, Set<String>> open = new HashMap<>();
        Map<String, Set<String>> closed = new HashMap<>();
        Map<String, Integer> days = new HashMap<>();
        Matcher clause = CLAUSE.matcher(jql);
        while (clause.find()) {
            String project = clause.group(1);
            String rest = clause.group(2);
            Matcher c = CLOSED.matcher(rest);
            if (c.find()) {
                closed.put(project, ids(c.group(1)));
                days.put(project, Integer.parseInt(c.group(2)));
                rest = rest.substring(0, c.start()) + rest.substring(c.end());
            }
            Matcher o = OPEN.matcher(rest);
            if (o.find()) {
                open.put(project, ids(o.group(1)));
            }
        }
        List<Issue> matching = issues.stream().filter(i -> open.getOrDefault(i.project(), Set.of()).contains(i.statusId())
                || (closed.getOrDefault(i.project(), Set.of()).contains(i.statusId())
                && !i.updated().isBefore(NOW.minus(Duration.ofDays(days.get(i.project())))))).toList();

        int start = body.hasNonNull("nextPageToken") ? Integer.parseInt(body.get("nextPageToken").asText()) : 0;
        int max = body.path("maxResults").asInt(50);
        ObjectNode page = JSON.createObjectNode();
        ArrayNode list = page.putArray("issues");
        for (Issue i : matching.stream().skip(start).limit(max).toList()) {
            ObjectNode n = list.addObject().put("id", idOf(i.key())).put("key", i.key());
            ObjectNode f = n.putObject("fields");
            f.put("summary", i.summary());
            f.putObject("project").put("key", i.project());
            String name = statusName(i.project(), i.statusId());
            f.putObject("status").put("id", i.statusId()).put("name", name);
            if (i.assignee() == null) {
                f.putNull("assignee");
            } else {
                f.putObject("assignee").put("displayName", i.assignee());
            }
            String priority = issuePriority.get(i.key());
            if (priority == null) {
                f.putNull("priority");
            } else {
                f.putObject("priority").put("id", priority).put("name", priorities.getOrDefault(priority, "?"));
            }
            // JR-21: los campos personalizados pedidos, con el valor del ticket o null, como Jira.
            for (JsonNode requested : body.path("fields")) {
                if (requested.asText().startsWith("customfield_")) {
                    JsonNode value = issueCustomer.get(i.key());
                    f.set(requested.asText(), value == null ? JSON.nullNode() : value);
                }
            }
            String typeId = issueType.get(i.key());
            if (typeId != null) {
                f.set("issuetype", issueTypes.get(typeId));
            }
            // JR-21: el padre como lo da Jira, con su id, su clave y sus campos.
            String parent = issueParent.get(i.key());
            if (parent != null) {
                ObjectNode p = f.putObject("parent").put("id", "1" + Math.abs(parent.hashCode())).put("key", parent);
                p.putObject("fields").put("summary", "Padre " + parent);
            }
            // JR-20: creado diez días antes de su última actualización, salvo que la prueba diga otra cosa.
            f.put("created", issueCreated.getOrDefault(i.key(), i.updated().minus(Duration.ofDays(10)).toString()));
            f.put("updated", i.updated().toString());
            // JR-101: quien lo creó, solo si se pide.
            for (JsonNode requested : body.path("fields")) {
                if (requested.asText().equals("creator")) {
                    String creator = issueCreator.get(i.key());
                    if (creator == null) {
                        f.putNull("creator");
                    } else {
                        f.putObject("creator").put("accountId", creator).put("displayName", "Creador");
                    }
                }
            }
        }
        boolean last = start + max >= matching.size();
        page.put("isLast", last);
        if (!last) {
            page.put("nextPageToken", String.valueOf(start + max));
        }
        return ok(page);
    }

    /**
     * JR-81: los cambios de los tickets pedidos, del más antiguo al más reciente, por páginas de maxResults cambios (o
     * de changePage si es menor), con un nextPageToken que es la posición del siguiente.
     */
    private Reply bulkfetch(JsonNode body) {
        if (!body.path("issueIdsOrKeys").isArray() || body.path("issueIdsOrKeys").isEmpty()
                || body.path("issueIdsOrKeys").size() > 1000) {
            return new Reply(400, "{\"errorMessages\":[\"issueIdsOrKeys\"]}");
        }
        List<String[]> all = new ArrayList<>();
        for (JsonNode id : body.path("issueIdsOrKeys")) {
            String key = issues.stream().map(Issue::key).filter(k -> idOf(k).equals(id.asText())).findFirst().orElse(null);
            if (key != null) {
                for (int i = 0; i < histories.getOrDefault(key, List.of()).size(); i++) {
                    // Como Jira: solo los cambios de los campos pedidos.
                    String field = histories.get(key).get(i).path("items").path(0).path("fieldId").asText();
                    if (body.has("fieldIds") && !fieldIdsOf(body).contains(field)) {
                        continue;
                    }
                    all.add(new String[]{key, String.valueOf(i)});
                }
            }
        }
        int start = body.hasNonNull("nextPageToken") ? Integer.parseInt(body.get("nextPageToken").asText()) : 0;
        int max = body.path("maxResults").asInt(1000);
        if (changePage != null) {
            max = Math.min(max, changePage);
        }
        ObjectNode page = JSON.createObjectNode();
        ArrayNode logs = page.putArray("issueChangeLogs");
        Map<String, ArrayNode> byKey = new LinkedHashMap<>();
        for (String[] entry : all.stream().skip(start).limit(max).toList()) {
            ArrayNode list = byKey.computeIfAbsent(entry[0], k -> {
                ObjectNode log = logs.addObject().put("issueId", idOf(k));
                return log.putArray("changeHistories");
            });
            list.add(histories.get(entry[0]).get(Integer.parseInt(entry[1])));
        }
        if (start + max < all.size()) {
            page.put("nextPageToken", String.valueOf(start + max));
        } else {
            page.putNull("nextPageToken");
        }
        return ok(page);
    }

    private static List<String> fieldIdsOf(JsonNode body) {
        List<String> out = new ArrayList<>();
        body.path("fieldIds").forEach(f -> out.add(f.asText()));
        return out;
    }

    private String statusName(String project, String id) {
        return statuses.getOrDefault(project, List.of()).stream().flatMap(List::stream).filter(s -> s.id().equals(id))
                .map(Status::name).findFirst().orElse("?");
    }

    private static Set<String> ids(String list) {
        return Arrays.stream(list.split(",")).map(String::strip).collect(Collectors.toSet());
    }

    private static Reply ok(JsonNode body) {
        return new Reply(200, body.toString());
    }

    /** Para las pruebas que necesitan la lista de tickets en orden. */
    static List<String> keys(JsonNode issues) {
        List<String> out = new ArrayList<>();
        issues.forEach(i -> out.add(i.get("key").asText()));
        return out;
    }
}
