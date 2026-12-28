package dev.cajonsastre.apps.lootboxes;

import java.io.IOException;
import java.net.URI;

/**
 * LB-36: la salida hacia PokéAPI, solo para la consulta de datos y los sprites (ADR-0046). Las pruebas la sustituyen por
 * una simulada.
 */
interface Transport {

    /** La respuesta, sea cual sea su estado. */
    record Reply(int status, byte[] body) {
    }

    /** Una consulta GraphQL. Lee como mucho max + 1 bytes. Lanza si no hay contacto. */
    Reply query(URI uri, String json, int max) throws IOException, InterruptedException;

    /** Una imagen. Lee como mucho max + 1 bytes. Lanza si no hay contacto. */
    Reply image(URI uri, int max) throws IOException, InterruptedException;
}
