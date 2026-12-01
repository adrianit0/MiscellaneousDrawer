package dev.cajonsastre.apps.prchecks;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.platform.ApiError;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * SP-01, SP-02: la conexión que el usuario escribe en «Conexión»: el token y los repositorios. Un token null es un campo
 * vacío. Nada de esto tiene valor en el código ni en el repositorio (S-32).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record PrChecksConfig(String token, List<String> repositories) {

    static final PrChecksConfig EMPTY = new PrChecksConfig(null, List.of());
    /** SP-02 */
    static final int MAX_REPOSITORIES = 20;
    /** SP-04: los obligatorios, en el orden del formulario. */
    static final List<String> REQUIRED = List.of("token", "repositories");

    private static final Map<String, String> LABELS = Map.of("token", "Token", "repositories", "Repositorios");
    private static final Pattern TOKEN = Pattern.compile("[\\x21-\\x7e]{1,500}");
    private static final Pattern REPOSITORY = Pattern.compile("[A-Za-z0-9._-]{1,100}/[A-Za-z0-9._-]{1,128}");

    PrChecksConfig {
        repositories = repositories == null ? List.of() : List.copyOf(repositories);
    }

    static String label(String key) {
        return LABELS.getOrDefault(key, key);
    }

    /** SP-11: cómo se guarda un repositorio en la base, sin distinguir mayúsculas. */
    static String key(String repository) {
        return repository.toLowerCase(Locale.ROOT);
    }

    /** SP-07: los repositorios configurados, como se guardan en la base. */
    Set<String> keys() {
        Set<String> out = new HashSet<>();
        repositories.forEach(r -> out.add(key(r)));
        return out;
    }

    /**
     * SP-02, SP-03: la conexión que resulta de guardar body. Si no vienen los repositorios, la lista queda vacía; el
     * token que no viene o es null se conserva, y la cadena vacía lo borra.
     */
    static PrChecksConfig from(JsonNode body, PrChecksConfig saved) {
        if (body == null || !body.isObject()) {
            throw new ApiError(400, "invalid_config", "La conexión debe ser un objeto JSON");
        }
        String token = saved.token();
        JsonNode t = body.get("token");
        if (t != null && !t.isNull()) {
            if (!t.isTextual()) {
                throw invalid("token", "debe ser un texto");
            }
            token = t.asText().strip().isEmpty() ? null : t.asText().strip();
        }
        List<String> repositories = new ArrayList<>();
        JsonNode list = body.get("repositories");
        if (list != null && !list.isNull()) {
            if (!list.isArray()) {
                throw invalid("repositories", "debe ser una lista de textos");
            }
            for (JsonNode n : list) {
                if (!n.isTextual()) {
                    throw invalid("repositories", "debe ser una lista de textos");
                }
                // SP-41: las líneas en blanco se ignoran.
                if (!n.asText().isBlank()) {
                    repositories.add(n.asText().strip());
                }
            }
        }
        PrChecksConfig config = new PrChecksConfig(token, repositories);
        config.validate();
        return config;
    }

    /** SP-02: el formato de cada valor escrito. Lo vacío no se comprueba: se puede guardar a medias. */
    void validate() {
        if (token != null && !TOKEN.matcher(token).matches()) {
            throw invalid("token", "debe tener de 1 a 500 caracteres, sin espacios");
        }
        if (repositories.size() > MAX_REPOSITORIES) {
            throw invalid("repositories", "admite " + MAX_REPOSITORIES + " repositorios como mucho");
        }
        Set<String> seen = new HashSet<>();
        for (String repository : repositories) {
            if (!REPOSITORY.matcher(repository).matches()) {
                throw invalid("repositories", "«" + shorten(repository)
                        + "» no tiene el formato <workspace>/<repositorio> (letras, números, ., _ y -)");
            }
            if (!seen.add(key(repository))) {
                throw invalid("repositories", "«" + repository + "» está repetido");
            }
        }
    }

    private static String shorten(String text) {
        return text.length() <= 60 ? text : text.substring(0, 60) + "…";
    }

    private static ApiError invalid(String key, String rule) {
        return new ApiError(400, "invalid_config", "«" + label(key) + "» " + rule, Map.of("field", key));
    }

    /** SP-04: los obligatorios que siguen vacíos. */
    List<String> missing() {
        List<String> out = new ArrayList<>();
        if (token == null) {
            out.add("token");
        }
        if (repositories.isEmpty()) {
            out.add("repositories");
        }
        return out;
    }

    /** SP-04: 409 si falta algún obligatorio. */
    void requireComplete() {
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            throw new ApiError(409, "not_configured",
                    "Falta configurar: " + String.join(", ", missing.stream().map(PrChecksConfig::label).toList()),
                    Map.of("missing", missing));
        }
    }

    /** SP-03, SP-04: lo que sale del servidor: todo menos el token. */
    Map<String, Object> view() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("repositories", repositories);
        out.put("tokenSet", token != null);
        out.put("missing", missing());
        return out;
    }

    /** S-21: nunca con el token, ni por accidente en un mensaje. */
    @Override
    public String toString() {
        return "PrChecksConfig[tokenSet=" + (token != null) + ", repositories=" + repositories.size() + "]";
    }
}
