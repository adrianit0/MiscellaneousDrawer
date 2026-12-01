package dev.cajonsastre.apps.resubmit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.cajonsastre.platform.ApiError;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * RP-05, RP-06, RP-10, RP-28: la API REST 2.0 de Bitbucket Cloud (ADR-0043). Solo estas llamadas: leer el usuario del
 * token y el repositorio, listar los PR del usuario contra la rama destino, leer uno y crear uno. Nunca cambia un PR
 * existente (RP-36).
 */
final class Bitbucket {

    /** RP-06: la única dirección a la que va el token. */
    static final String API = "https://api.bitbucket.org/2.0";
    /** RP-10 */
    static final int PAGE = 50;
    static final int MAX_PULL_REQUESTS = 200;
    static final List<String> STATES = List.of("OPEN", "MERGED", "DECLINED", "SUPERSEDED");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern UUID = Pattern.compile("\\{[0-9A-Fa-f-]{1,64}}");

    /** RP-05, RP-10: el dueño del token. */
    record Account(String uuid, String name) {
    }

    /** RP-28: el PR creado; warning dice si se creó sin revisores. */
    record Created(long id, String link, String warning) {
    }

    private final Transport transport;

    Bitbucket(Transport transport) {
        this.transport = transport;
    }

    /** RP-05, RP-10: el usuario del token, por su uuid. */
    Account user(ResubmitConfig config) throws InterruptedException {
        JsonNode user = ok(call(config, "GET", URI.create(API + "/user"), null));
        String uuid = user.path("uuid").asText("");
        if (!UUID.matcher(uuid).matches()) {
            throw new ApiError(502, "bitbucket_error", "Bitbucket no devolvió el usuario del token");
        }
        String name = user.path("display_name").asText("");
        return new Account(uuid, name.isBlank() ? user.path("nickname").asText(uuid) : name);
    }

    /** RP-05: «<workspace>/<repositorio>» tal como lo nombra Bitbucket. */
    String repository(ResubmitConfig config) throws InterruptedException {
        JsonNode repo = ok(call(config, "GET", repoUri(config, ""), null));
        return repo.path("full_name").asText(config.repository());
    }

    /** RP-10: los PR del usuario contra la rama destino, del más reciente al más antiguo, hasta 200. */
    List<PullRequest> pullRequests(ResubmitConfig config) throws InterruptedException {
        Account me = user(config);
        StringBuilder query = new StringBuilder();
        STATES.forEach(s -> query.append("state=").append(s).append('&'));
        query.append("q=").append(enc("destination.branch.name=\"" + config.target() + "\" AND author.uuid=\"" + me.uuid() + "\""))
                .append("&sort=-created_on&pagelen=").append(PAGE);
        URI next = repoUri(config, "/pullrequests?" + query);
        List<PullRequest> out = new ArrayList<>();
        while (next != null && out.size() < MAX_PULL_REQUESTS) {
            JsonNode page = ok(call(config, "GET", next, null));
            JsonNode values = page.path("values");
            for (JsonNode pr : values) {
                // RP-10: un PR de otro autor se descarta.
                if (me.uuid().equalsIgnoreCase(pr.path("author").path("uuid").asText("")) && out.size() < MAX_PULL_REQUESTS) {
                    out.add(parse(pr));
                }
            }
            next = values.isEmpty() ? null : nextPage(config, page.path("next").asText(null));
        }
        return out;
    }

