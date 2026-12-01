package dev.cajonsastre.apps.prchecks;

import java.util.List;
import java.util.Map;

/** SP-20: las cinco comprobaciones de cada PR y los cuatro estados de cada una. */
final class Checks {

    /** SP-20: en su orden, con su columna en la base. */
    static final List<String> KEYS = List.of("autoReview", "sonar", "manualReview", "qa", "demo");
    static final Map<String, String> COLUMNS = Map.of(
            "autoReview", "auto_review",
            "sonar", "sonar",
            "manualReview", "manual_review",
            "qa", "qa",
            "demo", "demo");

    /** SP-20: No hecho, Requiere trabajo, Completado y No aplica. */
    static final List<String> STATUSES = List.of("todo", "rework", "done", "na");
    static final String INITIAL = "todo";

    private Checks() {
    }

    /** SP-22: listo si las cinco están en «Completado» o «No aplica». */
    static boolean ready(Map<String, String> checks) {
        return KEYS.stream().allMatch(k -> "done".equals(checks.get(k)) || "na".equals(checks.get(k)));
    }
}
