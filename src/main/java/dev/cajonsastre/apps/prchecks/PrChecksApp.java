package dev.cajonsastre.apps.prchecks;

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
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * «Seguimiento de PR» (SP-01 a SP-45, ADR-0044): los PR abiertos del usuario en Bitbucket Cloud y el estado de sus cinco
 * comprobaciones. Solo lee de Bitbucket.
 */
public final class PrChecksApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("prchecks", "Seguimiento de PR",
            "Lo que falta en cada uno de tus PR abiertos de Bitbucket Cloud", "prchecks", AppColor.BLUE,
            AppCategory.PRODUCTIVITY,
            List.of("pr", "pull request", "bitbucket", "code review", "sonar", "qa", "demo", "revisión"), false);

    /** SP-14: la propiedad de sistema que cambia el intervalo, solo para las pruebas manuales. */
    static final String INTERVAL_PROPERTY = "cajonsastre.prchecks.refreshSeconds";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Transport transport;
    /** SP-14: cada cuánto se actualiza; null, nunca (las pruebas llaman a refresh()). */
    private final Duration interval;
    private volatile Refresher refresher;
    private ScheduledExecutorService scheduler;

    public PrChecksApp() {
        this(new HttpTransport(), interval(System.getProperty(INTERVAL_PROPERTY)));
    }

    /** Para las pruebas: Bitbucket simulado y sin hilo. */
    PrChecksApp(Transport transport) {
        this(transport, null);
    }

    PrChecksApp(Transport transport, Duration interval) {
        this.transport = transport;
        this.interval = interval;
    }

    /** SP-14: de 1 a 3600 segundos con la propiedad; si falta o no vale, 5 minutos. */
    static Duration interval(String seconds) {
        try {
            long n = Long.parseLong(seconds == null ? "" : seconds.strip());
            if (n >= 1 && n <= 3600) {
                return Duration.ofSeconds(n);
            }
        } catch (NumberFormatException e) {
            // Sin propiedad o con otro valor: el intervalo de SP-14.
        }
        return Refresher.INTERVAL;
    }

    /** Para las pruebas: la actualización, ya arrancada. */
    Refresher refresher() {
        return refresher;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/prchecks/V001__initial.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(PullMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        ConfigStore configs = new ConfigStore(context.configDir().resolve("config.json"));
        Bitbucket bitbucket = new Bitbucket(transport);
        Pulls pulls = new Pulls(context.store(), context.clock());
        Refresher refresher = new Refresher(bitbucket, configs, pulls, context.clock());
        this.refresher = refresher;

        // SP-01 a SP-04, SP-07
        routes.get("/config", ctx -> ctx.json(configs.get().view()));
        routes.put("/config", ctx -> {
            PrChecksConfig next = PrChecksConfig.from(body(ctx.body(), "invalid_config"), configs.get());
            refresher.save(next);
            ctx.json(next.view());
        });

        // SP-05
        routes.post("/connection/test", ctx -> {
            PrChecksConfig config = configs.get();
            config.requireComplete();
            String user = bitbucket.user(config).name();
            List<String> repositories = new ArrayList<>();
            for (String repository : config.repositories()) {
                repositories.add(bitbucket.repository(config, repository));
            }
            ctx.json(Map.of("ok", true, "user", user, "repositories", repositories));
        });

        // SP-30
        routes.get("/pulls", ctx -> ctx.json(list(pulls, refresher)));
        // SP-10 a SP-14
        routes.post("/refresh", ctx -> {
            refresher.refresh();
            ctx.json(list(pulls, refresher));
        });

        // SP-21
        routes.put("/pulls/{id}/checks/{check}", ctx -> {
            long id = id(ctx);
            String check = ctx.pathParam("check");
            if (!Checks.COLUMNS.containsKey(check)) {
                throw ApiError.badRequest("invalid_check", "La comprobación no existe");
            }
            JsonNode status = body(ctx.body(), "invalid_status").get("status");
            if (status == null || !status.isTextual()) {
                throw ApiError.badRequest("invalid_status", "Falta el estado");
            }
            ctx.json(Pulls.view(pulls.setCheck(id, check, status.asText())));
        });

        // SP-31
        routes.delete("/closed/{id}", ctx -> {
            pulls.deleteClosed(id(ctx));
            ctx.status(204);
        });
        routes.delete("/closed", ctx -> ctx.json(Map.of("deleted", pulls.clearClosed())));

        // SP-14: un hilo propio; cada vuelta empieza un intervalo después de terminar la anterior.
        if (interval != null) {
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "prchecks-refresh");
                t.setDaemon(true);
                return t;
            });
            scheduler.scheduleWithFixedDelay(refresher::run, Refresher.FIRST_DELAY.toMillis(), interval.toMillis(),
                    TimeUnit.MILLISECONDS);
        }
    }

    /** P-10, SP-14: para el hilo. */
    @Override
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /** SP-30 */
    private static Map<String, Object> list(Pulls pulls, Refresher refresher) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("open", pulls.open().stream().map(Pulls::view).toList());
        out.put("closed", pulls.closed().stream().map(Pulls::view).toList());
        Instant at = refresher.refreshedAt();
        out.put("refreshedAt", at == null ? null : at.toString());
        out.put("error", refresher.error());
        return out;
    }

    private static long id(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw Pulls.notFound();
        }
    }

    private static JsonNode body(String text, String code) {
        try {
            JsonNode node = JSON.readTree(text);
            if (node == null || !node.isObject()) {
                throw ApiError.badRequest(code, "El cuerpo debe ser un objeto JSON");
            }
            return node;
        } catch (IOException e) {
            throw ApiError.badRequest(code, "El cuerpo no es JSON válido");
        }
    }
}