    /** RP-10: la página siguiente solo si es de la misma ruta de la API; si no, el token no sale de ahí. */
    static URI nextPage(ResubmitConfig config, String next) {
        if (next == null || next.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(next);
            URI list = URI.create(API + "/repositories/" + enc(config.workspace()) + "/" + enc(config.repoSlug())
                    + "/pullrequests");
            boolean same = "https".equalsIgnoreCase(uri.getScheme()) && list.getHost().equalsIgnoreCase(uri.getHost())
                    && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && list.getRawPath().equalsIgnoreCase(uri.getRawPath());
            return same ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    /** RP-28: el PR con su descripción y sus revisores, que la lista no trae. */
    PullRequest pullRequest(ResubmitConfig config, long id) throws InterruptedException {
        return parse(ok(call(config, "GET", repoUri(config, "/pullrequests/" + id), null)));
    }

    /**
     * RP-28: crea el PR de la rama nueva contra la rama destino con el título, la descripción y los revisores del
     * rechazado. Si Bitbucket lo rechaza (400) y llevaba revisores, lo crea sin ellos.
     */
    Created create(ResubmitConfig config, PullRequest old, String branch) throws InterruptedException {
        String description = description(old);
        URI uri = repoUri(config, "/pullrequests");
        Transport.Reply reply = call(config, "POST", uri, body(config, old.title(), description, branch, old.reviewers()));
        String warning = null;
        if (reply.status() == 400 && !old.reviewers().isEmpty()) {
            warning = "PR creado sin revisores: " + message(reply);
            reply = call(config, "POST", uri, body(config, old.title(), description, branch, List.of()));
        }
        JsonNode created = ok(reply);
        return new Created(created.path("id").asLong(), link(created), warning);
    }

    /** RP-28: la descripción del rechazado y, tras una línea en blanco, de dónde procede. */
    static String description(PullRequest old) {
        String origin = "Procede de: " + old.link();
        String text = old.description();
        return text == null || text.isBlank() ? origin : text.stripTrailing() + "\n\n" + origin;
    }

    private static String body(ResubmitConfig config, String title, String description, String branch, List<String> reviewers) {
        ObjectNode body = JSON.createObjectNode();
        body.put("title", title);
        body.put("description", description);
        body.putObject("source").putObject("branch").put("name", branch);
        body.putObject("destination").putObject("branch").put("name", config.target());
        ArrayNode list = body.putArray("reviewers");
        reviewers.forEach(uuid -> list.addObject().put("uuid", uuid));
        return body.toString();
    }

    // --- Lectura de la respuesta ---

    static PullRequest parse(JsonNode pr) {
        JsonNode source = pr.path("source");
        List<String> reviewers = new ArrayList<>();
        pr.path("reviewers").forEach(r -> {
            String uuid = r.path("uuid").asText(null);
            if (uuid != null) {
                reviewers.add(uuid);
            }
        });
        String state = pr.path("state").asText("");
        // RP-12: Bitbucket Cloud no da la fecha de cierre; la de rechazo es la de su última actualización.
        Long closed = state.equals("OPEN") ? null : millis(pr.get("updated_on"));
        String description = text(pr.get("description"));
        if (description == null) {
            description = text(pr.path("summary").get("raw"));
        }
        Long created = millis(pr.get("created_on"));
        return new PullRequest(pr.path("id").asLong(), pr.path("title").asText(""), description, state,
                text(source.path("branch").get("name")), text(source.path("commit").get("hash")), sameRepo(pr),
                pr.path("author").path("uuid").asText(""), created == null ? 0 : created, closed, reviewers, link(pr));
    }

    /** RP-13: false si la rama de origen está en otro repositorio. */
    private static boolean sameRepo(JsonNode pr) {
        String from = pr.path("source").path("repository").path("full_name").asText("");
        String to = pr.path("destination").path("repository").path("full_name").asText("");
        return !from.isEmpty() && from.equalsIgnoreCase(to);
    }

    private static String link(JsonNode pr) {
        return text(pr.path("links").path("html").get("href"));
    }

    private static Long millis(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant().toEpochMilli();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() || !node.isTextual() ? null : node.asText();
    }

    // --- Llamadas ---

    private static URI repoUri(ResubmitConfig config, String tail) {
        return URI.create(API + "/repositories/" + enc(config.workspace()) + "/" + enc(config.repoSlug()) + tail);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** RP-06: sin respuesta, 502 «No hay contacto con Bitbucket». */
    private Transport.Reply call(ResubmitConfig config, String method, URI uri, String body) throws InterruptedException {
        Map<String, String> headers = body == null
                ? Map.of("Authorization", "Bearer " + config.token(), "Accept", "application/json")
                : Map.of("Authorization", "Bearer " + config.token(), "Accept", "application/json",
                "Content-Type", "application/json");
        try {
            return transport.send(method, uri, headers, body);
        } catch (IOException e) {
            throw new ApiError(502, "bitbucket_unreachable", "No hay contacto con Bitbucket");
        }
    }

    /** RP-06: el cuerpo de una respuesta 2xx, o el error para el usuario. */
    private static JsonNode ok(Transport.Reply reply) {
        if (reply.status() >= 200 && reply.status() < 300) {
            try {
                return JSON.readTree(reply.body() == null ? "{}" : reply.body());
            } catch (IOException e) {
                throw new ApiError(502, "bitbucket_error", "Bitbucket respondió algo que no es JSON");
            }
        }
        throw new ApiError(502, "bitbucket_error", message(reply));
    }

    /** RP-06 */
    static String message(Transport.Reply reply) {
        return switch (reply.status()) {
            case 401 -> "El token no es válido o ha caducado";
            case 403 -> "Al token le faltan permisos sobre el repositorio o sus PR";
            case 404 -> "No existe el workspace o el repositorio";
            default -> {
                String first = null;
                try {
                    first = JSON.readTree(reply.body() == null ? "{}" : reply.body()).path("error").path("message").asText(null);
                } catch (IOException e) {
                    // Sin cuerpo JSON: se dice el estado.
                }
                yield first == null || first.isBlank() ? "Bitbucket respondió con el error HTTP " + reply.status() : first;
            }
        };
    }
}
