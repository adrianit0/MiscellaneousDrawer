package dev.cajonsastre.apps.resubmit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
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
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * La API 2.0 de Bitbucket Cloud simulada, para probar la mini app sin contactar con ningún servidor (ADR-0023,
 * ADR-0043). Entiende las llamadas de {@link Bitbucket}: como Bitbucket Cloud, la lista de PR no trae los revisores y
 * un PR que no está abierto no se puede cambiar. Todos los datos son inventados (S-31).
 */
final class FakeBitbucket implements Transport {

    static final String API = Bitbucket.API;
    static final String WEB = "https://bitbucket.example.test";
    static final String WORKSPACE = "espacio";
    static final String REPO = "demo";
    static final String USER_UUID = "{00000000-0000-4000-8000-000000000001}";
    static final String USER_NAME = "Persona Inventada";
    static final String REVIEWER_UUID = "{00000000-0000-4000-8000-000000000002}";
    static final String TOKEN = "token-inventado-0123456789";
    static final String REPO_PATH = "/2.0/repositories/" + WORKSPACE + "/" + REPO;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx");

    record Request(String method, URI uri, Map<String, String> headers, String body) {
        /** Los parámetros, con los repetidos separados por comas. */
        Map<String, String> query() {
            Map<String, String> out = new LinkedHashMap<>();
            String raw = uri.getRawQuery();
            if (raw != null) {
                for (String pair : raw.split("&")) {
                    int eq = pair.indexOf('=');
                    out.merge(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8),
                            (a, b) -> a + "," + b);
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

    final List<Request> requests = new CopyOnWriteArrayList<>();
    /** Los PR completos, del más reciente al más antiguo. */
    final List<ObjectNode> pullRequests = new CopyOnWriteArrayList<>();
    final AtomicLong nextId = new AtomicLong(500);
    /** Tamaño de página que usa la lista, como mucho el pedido. */
    volatile int pageSize = 50;
    /** Si no es null, el «next» de la primera página. */
    volatile String forcedNext;
    /** Si es true, no hay contacto. */
    volatile boolean offline;
    /** Si no es null, la respuesta a todas las llamadas. */
    volatile Reply forced;
    /** Si no es null, la respuesta a crear un PR; si devuelve null, se crea. */
    volatile Function<Request, Reply> onCreate;
    /** Si no es null, la respuesta a pedir un PR por su número (RP-28). */
    volatile Reply detailReply;
    /** Si no es null, crear un PR espera aquí hasta que se interrumpa. */
    volatile CountDownLatch createReached;

    List<Request> lists() {
        return requests.stream().filter(r -> r.method().equals("GET") && r.uri().getPath().endsWith("/pullrequests")).toList();
    }

    List<Request> creates() {
        return requests.stream().filter(r -> r.method().equals("POST")).toList();
    }

    /** RP-36: todo lo que no es leer ni crear un PR. */
    List<Request> changes() {
        return requests.stream().filter(r -> !r.method().equals("GET")
                && !(r.method().equals("POST") && r.uri().getPath().equals(REPO_PATH + "/pullrequests"))).toList();
    }

    /** El PR con ese número, como lo guarda Bitbucket. */
    ObjectNode stored(long id) {
        return pullRequests.stream().filter(p -> p.get("id").asLong() == id).findFirst().orElse(null);
    }

    static String link(long id) {
        return WEB + "/" + WORKSPACE + "/" + REPO + "/pull-requests/" + id;
    }

    /** Un PR como lo devuelve Bitbucket Cloud al pedirlo por su número. */
    static ObjectNode pr(long id, String branch, String state, Instant created, Instant closed, String latestCommit) {
        ObjectNode pr = JSON.createObjectNode();
        pr.put("type", "pullrequest");
        pr.put("id", id);
        pr.put("title", "Corrige el caso " + id);
        pr.put("description", "Descripción inventada del PR " + id);
        pr.put("state", state);
        pr.put("created_on", ISO.format(created.atOffset(ZoneOffset.UTC)));
        pr.put("updated_on", ISO.format((closed == null ? created : closed).atOffset(ZoneOffset.UTC)));
        ObjectNode source = pr.putObject("source");
        source.putObject("branch").put("name", branch);
        if (latestCommit != null) {
            // Bitbucket Cloud da el commit abreviado a 12.
            source.putObject("commit").put("hash", latestCommit.substring(0, Math.min(12, latestCommit.length())));
        }
        source.putObject("repository").put("full_name", WORKSPACE + "/" + REPO);
        ObjectNode destination = pr.putObject("destination");
        destination.putObject("branch").put("name", "hotfix");
        destination.putObject("repository").put("full_name", WORKSPACE + "/" + REPO);
        pr.putObject("author").put("uuid", USER_UUID).put("display_name", USER_NAME);
        pr.putArray("reviewers").addObject().put("uuid", REVIEWER_UUID).put("display_name", "Revisora Inventada");
        pr.putObject("links").putObject("html").put("href", link(id));
        return pr;
    }

    @Override
    public Reply send(String method, URI uri, Map<String, String> headers, String body) throws IOException, InterruptedException {
        if (offline) {
            throw new IOException("sin red");
        }
        Request request = new Request(method, uri, Map.copyOf(headers), body);
        requests.add(request);
        if (forced != null) {
            return forced;
        }
        if (!uri.toString().startsWith(API + "/")) {
            throw new IOException("Dirección fuera de la API: " + uri.getHost());
        }
        if (!("Bearer " + TOKEN).equals(headers.get("Authorization"))) {
            return new Reply(401, "{\"type\":\"error\",\"error\":{\"message\":\"Token is invalid or not supported\"}}");
        }
        String path = uri.getPath();
        if (method.equals("GET") && path.equals("/2.0/user")) {
            return new Reply(200, JSON.createObjectNode().put("uuid", USER_UUID).put("display_name", USER_NAME)
                    .put("nickname", "persona").toString());
        }
        if (method.equals("GET") && path.equals(REPO_PATH)) {
            return new Reply(200, JSON.createObjectNode().put("full_name", WORKSPACE + "/" + REPO).put("slug", REPO).toString());
        }
        if (method.equals("GET") && path.equals(REPO_PATH + "/pullrequests")) {
            return page(request);
        }
        if (method.equals("GET") && path.startsWith(REPO_PATH + "/pullrequests/")) {
            if (detailReply != null) {
                return detailReply;
            }
            ObjectNode pr = stored(Long.parseLong(path.substring(path.lastIndexOf('/') + 1)));
            return pr == null ? notFound() : new Reply(200, pr.toString());
        }
        if (method.equals("POST") && path.equals(REPO_PATH + "/pullrequests")) {
            CountDownLatch reached = createReached;
            if (reached != null) {
                reached.countDown();
                new CountDownLatch(1).await();
            }
            Function<Request, Reply> custom = onCreate;
            Reply reply = custom == null ? null : custom.apply(request);
            if (reply != null) {
                return reply;
            }
            long id = nextId.incrementAndGet();
            ObjectNode created = JSON.createObjectNode().put("id", id).put("state", "OPEN");
            created.putObject("links").putObject("html").put("href", link(id));
            return new Reply(201, created.toString());
        }
        if (method.equals("PUT") && path.startsWith(REPO_PATH + "/pullrequests/")) {
            // Como Bitbucket Cloud: solo se pueden cambiar los abiertos.
            return new Reply(400, "{\"type\":\"error\",\"error\":{\"message\":\"Only open pull requests can be mutated\"}}");
        }
        return notFound();
    }

    /** La lista, sin revisores ni descripción, por páginas que enlaza «next». */
    private Reply page(Request request) {
        Map<String, String> q = request.query();
        int number = Integer.parseInt(q.getOrDefault("page", "1"));
        int size = Math.min(pageSize, Integer.parseInt(q.getOrDefault("pagelen", "10")));
        List<ObjectNode> all = new ArrayList<>(pullRequests);
        int start = Math.min(all.size(), (number - 1) * size);
        int end = Math.min(all.size(), start + size);
        ObjectNode page = JSON.createObjectNode();
        page.put("page", number).put("pagelen", size).put("size", all.size());
        ArrayNode values = page.putArray("values");
        all.subList(start, end).forEach(pr -> {
            ObjectNode partial = pr.deepCopy();
            partial.remove("reviewers");
            partial.remove("description");
            values.add(partial);
        });
        String raw = request.uri().getRawQuery().replaceAll("&page=\\d+", "");
        if (number == 1 && forcedNext != null) {
            page.put("next", forcedNext);
        } else if (end < all.size()) {
            page.put("next", API + request.uri().getRawPath().substring("/2.0".length()) + "?" + raw + "&page=" + (number + 1));
        }
        return new Reply(200, page.toString());
    }

    private static Reply notFound() {
        return new Reply(404, "{\"type\":\"error\",\"error\":{\"message\":\"Resource not found\"}}");
    }
}
