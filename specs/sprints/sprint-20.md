# Sprint 20: Enlaces a Cajón de sastre desde fuera

## Objetivo

Que un enlace `cajonsastre://<mini app>/<subruta>` abra Cajón de sastre si está cerrado, o pase a su ventana si ya está abierta, y muestre lo que pide: un ticket de «Tableros Jira» como si se hubiera pulsado su tarjeta, una tarea de «Gestask», un tablero o un repositorio (ADR-0036).

El usuario lo pidió el 2026-11-28. Va antes de las métricas de flujo y los avisos de cambios de «Tableros Jira», que pasan a los sprints 21 y 22.

## Requisitos cubiertos

- Ciclo de vida: C-17, C-18 y C-19 (nuevos); C-01, C-07, C-11 y C-15 (cambiados).
- Navegación: N-18 (nuevo).
- Plataforma: P-33 (cambiado).
- Tableros Jira: JR-54 (nuevo).
- Repositorios: RG-46 (nuevo).

Documentos: [requisitos/ciclo-de-vida.md](../requisitos/ciclo-de-vida.md), [requisitos/navegacion.md](../requisitos/navegacion.md), [requisitos/plataforma.md](../requisitos/plataforma.md), [requisitos/jira.md](../requisitos/jira.md), [requisitos/repos.md](../requisitos/repos.md), [ADR-0036](../decisiones/ADR-0036-enlaces-a-cajon-de-sastre.md) y el «Resultado» del [sprint 19](sprint-19.md).

## Tareas

1. **Especificación.** ADR-0036, los requisitos nuevos y cambiados, y este sprint.
2. **Servidor:**
   - `CommandLine`: el enlace como argumento posicional, que no se combina con `--no-window` ni con `--stop` (C-07).
   - `DeepLink`: valida el enlace y lo traduce a la ruta de la ventana (C-17).
   - `LifecycleApi`: `POST /api/open`, que envía el evento `open` a la ventana conectada más reciente, espera su confirmación y la trae al frente (C-18).
   - `Desktop.raiseWindow`: `wmctrl -x -a cajonsastre` en Linux, sin esperar y sin fallar si no está (C-18).
   - `Main`: abrir la ventana en la ruta del enlace o pasársela a la instancia en marcha (C-01, C-18).
3. **Interfaz:**
   - `presence.ts`: el evento `open` navega como `openApp` (N-18).
   - «Tableros Jira»: `/board/<id>` (JR-54).
   - «Repositorios»: `/repo/<nombre>` (RG-46).
4. **Empaquetado.** El lanzador declara el esquema y pasa el enlace; `install.sh` lo registra y `uninstall.sh` quita la asociación (C-11, C-15, C-19).
5. **Pruebas:**
   - Backend: el enlace en la línea de comandos y sus combinaciones prohibidas; los enlaces válidos e inválidos; `POST /api/open` con y sin ventana, con una ruta inválida y sin token; el comando de `wmctrl`; el lanzador y los scripts, en Linux con un `xdg-mime` y un `update-desktop-database` falsos.
   - Interfaz: el evento `open` a una mini app cerrada, a una abierta con otra subruta, a Inicio y con datos inválidos; el tablero que existe y el que no; el repositorio que existe, el que no y sin distinguir mayúsculas.
6. **Verificación.** `./mvnw verify` en verde y los criterios de aceptación recorridos con la aplicación arrancada y datos aislados.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- Con Cajón de sastre apagado, `cajonsastre cajonsastre://jira/ticket/PA-7` lo arranca y abre la ventana con el panel de ese ticket.
- Con la ventana abierta en otra mini app, el mismo comando no abre otra ventana: la abierta pasa a «Tableros Jira» con el panel del ticket, y si «Tableros Jira» ya estaba abierta conserva su estado.
- `cajonsastre://gestask/ticket/PA-7` abre el detalle de la tarea de ese ticket.
- `cajonsastre://jira/board/<id>` elige ese tablero y `cajonsastre://repos/repo/<nombre>` resalta ese repositorio; uno que no existe se avisa.
- Un enlace mal formado no abre nada y termina con código 2.

## Resultado

Fecha: 2026-11-29. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows contra un Jira simulado. Sin commit.

### Hecho

- **Especificación:**
  - ADR-0036, aceptada.
  - Requisitos nuevos: C-17 (el enlace), C-18 (la instancia en marcha), C-19 (la instalación), N-18 (el evento `open`), JR-54 (`/board/<id>`) y RG-46 (`/repo/<nombre>`).
  - Requisitos cambiados: C-01, C-07, C-11, C-15 y P-33, `api.md` (`POST /api/open` y `/api/open/ack`) y el ciclo de vida de `diseno/arquitectura.md`.
  - `README.md` y `CLAUDE.md`.
