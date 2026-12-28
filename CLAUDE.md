# CLAUDE.md

Instrucciones operativas para trabajar en CajonSastre. La fuente de verdad es `specs/`; este fichero solo resume.

## Comandos

| Acción | Comando |
|---|---|
| Build completo y todas las pruebas | `./mvnw verify` (en Windows también `mvnw.cmd verify`) |
| Solo backend | `./mvnw -Dskip.frontend verify` |
| Una prueba de backend | `./mvnw -Dskip.frontend test -Dtest=AppRegistryTest` |
| Pruebas de interfaz | `cd frontend && npm test` |
| Arrancar en desarrollo | `scripts/dev.sh` (Git Bash en Windows) → interfaz en http://127.0.0.1:5174/ |
| Arrancar con la interfaz empaquetada | `./mvnw verify` y después `./mvnw -Dskip.frontend exec:java -Dexec.mainClass=dev.cajonsastre.Main -Dexec.args=--no-window` → http://127.0.0.1:47800/ |
| Abrir un enlace en la instancia en marcha | `./mvnw -Dskip.frontend exec:java -Dexec.mainClass=dev.cajonsastre.Main -Dexec.args=cajonsastre://jira/ticket/PA-7` |
| Apagar la instancia en marcha | `./mvnw -Dskip.frontend exec:java -Dexec.mainClass=dev.cajonsastre.Main -Dexec.args=--stop` |
| Datos aislados para pruebas manuales | `XDG_DATA_HOME`, `XDG_CONFIG_HOME` y `XDG_STATE_HOME` apuntando a una carpeta temporal |
| JAR único | `./mvnw -Pdist package` → `target/dist/cajonsastre.jar` |
| Instalar en Ubuntu | `scripts/install.sh` (compila) o `scripts/install.sh cajonsastre.jar`; `scripts/uninstall.sh` (ADR-0009) |
| Publicar una versión | Push a `master`: `.github/workflows/release.yml` ejecuta `./mvnw -Pdist verify` y `scripts/release.sh` publica `build-N` (ADR-0010). No renombrar el workflow: reiniciaría el número de build |

Plataforma: se desarrolla en Windows 10 y se ejecuta en Ubuntu 22.04 (ADR-0004). El build y las pruebas deben pasar en los dos.

## Constitución (resumen de `specs/constitucion.md`)

1. La especificación manda: se corrige primero `specs/` y después el código.
2. Nada fuera de alcance: ni funciones, ni mini apps, ni dependencias, ni ajustes no pedidos.
3. Mini apps aisladas: datos, rutas y estado propios; solo usan la plataforma (P-18). El fallo de una no tumba nada más.
4. Los datos no salen de la máquina: los únicos destinos autorizados son GitHub, para el actualizador del shell (ADR-0010); S3, solo para que «Base de datos» descargue volcados (ADR-0011); los servidores git de los repositorios configurados, solo para que «Repositorios» traiga cambios, nunca `push` (ADR-0019); el proyecto de Supabase configurado en «Gestask», que recibe las tareas del usuario (ADR-0020); y Bitbucket Cloud (`api.bitbucket.org`) para el repositorio configurado en «Reenviar PR», con el servidor git de ese repositorio, que reciben las ramas nuevas y los PR que la mini app vuelve a crear: es el único `push`, solo de ramas nuevas y sin forzar (ADR-0023, ADR-0043), y Bitbucket Cloud también para «Seguimiento de PR», solo para leer los PR abiertos del usuario en los repositorios configurados (ADR-0044); y el sitio de Jira Cloud configurado en «Tableros Jira», solo para leer proyectos, estados y tickets (ADR-0027), y en «Registrar trabajo», que registra en él el trabajo que pide el usuario, solo a través de su extensión en el Chrome del usuario: la aplicación no se conecta a Jira (ADR-0037); y PokéAPI (`graphql.pokeapi.co` y los sprites en `raw.githubusercontent.com`), solo para que «Lootboxes» descargue una vez la Pokédex cuando el usuario pulsa un botón (ADR-0046); añadir otro exige autorización y ADR.
5. Convive con LiteDD: puerto 47800 (Vite 5174), carpetas `cajonsastre`, cabecera `X-CajonSastre-Token`, ventana y perfil de Chrome propios (C-08).
6. Repositorio público: reglas S-30 a S-35.
7. Los datos del usuario no se pierden: transacciones, copia antes de migrar y guardado continuo.
8. Simplicidad: sin Spring y sin abstracciones sin dos usos reales (el contrato de mini apps es la excepción explícita).
9. Cada requisito tiene al menos una prueba que cita su identificador.
10. Ante una ambigüedad, se pregunta y se registra la respuesta como ADR.

