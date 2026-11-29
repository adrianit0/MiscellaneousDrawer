package dev.cajonsastre.http;

import dev.cajonsastre.platform.AppRoutes;
import io.javalin.config.RoutesConfig;

import java.util.List;

/** Un grupo de rutas del shell que se registra al arrancar el servidor. Las mini apps usan {@code AppRoutes}. */
public interface ApiRoutes {

    void register(RoutesConfig routes);

    /** P-34: los clientes externos de estas rutas, que el filtro de seguridad comprueba en lugar del token. */
    default List<AppRoutes.ExternalClient> externalClients() {
        return List.of();
    }
}
