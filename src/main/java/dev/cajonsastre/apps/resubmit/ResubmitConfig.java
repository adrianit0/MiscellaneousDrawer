package dev.cajonsastre.apps.resubmit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.platform.ApiError;

import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * RP-01, RP-02: la conexión que el usuario escribe en «Conexión». Un valor null es un campo vacío. Nada de esto tiene
 * valor en el código ni en el repositorio (S-32).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record ResubmitConfig(String workspace, String repoSlug, String token, String dir, String targetBranch,
                      String branchPrefix) {

    static final ResubmitConfig EMPTY = new ResubmitConfig(null, null, null, null, null, null);
    static final String DEFAULT_TARGET = "hotfix";
    static final String DEFAULT_PREFIX = "bug/";

    /** RP-04: los obligatorios, en el orden del formulario. */
    static final List<String> REQUIRED = List.of("workspace", "repoSlug", "token", "dir");

    private static final Map<String, String> LABELS = Map.of(
            "workspace", "Workspace",
            "repoSlug", "Repositorio",
            "token", "Token",
            "dir", "Carpeta",
            "targetBranch", "Rama destino",
            "branchPrefix", "Prefijo de rama");

    private static final int MAX_DIR = 500;
    private static final int MAX_PREFIX = 50;
    private static final Pattern TOKEN = Pattern.compile("[\\x21-\\x7e]{1,500}");
    private static final Pattern WORKSPACE = Pattern.compile("[A-Za-z0-9._-]{1,100}");
    private static final Pattern SLUG = Pattern.compile("[A-Za-z0-9._-]{1,128}");

    static String label(String key) {
        return LABELS.getOrDefault(key, key);
    }

    /** RP-01: la rama destino, con su valor por defecto. */
    String target() {
        return targetBranch == null ? DEFAULT_TARGET : targetBranch;
    }

    /** RP-01: el prefijo de las ramas, con su valor por defecto. */
    String prefix() {
        return branchPrefix == null ? DEFAULT_PREFIX : branchPrefix;
    }

    /** RP-21: «<workspace>/<repositorio>». */
    String repository() {
        return workspace + "/" + repoSlug;
    }

    /**
     * RP-02, RP-03: la conexión que resulta de guardar body. Un campo que no viene queda vacío, salvo el token: si no
     * viene o es null se conserva el guardado, y la cadena vacía lo borra.
     */
    static ResubmitConfig from(JsonNode body, ResubmitConfig saved) {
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
        ResubmitConfig config = new ResubmitConfig(text(body, "workspace"), text(body, "repoSlug"), token,
                text(body, "dir"), text(body, "targetBranch"), text(body, "branchPrefix"));
        config.validate();
        return config;
    }

    /** RP-01, ADR-0043: el fichero de la versión para Bitbucket Data Center es el que tiene {@code baseUrl}. */
    static boolean legacy(JsonNode file) {
        return file != null && file.isObject() && file.has("baseUrl");
    }

    /**
     * RP-01, ADR-0043: de la conexión de Bitbucket Data Center se conservan la carpeta, el repositorio, la rama destino
     * y el prefijo. El token no sirve en Bitbucket Cloud y se pierde.
     */
    static ResubmitConfig fromLegacy(JsonNode file) {
        return new ResubmitConfig(null, plain(file, "repoSlug"), null, plain(file, "dir"), plain(file, "targetBranch"),
                plain(file, "branchPrefix"));
    }

    private static String plain(JsonNode file, String key) {
        JsonNode n = file.get(key);
        return n == null || !n.isTextual() || n.asText().isBlank() ? null : n.asText().strip();
    }

    private static String text(JsonNode body, String key) {
        JsonNode n = body.get(key);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isTextual()) {
            throw invalid(key, "debe ser un texto");
        }
        String value = n.asText().strip();
        return value.isEmpty() ? null : value;
    }

    /** RP-02: el formato de cada valor escrito. Lo vacío no se comprueba: se puede guardar a medias. */
    void validate() {
        check("workspace", workspace, WORKSPACE, "solo admite letras, números, ., _ y - (hasta 100)");
        check("repoSlug", repoSlug, SLUG, "solo admite letras, números, ., _ y - (hasta 128)");
        check("token", token, TOKEN, "debe tener de 1 a 500 caracteres, sin espacios");
        if (dir != null && !(dir.length() <= MAX_DIR && dir.chars().noneMatch(Character::isISOControl) && absolute(dir))) {
            throw invalid("dir", "debe ser una ruta absoluta de hasta " + MAX_DIR + " caracteres");
        }
        if (targetBranch != null && !Branches.valid(targetBranch)) {
            throw invalid("targetBranch", "no es un nombre de rama válido");
        }
        if (branchPrefix != null && !Branches.validPrefix(branchPrefix, MAX_PREFIX)) {
            throw invalid("branchPrefix", "no es un prefijo de rama válido (hasta " + MAX_PREFIX + " caracteres)");
        }
    }

    private static boolean absolute(String dir) {
        try {
            return Path.of(dir).isAbsolute();
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static void check(String key, String value, Pattern format, String rule) {
        if (value != null && !format.matcher(value).matches()) {
            throw invalid(key, rule);
        }
    }

    private static ApiError invalid(String key, String rule) {
        return new ApiError(400, "invalid_config", "«" + label(key) + "» " + rule, Map.of("field", key));
    }

    private String value(String key) {
        return switch (key) {
            case "workspace" -> workspace;
            case "repoSlug" -> repoSlug;
            case "token" -> token;
            case "dir" -> dir;
            default -> throw new IllegalArgumentException("Campo desconocido: " + key);
        };
    }

    /** RP-04: los obligatorios que siguen vacíos. */
    List<String> missing() {
        return REQUIRED.stream().filter(k -> value(k) == null).toList();
    }

    /** RP-04: 409 si falta algún obligatorio. */
    void requireComplete() {
        List<String> missing = missing();
        if (!missing.isEmpty()) {
            throw new ApiError(409, "not_configured",
                    "Falta configurar: " + String.join(", ", missing.stream().map(ResubmitConfig::label).toList()),
                    Map.of("missing", missing));
        }
    }

    /** RP-03, RP-04: lo que sale del servidor: todo menos el token. */
    Map<String, Object> view() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("workspace", workspace);
        out.put("repoSlug", repoSlug);
        out.put("dir", dir);
        out.put("targetBranch", targetBranch);
        out.put("branchPrefix", branchPrefix);
        out.put("tokenSet", token != null);
        out.put("missing", missing());
        return out;
    }

    /** S-21: nunca con el token, ni por accidente en un mensaje. */
    @Override
    public String toString() {
        return "ResubmitConfig[tokenSet=" + (token != null) + "]";
    }
}
