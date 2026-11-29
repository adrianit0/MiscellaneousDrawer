package dev.cajonsastre.lifecycle;

/** C-07: opciones de línea de comandos. */
public final class CommandLine {

    /**
     * @param port  null para usar el del ajuste
     * @param route C-17: la ruta de la ventana del enlace recibido, o null sin enlace
     */
    public record Options(boolean noWindow, Integer port, boolean stop, String route) {

        public Options(boolean noWindow, Integer port, boolean stop) {
            this(noWindow, port, stop, null);
        }
    }

    public static final String USAGE = "Uso: cajonsastre [--no-window] [--port N] [cajonsastre://<mini app>/<subruta>]"
            + " | cajonsastre --stop";

    private CommandLine() {
    }

    public static Options parse(String[] args) {
        boolean noWindow = false;
        boolean stop = false;
        Integer port = null;
        String route = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--no-window" -> noWindow = true;
                case "--stop" -> stop = true;
                case "--port" -> {
                    if (i + 1 >= args.length) {
                        throw new IllegalArgumentException("Falta el número de puerto tras --port");
                    }
                    try {
                        port = Integer.parseInt(args[++i]);
                    } catch (NumberFormatException e) {
                        throw new IllegalArgumentException("Puerto no válido: " + args[i]);
                    }
                    if (port < 1 || port > 65535) {
                        throw new IllegalArgumentException("Puerto no válido: " + port);
                    }
                }
                default -> {
                    if (args[i].startsWith("-")) {
                        throw new IllegalArgumentException("Opción desconocida: " + args[i]);
                    }
                    if (route != null) {
                        throw new IllegalArgumentException("Solo se puede abrir un enlace cada vez");
                    }
                    // C-17: no se repite el enlace, que puede llevar datos del usuario.
                    route = DeepLink.route(args[i]);
                }
            }
        }
        if (route != null && (noWindow || stop)) {
            throw new IllegalArgumentException("Un enlace no se combina con " + (stop ? "--stop" : "--no-window"));
        }
        return new Options(noWindow, port, stop, route);
    }
}