## Convenciones

- Código, identificadores, tablas y rutas de API en **inglés**. Paquete raíz `dev.cajonsastre`.
- Textos de interfaz, especificaciones y mensajes de commit en **español**, neutros.
- Las pruebas citan el identificador del requisito en su nombre (`p07_a_failed_app_answers_503…`, `it('N-05 …')`, `describe('P-15 …')`).
- Decisiones nuevas: `specs/decisiones/ADR-NNNN-titulo.md`.
- Prefijos del shell: S, A, P, N, L, U, C, D, R. Cada mini app usa un prefijo propio de dos o más letras: BD es el de «Base de datos», CD el de «Calidad del dato», CP el de «Cerrar procesos», RG el de «Repositorios», GT el de «Gestask», RP el de «Reenviar PR», LB el de «Lootboxes», IN el de «Inventario», JR el de «Tableros Jira», RT el de «Registrar trabajo» y SP el de «Seguimiento de PR».
- Datos reales fuera del repositorio (S-30 a S-32): la configuración de «Base de datos» y de «Calidad del dato» (bucket, rutas, contraseña), la lista de «Repositorios» (nombres, carpetas, URL), la conexión de «Gestask» (URL de Supabase, clave, email, contraseña) la de «Reenviar PR» (workspace, repositorio, token, carpeta) la de «Tableros Jira» (sitio, email, token), el sitio de «Registrar trabajo» y la de «Seguimiento de PR» (token, repositorios) se escriben en la aplicación; las pruebas usan valores inventados. Tampoco van en él los datos ni las imágenes de Pokémon, que tienen derechos de autor (ADR-0046).

## Estructura

