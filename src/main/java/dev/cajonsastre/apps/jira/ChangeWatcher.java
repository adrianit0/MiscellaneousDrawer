package dev.cajonsastre.apps.jira;

import com.fasterxml.jackson.databind.JsonNode;
import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.NotificationKind;
import dev.cajonsastre.platform.Notifications;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * JR-100 a JR-107 (ADR-0042): los avisos de cambios. En cada vuelta consulta los tableros con watchChanges, compara sus
 * tickets con la referencia de la vuelta anterior y emite una notificación por ticket con lo que cambiaron otras
 * personas. La referencia solo vive en memoria. {@link #check()} es una vuelta; el hilo que las lanza es de
 * {@link JiraApp}.
 */
final class ChangeWatcher {

    /** JR-100 */
    static final Duration INTERVAL = Duration.ofMinutes(5);
    static final Duration FIRST_DELAY = Duration.ofSeconds(10);
    /** JR-105 */
    static final int MAX_NOTICES = 10;
    static final int MAX_COMMENT_CHECKS = 20;
    /** JR-101 */
    static final int COMMENTS_PER_ISSUE = 20;
    /** JR-106 */
    static final int FAILURES_BEFORE_NOTICE = 3;
    /** P-21 */
    static final int MAX_TITLE = 80;
    static final int MAX_TEXT = 300;

    static final String SUMMARY_TEXT = "Abre Tableros Jira para verlos";
    static final String FAILURE_TITLE = "No se pueden comprobar los cambios de Jira";

    private static final Logger log = LoggerFactory.getLogger(ChangeWatcher.class);
    private static final List<String> HISTORY_FIELDS = List.of("status", "assignee");

    /** JR-102: los tickets que mostró un tablero, con su updated, y la hora de esa vuelta. */
    private record Reference(Board board, Instant at, Map<String, String> updated) {
    }

    /** JR-104: una notificación por enviar. */
    record Notice(String title, String text, String path) {
    }

    private final Jira jira;
    private final ConfigStore configs;
    private final Boards boards;
    private final Notifications notifications;
    private final Clock clock;

    // Solo se tocan dentro de check(), que es synchronized.
    private JiraConfig config;
    private String me;
    private final Map<Long, Reference> references = new HashMap<>();
    private int failures;
    private boolean failureNotified;

    ChangeWatcher(Jira jira, ConfigStore configs, Boards boards, Notifications notifications, Clock clock) {
        this.jira = jira;
        this.configs = configs;
        this.boards = boards;
        this.notifications = notifications;
        this.clock = clock;
    }

    /** JR-100: una vuelta lanzada por el hilo; nada sale de aquí, para que el hilo siga con las siguientes. */
    void run() {
        try {
            check();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Fallo inesperado al comprobar los cambios de Jira: {}", e.getClass().getSimpleName());
        }
    }

    /** JR-100 a JR-107: una vuelta. */
    synchronized void check() throws InterruptedException {
        JiraConfig current = configs.get();
        if (!current.missing().isEmpty()) {
            forget();
            return;
        }
        // JR-102: otra conexión descarta las referencias y la cuenta.
        if (!current.equals(config)) {
            forget();
            config = current;
        }
        List<Board> watched = boards.list().stream().filter(Board::watchChanges).toList();
        Set<Long> ids = new HashSet<>();
        watched.forEach(b -> ids.add(b.id()));
        references.keySet().retainAll(ids);
        if (watched.isEmpty()) {
            return;
        }
        try {
            List<Notice> notices = new ArrayList<>();
            Map<Long, Reference> next = new LinkedHashMap<>();
            Set<String> evaluated = new HashSet<>();
            int[] commentChecks = {0};
            if (me == null) {
                me = jira.accountId(config);
            }
            for (Board board : watched) {
                Instant now = clock.instant();
                Jira.Search search = JiraApp.search(jira, config, board, List.of("creator"));
                Map<String, String> updated = new LinkedHashMap<>();
                search.issues().forEach(i -> updated.put(i.key(), i.updated()));
                next.put(board.id(), new Reference(board, now, updated));

                // JR-102: la primera vuelta del tablero, o con el tablero cambiado, solo toma la referencia.
                Reference before = references.get(board.id());
                if (before == null || !before.board().equals(board)) {
                    continue;
                }
                notices.addAll(changes(board, before, search.issues(), evaluated, commentChecks));
            }
            int sent = send(notices);
            references.putAll(next);
            failures = 0;
            failureNotified = false;
            // JR-107: solo cuántos tableros y cuántos avisos.
            log.info("Cambios de Jira comprobados: {} tableros, {} avisos", watched.size(), sent);
        } catch (ApiError e) {
            failed(e.body().code(), e.getMessage());
        } catch (RuntimeException e) {
            failed(e.getClass().getSimpleName(), "Jira respondió algo que no se entiende");
        }
    }

    private void forget() {
        config = null;
        me = null;
        references.clear();
    }

    /** JR-106: sin avisos ni referencias nuevas; tras 3 vueltas seguidas, una notificación de error. */
    private void failed(String code, String message) {
        failures++;
        log.warn("No se pudieron comprobar los cambios de Jira: {}", code);
        if (failures >= FAILURES_BEFORE_NOTICE && !failureNotified) {
            failureNotified = true;
            notifications.send(FAILURE_TITLE, cut(message, MAX_TEXT), NotificationKind.ERROR, "/connection");
        }
    }

    /** JR-102, JR-103: las notificaciones de los tickets del tablero que cambiaron, en el orden de la búsqueda. */
    private List<Notice> changes(Board board, Reference before, List<Jira.Issue> issues, Set<String> evaluated,
                                 int[] commentChecks) throws InterruptedException {
        List<Jira.Issue> changed = new ArrayList<>();
        Map<String, Instant> since = new HashMap<>();
        for (Jira.Issue issue : issues) {
            boolean known = before.updated().containsKey(issue.key());
            if (known && Objects.equals(before.updated().get(issue.key()), issue.updated())) {
                continue;
            }
            if (!evaluated.add(issue.key())) {
                continue;
            }
            changed.add(issue);
            Instant previous = known ? Jira.instant(before.updated().get(issue.key())) : null;
            since.put(issue.key(), previous == null ? before.at() : previous);
        }
        if (changed.isEmpty()) {
            return List.of();
        }
        List<String> ids = changed.stream().map(Jira.Issue::id).filter(Objects::nonNull).toList();
        Jira.FieldHistory history = jira.changes(config, ids, HISTORY_FIELDS);

        List<Notice> out = new ArrayList<>();
        for (Jira.Issue issue : changed) {
            Instant after = since.get(issue.key());
            boolean isNew = !before.updated().containsKey(issue.key()) && isAfter(Jira.instant(issue.created()), after)
                    && !mine(issue.creatorId());
            Jira.FieldChange status = null;
            Jira.FieldChange assignee = null;
            for (Jira.FieldChange c : issue.id() == null ? List.<Jira.FieldChange>of()
                    : history.changes().getOrDefault(issue.id(), List.of())) {
                if (!c.at().isAfter(after) || mine(c.authorId())) {
                    continue;
                }
                if (c.field().equals("status")) {
                    status = c;
                } else if (c.field().equals("assignee")) {
                    assignee = c;
                }
            }
            int comments = 0;
            String commentAuthor = null;
            if (commentChecks[0] < MAX_COMMENT_CHECKS) {
                commentChecks[0]++;
                // Del más reciente al más antiguo: el primero que cuenta es el del autor que se dice.
                for (JsonNode c : jira.latestComments(config, issue.key(), COMMENTS_PER_ISSUE)) {
                    String author = c.path("author").path("accountId").asText("");
                    if (isAfter(Jira.instant(c.get("created")), after) && !mine(author)) {
                        if (comments++ == 0) {
                            commentAuthor = c.path("author").path("displayName").asText(null);
                        }
                    }
                }
            }
            Notice notice = notice(board.name(), issue, isNew, status, assignee, comments, commentAuthor, me);
            if (notice != null) {
                out.add(notice);
            }
        }
        return out;
    }

    private static boolean isAfter(Instant at, Instant after) {
        return at != null && at.isAfter(after);
    }

    /** JR-103: si es la cuenta del usuario; sin cuenta (o sin la del usuario) es de otra persona. */
    private boolean mine(String accountId) {
        return me != null && me.equals(accountId);
    }

    /** JR-104: el título del cambio más importante y, en el texto, el resumen y los demás; null si no hay cambios. */
    static Notice notice(String boardName, Jira.Issue issue, boolean isNew, Jira.FieldChange status,
                         Jira.FieldChange assignee, int comments, String commentAuthor, String me) {
        String key = issue.key();
        List<String> titles = new ArrayList<>();
        List<String> sentences = new ArrayList<>();
        if (isNew) {
            titles.add("Nuevo en " + boardName + ": " + key);
            sentences.add(null);
        }
        if (status != null) {
            String name = status.toName() == null || status.toName().isBlank() ? issue.status() : status.toName();
            titles.add(key + " pasó a " + name);
            sentences.add("Pasó a " + name);
        }
        if (assignee != null) {
            if (assignee.to() == null) {
                titles.add(key + " se quedó sin asignar");
                sentences.add("Se quedó sin asignar");
            } else if (assignee.to().equals(me)) {
                titles.add(key + " se te asignó");
                sentences.add("Se te asignó");
            } else {
                String name = assignee.toName() == null || assignee.toName().isBlank() ? "otra persona" : assignee.toName();
                titles.add(key + " se asignó a " + name);
                sentences.add("Se asignó a " + name);
            }
        }
        if (comments > 0) {
            String author = commentAuthor == null || commentAuthor.isBlank() ? "otra persona" : commentAuthor;
            titles.add(comments == 1 ? "Comentario de " + author + " en " + key : comments + " comentarios nuevos en " + key);
            sentences.add(comments == 1 ? "Comentario de " + author : comments + " comentarios nuevos");
        }
        if (titles.isEmpty()) {
            return null;
        }
        List<String> text = new ArrayList<>();
        if (issue.summary() != null && !issue.summary().isBlank()) {
            text.add(issue.summary().strip());
        }
        for (int i = 1; i < sentences.size(); i++) {
            text.add(sentences.get(i));
        }
        return new Notice(cut(titles.get(0), MAX_TITLE), text.isEmpty() ? null : cut(String.join(" · ", text), MAX_TEXT),
                IssueDetail.ISSUE_KEY.matcher(key).matches() ? "/ticket/" + key : "/");
    }

    /** JR-105: hasta 10; con más, las 9 primeras y un resumen. Devuelve cuántas se enviaron. */
    private int send(List<Notice> notices) {
        List<Notice> out = notices;
        if (notices.size() > MAX_NOTICES) {
            out = new ArrayList<>(notices.subList(0, MAX_NOTICES - 1));
            out.add(new Notice((notices.size() - (MAX_NOTICES - 1)) + " cambios más en Jira", SUMMARY_TEXT, "/"));
        }
        for (Notice n : out) {
            notifications.send(n.title(), n.text(), NotificationKind.INFO, n.path());
        }
        return out.size();
    }

    /** JR-104: un texto de más de max caracteres, cortado con «…», sin partir un carácter en dos. */
    static String cut(String text, int max) {
        if (text == null || text.length() <= max) {
            return text;
        }
        int end = max - 1;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end) + "…";
    }
}
