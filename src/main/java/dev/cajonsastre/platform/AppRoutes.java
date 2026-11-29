package dev.cajonsastre.platform;

import io.javalin.http.Handler;
import io.javalin.http.HandlerType;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Registro de rutas acotado al espacio de una mini app (P-06, S-16): {@code routes.get("/items", h)} publica
 * {@code GET /api/apps/<id>/items}. La mini app nunca recibe el servidor completo. Puede declarar además un cliente
 * externo con sus rutas en {@code /api/apps/<id>/external/} (P-34, ADR-0038).
 */
public final class AppRoutes {

    public static final String PREFIX = "/api/apps/";
    /** P-34: las rutas del cliente externo cuelgan de aquí, y ninguna otra. */
    public static final String EXTERNAL = "/external";
    private static final Pattern ORIGIN = Pattern.compile("chrome-extension://[a-p]{32}");

    /** Una ruta ya con su ruta completa. */
    public record Route(HandlerType method, String path, Handler handler) {
    }

    /**
     * P-34: el cliente externo de una mini app. {@code prefix} es la ruta completa de sus rutas, con la barra final;
     * {@code key} dice si una clave es la suya.
     */
    public record ExternalClient(String prefix, String origin, Predicate<String> key) {
    }

    private final String base;
    private final List<Route> routes = new ArrayList<>();
    private ExternalClient external;

    /** Lo crea la plataforma para cada mini app. */
    public AppRoutes(String appId) {
        this.base = PREFIX + appId;
    }

    public AppRoutes get(String path, Handler handler) {
        return add(HandlerType.GET, path, handler);
    }

    public AppRoutes post(String path, Handler handler) {
        return add(HandlerType.POST, path, handler);
    }

    public AppRoutes put(String path, Handler handler) {
        return add(HandlerType.PUT, path, handler);
    }

    public AppRoutes patch(String path, Handler handler) {
        return add(HandlerType.PATCH, path, handler);
    }

    public AppRoutes delete(String path, Handler handler) {
        return add(HandlerType.DELETE, path, handler);
    }

    /**
     * P-34: declara el cliente externo de la mini app, uno como mucho, y devuelve el registro de sus rutas. El servidor
     * solo deja llegar a ellas las peticiones con su origen (o sin Origin) y una clave que {@code key} acepta.
     */
    public External external(String origin, Predicate<String> key) {
        Objects.requireNonNull(key, "Falta la comprobación de la clave del cliente externo");
        if (external != null) {
            throw new IllegalStateException("Una mini app solo puede declarar un cliente externo");
        }
        if (origin == null || !ORIGIN.matcher(origin).matches()) {
            throw new IllegalArgumentException("Origen no válido para un cliente externo: " + origin);
        }
        external = new ExternalClient(base + EXTERNAL + "/", origin, key);
        return new External();
    }

    /** P-34: el cliente externo declarado, si lo hay. */
    public Optional<ExternalClient> externalClient() {
        return Optional.ofNullable(external);
    }

    /** P-34: las rutas del cliente externo: {@code external.get("/next", h)} publica {@code GET …/external/next}. */
    public final class External {

        private External() {
        }

        public External get(String path, Handler handler) {
            addRoute(HandlerType.GET, EXTERNAL, path, handler);
            return this;
        }

        public External post(String path, Handler handler) {
            addRoute(HandlerType.POST, EXTERNAL, path, handler);
            return this;
        }
    }

    /** Las rutas declaradas, con su ruta completa. */
    public List<Route> routes() {
        return List.copyOf(routes);
    }

    private AppRoutes add(HandlerType method, String path, Handler handler) {
        if (path != null && (path.equals(EXTERNAL) || path.startsWith(EXTERNAL + "/"))) {
            // P-34: el espacio del cliente externo solo tiene sus rutas.
            throw new IllegalArgumentException("Ruta no válida para una mini app: " + path
                    + ". " + EXTERNAL + " es del cliente externo");
        }
        addRoute(method, "", path, handler);
        return this;
    }

    private void addRoute(HandlerType method, String space, String path, Handler handler) {
        Objects.requireNonNull(handler, "Falta el manejador de la ruta " + path);
        if (!valid(path)) {
            throw new IllegalArgumentException("Ruta no válida para una mini app: " + path
                    + ". Debe empezar por / y no contener .., \\, ?, # ni //");
        }
        routes.add(new Route(method, base + space + path, handler));
    }

    /** P-06: el formato de una ruta relativa a la mini app. También es el de la subruta de una notificación (P-21). */
    public static boolean valid(String path) {
        return path != null && path.startsWith("/") && !path.contains("..") && !path.contains("\\")
                && !path.contains("?") && !path.contains("#") && !path.contains("//")
                && path.chars().noneMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c));
    }
}
