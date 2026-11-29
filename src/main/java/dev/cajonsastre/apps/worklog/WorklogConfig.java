package dev.cajonsastre.apps.worklog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.platform.ApiError;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * RT-01, RT-02: el sitio de Jira Cloud y la clave de la extensión. El sitio null es un campo vacío. Nada de esto tiene
 * valor en el código ni en el repositorio (S-32). Copia la validación del sitio de «Tableros Jira» (JR-02): una mini app
 * no importa el código de otra (P-18).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
record WorklogConfig(String siteUrl, String extensionKey) {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1");
    private static final Pattern SITE = Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.atlassian\\.net");
    /** RT-01: 32 bytes en Base64 URL sin relleno. */
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();

    /** RT-01: sin sitio y con una clave nueva. */
    static WorklogConfig fresh() {
        return new WorklogConfig(null, newKey());
    }

    static String newKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** RT-02: el sitio que resulta de guardar body; la clave no cambia. */
    WorklogConfig withSite(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiError(400, "invalid_config", "La configuración debe ser un objeto JSON");
        }
        JsonNode n = body.get("siteUrl");
        String site = null;
        if (n != null && !n.isNull()) {
            if (!n.isTextual()) {
                throw invalidSite();
            }
            site = n.asText().strip().replaceAll("/+$", "");
            if (site.isEmpty()) {
                site = null;
            }
        }
        WorklogConfig next = new WorklogConfig(site, extensionKey);
        next.validate();
        return next;
    }

    WorklogConfig withKey(String key) {
        return new WorklogConfig(siteUrl, key);
    }

    /** RT-01: un fichero tocado a mano pasa por la misma validación. */
    void validate() {
        if (siteUrl != null && !validSite(siteUrl)) {
            throw invalidSite();
        }
        if (extensionKey == null || !KEY.matcher(extensionKey).matches()) {
            throw new IllegalArgumentException("La clave de la extensión no es válida");
        }
    }

    /** JR-02: https://<sitio>.atlassian.net, o http://localhost:<puerto> para las pruebas. Sin ruta. */
    static boolean validSite(String value) {
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost();
        if (host == null || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || !(uri.getRawPath() == null || uri.getRawPath().isEmpty())) {
            return false;
        }
        host = host.toLowerCase(Locale.ROOT);
        if (scheme.equals("https")) {
            return uri.getPort() == -1 && SITE.matcher(host).matches();
        }
        return scheme.equals("http") && LOCAL_HOSTS.contains(host) && uri.getPort() > 0;
    }

    private static ApiError invalidSite() {
        return new ApiError(400, "invalid_config", "«Sitio» debe ser https://<sitio>.atlassian.net, sin ruta ni parámetros",
                Map.of("field", "siteUrl"));
    }

    /** P-34: compara en tiempo constante. */
    boolean matches(String key) {
        return key != null && MessageDigest.isEqual(extensionKey.getBytes(StandardCharsets.UTF_8),
                key.getBytes(StandardCharsets.UTF_8));
    }

    List<String> missing() {
        return siteUrl == null ? List.of("siteUrl") : List.of();
    }

    /** RT-10: 409 sin sitio. */
    void requireSite() {
        if (siteUrl == null) {
            throw new ApiError(409, "not_configured", "Falta configurar: Sitio", Map.of("missing", missing()));
        }
    }

    /** RT-02: lo que sale a la interfaz, sin la clave. */
    Map<String, Object> view() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("siteUrl", siteUrl);
        out.put("missing", missing());
        return out;
    }

    /** S-21: nunca con la clave, ni por accidente en un mensaje. */
    @Override
    public String toString() {
        return "WorklogConfig[siteSet=" + (siteUrl != null) + "]";
    }
}
