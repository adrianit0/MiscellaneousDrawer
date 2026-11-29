package dev.cajonsastre.lifecycle;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * C-17: un enlace {@code cajonsastre://<mini app>/<subruta>?<consulta>} y la ruta de la ventana a la que equivale,
 * {@code #/apps/<mini app>/<subruta>?<consulta>}, o {@code #/} para Inicio (ADR-0036).
 */
public final class DeepLink {

    public static final String SCHEME = "cajonsastre://";
    /** C-17: longitud máxima del enlace. */
    public static final int MAX_LENGTH = 2048;
    public static final String HOME = "#/";
    static final String APPS = "#/apps/";

    /** P-01 */
    private static final Pattern APP_ID = Pattern.compile("[a-z][a-z0-9-]*[a-z0-9]");
    private static final String ALLOWED = "-._~!$&'()*+,;=:@/?%";

    private DeepLink() {
    }

    /** C-17: la ruta de la ventana para un enlace; lanza IllegalArgumentException con el motivo si no lo es. */
    public static String route(String link) {
        if (link == null || link.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Enlace no válido: tiene más de " + MAX_LENGTH + " caracteres");
        }
        if (!link.toLowerCase(Locale.ROOT).startsWith(SCHEME)) {
            throw new IllegalArgumentException("Enlace no válido: tiene que empezar por " + SCHEME);
        }
        String rest = link.substring(SCHEME.length());
        if (rest.isEmpty() || rest.equals("/")) {
            return HOME;
        }
        String reason = problem(rest);
        if (reason != null) {
            throw new IllegalArgumentException("Enlace no válido: " + reason);
        }
        return APPS + rest;
    }

    /** C-18: ¿es la ruta de un enlace? Es lo único que acepta {@code POST /api/open}. */
    public static boolean isRoute(String route) {
        if (route == null) {
            return false;
        }
        if (route.equals(HOME)) {
            return true;
        }
        return route.startsWith(APPS) && route.length() - APPS.length() <= MAX_LENGTH - SCHEME.length()
                && problem(route.substring(APPS.length())) == null;
    }

    /** S-21: la mini app de una ruta válida, para el registro; vacío para Inicio. */
    public static Optional<String> appId(String route) {
        if (!route.startsWith(APPS)) {
            return Optional.empty();
        }
        String rest = route.substring(APPS.length());
        int end = 0;
        while (end < rest.length() && rest.charAt(end) != '/' && rest.charAt(end) != '?') {
            end++;
        }
        return Optional.of(rest.substring(0, end));
    }

    /** null si {@code <id>[/<subruta>][?<consulta>]} cumple C-17; si no, el motivo. */
    private static String problem(String rest) {
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            boolean ascii = c < 128;
            if (ascii ? !(Character.isLetterOrDigit(c) || ALLOWED.indexOf(c) >= 0)
                    : Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                return "tiene caracteres que no se admiten";
            }
            if (c == '%' && (i + 2 >= rest.length() || !isHex(rest.charAt(i + 1)) || !isHex(rest.charAt(i + 2)))) {
                return "un % no va seguido de dos cifras hexadecimales";
            }
        }
        int end = 0;
        while (end < rest.length() && rest.charAt(end) != '/' && rest.charAt(end) != '?') {
            end++;
        }
        String id = rest.substring(0, end);
        if (id.length() < 2 || id.length() > 32 || !APP_ID.matcher(id).matches()) {
            return "no empieza por el identificador de una mini app";
        }
        for (String segment : rest.split("/", -1)) {
            if (segment.equals("..")) {
                return "no puede tener ..";
            }
        }
        return null;
    }

    private static boolean isHex(char c) {
        return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
    }
}
