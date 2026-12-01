package dev.cajonsastre.apps.prchecks;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * SP-05, SP-06, SP-10, SP-12: la API REST 2.0 de Bitbucket Cloud (ADR-0044). Solo estas lecturas: el usuario del token,
 * un repositorio, los PR abiertos del usuario en un repositorio y un PR por su número. Nunca cambia nada.
 */
final class Bitbucket {

    /** SP-06: la única dirección a la que va el token. */
    static final String API = "https://api.bitbucket.org/2.0";
    /** SP-10 */
    static final int PAGE = 50;
    static final int MAX_PER_REPOSITORY = 200;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern UUID = Pattern.compile("\\{[0-9A-Fa-f-]{1,64}}");

    /** SP-05, SP-10: el dueño del token. */
    record Account(String uuid, String name) {
    }

    /**
     * SP-11, SP-12: un PR tal como lo da Bitbucket.
     *
     * @param repository el repositorio como se guarda en la base (SP-11)
     * @param createdOn  la fecha de creación, en ISO-8601 UTC; null si no viene
     * @param updatedOn  la de su última actualización, en ISO-8601 UTC; null si no viene
     */
    record Remote(String repository, long number, String title, String sourceBranch, String destinationBranch,
                  String link, String createdOn, String state, String updatedOn) {
    }

    private final Transport transport;

    Bitbucket(Transport transport) {
        this.transport = transport;
    }

    /** SP-05, SP-10: el usuario del token, por su uuid. */
    Account user(PrChecksConfig config) throws InterruptedException {
        JsonNode user = ok(call(config, URI.create(API + "/user")), null);
        String uuid = user.path("uuid").asText("");
        if (!UUID.matcher(uuid).matches()) {
            throw new ApiError(502, "bitbucket_error", "Bitbucket no devolvió el usuario del token");
        }
        String name = user.path("display_name").asText("");
        return new Account(uuid, name.isBlank() ? user.path("nickname").asText(uuid) : name);
    }

    /** SP-05: «<workspace>/<repositorio>» tal como lo nombra Bitbucket. */
    String repository(PrChecksConfig config, String repository) throws InterruptedException {
        JsonNode repo = ok(call(config, repoUri(repository, "")), repository);
        return repo.path("full_name").asText(repository);
    }

    /** SP-10: los PR abiertos de los que es autor el usuario, hasta 200. */
    List<Remote> openPulls(PrChecksConfig config, String repository, Account me) throws InterruptedException {
        String query = "state=OPEN&q=" + enc("author.uuid=\"" + me.uuid() + "\"") + "&pagelen=" + PAGE;
        URI next = repoUri(repository, "/pullrequests?" + query);
        List<Remote> out = new ArrayList<>();
        while (next != null && out.size() < MAX_PER_REPOSITORY) {
            JsonNode page = ok(call(config, next), repository);
            JsonNode values = page.path("values");
            for (JsonNode pr : values) {
                // SP-10: un PR de otro autor se descarta.
                if (me.uuid().equalsIgnoreCase(pr.path("author").path("uuid").asText(""))
                        && out.size() < MAX_PER_REPOSITORY) {
                    out.add(parse(repository, pr));
                }
            }
            next = values.isEmpty() ? null : nextPage(repository, page.path("next").asText(null));
        }
        return out;
    }

    /** SP-12: el PR por su número; vacío si no existe (404). */
    Optional<Remote> pull(PrChecksConfig config, String repository, long number) throws InterruptedException {
        Transport.Reply reply = call(config, repoUri(repository, "/pullrequests/" + number));
        if (reply.status() == 404) {
            return Optional.empty();
        }
        return Optional.of(parse(repository, ok(reply, repository)));
    }

    /** SP-10: la página siguiente solo si es de la misma ruta de la API; si no, el token no sale de ahí. */
    static URI nextPage(String repository, String next) {
        if (next == null || next.isBlank()) {
            return null;
        }
        try {
            URI uri = new URI(next);
            URI list = repoUri(repository, "/pullrequests");
            boolean same = "https".equalsIgnoreCase(uri.getScheme()) && list.getHost().equalsIgnoreCase(uri.getHost())
                    && uri.getPort() == -1 && uri.getRawUserInfo() == null && uri.getRawFragment() == null
                    && list.getRawPath().equalsIgnoreCase(uri.getRawPath());
            return same ? uri : null;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    // --- Lectura de la respuesta ---

    static Remote parse(String repository, JsonNode pr) {
        return new Remote(PrChecksConfig.key(repository), pr.path("id").asLong(), pr.path("title").asText(""),
                text(pr.path("source").path("branch").get("name")),
                text(pr.path("destination").path("branch").get("name")),
                text(pr.path("links").path("html").get("href")), instant(pr.get("created_on")),
                pr.path("state").asText(""), instant(pr.get("updated_on")));
    }

    /** Una fecha de Bitbucket como instante UTC, para poder ordenarla como texto. */
    private static String instant(JsonNode node) {
        String value = text(node);
        if (value == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant().toString();
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node == null || node.isNull() || !node.isTextual() ? null : node.asText();
    }

    // --- Llamadas ---

    private static URI repoUri(String repository, String tail) {
        int slash = repository.indexOf('/');
        return URI.create(API + "/repositories/" + enc(repository.substring(0, slash)) + "/"
                + enc(repository.substring(slash + 1)) + tail);
    }

    private static String enc(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    /** SP-06: sin respuesta, 502 «No hay contacto con Bitbucket». */
    private Transport.Reply call(PrChecksConfig config, URI uri) throws InterruptedException {
        try {
            return transport.get(uri, Map.of("Authorization", "Bearer " + config.token(), "Accept", "application/json"));
        } catch (IOException e) {
            throw new ApiError(502, "bitbucket_unreachable", "No hay contacto con Bitbucket");
        }
    }

    /** SP-06: el cuerpo de una respuesta 2xx, o el error para el usuario. repository: null si no es de uno. */
    private static JsonNode ok(Transport.Reply reply, String repository) {
        if (reply.status() >= 200 && reply.status() < 300) {
            try {
                return JSON.readTree(reply.body() == null ? "{}" : reply.body());
            } catch (IOException e) {
                throw new ApiError(502, "bitbucket_error", "Bitbucket respondió algo que no es JSON");
            }
        }
        throw new ApiError(502, "bitbucket_error", message(reply, repository));
    }

    /** SP-06 */
    static String message(Transport.Reply reply, String repository) {
        return switch (reply.status()) {
            case 401 -> "El token no es válido o ha caducado";
            case 403 -> "Al token le faltan permisos de lectura del usuario, los repositorios o sus PR";
            default -> {
                if (reply.status() == 404 && repository != null) {
                    yield "No existe el repositorio " + repository;
                }
                String first = null;
                try {
                    first = JSON.readTree(reply.body() == null ? "{}" : reply.body()).path("error").path("message")
                            .asText(null);
                } catch (IOException e) {
                    // Sin cuerpo JSON: se dice el estado.
                }
                yield first == null || first.isBlank() ? "Bitbucket respondió con el error HTTP " + reply.status() : first;
            }
        };
    }
}
