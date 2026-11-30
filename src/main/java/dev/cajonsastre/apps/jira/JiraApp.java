package dev.cajonsastre.apps.jira;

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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * «Tableros Jira» (JR-01 a JR-110, ADR-0027 a ADR-0031, ADR-0033 a ADR-0035, ADR-0041 y ADR-0042): tableros propios
 * sobre varios proyectos de Jira Cloud, con las columnas y los estados que elige el usuario, el detalle de cada ticket y
 * las métricas de flujo de cada tablero; avisa de los cambios de los tableros marcados ({@link ChangeWatcher}). Solo lee
 * de Jira (JR-24). Sabe qué tickets son ya tareas de «Gestask» por los mensajes que esta le envía (JR-50).
 */
public final class JiraApp implements MiniApp {

    static final AppManifest MANIFEST = new AppManifest("jira", "Tableros Jira",
            "Tus columnas sobre los estados de varios proyectos de Jira Cloud", "board", AppColor.CYAN,
            AppCategory.PRODUCTIVITY, List.of("jira", "tablero", "tickets", "kanban", "estados", "proyectos"), false);

    private static final Logger log = LoggerFactory.getLogger(JiraApp.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    /** JR-100: la propiedad de sistema que cambia el intervalo de los avisos, solo para las pruebas manuales. */
    static final String INTERVAL_PROPERTY = "cajonsastre.jira.changesSeconds";

    private final Transport transport;
    /** JR-100: cada cuánto se comprueban los cambios; null, nunca (las pruebas llaman a check()). */
    private final Duration interval;
    private volatile ChangeWatcher watcher;
    private ScheduledExecutorService scheduler;

    public JiraApp() {
        this(new HttpTransport(), interval(System.getProperty(INTERVAL_PROPERTY)));
    }

    /** Para las pruebas: Jira simulado y sin hilo de avisos. */
    JiraApp(Transport transport) {
        this(transport, null);
    }

    JiraApp(Transport transport, Duration interval) {
        this.transport = transport;
        this.interval = interval;
    }

    /** JR-100: de 1 a 3600 segundos con la propiedad; si falta o no vale, 5 minutos. */
    static Duration interval(String seconds) {
        try {
            long n = Long.parseLong(seconds == null ? "" : seconds.strip());
            if (n >= 1 && n <= 3600) {
                return Duration.ofSeconds(n);
            }
        } catch (NumberFormatException e) {
            // Sin propiedad o con otro valor: el intervalo de JR-100.
        }
        return ChangeWatcher.INTERVAL;
    }

    /** Para las pruebas: los avisos de cambios, ya arrancados. */
    ChangeWatcher watcher() {
        return watcher;
    }

    @Override
    public AppManifest manifest() {
        return MANIFEST;
    }

    @Override
    public List<String> migrations() {
        return List.of("db/apps/jira/V001__initial.sql", "db/apps/jira/V002__filters.sql",
                "db/apps/jira/V003__gestask_tickets.sql");
    }

    @Override
    public List<Class<?>> mappers() {
        return List.of(BoardMapper.class, FilterMapper.class, GestaskTicketMapper.class);
    }

    @Override
    public void start(AppContext context, AppRoutes routes) {
        ConfigStore configs = new ConfigStore(context.configDir().resolve("config.json"));
        Jira jira = new Jira(transport);
        Boards boards = new Boards(context.store(), context.clock());
        Clock clock = context.clock();

        // JR-01 a JR-04
        routes.get("/config", ctx -> ctx.json(configs.get().view()));
        routes.put("/config", ctx -> {
            JiraConfig next = JiraConfig.from(body(ctx), configs.get());
            configs.save(next);
            ctx.json(next.view());
        });

        // JR-06
        routes.post("/connection/test", ctx -> {
            JiraConfig config = complete(configs);
            ctx.json(Map.of("ok", true, "user", jira.myself(config)));
        });

        // JR-08
        routes.get("/fields", ctx -> {
            JiraConfig config = complete(configs);
            ctx.json(Map.of("fields", jira.fields(config)));
        });

        // JR-10, JR-11
        routes.get("/projects", ctx -> {
            JiraConfig config = complete(configs);
            String query = ctx.queryParam("query");
            ctx.json(Map.of("projects", jira.projects(config, query == null ? "" : query.strip())));
        });
        routes.get("/projects/{key}/statuses", ctx -> {
            String key = ctx.pathParam("key");
            if (!Board.PROJECT_KEY.matcher(key).matches()) {
                throw ApiError.badRequest("invalid_project", "La clave de proyecto no es válida");
            }
            JiraConfig config = complete(configs);
            ctx.json(Map.of("statuses", jira.statuses(config, key)));
        });

        // JR-19
        routes.get("/priorities", ctx -> {
            JiraConfig config = complete(configs);
            ctx.json(Map.of("priorities", jira.priorities(config)));
        });

        // JR-13 a JR-16
        routes.get("/boards", ctx -> ctx.json(Map.of("boards", boards.list().stream().map(Board::view).toList())));
        routes.post("/boards", ctx -> ctx.status(201).json(boards.create(body(ctx)).view()));
        routes.put("/boards/{id}", ctx -> ctx.json(boards.replace(id(ctx), body(ctx)).view()));
        routes.delete("/boards/{id}", ctx -> {
            boards.delete(id(ctx));
            ctx.status(204);
        });

        // JR-26, JR-27
        Filters filters = new Filters(context.store(), clock);
        routes.get("/filters", ctx -> ctx.json(Map.of("filters", filters.list().stream().map(Filter::view).toList())));
        routes.post("/filters", ctx -> ctx.status(201).json(filters.create(body(ctx)).view()));
        routes.put("/filters/{id}", ctx -> ctx.json(filters.replace(filterId(ctx), body(ctx)).view()));
        routes.delete("/filters/{id}", ctx -> {
            filters.delete(filterId(ctx));
            ctx.status(204);
        });

        // JR-50: no contacta con Jira.
        GestaskTickets tickets = new GestaskTickets(context.store(), context.messages());
        routes.get("/gestask/tickets", ctx -> ctx.json(Map.of("tickets", tickets.list())));

        // JR-20 a JR-23
        routes.get("/boards/{id}/issues", ctx -> {
            Board board = boards.find(id(ctx));
            JiraConfig config = complete(configs);
            ctx.json(issues(jira, config, board, clock));
        });

        // JR-80 a JR-85: el periodo se valida antes de buscar el tablero y de contactar con Jira.
        routes.get("/boards/{id}/metrics", ctx -> {
            int weeks = weeks(ctx.queryParam("weeks"));
            Board board = boards.find(id(ctx));
            JiraConfig config = complete(configs);
            ctx.json(metrics(jira, config, board, weeks, clock));
        });

        // JR-29: nada del tipo ni de la URL en el registro.
        TypeIcons icons = new TypeIcons(jira);
        routes.get("/issue-types/{id}/icon", ctx -> {
            String typeId = ctx.pathParam("id");
            if (!Board.STATUS_ID.matcher(typeId).matches()) {
                throw ApiError.badRequest("invalid_issue_type", "El identificador del tipo no es válido");
            }
            JiraConfig config = complete(configs);
            Map<String, Object> out = new HashMap<>();
            out.put("icon", icons.icon(config, typeId));
            ctx.json(out);
        });

        // JR-60 a JR-64
        routes.get("/issues/{key}", ctx -> {
            String key = ctx.pathParam("key");
            if (!IssueDetail.ISSUE_KEY.matcher(key).matches()) {
                throw ApiError.badRequest("invalid_issue", "La clave del ticket no es válida");
            }
            JiraConfig config = complete(configs);
            JsonNode issue = jira.issue(config, key);
            Jira.Comments comments = jira.comments(config, key);
            // JR-64: ni la clave ni nada del ticket.
            log.info("Detalle de ticket consultado: {} comentarios", comments.comments().size());
            ctx.json(IssueDetail.view(issue, comments, clock.instant()));
        });

        // JR-100: un hilo propio; cada vuelta empieza un intervalo después de terminar la anterior.
        watcher = new ChangeWatcher(jira, configs, boards, context.notifications(), clock);
        if (interval != null) {
            scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "jira-changes");
                t.setDaemon(true);
                return t;
            });
            ChangeWatcher w = watcher;
            scheduler.scheduleWithFixedDelay(w::run, ChangeWatcher.FIRST_DELAY.toMillis(), interval.toMillis(),
                    TimeUnit.MILLISECONDS);
        }
    }

    /** P-10, JR-100: para el hilo de los avisos. */
    @Override
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    /** JR-20: los estados del tablero que Jira ya no tiene, por par y como se devuelven. */
    private record Missing(Set<String> pairs, List<Map<String, Object>> list) {
    }

    /** JR-20: pide los estados de cada proyecto y dice cuáles de los del tablero ya no existen. */
    private static Missing missing(Jira jira, JiraConfig config, Board board) throws InterruptedException {
        Map<String, Map<String, String>> current = new HashMap<>();
        for (String project : board.projects()) {
            Optional<List<Jira.Status>> statuses = jira.statusesIfExists(config, project);
            Map<String, String> names = new HashMap<>();
            statuses.ifPresent(list -> list.forEach(s -> names.put(s.id(), s.name())));
            current.put(project, names);
        }
        Set<String> missingPairs = new HashSet<>();
        List<Map<String, Object>> missing = new ArrayList<>();
        for (Board.Column column : board.columns()) {
            for (Board.StatusRef s : column.statuses()) {
                if (!current.getOrDefault(s.project(), Map.of()).containsKey(s.id())) {
                    missingPairs.add(s.pair());
                    missing.add(Map.of("project", s.project(), "id", s.id(), "name", s.name(), "column", column.name()));
                }
            }
        }
        return new Missing(missingPairs, missing);
    }

    /** JR-20 a JR-23, JR-25 */
    static Map<String, Object> issues(Jira jira, JiraConfig config, Board board, Clock clock) throws InterruptedException {
        Missing found = missing(jira, config, board);
        Jira.Search search = search(jira, config, board, found.pairs(), List.of());
        Map<Board.Column, List<Jira.Issue>> placed = IssueQuery.place(board, search.issues());

        List<Map<String, Object>> columns = new ArrayList<>();
        int shown = 0;
        for (Map.Entry<Board.Column, List<Jira.Issue>> e : placed.entrySet()) {
            Map<String, Object> col = new LinkedHashMap<>();
            col.put("name", e.getKey().name());
            col.put("issues", e.getValue().stream().map(i -> view(board, i)).toList());
            columns.add(col);
            shown += e.getValue().size();
        }
        // JR-25: solo el número del tablero y cuántos tickets.
        log.info("Tablero {} consultado: {} tickets", board.id(), shown);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("board", Map.of("id", board.id(), "name", board.name()));
        out.put("columns", columns);
        out.put("fetchedAt", clock.instant().toString());
        out.put("truncated", search.truncated());
        out.put("missingStatuses", found.list());
        return out;
    }

    /** JR-20, JR-21, JR-101: los tickets del tablero, después de pedir los estados de sus proyectos. */
    static Jira.Search search(Jira jira, JiraConfig config, Board board, List<String> extra) throws InterruptedException {
        return search(jira, config, board, missing(jira, config, board).pairs(), extra);
    }

    /** JR-21: los tickets del tablero sin los estados que Jira ya no tiene; sin estados, ninguno y sin consultar. */
    private static Jira.Search search(Jira jira, JiraConfig config, Board board, Set<String> missingPairs,
                                      List<String> extra) throws InterruptedException {
        String jql = IssueQuery.jql(board, s -> !missingPairs.contains(s.pair()));
        return jql == null
                ? new Jira.Search(List.of(), false)
                : jira.search(config, jql, IssueQuery.MAX_ISSUES, extra);
    }

    /** JR-80: los periodos que se pueden pedir, en semanas. */
    static final List<Integer> PERIODS = List.of(2, 4, 12);

    /** JR-80: el periodo pedido; otro valor, o ninguno, 400 invalid_period. */
    private static int weeks(String value) {
        for (int weeks : PERIODS) {
            if (String.valueOf(weeks).equals(value)) {
                return weeks;
            }
        }
        throw ApiError.badRequest("invalid_period", "El periodo debe ser de 2, 4 o 12 semanas");
    }

    /** JR-80 a JR-85: los tickets del periodo con su historia por las columnas del tablero. */
    static Map<String, Object> metrics(Jira jira, JiraConfig config, Board board, int weeks, Clock clock)
            throws InterruptedException {
        Missing found = missing(jira, config, board);
        int days = 7 * weeks;
        String jql = IssueQuery.metricsJql(board, days, s -> !found.pairs().contains(s.pair()));
        Jira.Search search = jql == null
                ? new Jira.Search(List.of(), false)
                : jira.search(config, jql, IssueQuery.MAX_ISSUES);
        // JR-80, JR-81: sin épicas y solo los que tienen un identificador con el que pedir su historial.
        List<Jira.Issue> issues = search.issues().stream()
                .filter(i -> i.id() != null && (i.type() == null || i.type().hierarchyLevel() < 1)).toList();
        Jira.History history = jira.statusChanges(config, issues.stream().map(Jira.Issue::id).toList());

        Instant now = clock.instant();
        Instant from = now.minus(Duration.ofDays(days));
        int start = board.startIndex();
        int last = board.columns().size() - 1;
        List<Map<String, Object>> out = new ArrayList<>();
        for (Jira.Issue issue : issues) {
            FlowHistory flow = FlowHistory.of(board, issue, history.changes().getOrDefault(issue.id(), List.of()), now);
            if (flow == null) {
                continue;
            }
            // JR-83: los que están en una columna de trabajo y los terminados en el periodo.
            boolean working = start >= 0 && flow.column() >= start && flow.column() < last;
            boolean done = flow.doneAt() != null && !flow.doneAt().isBefore(from);
            if (working || done) {
                out.add(metricsView(issue, flow));
            }
        }
        // JR-85: solo el número del tablero y cuántos tickets.
        log.info("Métricas del tablero {} consultadas: {} tickets", board.id(), out.size());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("board", Map.of("id", board.id(), "name", board.name()));
        result.put("weeks", weeks);
        result.put("from", from.toString());
        result.put("fetchedAt", now.toString());
        result.put("truncated", search.truncated() || history.truncated());
        result.put("columns", board.columns().stream().map(Board.Column::name).toList());
        result.put("startColumn", start < 0 ? null : start);
        result.put("issues", out);
        return result;
    }

    /** JR-84 */
    private static Map<String, Object> metricsView(Jira.Issue issue, FlowHistory flow) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", issue.key());
        out.put("summary", issue.summary());
        out.put("project", issue.project());
        out.put("status", issue.status());
        out.put("assignee", issue.assignee());
        out.put("priority", issue.priorityId() == null ? null
                : Map.of("id", issue.priorityId(), "name", issue.priorityName()));
        out.put("created", issue.created());
        out.put("updated", issue.updated());
        Jira.IssueType type = issue.type();
        out.put("type", type == null ? null
                : Map.of("id", type.id(), "name", type.name(), "hierarchyLevel", type.hierarchyLevel()));
        out.put("column", flow.column());
        out.put("doneAt", flow.doneAt() == null ? null : flow.doneAt().toString());
        out.put("startedAt", flow.startedAt() == null ? null : flow.startedAt().toString());
        out.put("enteredAt", flow.enteredAt().toString());
        out.put("timeInColumns", flow.timeInColumns());
        out.put("outsideColumns", flow.outside());
        return out;
    }

    /**
     * JR-20: el ticket con el color de su par en el tablero, su cliente (JR-28) y su prioridad con el color del
     * tablero, si la tiene.
     */
    private static Map<String, Object> view(Board board, Jira.Issue issue) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", issue.key());
        out.put("summary", issue.summary());
        out.put("project", issue.project());
        out.put("status", issue.status());
        out.put("statusColor", board.columns().stream().flatMap(c -> c.statuses().stream())
                .filter(s -> s.project().equals(issue.project()) && s.id().equals(issue.statusId()))
                .map(Board.StatusRef::color).findFirst().orElse(Board.DEFAULT_COLOR));
        out.put("assignee", issue.assignee());
        out.put("customer", issue.customer());
        if (issue.priorityId() == null) {
            out.put("priority", null);
        } else {
            Map<String, Object> priority = new LinkedHashMap<>();
            priority.put("id", issue.priorityId());
            priority.put("name", issue.priorityName());
            priority.put("color", board.priority(issue.priorityId()).map(Board.Priority::color).orElse(null));
            out.put("priority", priority);
        }
        out.put("created", issue.created());
        out.put("updated", issue.updated());
        Jira.IssueType type = issue.type();
        out.put("type", type == null ? null
                : Map.of("id", type.id(), "name", type.name(), "hierarchyLevel", type.hierarchyLevel()));
        // JR-20, JR-39: la interfaz agrupa con él; el servidor no oculta nada.
        out.put("parent", issue.parent());
        return out;
    }

    private static JiraConfig complete(ConfigStore configs) {
        JiraConfig config = configs.get();
        config.requireComplete();
        return config;
    }

    private static long id(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw ApiError.notFound("not_found", "El tablero no existe");
        }
    }

    private static long filterId(Context ctx) {
        try {
            return Long.parseLong(ctx.pathParam("id"));
        } catch (NumberFormatException e) {
            throw Filters.notFound();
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