- `specs/`: constitución, requisitos, diseño (`diseno/mini-apps.md` es el contrato de las mini apps), sprints y ADR.
- `src/main/java/dev/cajonsastre/`: backend (Javalin).
  - `platform/`: contrato público para las mini apps (`MiniApp`, `AppManifest`, `AppContext`, `AppRoutes`, `Store`, `ApiError`, `Notifications`, `Consoles`, `Messages`).
  - `catalog/`: `AppCatalog` (donde se declaran las mini apps), `AppRegistry` (arranque aislado y rutas), `/api/catalog`, `/api/app-state`.
  - `http/`, `lifecycle/`, `settings/`: servidor, ciclo de vida y ajustes del shell. En `lifecycle/` están también los enlaces `cajonsastre://<mini app>/<subruta>` (C-17 a C-19, ADR-0036): `DeepLink` los valida y los pasa a ruta `#/apps/…`; el proceso nuevo los entrega a la instancia en marcha con `POST /api/open`, que envía el evento `open` a la ventana más reciente, espera su confirmación (`/api/open/ack`) y la trae al frente con `wmctrl`. En la interfaz, `openFromLink` (`shell/actions.ts`) navega como `openApp`. Un enlace solo navega: una subruta de entrada nunca ejecuta nada por sí sola.
  - `notifications/`: notificaciones de las mini apps (P-21 a P-24, ADR-0013): se guardan en la base del shell, llegan a la campana por `/api/events` y lanzan `notify-send` y `paplay`. Una mini app las emite con `context.notifications().send(…)`.
  - `consoles/`: consolas de las mini apps (P-25 a P-28, ADR-0014): la salida de sus ejecuciones, solo en memoria; la lista llega al panel inferior por `/api/events` y las líneas se piden a `/api/consoles/{id}`. Una mini app escribe con `context.consoles().open(…)`, `line(…)` y `finish(…)`.
  - `messages/`: mensajes entre mini apps (P-29 a P-32, ADR-0025), lo único que pasa de una a otra junto con `openApp(id, subruta)` de la interfaz (P-33, ADR-0030): se guardan en la base del shell hasta que la destinataria los confirma, sin rutas de API ni eventos. Una mini app envía con `context.messages().send(…)` y lee con `pending()` y `ack(…)`; la entrega es al menos una vez, y cada mensaje ocupa hasta 64 KB (ADR-0030).
  - `update/`: actualización desde GitHub, la única salida de la máquina (R-01 a R-47, ADR-0010). Ninguna mini app la usa.
  - `apps/<id>/`: el servidor de cada mini app. `apps/database/` ejecuta `aws` y `docker` detrás de `CommandRunner`; sus pruebas usan `FakeCommands`, sin tenerlos instalados. `apps/quality/` ejecuta los scripts de calidad con `docker exec … mysql --xml` y tiene su propio `CommandRunner`, porque no puede importar el de otra mini app (P-18, ADR-0016). `apps/processes/` busca y cierra procesos detrás de `ProcessTable`; sus pruebas usan `FakeProcesses` y no cierran nada del equipo (ADR-0018). `apps/repos/` ejecuta `git` detrás de su propio `CommandRunner`; sus pruebas usan `FakeGit` y, con el git instalado (`RealGitTest`), un remoto que es otra carpeta temporal: ninguna contacta con un servidor (ADR-0019). `apps/gestask/` es un intermediario hacia el Supabase de Gestask detrás de `Transport`: guarda la conexión, mantiene la sesión en memoria, la reinicia ante un 401 y reenvía una lista cerrada de Edge Functions (`Functions`) sin interpretarlas; sus pruebas usan `FakeSupabase`. No se cambia nada en Supabase: el backend es el de la versión web de Gestask (ADR-0020). `apps/resubmit/` habla con la API REST 2.0 de Bitbucket Cloud (`api.bitbucket.org`, token de API como `Bearer`, el usuario sale de `GET /user`) detrás de su `Transport` y ejecuta `git` detrás de su propio `CommandRunner`: aplica los commits en un `git worktree` aparte y sube solo la rama nueva (`JobRunner`); sus pruebas usan `FakeBitbucket` y, con el git instalado (`ResubmitGitTest`), un remoto en una carpeta temporal con la ruta `espacio/demo.git` (ADR-0023, ADR-0043). No toca el PR rechazado: Cloud solo deja editar los abiertos. `apps/gestask/` pasa además a «Lootboxes» los PE cerrados que lee de `calendar-month-get` (`EffortPoints`, GT-120), y a «Tableros Jira» los tickets de sus tareas que lee de `tasks-list` (`GestaskTickets`, GT-121). `apps/lootboxes/` y `apps/inventory/` son las mini apps de ocio (ADR-0026), las primeras con base propia: «Lootboxes» crea un cofre por PE (hasta 8 al día), los desbloquea a las 8:00 del día siguiente, sortea los objetos con `LootTable` y los envía a «Inventario» por el buzón; conseguir un cofre no se anuncia en ningún sitio. El tipo se elige al abrir (`kind`, ADR-0046): el básico da orbes, y el de Pokémon, uno de los 151 de la rareza sorteada (`PokemonTable`) o, si ya salió, el orbe de esa rareza. «Lootboxes» descarga la Pokédex de PokéAPI detrás de su `Transport` (`PokeApi`, todo o nada y una sola vez) y se la envía a «Inventario» por el buzón en lotes (`Pokedex`); «Inventario» no se conecta a internet, y de los que faltan su API solo da el número y el sprite. Ni los datos ni las imágenes de Pokémon van en el repositorio. Sus pruebas usan un reloj que se mueve, un azar fijo y `FakePokeApi`, con criaturas inventadas. `apps/jira/` lee de Jira Cloud detrás de su `Transport` (solo `GET`, `POST /rest/api/3/search/jql` y `POST /rest/api/3/changelog/bulkfetch`): guarda los tableros en su base, arma el JQL de cada uno por proyecto (`IssueQuery`) y reparte los tickets por el par proyecto-estado; si en «Conexión» se eligió el campo del cliente (`customerField`, de `GET /field`), lo pide con los tickets y lo pasa a texto (`Jira.customer`, JR-28, ADR-0033); el icono de cada tipo lo descarga del mismo sitio y lo da como `data:`, porque la CSP no deja cargar imágenes de fuera (`TypeIcons`, `Transport.fetch`, JR-29, ADR-0034), y si no llega la interfaz dibuja uno propio (`typeIcons.tsx`); cada ticket trae la clave de su padre, y si el tablero lo pide (`groupChildren`) la interfaz oculta, después de los filtros, los tickets cuyo padre se ve (`groupChildren` de `types.ts`, JR-39, ADR-0035); sus pruebas usan `FakeJira`, que evalúa ese JQL (ADR-0027). Guarda la lista de tickets de Gestask que le llega por el buzón (`GestaskTickets`, JR-50), y su interfaz abre Gestask con `openApp` en `/new?…` o `/ticket/<clave>` (ADR-0030). El detalle de un ticket sale de `GET /issues/{key}` (`IssueDetail`, dos `GET` a Jira) y se pinta en un panel en su subruta `/ticket/<clave>`; la descripción y los comentarios llegan en ADF y los pinta `adf.tsx` con React, sin HTML (ADR-0031). Las métricas de flujo (sección «Métricas», ADR-0041) salen de `GET /boards/{id}/metrics`: el servidor pide el historial de estados con `changelog/bulkfetch` y rehace la historia de cada ticket por columnas (`FlowHistory`); la interfaz aplica el filtro guardado y calcula las cifras (`metrics.ts`). Los avisos de cambios (ADR-0042) los da `ChangeWatcher`, en un hilo del servidor: cada 5 minutos consulta los tableros con `watchChanges`, compara con la referencia que guarda en memoria y emite una notificación por ticket con lo que cambiaron otras personas; sus pruebas llaman a `check()` directamente, sin hilo.
  - `apps/worklog/` guarda los registros de trabajo y se los da a su extensión de Chrome, que vive en `src/main/resources/apps/worklog/extension/` y se descarga como zip desde la mini app con su clave (`ExtensionPackage`, RT-24). La extensión los pide por rutas externas (`routes.external`, `/api/apps/worklog/external/…`), que no usan el token de sesión sino la cabecera `X-CajonSastre-Key` y el origen fijo de la extensión (P-34, ADR-0038); abre el ticket en el Chrome del usuario y pulsa «⋯» → «Log work» con `page.js`, cuya tabla de selectores sale de la página real. Nunca reintenta sola: sin resultado en 120 s el registro queda «desconocido» (RT-14). Los lotes del registro masivo (`Entries.batch`, RT-17 a RT-19, ADR-0040) son registros normales con `batch_id`: van a la misma cola, de uno en uno, y notifica el lote al terminar, no cada registro. Las pruebas de la extensión (`worklogExtension.test.ts`) leen sus ficheros con `?raw`, por eso Vite permite esa carpeta (ADR-0037).
  - `apps/prchecks/` («Seguimiento de PR», ADR-0044) lee de la API 2.0 de Bitbucket Cloud, solo con `GET` y detrás de su propio `Transport`, los PR abiertos del dueño del token en los repositorios configurados, y guarda en su base las cinco comprobaciones de cada uno (`Pulls`). `Refresher` es la actualización, todo o nada, que lanzan `POST /refresh` y un hilo cada 5 minutos: un PR que deja de llegar se pide por su número para saber si pasa al historial. Sus pruebas usan su propio `FakeBitbucket` y llaman a `refresh()` directamente, sin hilo.
