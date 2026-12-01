package dev.cajonsastre.apps.prchecks;

import dev.cajonsastre.platform.ApiError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * SP-10 a SP-15 (ADR-0044): la actualización. Reúne de Bitbucket lo que necesita y lo escribe de una vez; si una llamada
 * falla, no cambia nada. {@link #refresh()} es una actualización; el hilo que las lanza es de {@link PrChecksApp}.
 */
final class Refresher {

    /** SP-14 */
    static final Duration INTERVAL = Duration.ofMinutes(5);
    static final Duration FIRST_DELAY = Duration.ofSeconds(10);

    private static final Logger log = LoggerFactory.getLogger(Refresher.class);

    private final Bitbucket bitbucket;
    private final ConfigStore configs;
    private final Pulls pulls;
    private final Clock clock;

    /** SP-13: solo en memoria. */
    private volatile Instant refreshedAt;
    private volatile String error;

    Refresher(Bitbucket bitbucket, ConfigStore configs, Pulls pulls, Clock clock) {
        this.bitbucket = bitbucket;
        this.configs = configs;
        this.pulls = pulls;
        this.clock = clock;
    }

    /** SP-13: la hora de la última actualización correcta, o null. */
    Instant refreshedAt() {
        return refreshedAt;
    }

    /** SP-13: el error de la última actualización, o null si fue bien. */
    String error() {
        return error;
    }

    /** SP-14: una vuelta del hilo; nada sale de aquí, para que el hilo siga con las siguientes. */
    void run() {
        if (!configs.get().missing().isEmpty()) {
            return;
        }
        try {
            refresh();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ApiError e) {
            // S-21, SP-15: sin el mensaje, que puede llevar el repositorio.
            log.warn("No se pudieron actualizar los PR: {}", e.body().code());
        } catch (RuntimeException e) {
            log.warn("Fallo inesperado al actualizar los PR: {}", e.getClass().getSimpleName());
        }
    }

    /** SP-10 a SP-14: una actualización, una cada vez. 409 si falta configurar, 502 si falla Bitbucket. */
    synchronized void refresh() throws InterruptedException {
        PrChecksConfig config = configs.get();
        config.requireComplete();
        List<Bitbucket.Remote> remotes = new ArrayList<>();
        List<Pulls.Closing> closings = new ArrayList<>();
        try {
            Bitbucket.Account me = bitbucket.user(config);
            for (String repository : config.repositories()) {
                List<Bitbucket.Remote> open = bitbucket.openPulls(config, repository, me);
                remotes.addAll(open);
                Set<Long> listed = new HashSet<>();
                open.forEach(r -> listed.add(r.number()));
                // SP-12: un abierto que ya no llega se pide por su número.
                for (PullMapper.Row row : pulls.openIn(PrChecksConfig.key(repository))) {
                    if (listed.contains(row.number())) {
                        continue;
                    }
                    Optional<Bitbucket.Remote> remote = bitbucket.pull(config, repository, row.number());
                    if (remote.isEmpty()) {
                        closings.add(new Pulls.Closing(row.id(), Pulls.MISSING, clock.instant().toString()));
                    } else if (!Pulls.OPEN.equals(remote.get().state())) {
                        String at = remote.get().updatedOn() == null ? clock.instant().toString() : remote.get().updatedOn();
                        closings.add(new Pulls.Closing(row.id(), remote.get().state(), at));
                    }
                }
            }
        } catch (ApiError e) {
            error = e.getMessage();
            throw e;
        }
        Pulls.Counts counts = pulls.apply(remotes, closings);
        refreshedAt = clock.instant();
        error = null;
        // SP-15: solo las cuentas.
        log.info("PR actualizados: {} nuevos, {} al día, {} cerrados", counts.added(), counts.updated(), counts.closed());
    }

    /**
     * SP-07: guarda la conexión y manda al historial los abiertos de los repositorios quitados. Espera a la actualización
     * en marcha, para que no los devuelva a abiertos con la conexión anterior.
     */
    synchronized void save(PrChecksConfig config) throws IOException {
        configs.save(config);
        int untracked = pulls.untrack(config.keys());
        if (untracked > 0) {
            log.info("PR fuera de seguimiento: {}", untracked);
        }
        // SP-13: otra conexión, otro resultado.
        error = null;
    }
}
