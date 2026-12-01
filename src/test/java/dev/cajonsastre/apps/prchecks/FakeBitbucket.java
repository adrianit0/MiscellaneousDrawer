package dev.cajonsastre.apps.prchecks;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * La API 2.0 de Bitbucket Cloud simulada, para probar la mini app sin contactar con ningún servidor (ADR-0044). Entiende
 * las lecturas de {@link Bitbucket}: el usuario, un repositorio, la lista de PR filtrada por estado y autor, y un PR por
 * su número. Todos los datos son inventados (S-31).
 */
final class FakeBitbucket implements Transport {

    static final String API = Bitbucket.API;
    static final String WEB = "https://bitbucket.example.test";
    static final String REPO_A = "espacio/demo";
    static final String REPO_B = "espacio/otro";
    static final String USER_UUID = "{00000000-0000-4000-8000-000000000001}";
    static final String OTHER_UUID = "{00000000-0000-4000-8000-000000000009}";
    static final String USER_NAME = "Persona Inventada";
    static final String TOKEN = "token-inventado-0123456789";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx");

    record Request(URI uri, Map<String, String> headers) {
        Map<String, String> query() {
            Map<String, String> out = new LinkedHashMap<>();
            String raw = uri.getRawQuery();
            if (raw != null) {
                for (String pair : raw.split("&")) {
                    int eq = pair.indexOf('=');
                    out.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            }
            return out;
        }
    }

    final List<Request> requests = new CopyOnWriteArrayList<>();
    /** Los PR de cada repositorio, como los guarda Bitbucket. */
    final Map<String, List<ObjectNode>> pullRequests = new ConcurrentHashMap<>();
    /** Tamaño de página que usa la lista, como mucho el pedido. */
    volatile int pageSize = 50;
    /** Si no es null, el «next» de la primera página. */
    volatile String forcedNext;
    /** Si es true, no hay contacto. */
    volatile boolean offline;
    /** Si no es null, la respuesta a pedir un PR por su número. */
    volatile Reply detailReply;
    /** Si no es null, la respuesta a la lista de PR de este repositorio. */
    volatile String failingRepository;
    volatile Reply failingReply;

    FakeBitbucket() {
        pullRequests.put(REPO_A, new CopyOnWriteArrayList<>());
        pullRequests.put(REPO_B, new CopyOnWriteArrayList<>());
    }

    static String link(String repository, long id) {
        return WEB + "/" + repository + "/pull-requests/" + id;
    }

    static String iso(Instant at) {
        return ISO.format(at.atOffset(ZoneOffset.ofHours(2)));
    }

    /** Un PR como lo devuelve Bitbucket Cloud. */
    ObjectNode add(String repository, long id, String state, Instant created, Instant updated, String author) {
        ObjectNode pr = JSON.createObjectNode();
        pr.put("type", "pullrequest");
        pr.put("id", id);
        pr.put("title", "Corrige el caso " + id);
        pr.put("state", state);
        pr.put("created_on", iso(created));
        pr.put("updated_on", iso(updated));
        pr.putObject("source").putObject("branch").put("name", "bug/TICKET-" + id);
        pr.putObject("destination").putObject("branch").put("name", "develop");
        pr.putObject("author").put("uuid", author).put("display_name", USER_NAME);
        pr.putObject("links").putObject("html").put("href", link(repository, id));
        pullRequests.get(repository).add(pr);
        return pr;
    }

    ObjectNode stored(String repository, long id) {
        return pullRequests.get(repository).stream().filter(p -> p.get("id").asLong() == id).findFirst().orElse(null);
    }

    void setState(String repository, long id, String state, Instant updated) {
        stored(repository, id).put("state", state).put("updated_on", iso(updated));
    }

    List<Request> details() {
        return requests.stream().filter(r -> r.uri().getPath().matches(".*/pullrequests/\\d+")).toList();
    }

    @Override
    public Reply get(URI uri, Map<String, String> headers) throws IOException {
        if (offline) {
            throw new IOException("sin red");
        }
        Request request = new Request(uri, Map.copyOf(headers));
        requests.add(request);
        if (!uri.toString().startsWith(API + "/")) {
            throw new IOException("Dirección fuera de la API: " + uri.getHost());
        }
        if (!("Bearer " + TOKEN).equals(headers.get("Authorization"))) {
            return new Reply(401, "{\"type\":\"error\",\"error\":{\"message\":\"Token is invalid or not supported\"}}");
        }
        // Como Bitbucket, la ruta no distingue mayúsculas.
        String path = uri.getPath().toLowerCase(java.util.Locale.ROOT);
        if (path.equals("/2.0/user")) {
            return new Reply(200, JSON.createObjectNode().put("uuid", USER_UUID).put("display_name", USER_NAME)
                    .put("nickname", "persona").toString());
        }
        for (String repository : pullRequests.keySet()) {
            String base = "/2.0/repositories/" + repository;
            if (path.equals(base)) {
                return new Reply(200, JSON.createObjectNode().put("full_name", repository).toString());
            }
            if (path.equals(base + "/pullrequests")) {
                if (repository.equals(failingRepository)) {
                    return failingReply;
                }
                return page(repository, request);
            }
            if (path.startsWith(base + "/pullrequests/")) {
                if (detailReply != null) {
                    return detailReply;
                }
                ObjectNode pr = stored(repository, Long.parseLong(path.substring(path.lastIndexOf('/') + 1)));
                return pr == null ? notFound() : new Reply(200, pr.toString());
            }
        }
        return notFound();
    }

    /** La lista con el filtro de estado y autor, por páginas que enlaza «next». */
    private Reply page(String repository, Request request) {
        Map<String, String> q = request.query();
        int number = Integer.parseInt(q.getOrDefault("page", "1"));
        int size = Math.min(pageSize, Integer.parseInt(q.getOrDefault("pagelen", "10")));
        String state = q.getOrDefault("state", "OPEN");
        String filter = q.getOrDefault("q", "");
        List<ObjectNode> all = new ArrayList<>();
        for (ObjectNode pr : pullRequests.get(repository)) {
            boolean author = filter.isEmpty() || filter.equals("author.uuid=\"" + pr.path("author").path("uuid").asText() + "\"");
            if (state.equals(pr.get("state").asText()) && author) {
                all.add(pr);
            }
        }
        int start = Math.min(all.size(), (number - 1) * size);
        int end = Math.min(all.size(), start + size);
        ObjectNode page = JSON.createObjectNode();
        page.put("pagelen", size).put("page", number).put("size", all.size());
        var values = page.putArray("values");
        all.subList(start, end).forEach(values::add);
        String next = null;
        if (number == 1 && forcedNext != null) {
            next = forcedNext;
        } else if (end < all.size()) {
            String raw = request.uri().toString().replaceAll("&page=\\d+", "");
            next = raw + "&page=" + (number + 1);
        }
        if (next != null) {
            page.put("next", next);
        }
        return new Reply(200, page.toString());
    }

    private static Reply notFound() {
        return new Reply(404, "{\"type\":\"error\",\"error\":{\"message\":\"Not found\"}}");
    }
}