- **Cambio sobre el plan, por un hueco que apareció al probar:** una conexión cerrada solo se descubre al escribir en ella, cada 5 s (C-04). Si se cerraba la ventana y justo después se pulsaba un enlace, el servidor lo daba por entregado y no se veía nada. Ahora la ventana confirma cada evento `open` con `POST /api/open/ack`; si no lo hace en 2 s, el servidor cierra esa conexión y lo intenta con la anterior, o responde `delivered: false` y el proceso nuevo abre una ventana (C-18, N-18).
- **Servidor:**
  - `DeepLink`: valida el enlace (esquema, identificador P-01, caracteres, `%XX`, `..`, 2048 caracteres) y lo pasa a ruta. Los mensajes de error no repiten el enlace.
  - `CommandLine`: el enlace como argumento posicional, uno como mucho, sin `--no-window` ni `--stop`.
  - `LifecycleApi`: las ventanas en el orden en que se conectaron, `POST /api/open` con la confirmación y `POST /api/open/ack`. En el registro solo queda la mini app (S-21).
  - `Desktop.raiseWindow`: `wmctrl -x -a cajonsastre` en Linux, sin esperar.
  - `Main`: abre la ventana en la ruta del enlace o se lo pasa a la instancia en marcha (`deliver`).
- **Interfaz:**
  - `presence.ts`: el evento `open` se confirma y navega con `openFromLink` (`shell/actions.ts`), que cierra la paleta y los ajustes e intenta tomar el foco.
  - «Tableros Jira»: `boardOfPath` y la entrada en `BoardView`, que espera a lo recordado (`useAppState`) antes de elegir el tablero.
  - «Repositorios»: `repoOfPath`, `findRepo` y la fila marcada (`aria-current`), con el foco y desplazada hasta verse.
- **Empaquetado:** el lanzador con `Exec=… %u` y `MimeType=x-scheme-handler/cajonsastre;`; `install.sh` con `xdg-mime`, `update-desktop-database` y el aviso si falta `wmctrl`; `uninstall.sh` quita la asociación de los dos `mimeapps.list`.
- **Pruebas:** `./mvnw verify` en verde: 584 de backend, con las mismas 19 omitidas en Windows, y 508 de interfaz.
  - Backend: `DeepLinkTest` (7: enlaces válidos e inválidos, Inicio, rutas, registro, línea de comandos y `wmctrl`), `OpenApiTest` (7: la ventana más reciente, sin ventanas, una que no confirma, rutas inválidas, una confirmación que no se espera y sin token) y `MainTest` (la entrega a la instancia en marcha, sin `instance.json`, sin ventanas, con otro token y con otro puerto). En `InstallerTest`, el lanzador y, solo en Linux, la asociación al instalar y al desinstalar con herramientas falsas.
  - Interfaz: `deepLinks.test.tsx` (5: mini app cerrada, abierta con su estado, Inicio y rutas mal formadas, eventos inválidos, la paleta y los ajustes), 3 en `jiraApp.test.tsx` (JR-54) y 2 en `reposApp.test.tsx` (RG-46).
  - El desinstalador se probó además en Git Bash con un HOME temporal: quitó la línea de los dos `mimeapps.list` y conservó las demás.
- **Recorrido con la aplicación arrancada** en Windows, con datos aislados en el puerto 47911, un Jira simulado de 2 tickets y la ventana en el navegador integrado:
  - Con la ventana en «Cerrar procesos», `cajonsastre cajonsastre://jira/ticket/PA-7` dijo «Enlace abierto en la ventana de Cajón de sastre» y terminó. La misma pestaña pasó a «Tableros Jira» con el panel de PA-7 y la tarjeta marcada; no se abrió otra.
  - Con «cobro» escrito en el filtro, `cajonsastre://jira/board/2` eligió «Soporte», conservó el texto del filtro y la ruta volvió a `#/apps/jira`. Con `/board/99` avisó «Tableros Jira no tiene el tablero 99» y no cambió de tablero.
  - `cajonsastre://repos/repo/FACTURACI%C3%93N` marcó «Facturación» con el foco, sin iniciar ningún trabajo.
  - `cajonsastre://gestask/ticket/PA-7`, sin conexión con Supabase, pasó a «Backlog» con «Falta configurar la conexión» (GT-124).
  - Abrir la ventana en frío en `#/apps/jira/ticket/PA-8`, como hace el proceso nuevo cuando la aplicación está apagada, mostró directamente el panel de PA-8.
  - `cajonsastre://jira/../settings`, `cajonsastre://jira/a b` y `--no-window cajonsastre://jira` terminaron con código 2 y su motivo.
  - Con la ventana cerrada, `POST /api/open` respondió `{"delivered": false}` en el acto.
  - El registro dice «Enlace recibido para jira: llevado a la ventana abierta», sin claves de tickets ni nombres de repositorios.

### Pendiente

- Probar en Ubuntu lo que no se puede probar en Windows:
  - que el instalador registre el esquema y que Chrome, un chat o `xdg-open` abran Cajón de sastre con el enlace;
  - que `wmctrl` traiga la ventana al frente en GNOME con Wayland;
  - las pruebas de `InstallerTest` que solo se ejecutan en Linux, que pasarán en el workflow de publicación.
- No se recorrió el detalle de una tarea de «Gestask» desde un enlace, porque hace falta un Supabase simulado; lo cubren las pruebas de GT-123.
- El número de un tablero solo se ve en la ruta del editor, que la ventana de la aplicación no muestra. Si se usa mucho `cajonsastre://jira/board/<id>`, convendría enseñarlo en «Configurar tableros» o aceptar también el nombre.
