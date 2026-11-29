package dev.cajonsastre.lifecycle;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.http.ApiRoutes;
import dev.cajonsastre.platform.ApiError;
import io.javalin.config.RoutesConfig;
import io.javalin.http.sse.SseClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

/**
 * /api/events (presencia, C-04), /api/presence/bye (C-05), /api/open (enlaces, C-18) y /api/shutdown (C-06). La
 * interfaz abre /api/events con fetch para poder enviar el token (S-12). El canal lleva además los eventos del shell
 * hacia las ventanas (P-23) y los enlaces que llegan de fuera (N-18).
 */
public final class LifecycleApi implements ApiRoutes {

    /** C-04: una conexión cerrada se descubre al escribir; con 5 s se detecta antes de que venza la despedida. */
    static final long HEARTBEAT_SECONDS = 5;
    /** C-18 */
    static final Duration OPEN_ACK = Duration.ofSeconds(2);
    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Logger log = LoggerFactory.getLogger(LifecycleApi.class);

    private final Presence presence;
    private final Runnable shutdown;
    private final Runnable raiseWindow;
    /** C-18: en el orden en que se conectaron, para llevar un enlace a la más reciente. */
    private final Deque<SseClient> clients = new ConcurrentLinkedDeque<>();
    /** C-18: los eventos open que esperan la confirmación de su ventana. */
    private final Map<Long, CompletableFuture<Void>> pendingOpens = new ConcurrentHashMap<>();
    private final AtomicLong openIds = new AtomicLong();
    private final Duration openAck;

    public LifecycleApi(Presence presence, Runnable shutdown) {
        this(presence, shutdown, Desktop::raiseWindow, OPEN_ACK);
    }

    /**
     * @param raiseWindow C-18: trae al frente la ventana de la aplicación; en las pruebas, no hace nada
     * @param openAck     C-18: lo que se espera a que una ventana confirme un enlace
     */
    public LifecycleApi(Presence presence, Runnable shutdown, Runnable raiseWindow, Duration openAck) {
        this.presence = presence;
        this.shutdown = shutdown;
        this.raiseWindow = raiseWindow;
        this.openAck = openAck;
        presence.scheduler().scheduleAtFixedRate(() -> clients.forEach(c -> {
            try {
                c.sendComment("latido");
            } catch (RuntimeException e) {
                c.close();
            }
        }), HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);
    }

    /** P-23: envía un evento con nombre a todas las ventanas conectadas; data va como JSON. */
    public void broadcast(String event, Object data) {
        String json;
        try {
            json = JSON.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("El evento " + event + " no se puede escribir como JSON", e);
        }
        clients.forEach(c -> {
            try {
                c.sendEvent(event, json);
            } catch (RuntimeException e) {
                c.close();
            }
        });
    }

    /**
     * C-18, N-18: envía el evento {@code open} a la ventana conectada más reciente y espera a que lo confirme. Una
     * conexión cerrada solo se descubre al escribir (C-04), así que una ventana que no confirma a tiempo se da por
     * cerrada y se prueba con la anterior. Trae al frente la que confirma y devuelve si hubo alguna.
     */
    boolean open(String route) {
        Iterator<SseClient> newest = clients.descendingIterator();
        while (newest.hasNext()) {
            SseClient client = newest.next();
            long id = openIds.incrementAndGet();
            CompletableFuture<Void> ack = new CompletableFuture<>();
            pendingOpens.put(id, ack);
            try {
                String event = JSON.writeValueAsString(JSON.createObjectNode().put("id", id).put("route", route));
                client.sendEvent("open", event);
                if (!client.terminated()) {
                    ack.get(openAck.toMillis(), TimeUnit.MILLISECONDS);
                    raiseWindow.run();
                    return true;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (JsonProcessingException | ExecutionException | TimeoutException | RuntimeException e) {
                client.close();
            } finally {
                pendingOpens.remove(id);
            }
        }
        return false;
    }

    @Override
    public void register(RoutesConfig routes) {
        routes.sse("/api/events", client -> {
            client.keepAlive();
            clients.add(client);
            presence.connected();
            client.onClose(() -> {
                if (clients.remove(client)) {
                    presence.disconnected();
                }
            });
            client.sendComment("conectado");
        });

        routes.post("/api/presence/bye", ctx -> {
            presence.bye();
            ctx.json(Map.of("ok", true));
        });

        routes.post("/api/open", ctx -> {
            // C-18: {"route": "#/…"}, la ruta de un enlace (C-17).
            JsonNode route = JSON.readTree(ctx.body()).path("route");
            if (!route.isTextual() || !DeepLink.isRoute(route.textValue())) {
                throw ApiError.badRequest("invalid_route", "La ruta no es la de un enlace de Cajón de sastre");
            }
            boolean delivered = open(route.textValue());
            // S-21: la mini app, sin la subruta ni la consulta.
            log.info("Enlace recibido para {}: {}", DeepLink.appId(route.textValue()).orElse("Inicio"),
                    delivered ? "llevado a la ventana abierta" : "no hay ninguna ventana abierta");
            ctx.json(Map.of("delivered", delivered));
        });

        routes.post("/api/open/ack", ctx -> {
            // C-18, N-18: {"id": n}, la ventana recibió el evento open n. Uno que ya no se espera no tiene efecto.
            JsonNode id = JSON.readTree(ctx.body()).path("id");
            CompletableFuture<Void> ack = id.canConvertToLong() ? pendingOpens.get(id.longValue()) : null;
            if (ack != null) {
                ack.complete(null);
            }
            ctx.json(Map.of("ok", true));
        });

        routes.post("/api/shutdown", ctx -> {
            ctx.json(Map.of("stopping", true));
            // Se responde antes de apagar.
            Thread.ofVirtual().name("cajonsastre-stop").start(() -> {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                shutdown.run();
            });
        });
    }
}
