package dev.cajonsastre.apps.prchecks;

import dev.cajonsastre.platform.ApiError;
import dev.cajonsastre.platform.Store;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** SP-07, SP-11, SP-12, SP-21, SP-30, SP-31: los PR guardados en la base de la mini app. Nada de esto contacta con Bitbucket. */
final class Pulls {

    /** SP-12: lo que pasa a un PR abierto que ya no llega en la lista. */
    record Closing(long id, String state, String at) {
    }

    /** SP-15: lo que cambió en una actualización, para el registro. */
    record Counts(int added, int updated, int closed) {
    }

    static final String OPEN = "OPEN";
    static final String UNTRACKED = "UNTRACKED";
    static final String MISSING = "MISSING";

    private final Store store;
    private final Clock clock;

    Pulls(Store store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** SP-30 */
    List<PullMapper.Row> open() {
        return store.read(s -> s.getMapper(PullMapper.class).open());
    }

    /** SP-30 */
    List<PullMapper.Row> closed() {
        return store.read(s -> s.getMapper(PullMapper.class).closed());
    }

    /** SP-12: los abiertos de un repositorio, como se guarda en la base. */
    List<PullMapper.Row> openIn(String repository) {
        return open().stream().filter(r -> r.repository().equals(repository)).toList();
    }

    /** SP-11, SP-12, SP-13: lo que trajo una actualización, en una sola transacción. */
    Counts apply(List<Bitbucket.Remote> remotes, List<Closing> closings) {
        String now = clock.instant().toString();
        return store.write(s -> {
            PullMapper m = s.getMapper(PullMapper.class);
            int added = 0;
            int updated = 0;
            for (Bitbucket.Remote r : remotes) {
                PullMapper.Row saved = m.findByNumber(r.repository(), r.number());
                if (saved == null) {
                    m.insert(r.repository(), r.number(), r.title(), r.sourceBranch(), r.destinationBranch(), r.link(),
                            r.createdOn() == null ? now : r.createdOn(), now);
                    added++;
                } else {
                    m.refresh(saved.id(), r.title(), r.sourceBranch(), r.destinationBranch(), r.link(),
                            r.createdOn() == null ? saved.createdOn() : r.createdOn());
                    updated++;
                }
            }
            closings.forEach(c -> m.close(c.id(), c.state(), c.at()));
            return new Counts(added, updated, closings.size());
        });
    }

    /** SP-07: los abiertos de los repositorios que ya no están configurados pasan al historial. */
    int untrack(Set<String> repositories) {
        String now = clock.instant().toString();
        return store.write(s -> {
            PullMapper m = s.getMapper(PullMapper.class);
            int n = 0;
            for (PullMapper.Row row : m.open()) {
                if (!repositories.contains(row.repository())) {
                    m.close(row.id(), UNTRACKED, now);
                    n++;
                }
            }
            return n;
        });
    }

    /** SP-21 */
    PullMapper.Row setCheck(long id, String check, String status) {
        String column = Checks.COLUMNS.get(check);
        if (column == null) {
            throw ApiError.badRequest("invalid_check", "La comprobación no existe");
        }
        if (!Checks.STATUSES.contains(status)) {
            throw ApiError.badRequest("invalid_status", "El estado debe ser uno de " + String.join(", ", Checks.STATUSES));
        }
        return store.write(s -> {
            PullMapper m = s.getMapper(PullMapper.class);
            if (m.setCheck(id, column, status) == 0) {
                throw notFound();
            }
            return m.find(id);
        });
    }

    /** SP-31 */
    void deleteClosed(long id) {
        store.write(s -> {
            PullMapper m = s.getMapper(PullMapper.class);
            PullMapper.Row row = m.find(id);
            if (row == null) {
                throw notFound();
            }
            if (OPEN.equals(row.state())) {
                throw new ApiError(409, "pull_open", "Un PR abierto no se puede quitar del historial");
            }
            return m.deleteClosed(id);
        });
    }

    /** SP-31 */
    int clearClosed() {
        return store.write(s -> s.getMapper(PullMapper.class).clearClosed());
    }

    static ApiError notFound() {
        return ApiError.notFound("not_found", "El PR no existe");
    }

    /** SP-30: lo que sale del servidor. */
    static Map<String, Object> view(PullMapper.Row row) {
        Map<String, String> checks = new LinkedHashMap<>();
        checks.put("autoReview", row.autoReview());
        checks.put("sonar", row.sonar());
        checks.put("manualReview", row.manualReview());
        checks.put("qa", row.qa());
        checks.put("demo", row.demo());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", row.id());
        out.put("repository", row.repository());
        out.put("number", row.number());
        out.put("title", row.title());
        out.put("sourceBranch", row.sourceBranch());
        out.put("destinationBranch", row.destinationBranch());
        out.put("link", row.link());
        out.put("createdOn", row.createdOn());
        out.put("state", row.state());
        out.put("closedAt", row.closedAt());
        out.put("checks", checks);
        out.put("ready", Checks.ready(checks));
        return out;
    }
}
