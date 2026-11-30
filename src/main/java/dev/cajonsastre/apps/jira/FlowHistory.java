package dev.cajonsastre.apps.jira;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JR-82, JR-83: la historia de un ticket por las columnas de un tablero, rehecha con sus cambios de estado: cuándo
 * empezó, cuándo terminó, cuándo entró en su columna actual y cuánto tiempo pasó en cada columna.
 *
 * @param column        la posición de su columna actual
 * @param doneAt        su última entrada en la columna final si está en ella, o null
 * @param startedAt     su primera entrada en una columna de trabajo, o null
 * @param enteredAt     su última entrada en su columna actual
 * @param timeInColumns milisegundos en cada columna, en el orden del tablero
 * @param outside       milisegundos en estados que no están en ninguna columna
 */
record FlowHistory(int column, Instant doneAt, Instant startedAt, Instant enteredAt, long[] timeInColumns, long outside) {

    /** Un tramo: desde start, en la columna column (-1 si en ninguna). */
    private record Stretch(Instant start, int column) {
    }

    /**
     * JR-82, JR-83: la historia del ticket hasta now, o null si no se puede rehacer: sin una fecha de creación que se
     * entienda, o con su estado actual fuera de las columnas.
     *
     * @param changes sus cambios de estado, por fecha (JR-81)
     */
    static FlowHistory of(Board board, Jira.Issue issue, List<Jira.Change> changes, Instant now) {
        Instant created = Jira.instant(issue.created());
        if (created == null) {
            return null;
        }
        Map<String, Integer> columnOf = new HashMap<>();
        List<Board.Column> columns = board.columns();
        for (int i = 0; i < columns.size(); i++) {
            for (Board.StatusRef s : columns.get(i).statuses()) {
                columnOf.put(s.pair(), i);
            }
        }
        String project = issue.project();
        int current = columnOf.getOrDefault(project + "/" + issue.statusId(), -1);
        if (current < 0) {
            return null;
        }

        // JR-82: el primer tramo, desde la creación con el estado de antes del primer cambio; uno más por cambio.
        List<Stretch> stretches = new ArrayList<>();
        String first = changes.isEmpty() ? issue.statusId() : changes.get(0).from();
        stretches.add(new Stretch(created, columnOf.getOrDefault(project + "/" + first, -1)));
        for (Jira.Change change : changes) {
            Instant at = change.at().isBefore(created) ? created : change.at();
            stretches.add(new Stretch(at, columnOf.getOrDefault(project + "/" + change.to(), -1)));
        }

        int last = columns.size() - 1;
        int start = board.startIndex();
        long[] times = new long[columns.size()];
        long outside = 0;
        Instant doneAt = null;
        Instant startedAt = null;
        Instant enteredAt = null;
        for (int i = 0; i < stretches.size(); i++) {
            Stretch stretch = stretches.get(i);
            Instant end = i + 1 < stretches.size() ? stretches.get(i + 1).start() : now;
            long millis = Math.max(0, Duration.between(stretch.start(), end).toMillis());
            int column = stretch.column();
            if (column < 0) {
                outside += millis;
                continue;
            }
            times[column] += millis;
            boolean entry = i == 0 || stretches.get(i - 1).column() != column;
            if (!entry) {
                continue;
            }
            if (column == last) {
                doneAt = stretch.start();
            }
            if (startedAt == null && start >= 0 && column >= start && column < last) {
                startedAt = stretch.start();
            }
            if (column == current) {
                enteredAt = stretch.start();
            }
        }
        if (enteredAt == null) {
            // Un historial que no acaba en el estado actual: cuenta desde el último cambio.
            enteredAt = stretches.get(stretches.size() - 1).start();
        }
        return new FlowHistory(current, current == last ? doneAt : null, startedAt, enteredAt, times, outside);
    }
}
