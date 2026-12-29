package dev.cajonsastre.apps.inventory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.Store;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Los tokens (IN-30 a IN-34, ADR-0047): los que dan los PE de «Gestask», cuándo se desbloquean, los que se gastan y el
 * paso de los cofres que daban antes los PE.
 */
final class Tokens {

    static final String ID = "token";
    static final String NAME = "Token";
    /** IN-31 */
    static final int MAX_PER_DAY = 8;
    /** IN-33 */
    static final LocalTime UNLOCK = LocalTime.of(8, 0);

    private static final String STARTED = "started_on";
    private static final String CONVERTED = "chests_converted";
    private static final ObjectMapper JSON = new ObjectMapper();

    /** IN-33: los de un día que todavía no se pueden gastar; unlocksAt, en ISO-8601 UTC. */
    record Locked(int count, String unlocksAt) {
    }

    record Balance(int available, List<Locked> locked) {
    }

    private final Store store;
    private final Clock clock;
    private final ZoneId zone;

    Tokens(Store store, Clock clock, ZoneId zone) {
        this.store = store;
        this.clock = clock;
        this.zone = zone;
    }

    private LocalDate today() {
        return LocalDate.ofInstant(clock.instant(), zone);
    }

    /** IN-33: el último día cuyos tokens ya se pueden gastar: el de ayer desde las 8:00, el de anteayer antes. */
    private LocalDate lastUnlockedDay() {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), zone);
        LocalDate day = now.toLocalDate().minusDays(1);
        return now.toLocalTime().isBefore(UNLOCK) ? day.minusDays(1) : day;
    }

    /** IN-30: la fecha de inicio se guarda una sola vez. */
    void begin() {
        String day = today().toString();
        store.write(s -> {
            s.getMapper(ShopMapper.class).putMetaOnce(STARTED, day);
            return null;
        });
    }

    Balance balance(ShopMapper m) {
        String last = lastUnlockedDay().toString();
        List<Locked> locked = m.locked(last).stream().map(d -> new Locked(d.tokens(),
                LocalDate.parse(d.day()).plusDays(1).atTime(UNLOCK).atZone(zone).toInstant().toString())).toList();
        return new Balance(Math.max(0, m.earned(last) - m.spent()), locked);
    }

    /** IN-31, IN-32: los PE de un día; null si se aplicaron o, si no, por qué se descarta el mensaje. */
    String points(String content) {
        LocalDate day;
        double points;
        try {
            JsonNode body = JSON.readTree(content);
            day = LocalDate.parse(body.path("date").asText(""));
            JsonNode value = body.path("points");
            if (!value.isNumber()) {
                return "los PE no son un número";
            }
            points = value.asDouble();
        } catch (DateTimeParseException e) {
            return "fecha no válida";
        } catch (Exception e) {
            return "contenido no válido";
        }
        if (!Double.isFinite(points) || points < 0) {
            return "los PE no son un número mayor o igual que 0";
        }
        if (day.isAfter(today())) {
            return "el día es posterior a hoy";
        }
        int tokens = (int) Math.min(MAX_PER_DAY, Math.floor(points));
        LocalDate target = day;
        return store.write(s -> {
            ShopMapper m = s.getMapper(ShopMapper.class);
            if (target.isBefore(LocalDate.parse(m.meta(STARTED)))) {
                return "el día es anterior a la fecha de inicio";
            }
            m.saveDay(target.toString(), tokens);
            return null;
        });
    }

    /** Los cofres de un día antes de los tokens (IN-34). */
    private record OldDay(String day, int earned, int unopened) {
    }

    /** IN-34: una sola vez; null si se aplicó o ya estaba. */
    String convert(String content) {
        String started;
        List<OldDay> days = new ArrayList<>();
        try {
            JsonNode body = JSON.readTree(content);
            started = LocalDate.parse(body.path("startedOn").asText("")).toString();
            if (!body.path("days").isArray()) {
                return "faltan los días";
            }
            for (JsonNode d : body.path("days")) {
                OldDay day = new OldDay(LocalDate.parse(d.path("date").asText("")).toString(), d.path("earned").asInt(-1),
                        d.path("unopened").asInt(-1));
                if (day.unopened() < 0 || day.earned() < day.unopened()) {
                    return "los cofres de un día no son válidos";
                }
                days.add(day);
            }
        } catch (Exception e) {
            return "contenido no válido";
        }
        String now = clock.instant().toString();
        store.write(s -> {
            ShopMapper m = s.getMapper(ShopMapper.class);
            if (m.meta(CONVERTED) != null) {
                return null;
            }
            m.startNotAfter(started);
            for (OldDay day : days) {
                m.saveDay(day.day(), day.earned());
                m.spend(day.earned() - day.unopened());
            }
            m.putMetaOnce(CONVERTED, now);
            return null;
        });
        return null;
    }
}
