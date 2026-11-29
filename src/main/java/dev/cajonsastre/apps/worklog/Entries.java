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
 * RT-10 a RT-19, RT-21, RT-22, RT-25: los registros de trabajo, sus lotes y sus estados. La extensión los toma de uno en uno y nunca se
 * reintentan solos (RT-14).
 */
final class Entries {

    static final String PENDING = "pending";
    static final String RUNNING = "running";
    static final String DONE = "done";
    static final String FAILED = "failed";
    static final String UNKNOWN = "unknown";
    /** RT-18 */
    static final String CANCELLED = "cancelled";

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
    /** RT-17 */
    static final int MAX_BATCH = 100;
    static final int MAX_BATCH_TEXT = 20_000;
    static final String STOPPED_MESSAGE = "Lote parado";
    private static final List<String> MONTHS = List.of("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep",
            "oct", "nov", "dic");
    /** RT-17: la clave, el tiempo hasta la primera fecha, la fecha y el resto como comentario. */
    private static final Pattern LINE = Pattern.compile(
            "(\\S+)\\s+(\\S.*?)\\s+([0-9]{1,2})/(\\p{L}{3})/([0-9]{2})(?:\\s+(.*))?");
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
        String time = text(body, "timeSpent");
        LocalDate date = isoDate(text(body, "date"));
        return check(ticket, time, date, text(body, "comment"));
    }

    /** RT-10: cada valor, en el orden del formulario; date null es una fecha que no se pudo leer. */
    private Draft check(String ticket, String time, LocalDate date, String comment) {
        String key = ticket == null ? null : ticket.toUpperCase(Locale.ROOT);
        if (key == null || !TICKET.matcher(key).matches()) {
            throw invalid("ticket", "«Ticket» debe ser una clave de Jira, como ABC-123");
        }
        String normalized = normalizeTime(time);
        if (normalized == null) {
            throw invalid("timeSpent", "«Tiempo» debe ser como 1h 30m, 45m o 1d 2h, y mayor que cero");
        }
        LocalDate today = today();
        if (date == null || date.isAfter(today) || date.isBefore(today.minusDays(365))) {
            throw invalid("date", "«Fecha» debe ser un día de los últimos 365, sin pasar de hoy");
        }
        if (comment != null && comment.length() > MAX_COMMENT) {
            throw invalid("comment", "«Comentario» puede tener " + MAX_COMMENT + " caracteres como mucho");
        }
        return new Draft(key, normalized, date, comment);
    }

    /** RT-17: un texto con una línea por registro; las vacías y las que empiezan por # no cuentan. */
    List<Draft> batch(JsonNode body) {
        if (body == null || !body.isObject() || !body.path("text").isTextual()) {
            throw new ApiError(400, "invalid_batch", "El lote debe ser {\"text\": …}", Map.of("lines", List.of()));
        }
        String text = body.get("text").asText();
        if (text.length() > MAX_BATCH_TEXT) {
            throw new ApiError(400, "invalid_batch", "El texto puede tener " + MAX_BATCH_TEXT + " caracteres como mucho",
                    Map.of("lines", List.of()));
        }
        List<Draft> drafts = new ArrayList<>();
        List<Map<String, Object>> errors = new ArrayList<>();
        String[] lines = text.split("\\R", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            try {
                drafts.add(line(line));
            } catch (ApiError e) {
                errors.add(Map.of("line", i + 1, "message", e.getMessage()));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiError(400, "invalid_batch", errors.size() == 1 ? "Hay 1 línea con errores"
                    : "Hay " + errors.size() + " líneas con errores", Map.of("lines", errors));
        }
        if (drafts.isEmpty()) {
            throw new ApiError(400, "invalid_batch", "No hay ninguna línea que registrar", Map.of("lines", List.of()));
        }
        if (drafts.size() > MAX_BATCH) {
            throw new ApiError(400, "invalid_batch", "Un lote puede tener " + MAX_BATCH + " registros como mucho",
                    Map.of("lines", List.of()));
        }
        return drafts;
    }

    /** RT-17: {@code <ticket> <tiempo> <fecha> [<comentario>]}. */
    private Draft line(String line) {
        Matcher m = LINE.matcher(line);
        if (!m.matches()) {
            throw invalid("line", "La línea debe ser <ticket> <tiempo> <fecha> [<comentario>], con la fecha como 03/nov/26");
        }
        String comment = m.group(6) == null || m.group(6).isBlank() ? null : m.group(6).strip();
        return check(m.group(1), m.group(2), shortDate(m.group(3), m.group(4), m.group(5)), comment);
    }

    /** RT-17: día de 1 o 2 cifras, mes abreviado en español y año de 2 cifras; null si el día no existe. */
    private static LocalDate shortDate(String day, String month, String year) {
        int index = MONTHS.indexOf(month.toLowerCase(Locale.ROOT));
        if (index < 0) {
            return null;
        }
        try {
            return LocalDate.of(2000 + Integer.parseInt(year), index + 1, Integer.parseInt(day));
        } catch (java.time.DateTimeException e) {
            return null;
        }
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

    private static LocalDate isoDate(String value) {
        try {
            return value == null ? null : LocalDate.parse(value, DATE);
        } catch (DateTimeParseException e) {
            return null;
        }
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

    // --- Lotes (RT-17 a RT-19) ---

    /** RT-17: crea el lote y sus registros, en el orden del texto. */
    Map<String, Object> createBatch(List<Draft> drafts) {
        long batchId = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            String at = now();
            m.insertBatch(at);
            long id = m.lastId();
            for (Draft d : drafts) {
                m.insertInBatch(id, d.ticket(), d.timeSpent(), d.date().toString(), d.comment(), at);
            }
            return id;
        });
        List<EntryMapper.Row> rows = store.read(s -> s.getMapper(EntryMapper.class).ofBatch(batchId));
        log.info("Lote {} creado: {} registros pendientes", batchId, rows.size());
        synchronized (arrivals) {
            arrivals.notifyAll();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", batchId);
        out.put("entries", rows.stream().map(Entries::view).toList());
        return out;
    }

    /** RT-18: los pendientes del lote pasan a cancelados; el que está en marcha sigue. */
    int stop(long batchId) {
        expire();
        int cancelled = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            if (m.batchExists(batchId) == 0) {
                throw ApiError.notFound("not_found", "El lote no existe");
            }
            int n = 0;
            String at = now();
            for (EntryMapper.Row r : m.ofBatch(batchId)) {
                if (r.status().equals(PENDING)) {
                    m.setStatus(r.id(), CANCELLED, STOPPED_MESSAGE, null, at);
                    n++;
                }
            }
            return n;
        });
        log.info("Lote {} parado: {} cancelados", batchId, cancelled);
        finishBatch(batchId);
        return cancelled;
    }

    /** RT-19: si el lote ya no tiene nada pendiente ni en marcha, lo notifica una sola vez. */
    private void finishBatch(Long batchId) {
        if (batchId == null) {
            return;
        }
        List<EntryMapper.Row> rows = store.write(s -> {
            EntryMapper m = s.getMapper(EntryMapper.class);
            List<EntryMapper.Row> all = m.ofBatch(batchId);
            boolean open = all.stream().anyMatch(r -> r.status().equals(PENDING) || r.status().equals(RUNNING));
            return open || m.markNotified(batchId) == 0 ? null : all;
        });
        if (rows == null) {
            return;
        }
        Map<String, Long> counts = new java.util.HashMap<>();
        rows.forEach(r -> counts.merge(r.status(), 1L, Long::sum));
        List<String> parts = new ArrayList<>();
        addCount(parts, counts.get(DONE), "registrados");
        addCount(parts, counts.get(FAILED), "con error");
        addCount(parts, counts.get(UNKNOWN), "desconocidos");
        addCount(parts, counts.get(CANCELLED), "cancelados");
        boolean allDone = counts.getOrDefault(DONE, 0L) == rows.size();
        log.info("Lote {} terminado", batchId);
        notifications.send("Lote " + batchId + " terminado", String.join(", ", parts),
                allDone ? NotificationKind.SUCCESS : NotificationKind.ERROR, null);
    }

    private static void addCount(List<String> parts, Long n, String label) {
        if (n != null && n > 0) {
            parts.add(n + " " + label);
        }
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
        finishBatch(row.batchId());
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
            finishBatch(r.batchId());
        }
    }

    /** RT-15: solo los registros sueltos; los de un lote los notifica su lote (RT-19). */
    private void notifyStatus(EntryMapper.Row row) {
        if (row.batchId() != null) {
            return;
        }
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
        out.put("batchId", r.batchId());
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
