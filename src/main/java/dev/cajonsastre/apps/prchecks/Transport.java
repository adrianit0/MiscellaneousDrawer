package dev.cajonsastre.apps.prchecks;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/**
 * SP-06: la salida hacia Bitbucket, que solo sabe hacer {@code GET}: la mini app no cambia nada en Bitbucket (ADR-0044).
 * Las pruebas la sustituyen por un Bitbucket simulado.
 */
interface Transport {

    /** La respuesta de Bitbucket, sea cual sea su estado. */
    record Reply(int status, String body) {
    }

    /** Lanza si no hay contacto (SP-06). */
    Reply get(URI uri, Map<String, String> headers) throws IOException, InterruptedException;
}
