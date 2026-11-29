package dev.cajonsastre.apps.worklog;

import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.NotificationKind;
import dev.cajonsastre.platform.Notifications;
import dev.cajonsastre.platform.Store;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * RT-10 a RT-16, RT-21, RT-22: los registros de trabajo y sus estados. La extensión los toma de uno en uno y nunca se
 * reintentan solos (RT-14).
 */
final class Entries {

    static final String PENDING = "pending";
    static final String RUNNING = "running";
    static final String DONE = "done";
    static final String FAILED = "failed";
    static final String UNKNOWN = "unknown";

    /** RT-11 */
    static final int LIST_LIMIT = 100;
    /** RT-14 */
    static final Duration RUNNING_TIMEOUT = Duration.ofSeconds(120);
    static final String TIMEOUT_MESSAGE = "La extensión no respondió: comprueba en Jira si se registró";
    static final int MAX_COMMENT = 2000;
    static final int MAX_MESSAGE = 300;

    /** JR-63: la clave de un ticket. */
    private static final Pattern TICKET = Pattern.compile("[A-Z][A-Z0-9_]{1,19}-[1-9][0-9]{0,9}");
    private static final String NUMBER = "(0|[1-9][0-9]{0,2})";
    /** RT-10: semanas, días, horas y minutos, en ese orden y sin repetir. */
    private static final Pattern TIME = Pattern.compile("(?:" + NUMBER + "w)?\\s*(?:" + NUMBER + "d)?\\s*(?:" + NUMBER
            + "h)?\\s*(?:" + NUMBER + "m)?");
    private static final String[] UNITS = {"w", "d", "h", "m"};
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter SHOWN = DateTimeFormatter.ofPattern("dd/MM/uuuu");
    private static final Logger log = LoggerFactory.getLogger(Entries.class);

    /** Lo que se crea: ya validado y normalizado. */
    record Draft(String ticket, String timeSpent, LocalDate date, String comment) {
    }

    private final Store store;
    private final Clock clock;
    private final ZoneId zone;
    private final Notifications notifications;
    /** RT-21: la espera larga de la extensión se despierta al llegar un registro pendiente. */
    private final Object arrivals = new Object();

    Entries(Store store, Clock clock, ZoneId zone, Notifications notifications) {
        this.store = store;
        this.clock = clock;
        this.zone = zone;
        this.notifications = notifications;
    }

    // --- Validación (RT-10) ---

    Draft draft(JsonNode body) {
        if (body == null || !body.isObject()) {
            throw new ApiError(400, "invalid_entry", "El registro debe ser un objeto JSON");
        }
        String ticket = text(body, "ticket");
        ticket = ticket == null ? null : ticket.toUpperCase(Locale.ROOT);
        if (ticket == null || !TICKET.matcher(ticket).matches()) {
            throw invalid("ticket", "«Ticket» debe ser una clave de Jira, como ABC-123");
        }
        String time = normalizeTime(text(body, "timeSpent"));
        if (time == null) {
            throw invalid("timeSpent", "«Tiempo» debe ser como 1h 30m, 45m o 1d 2h, y mayor que cero");
        }
        LocalDate date = date(text(body, "date"));
        String comment = text(body, "comment");
        if (comment != null && comment.length() > MAX_COMMENT) {
            throw invalid("comment", "«Comentario» puede tener " + MAX_COMMENT + " caracteres como mucho");
        }
        return new Draft(ticket, time, date, comment);
    }

    /** RT-10: las partes separadas por un espacio, o null si no cumple el formato o es cero. */
    static String normalizeTime(String value) {
        if (value == null) {
            return null;
        }
        Matcher m = TIME.matcher(value);
        if (!m.matches()) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        boolean positive = false;
        for (int i = 0; i < UNITS.length; i++) {
            String n = m.group(i + 1);
            if (n != null) {
                parts.add(n + UNITS[i]);
                positive |= !n.equals("0");
            }
        }
        return parts.isEmpty() || !positive ? null : String.join(" ", parts);
    }

