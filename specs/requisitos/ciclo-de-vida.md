# Requisitos del ciclo de vida

CajonSastre es un único proceso Java. El ciclo de vida sigue el de LiteDD (instancia única, ventana de Chrome en modo aplicación, presencia y apagado ordenado), con nombres, rutas y puerto propios para convivir con ella.

| ID | Requisito |
|---|---|
| C-01 | Al lanzar, se comprueba `GET /api/health` en el puerto configurado (por defecto 47800). Si responde con la firma `"app":"CajonSastre"`, solo se abre la ventana o, con un enlace, se le pasa a esa instancia (C-18). Cualquier otra respuesta, incluida la de LiteDD, no es una instancia de CajonSastre. |
| C-02 | Si no hay instancia: se abre la base del shell y se migra, se arrancan las mini apps (P-05, P-07), se arranca el servidor y se escribe `instance.json` con el puerto y el token, con permisos 600. Si el puerto está ocupado, se informa y el proceso termina con código 1. |
| C-03 | La ventana se abre con `google-chrome --app=<url>`, un perfil propio en `<estado>/chrome` y la clase de ventana `cajonsastre`. Si Chrome no está, se usa `xdg-open`. En Windows, solo para desarrollo, el navegador por defecto (ADR-0004). |
| C-04 | La interfaz mantiene abierto el canal `/api/events` (con `fetch`, para enviar el token) como señal de presencia. El servidor escribe un latido cada 5 s para descubrir las conexiones caídas. |
| C-05 | Al cerrar la ventana, la interfaz envía `POST /api/presence/bye`. Si a los 15 s no queda ninguna ventana conectada, el proceso se apaga de forma ordenada. Si la conexión se pierde sin despedida, el proceso sigue vivo, salvo que el ajuste «Apagado automático» indique un número de minutos (1 a 1440) sin ventanas. En los dos casos, si al vencer el plazo hay una mini app ocupada (P-20), el apagado se aplaza y se vuelve a comprobar cada 15 s. |
| C-06 | `cajonsastre --stop` lee `instance.json` y llama a `POST /api/shutdown` con su token. |
| C-07 | Opciones de línea de comandos: `cajonsastre [--no-window] [--port N] [<enlace>]` y `cajonsastre --stop`. El enlace (C-17) es un argumento que no empieza por `-`, como mucho uno, y no se combina con `--no-window` ni con `--stop`. Una opción desconocida, un puerto fuera de 1 a 65535, un enlace que no cumple C-17, dos enlaces o una combinación prohibida muestran el motivo y el uso y terminan con código 2, sin abrir nada. |
| C-08 | Convivencia con LiteDD: puerto por defecto 47800 (LiteDD usa 47600) y 5174 para la interfaz de desarrollo (LiteDD usa 5173); carpetas `cajonsastre` en `XDG_DATA_HOME`, `XDG_CONFIG_HOME` y `XDG_STATE_HOME`; cabecera `X-CajonSastre-Token`; clase de ventana y perfil de Chrome propios. |
| C-09 | El registro va a `<estado>/cajonsastre.log`, con rotación de 5 MB y 3 ficheros. |
| C-10 | El apagado ordenado para el servidor, avisa a las mini apps (P-10), cierra la base del shell y borra `instance.json`. El gancho de apagado de la JVM espera a que termine un apagado en curso. |

## Enlaces externos

| ID | Requisito |
|---|---|
| C-16 | Un enlace a una página externa (`<a href>` con una URL `http` o `https` de otro origen) se abre en el Chrome habitual del usuario, no en la ventana de la aplicación, ya se pulse con clic, con Ctrl o Mayúsculas, con el botón central o con Enter. El shell intercepta el clic en todo el documento, también dentro de las mini apps, y llama a `POST /api/open-link`, que ejecuta `google-chrome <url>` sin perfil propio ni `--app`, o `xdg-open <url>` si Chrome no está; en Windows, solo para desarrollo, el navegador por defecto. El servidor solo acepta URL `http://` o `https://` con host, sin espacios ni caracteres de control y de hasta 8192 caracteres; si no, responde 400 `invalid_url` sin ejecutar nada. Si no se puede abrir, la interfaz lo avisa (U-05). Las rutas de la aplicación (`#/…`) y los enlaces a su mismo origen siguen en la ventana (ADR-0021). |

## Enlaces a la aplicación

Un enlace `cajonsastre://` abre Cajón de sastre desde fuera, ya sea desde Chrome, un chat, un correo o un terminal, y lleva a una mini app y a una subruta suya (ADR-0036).

