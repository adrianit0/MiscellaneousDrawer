package dev.cajonsastre.apps.worklog;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.cajonsastre.platform.PrivateFile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** RT-01: la configuración en {@code <config>/apps/worklog/config.json}, con permisos 600 (S-20). */
final class ConfigStore {

    private static final Logger log = LoggerFactory.getLogger(ConfigStore.class);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final Path file;
    private volatile WorklogConfig current;

    /** RT-01: sin fichero válido, se parte de uno nuevo y se guarda en el acto. */
    ConfigStore(Path file) throws IOException {
        this.file = file;
        WorklogConfig loaded = load(file);
        if (loaded == null) {
            loaded = WorklogConfig.fresh();
            PrivateFile.writeJson(file, JSON, loaded);
        }
        this.current = loaded;
    }

    private static WorklogConfig load(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            WorklogConfig config = JSON.readValue(file.toFile(), WorklogConfig.class);
            config.validate();
            return config;
        } catch (IOException | RuntimeException e) {
            // S-21: sin el contenido.
            log.warn("La configuración de la mini app worklog no se puede leer o no es válida: se parte de una nueva ({})",
                    e.getClass().getSimpleName());
            return null;
        }
    }

    WorklogConfig get() {
        return current;
    }

    synchronized void save(WorklogConfig config) throws IOException {
        PrivateFile.writeJson(file, JSON, config);
        current = config;
    }
}