    private LocalDate date(String value) {
        LocalDate date;
        try {
            date = value == null ? null : LocalDate.parse(value, DATE);
        } catch (DateTimeParseException e) {
            date = null;
        }
        LocalDate today = today();
        if (date == null || date.isAfter(today) || date.isBefore(today.minusDays(365))) {
            throw invalid("date", "«Fecha» debe ser un día de los últimos 365, sin pasar de hoy");
        }
        return date;
    }

    LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    private static String text(JsonNode body, String key) {
        JsonNode n = body.get(key);
        if (n == null || n.isNull()) {
            return null;
        }
        if (!n.isTextual()) {
            throw invalid(key, "«" + key + "» debe ser un texto");
        }
        String value = n.asText().strip();
        return value.isEmpty() ? null : value;
    }

    private static ApiError invalid(String field, String message) {
        return new ApiError(400, "invalid_entry", message, Map.of("field", field));
    }

    // --- La interfaz (RT-10 a RT-13) ---

    Map<String, Object> create(Draft d) {
        EntryMapper.Row row = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            m.insert(d.ticket(), d.timeSpent(), d.date().toString(), d.comment(), now());
            return m.find(m.lastId());
        });
        log.info("Registro {} creado: pendiente", row.id());
        synchronized (arrivals) {
            arrivals.notifyAll();
        }
        return view(row);
    }

    List<Map<String, Object>> list() {
        expire();
        return store.read(s -> s.getMapper(EntryMapper.class).latest(LIST_LIMIT)).stream().map(Entries::view).toList();
    }

    /** RT-12 */
    void cancel(long id) {
        expire();
        store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            EntryMapper.Row row = require(m, id);
            if (!row.status().equals(PENDING)) {
                throw new ApiError(409, "entry_not_pending", "Solo se puede cancelar un registro pendiente");
            }
            m.delete(id);
            return null;
        });
        log.info("Registro {} cancelado", id);
    }

    /** RT-13 */
    Map<String, Object> retry(long id) {
        expire();
        EntryMapper.Row row = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            EntryMapper.Row current = require(m, id);
            if (!current.status().equals(FAILED) && !current.status().equals(UNKNOWN)) {
                throw new ApiError(409, "entry_not_retryable",
                        "Solo se puede volver a intentar un registro con error o desconocido");
            }
            m.setStatus(id, PENDING, null, null, now());
            return m.find(id);
        });
        log.info("Registro {} pendiente otra vez", id);
        synchronized (arrivals) {
            arrivals.notifyAll();
        }
        return view(row);
    }

    // --- La extensión (RT-21, RT-22) ---

    /**
     * RT-21: pasa a running el pendiente más antiguo, si no hay ninguno en marcha, y lo devuelve. Si no hay ninguno,
     * espera hasta wait a que llegue.
     */
    Optional<EntryMapper.Row> next(Duration wait) throws InterruptedException {
        Instant deadline = Instant.now().plus(wait);
        while (true) {
            Optional<EntryMapper.Row> taken = take();
            if (taken.isPresent() || runningExists()) {
                return taken;
            }
            long left = Duration.between(Instant.now(), deadline).toMillis();
            if (left <= 0) {
                return Optional.empty();
            }
            synchronized (arrivals) {
                // Vuelve a mirar dentro del cerrojo para no perder un aviso que llegue entre medias.
                if (pendingExists()) {
                    continue;
                }
                arrivals.wait(left);
            }
        }
    }

    private Optional<EntryMapper.Row> take() {
        expire();
        Optional<EntryMapper.Row> row = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            if (!m.withStatus(RUNNING).isEmpty()) {
                return Optional.<EntryMapper.Row>empty();
            }
            List<EntryMapper.Row> pending = m.withStatus(PENDING);
            if (pending.isEmpty()) {
                return Optional.<EntryMapper.Row>empty();
            }
            long id = pending.get(0).id();
            String at = now();
            m.setStatus(id, RUNNING, null, at, at);
            return Optional.of(m.find(id));
        });
        row.ifPresent(r -> log.info("Registro {} en marcha en la extensión", r.id()));
        return row;
    }

    private boolean runningExists() {
        return !store.read(s -> s.getMapper(EntryMapper.class).withStatus(RUNNING)).isEmpty();
    }

    private boolean pendingExists() {
        return !store.read(s -> s.getMapper(EntryMapper.class).withStatus(PENDING)).isEmpty();
    }

    /** RT-22: el resultado de la extensión, para un registro en marcha o desconocido. */
    void result(long id, JsonNode body) {
        if (body == null || !body.isObject() || !body.path("ok").isBoolean()) {
            throw new ApiError(400, "invalid_result", "El resultado debe ser {\"ok\": true} o {\"ok\": false, \"message\": …}");
        }
        boolean ok = body.get("ok").asBoolean();
        String message = null;
        if (!ok) {
            JsonNode m = body.get("message");
            message = m != null && m.isTextual() ? m.asText().strip() : "";
            if (message.isEmpty() || message.length() > MAX_MESSAGE) {
                throw new ApiError(400, "invalid_result",
                        "El mensaje de error debe tener de 1 a " + MAX_MESSAGE + " caracteres");
            }
        }
        expire();
        String status = ok ? DONE : FAILED;
        String text = message;
        EntryMapper.Row row = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            EntryMapper.Row current = require(m, id);
            if (!current.status().equals(RUNNING) && !current.status().equals(UNKNOWN)) {
                throw new ApiError(409, "entry_not_running", "El registro no está en marcha");
            }
            m.setStatus(id, status, text, null, now());
            return m.find(id);
        });
        log.info("Registro {}: {}", id, status);
        notifyStatus(row);
    }

    // --- RT-14, RT-15 ---

    /** RT-14: los registros en marcha que llevan 120 s sin resultado pasan a desconocido. */
    void expire() {
        Instant limit = clock.instant().minus(RUNNING_TIMEOUT);
        List<EntryMapper.Row> expired = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            List<EntryMapper.Row> out = new ArrayList<>();
            for (EntryMapper.Row r : m.withStatus(RUNNING)) {
                if (r.runningSince() == null || !Instant.parse(r.runningSince()).isAfter(limit)) {
                    m.setStatus(r.id(), UNKNOWN, TIMEOUT_MESSAGE, null, now());
                    out.add(m.find(r.id()));
                }
            }
            return out;
        });
        for (EntryMapper.Row r : expired) {
            log.info("Registro {}: desconocido, la extensión no respondió", r.id());
            notifyStatus(r);
        }
    }

    private void notifyStatus(EntryMapper.Row row) {
        switch (row.status()) {
            case DONE -> notifications.send("Trabajo registrado en " + row.ticket(),
                    row.timeSpent() + " el " + LocalDate.parse(row.workDate()).format(SHOWN), NotificationKind.SUCCESS, null);
            case FAILED -> notifications.send("No se pudo registrar el trabajo en " + row.ticket(), row.message(),
                    NotificationKind.ERROR, null);
            case UNKNOWN -> notifications.send("No se sabe si se registró el trabajo en " + row.ticket(), row.message(),
                    NotificationKind.ERROR, null);
            default -> {
            }
        }
    }

    // --- Ayudas ---

    private static EntryMapper.Row require(EntryMapper m, long id) {
        EntryMapper.Row row = m.find(id);
        if (row == null) {
            throw ApiError.notFound("not_found", "El registro no existe");
        }
        return row;
    }

    private String now() {
        return clock.instant().toString();
    }

    /** RT-11 */
    static Map<String, Object> view(EntryMapper.Row r) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", r.id());
        out.put("ticket", r.ticket());
        out.put("timeSpent", r.timeSpent());
        out.put("date", r.workDate());
        out.put("comment", r.comment());
        out.put("status", r.status());
        out.put("message", r.message());
        out.put("createdAt", r.createdAt());
        out.put("updatedAt", r.updatedAt());
        return out;
    }
}