- `src/main/resources/db/shell/` y `db/apps/<id>/`: migraciones SQLite del shell y de cada mini app.
- `frontend/src/`: `shell/` (disposición, navegación, lanzador, campana de notificaciones, panel de consolas), `platform/` (API pública para las mini apps), `apps/<id>/` (interfaz de cada mini app).
- `scripts/`: arranque en desarrollo, instalación y desinstalación en Ubuntu, y publicación (`release.sh`). `packaging/`: plantilla del lanzador `.desktop`. `.github/workflows/`: publicación de versiones.

## Añadir una mini app

Seguir `specs/diseno/mini-apps.md`, «Añadir una mini app»: especificación propia, manifiesto en `AppCatalog`, paquete
`dev.cajonsastre.apps.<id>` si tiene servidor, `frontend/src/apps/<id>/index.tsx` y pruebas. Las pruebas de fronteras
(`AppBoundariesTest`, `boundaries.test.ts`) y `AppCatalogTest` fallan si se rompe el contrato.

## Flujo de un sprint

1. Leer CLAUDE.md, `specs/constitucion.md` y `specs/sprints/sprint-0N.md`, con los requisitos y diseños que cita y el «Resultado» del sprint anterior.
2. Revisar el plan de tareas, presentarlo y esperar aprobación.
3. Escribir las pruebas de cada requisito y después el código.
4. Verificar: `./mvnw verify` en verde y criterios de aceptación recorridos con la aplicación arrancada.
5. Registrar cada decisión nueva como ADR y actualizar la especificación si cambió.
6. Rellenar «Resultado» en el fichero del sprint y hacer commits pequeños en español.