| ID | Requisito |
|---|---|
| C-17 | Un enlace es `cajonsastre://` (el esquema sin distinguir mayúsculas) seguido de nada, de `/` o del identificador de una mini app (P-01) con, opcionales, su subruta y una consulta: `cajonsastre://jira/ticket/PA-7`, `cajonsastre://gestask/new?ticket=PA-7&title=Cobro`. Equivale a la ruta `#/` (Inicio) o `#/apps/<id><subruta>?<consulta>` (N-01, P-33). Tiene hasta 2048 caracteres, y solo letras y cifras ASCII, `-._~!$&'()*+,;=:@/?%` y caracteres no ASCII que no sean de control ni espacios; cada `%` va seguido de dos cifras hexadecimales y ningún trozo entre barras es `..`. Lo que no lo cumple no abre nada. Un identificador que no está en el catálogo se trata como en N-01. Un enlace solo lleva a una ruta: ninguna subruta de entrada de una mini app ejecuta una acción por sí sola, sino que abre, elige o rellena lo que pide y deja que el usuario decida. El registro dice que llegó un enlace y a qué mini app, sin su subruta ni su consulta (S-21). |
| C-18 | Con un enlace, si no hay instancia en marcha, se arranca (C-02) y la ventana se abre en su ruta (C-03, `<url>#/apps/…`). Si la hay (C-01), el proceso nuevo llama a `POST /api/open` con el token de `instance.json` y `{"route": "#/apps/…"}`, y termina. El servidor valida la ruta como en C-17 (400 `invalid_route` si no la cumple), envía el evento `open` con ella y un número (N-18) a la ventana conectada más reciente (C-04) y espera hasta 2 s a que la ventana lo confirme con `POST /api/open/ack` y `{"id": <número>}`. Una conexión cerrada solo se descubre al escribir en ella, así que la ventana que no confirma a tiempo se da por cerrada: se cierra su conexión y se prueba con la anterior. A la que confirma la trae al frente con `wmctrl -x -a cajonsastre`: sin esperar, sin las variables de P-24 y sin hacer nada si no existe o falla. Responde `{"delivered": true}`, o `{"delivered": false}` si ninguna ventana conectada lo confirmó; en ese caso, o si la llamada falla, el proceso nuevo abre una ventana en la ruta del enlace. En Windows, solo para desarrollo, no se trae al frente (ADR-0004). |
| C-19 | El lanzador declara `MimeType=x-scheme-handler/cajonsastre;` y ejecuta `<comando> %u`, así que el escritorio le pasa el enlace pulsado como argumento (C-07). `scripts/install.sh` lo hace la aplicación por defecto de esos enlaces con `xdg-mime default cajonsastre.desktop x-scheme-handler/cajonsastre` y actualiza la caché de lanzadores con `update-desktop-database`, cada uno solo si existe y sin que su fallo detenga la instalación, y avisa si no encuentra `wmctrl` (C-18). `scripts/uninstall.sh` quita la línea `x-scheme-handler/cajonsastre=` de los `mimeapps.list` de la carpeta de configuración y de la de lanzadores, y vuelve a actualizar la caché. |

## Rutas en disco

| Contenido | Ruta |
|---|---|
| Ajustes | `~/.config/cajonsastre/config.json` |
| Configuración de cada mini app | `~/.config/cajonsastre/apps/<id>/` |
| Base del shell | `~/.local/share/cajonsastre/cajonsastre.db` |
| Datos de cada mini app | `~/.local/share/cajonsastre/apps/<id>/` (su base es `data.db`) |
| Copias | `~/.local/share/cajonsastre/backups/` |
| Registro, instancia en marcha y perfil de Chrome | `~/.local/state/cajonsastre/` |
| Registro de la última actualización (R-44) | `~/.local/state/cajonsastre/update.log` |

Cada carpeta respeta `XDG_DATA_HOME`, `XDG_CONFIG_HOME` y `XDG_STATE_HOME` si están definidas.

## Instalación en Ubuntu

La instalación es por usuario y no necesita `sudo` (ADR-0009).

| ID | Requisito |
|---|---|
| C-11 | `scripts/install.sh` instala la aplicación, el comando `cajonsastre` y un lanzador con icono en las rutas de la tabla siguiente. El lanzador se llama «Cajón de sastre», no abre terminal y declara `StartupWMClass=cajonsastre` para que el escritorio asocie la ventana (C-03) a su icono y abre los enlaces `cajonsastre://` (C-19). No toca los datos, los ajustes ni el registro, ni nada de LiteDD (C-08). |
| C-12 | Sin argumentos, el instalador compila el proyecto con `./mvnw -Pdist package` sin pruebas, lo que exige un JDK 21 y Node.js 24 o posterior. Con la ruta de un JAR único (`scripts/install.sh cajonsastre.jar`, generado en cualquier sistema con `./mvnw -Pdist package` en `target/dist/cajonsastre.jar`), lo instala sin Maven ni Node.js. Java 21 o posterior se busca en `JAVA_HOME`, `/usr/lib/jvm/*` y el `PATH`, sin exigir que sea el Java por defecto del sistema. Más de un argumento, o uno que empiece por `-`, muestra el uso y termina con código 2; un JAR que no existe o la falta de lo necesario terminan con código 1 y dicen qué falta. |
| C-13 | Si hay `jpackage` junto a un Java 21 o posterior, el instalador genera con él una imagen de aplicación con runtime propio y las opciones `-Xmx384m -XX:+UseSerialGC`, y la instala. Si no lo hay o falla, instala el JAR y un comando que lo ejecuta con el Java encontrado y las mismas opciones. |
| C-14 | Si Cajón de sastre está en marcha, el instalador lo apaga con `--stop` (C-06) antes de sustituirlo. Reinstalar sustituye la aplicación anterior entera, y si la compilación o la imagen fallan, la instalación anterior queda intacta. |
| C-15 | `scripts/uninstall.sh` apaga la instancia en marcha y borra la aplicación, el comando, el lanzador, el icono y la asociación de los enlaces `cajonsastre://` (C-19). Conserva datos, ajustes, copias, registro y perfil de Chrome, y dice dónde están. |

| Contenido | Ruta |
|---|---|
| Aplicación (imagen de jpackage o JAR) | `~/.local/opt/cajonsastre/` |
| Comando | `~/.local/bin/cajonsastre`, enlace a `~/.local/opt/cajonsastre/bin/cajonsastre` |
| Lanzador | `~/.local/share/applications/cajonsastre.desktop` |
| Icono | `~/.local/share/icons/hicolor/scalable/apps/cajonsastre.svg` |

El lanzador y el icono respetan `XDG_DATA_HOME` si está definida.
