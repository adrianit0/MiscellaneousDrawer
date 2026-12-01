package dev.cajonsastre.catalog;

import dev.cajonsastre.apps.database.DatabaseApp;
import dev.cajonsastre.apps.gestask.GestaskApp;
import dev.cajonsastre.apps.inventory.InventoryApp;
import dev.cajonsastre.apps.jira.JiraApp;
import dev.cajonsastre.apps.lootboxes.LootboxesApp;
import dev.cajonsastre.apps.prchecks.PrChecksApp;
import dev.cajonsastre.apps.processes.ProcessesApp;
import dev.cajonsastre.apps.quality.QualityApp;
import dev.cajonsastre.apps.repos.ReposApp;
import dev.cajonsastre.apps.resubmit.ResubmitApp;
import dev.cajonsastre.apps.worklog.WorklogApp;
import dev.cajonsastre.platform.AppManifest;
import dev.cajonsastre.platform.MiniApp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * P-03: el único sitio donde se declaran las mini apps. Añadir una es añadir su línea en {@link #builtIn()}
 * ({@code specs/diseno/mini-apps.md}, «Añadir una mini app»).
 */
public final class AppCatalog {

    private final List<MiniApp> apps;
    private final Map<String, MiniApp> byId = new LinkedHashMap<>();

    /** P-03: un identificador repetido es un error de programación e impide arrancar. */
    public AppCatalog(List<MiniApp> apps) {
        this.apps = List.copyOf(apps);
        for (MiniApp app : this.apps) {
            AppManifest m = app.manifest();
            if (byId.putIfAbsent(m.id(), app) != null) {
                throw new IllegalArgumentException("Identificador de mini app repetido en el catálogo: " + m.id());
            }
        }
    }

    /** El catálogo de la aplicación (ADR-0008, ADR-0011, ADR-0016, ADR-0018, ADR-0019, ADR-0020, ADR-0023, ADR-0026, ADR-0027, ADR-0037). */
    public static AppCatalog builtIn() {
        return new AppCatalog(List.of(
                new DatabaseApp(),
                new QualityApp(),
                new ProcessesApp(),
                new ReposApp(),
                new GestaskApp(),
                new JiraApp(),
                new WorklogApp(),
                new ResubmitApp(),
                new PrChecksApp(),
                new LootboxesApp(),
                new InventoryApp()));
    }

    /** En el orden de declaración, que es el de arranque (P-10). */
    public List<MiniApp> apps() {
        return apps;
    }

    public Optional<MiniApp> find(String id) {
        return Optional.ofNullable(byId.get(id));
    }

    public boolean contains(String id) {
        return byId.containsKey(id);
    }
}
