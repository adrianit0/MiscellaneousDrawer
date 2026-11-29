package dev.cajonsastre.apps.worklog;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * RT-24: el zip de la extensión, armado en cada descarga con sus ficheros de los recursos y un {@code config.json} con
 * el servidor y la clave actual. Todo va dentro de una carpeta, para que al descomprimir quede junto.
 */
final class ExtensionPackage {

    static final String FILENAME = "cajonsastre-registrar-trabajo.zip";
    static final String FOLDER = "cajonsastre-registrar-trabajo/";
    static final String RESOURCES = "/apps/worklog/extension/";
    /** RT-30 a RT-33: los ficheros de la extensión, en los recursos de la aplicación. */
    static final List<String> FILES = List.of("manifest.json", "background.js", "page.js");

    private static final ObjectMapper JSON = new ObjectMapper();

    private ExtensionPackage() {
    }

    static byte[] build(int port, String key) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (String name : FILES) {
                zip.putNextEntry(new ZipEntry(FOLDER + name));
                zip.write(resource(name));
                zip.closeEntry();
            }
            Map<String, Object> config = new LinkedHashMap<>();
            config.put("server", "http://127.0.0.1:" + port);
            config.put("key", key);
            zip.putNextEntry(new ZipEntry(FOLDER + "config.json"));
            zip.write(JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(config));
            zip.closeEntry();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static byte[] resource(String name) throws IOException {
        try (InputStream in = ExtensionPackage.class.getResourceAsStream(RESOURCES + name)) {
            if (in == null) {
                throw new IOException("Falta el fichero de la extensión " + name);
            }
            return in.readAllBytes();
        }
    }
}
