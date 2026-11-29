package dev.cajonsastre.http;

import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.AppRoutes;
import io.javalin.http.Context;
import io.javalin.http.HandlerType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Set;

/**
 * Protecciones del servidor local: Host (S-11), token de sesión (S-12), Origin (S-13) y cabecera CSP (S-14). Valen
 * también para las rutas de las mini apps; las de su cliente externo exigen su origen y su clave en lugar del token
 * (P-34, ADR-0038).
 */
public final class LocalSecurity {

    /** S-12, C-08: distinta de la de LiteDD. */
    public static final String TOKEN_HEADER = "X-CajonSastre-Token";
    /** P-34: la clave del cliente externo de una mini app. */
    public static final String KEY_HEADER = "X-CajonSastre-Key";
    public static final String CSP = "default-src 'self'; img-src 'self' data:";

    private static final Logger log = LoggerFactory.getLogger(LocalSecurity.class);
    private static final Set<HandlerType> SAFE_METHODS =
            Set.of(HandlerType.GET, HandlerType.HEAD, HandlerType.OPTIONS);

    private final Set<String> allowedHosts;
    private final Set<String> allowedOrigins;
    private final byte[] token;
    private final List<AppRoutes.ExternalClient> externalClients;

    public LocalSecurity(int port, String token) {
        this(port, token, List.of());
    }

    public LocalSecurity(int port, String token, List<AppRoutes.ExternalClient> externalClients) {
        this.allowedHosts = Set.of("127.0.0.1:" + port, "localhost:" + port);
        this.allowedOrigins = Set.of("http://127.0.0.1:" + port, "http://localhost:" + port);
        this.token = token.getBytes(StandardCharsets.UTF_8);
        this.externalClients = List.copyOf(externalClients);
    }

    /** Se ejecuta antes de cualquier petición, incluidos los ficheros estáticos. */
    public void check(Context ctx) {
        ctx.header("Content-Security-Policy", CSP);

        String host = ctx.header("Host");
        if (host == null || !allowedHosts.contains(host.toLowerCase())) {
            throw ApiError.forbidden("Cabecera Host no permitida");
        }

        String path = ctx.path();
        String origin = ctx.header("Origin");
        AppRoutes.ExternalClient client = externalClient(path);
        if (client != null) {
            checkExternal(client, origin, ctx.header(KEY_HEADER));
            return;
        }

        if (!SAFE_METHODS.contains(ctx.method())) {
            // Sin Origin solo llegan clientes que no son navegador; el token sigue siendo obligatorio (ADR-0003).
            if (origin != null && !allowedOrigins.contains(origin.toLowerCase())) {
                throw ApiError.forbidden("Origen no permitido");
            }
        }

        boolean isApi = path.equals("/api") || path.startsWith("/api/");
        boolean isHealth = ctx.method() == HandlerType.GET && path.equals("/api/health");
        if (isApi && !isHealth && !validToken(ctx.header(TOKEN_HEADER))) {
            throw ApiError.forbidden("Token de sesión ausente o no válido");
        }
    }

    private AppRoutes.ExternalClient externalClient(String path) {
        for (AppRoutes.ExternalClient c : externalClients) {
            if (path.startsWith(c.prefix())) {
                return c;
            }
        }
        return null;
    }

    /** P-34: su origen en cualquier método (o ninguno) y su clave; el token del shell no vale aquí. */
    private static void checkExternal(AppRoutes.ExternalClient client, String origin, String key) {
        if (origin != null && !origin.equals(client.origin())) {
            throw ApiError.forbidden("Origen no permitido");
        }
        boolean valid;
        try {
            valid = key != null && client.key().test(key);
        } catch (RuntimeException e) {
            log.warn("Falló la comprobación de la clave de un cliente externo ({})", e.getClass().getSimpleName());
            valid = false;
        }
        if (!valid) {
            throw ApiError.forbidden("Clave del cliente ausente o no válida");
        }
    }

    private boolean validToken(String candidate) {
        return candidate != null
                && MessageDigest.isEqual(token, candidate.getBytes(StandardCharsets.UTF_8));
    }
}
