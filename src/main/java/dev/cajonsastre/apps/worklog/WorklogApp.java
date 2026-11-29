package dev.cajonsastre.apps.worklog;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.AppCategory;
import dev.cajonsastre.platform.AppColor;
import dev.cajonsastre.platform.AppContext;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.AppRoutes;
import dev.cajonsastre.platform.MiniApp;
import io.javalin.http.Context;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * «Registrar trabajo» (RT-01 a RT-45, ADR-0037): guarda los registros de trabajo que pide el usuario y se los da a su
 * extensión de Chrome, que los registra en Jira Cloud con la sesión del usuario. La mini app no se conecta a Jira.
 */
public final class WorklogApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("worklog", "Registrar trabajo",
            "Registra en Jira Cloud el tiempo de un ticket a través de tu Chrome", "clock", AppColor.CYAN,
            AppCategory.PRODUCTIVITY, List.of("jira", "log work", "horas", "imputar", "tiempo", "worklog"), false);

    /** RT-20: sale de la clave pública fija del manifiesto de la extensión (RT-30). */
    static final String EXTENSION_ORIGIN = "chrome-extension://koiljnngnckpcbigmbobbfcooicfhaon";
    /** RT-21 */
    static final Duration LONG_POLL = Duration.ofSeconds(25);
    /** RT-23 */
    static final Duration CONNECTED = Duration.ofSeconds(60);

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ZoneId zone;
    private final Duration longPoll;

    public WorklogApp() {
        this(ZoneId.systemDefault(), LONG_POLL);
    }

    /** Para las pruebas: la zona de la fecha local y una espera larga más corta. */
    WorklogApp(ZoneId zone, Duration longPoll) {
        this.zone = zone;
        this.longPoll = longPoll;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/worklog/V001__initial.sql", "db/apps/worklog/V002__batches.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(EntryMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) throws IOException {
        ConfigStore configs = new ConfigStore(context.configDir().resolve("config.json"));
        Clock clock = context.clock();
        Entries entries = new Entries(context.store(), clock, zone, context.notifications());
        AtomicReference<Instant> lastSeen = new AtomicReference<>();

        // RT-01 a RT-03
        routes.get("/config", ctx -> ctx.json(configs.get().view()));
        routes.put("/config", ctx -> {
            WorklogConfig next = configs.get().withSite(body(ctx));
            configs.save(next);
            ctx.json(next.view());
        });
        routes.post("/extension/key", ctx -> {
            configs.save(configs.get().withKey(WorklogConfig.newKey()));
            ctx.status(204);
        });

        // RT-23, RT-24
        routes.get("/extension/status", ctx -> {
            Instant seen = lastSeen.get();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("lastSeen", seen == null ? null : seen.toString());
            out.put("connected", seen != null && seen.isAfter(clock.instant().minus(CONNECTED)));
            ctx.json(out);
        });
        routes.get("/extension/package", ctx -> {
            byte[] zip = ExtensionPackage.build(port(ctx), configs.get().extensionKey());
            ctx.json(Map.of("filename", ExtensionPackage.FILENAME,
                    "content", Base64.getEncoder().encodeToString(zip)));
        });

        // RT-10 a RT-13
        routes.get("/entries", ctx -> ctx.json(Map.of("entries", entries.list())));
        routes.post("/entries", ctx -> {
            Entries.Draft draft = entries.draft(body(ctx));
            configs.get().requireSite();
            ctx.status(201).json(entries.create(draft));
        });
        routes.delete("/entries/{id}", ctx -> {
            entries.cancel(id(ctx));
            ctx.status(204);
        });
        routes.post("/entries/{id}/retry", ctx -> ctx.json(entries.retry(id(ctx))));

        // RT-17, RT-18
        routes.post("/batches", ctx -> {
            List<Entries.Draft> drafts = entries.batch(body(ctx));
            configs.get().requireSite();
            ctx.status(201).json(entries.createBatch(drafts));
        });
        routes.post("/batches/{id}/stop", ctx -> {
            long batch;
            try {
                batch = Long.parseLong(ctx.pathParam("id"));
            } catch (NumberFormatException e) {
                throw ApiError.notFound("not_found", "El lote no existe");
            }
            ctx.json(Map.of("cancelled", entries.stop(batch)));
        });

        // RT-20 a RT-22: la extensión, con su clave y su origen (P-34).
        routes.external(EXTENSION_ORIGIN, key -> configs.get().matches(key))
                .get("/next", ctx -> {
                    lastSeen.set(clock.instant());
                    WorklogConfig config = configs.get();
                    Optional<EntryMapper.Row> row = config.siteUrl() == null ? Optional.empty() : entries.next(longPoll);
                    lastSeen.set(clock.instant());
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("entry", row.map(r -> task(configs.get(), r)).orElse(null));
                    ctx.json(out);
                })
                .post("/entries/{id}/result", ctx -> {
                    lastSeen.set(clock.instant());
                    entries.result(id(ctx), body(ctx));
                    ctx.status(204);
                });
    }

    /** RT-21: lo que necesita la extensión para registrar. */
    private static Map<String, Object> task(WorklogConfig config, EntryMapper.Row r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.id());
        out.put("ticket", r.ticket());
        out.put("timeSpent", r.timeSpent());
        out.put("date", r.workDate());
        out.put("comment", r.comment());
        // Si el sitio se borró mientras esperaba, la extensión recibe una URL que rechaza (RT-32).
        out.put("url", (config.siteUrl() == null ? "" : config.siteUrl()) + "/browse/" + r.ticket());
        return out;
    }

    /** RT-24: el puerto del servidor que responde, de la cabecera Host ya validada (S-11). */
    private static int port(Context ctx) {
        String host = ctx.header("Host");
        int colon = host == null ? -1 : host.lastIndexOf(':');
        try {
            return Integer.parseInt(host.substring(colon + 1));
        } catch (RuntimeException e) {
            throw new ApiError(400, "invalid_request", "No se sabe el puerto del servidor");
        }
    }

    private static long id(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw ApiError.notFound("not_found", "El registro no existe");
        }
    }

    private static JsonNode body(Context ctx) {
        try {
            return JSON.readTree(ctx.body());
        } catch (IOException e) {
            throw ApiError.badRequest("invalid_request", "El cuerpo no es JSON válido");
        }
    }
}
