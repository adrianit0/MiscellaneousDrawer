# Sprint 21: Mini app «Registrar trabajo»

## Objetivo

Registrar en Jira Cloud el tiempo dedicado a un ticket sin abrirlo a mano: la mini app pide el ticket, el tiempo, la fecha y un comentario opcional, y una extensión propia en el Chrome habitual del usuario abre el ticket, pulsa «⋯» → «Log work», rellena el diálogo y lo guarda (ADR-0037).

El usuario lo pidió el 2026-11-29. Va antes de las métricas de flujo y los avisos de cambios de «Tableros Jira», que pasan a los sprints 22 y 23.

## Requisitos cubiertos

- Registrar trabajo: RT-01 a RT-47 (nuevos; el registro masivo, RT-17 a RT-19, RT-25, RT-46 y RT-47, se añadió durante el sprint, ADR-0040).
- Plataforma: P-34 (nuevo).
- Seguridad: S-12, S-13 y S-15 (cambiados). API: A-03 (cambiado).
- Tableros Jira: JR-55 (nuevo) y JR-71 (cambiado).
- Constitución: principio 4.

Documentos: [requisitos/worklog.md](../requisitos/worklog.md), [requisitos/plataforma.md](../requisitos/plataforma.md), [requisitos/seguridad.md](../requisitos/seguridad.md), [requisitos/jira.md](../requisitos/jira.md), [ADR-0037](../decisiones/ADR-0037-mini-app-registrar-trabajo.md), [ADR-0038](../decisiones/ADR-0038-rutas-para-un-cliente-externo.md) y el «Resultado» del [sprint 20](sprint-20.md).

## Tareas

1. **Especificación.** ADR-0037 y ADR-0038, los requisitos nuevos y cambiados, el contrato de mini apps, la arquitectura y este sprint.
2. **Plataforma:** `AppRoutes.external(origen, clave)` y las rutas externas; `LocalSecurity` comprueba la clave y el origen de esas rutas en lugar del token (P-34).
3. **Servidor (`apps/worklog/`):** la configuración con el sitio y la clave (RT-01 a RT-03); los registros en su base, con su validación, sus estados, el paso a «desconocido» y las notificaciones (RT-10 a RT-16); las rutas de la extensión con la espera larga (RT-20 a RT-23); y el zip (RT-24).
4. **Extensión** (`src/main/resources/apps/worklog/extension/`): el manifiesto con la clave pública fija, el service worker y el script de la página (RT-30 a RT-33).
5. **Captura del diálogo real**, con el usuario delante y solo leyendo: los selectores y textos de «⋯», «Log work», los campos, la casilla, «Save» y los errores, y el formato de la fecha. Con ella, la tabla del script y la copia del diálogo para las pruebas.
6. **Interfaz:** «Registrar», «Extensión» y «Conexión» (RT-40 a RT-45), y el botón de «Tableros Jira» (JR-55).
7. **Pruebas:**
   - Backend: la clave y el origen de las rutas externas, y que el token no valga en ellas; la configuración; la validación de cada campo; los estados, la cancelación, el reintento, el paso a «desconocido» y las notificaciones; la espera larga; el contenido del zip y su `config.json`; el identificador que sale de la clave pública; el registro sin datos del usuario.
   - Interfaz: el formulario y sus errores, la lista y sus acciones, `/new?ticket=`, la descarga, el estado de la extensión y JR-55.
   - Extensión: con jsdom, el script sobre la copia del diálogo (bien, un error de Jira, un elemento que no aparece) y el service worker con un `chrome` simulado.
8. **Verificación.** `./mvnw verify` en verde y los criterios de aceptación recorridos con la aplicación arrancada, datos aislados y la extensión instalada. El registro real en Jira se hace con el usuario, sobre un ticket que elija él.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- Con la extensión instalada y la sesión de Jira iniciada en Chrome, registrar `1h 30m` en un ticket deja en Jira ese registro de trabajo con su fecha y su comentario, y la mini app lo marca «Registrado» y lo notifica.
- Sin sesión en Jira, el registro queda «Error» con «Inicia sesión en Jira en tu Chrome y vuelve a intentarlo», y ningún registro se repite solo.
- «Registrar trabajo» en el detalle de un ticket de «Tableros Jira» abre la mini app con la clave puesta, sin registrar nada.
- «Descargar extensión» guarda un zip que Chrome carga descomprimido; tras «Generar otra clave», la extensión anterior deja de recibir registros.
- Las rutas externas responden 403 sin la clave, con el token del shell o con otro origen.

## Resultado

Fecha: 2026-11-29. Hecho en el código y probado con las pruebas y con la aplicación arrancada en Windows, con la extensión simulada. Sin commit. El usuario lo probó en su Jira; la versión 1.1.0 de la extensión, que corrige lo que encontró (ADR-0039), está pendiente de su prueba.

### Hecho

- **Especificación:** `requisitos/worklog.md` (RT-01 a RT-45), ADR-0037 y ADR-0038, P-34, JR-55; cambian el principio 4, S-12, S-13, S-15, A-03, JR-71, `diseno/mini-apps.md` («Cliente externo»), `diseno/arquitectura.md`, `README.md` y `CLAUDE.md`.
- **Plataforma:** `AppRoutes.external(origen, clave)` con su registro de rutas en `/external/`, que las rutas normales ya no pueden usar; `AppRegistry` y `ApiRoutes.externalClients()` pasan los clientes al servidor, y `LocalSecurity` exige en ellas la clave y el origen, sin aceptar el token. Una comprobación de clave que lanza es un 403.
- **Servidor (`apps/worklog/`):** `WorklogConfig` y `ConfigStore` (sitio y clave, generada al primer arranque), `Entries` (validación, estados, espera larga, paso a «desconocido» sin hilos, notificaciones), `ExtensionPackage` (zip con `config.json`) y `WorklogApp`. Icono nuevo `clock`.
- **Extensión** (`src/main/resources/apps/worklog/extension/`): manifiesto con la clave pública fija (identificador `koiljnngnckpcbigmbobbfcooicfhaon`; la clave privada no se guardó), `background.js` y `page.js`, con la tabla de selectores provisional: busca por `data-testid`, `aria-label`, etiquetas y textos en inglés y en español.
- **Interfaz:** «Registrar», «Extensión» y «Conexión»; `/new?ticket=`; el botón «Registrar trabajo» en el detalle de «Tableros Jira». `vite.config.ts` permite leer la carpeta de la extensión, solo para sus pruebas.
- **Pruebas:** `./mvnw verify` en verde: 611 de backend, con las mismas 19 omitidas en Windows, y 533 de interfaz.
  - Backend: `ExternalClientTest` (6), `WorklogAppTest` (21) y `AppCatalogTest`.
  - Interfaz: `worklogApp.test.tsx` (15), `worklogExtension.test.ts` (9: el script sobre una copia del diálogo y el service worker con un `chrome` simulado) y JR-55 en `jiraDetail.test.tsx`.
- **Recorrido con la aplicación arrancada** en Windows, con datos aislados en el puerto 47911 y la extensión simulada con `curl`:
  - Sin sitio abrió en «Conexión»; guardado el sitio, «Registrar» avisó de que la extensión no estaba conectada.
  - `pa-7`, `1h30m` y un comentario crearon «PA-7 · 1h 30m · Pendiente».
  - Sin clave y con otro origen, `/external/next` respondió 403; con la clave dio el registro con su URL, y el resultado `ok` lo dejó «Registrado» en la lista, con la notificación en la campana y sin el aviso de extensión desconectada.
  - `#/apps/worklog/new?ticket=PB-12` rellenó el ticket, puso el foco en «Tiempo» y dejó la ruta en `#/apps/worklog`.
  - El registro dice «Registro 1 creado: pendiente», «en marcha en la extensión» y «done», sin el ticket ni el comentario.

### Cambio tras la prueba del usuario en su Jira (ADR-0039)

El usuario instaló la extensión y registró en su Jira: los selectores encontraron «⋯», «Log work» y los campos, pero falló en torno al 80 % de las veces con «Unable to save worklog. Correct the validation errors before saving», porque «Save» se pulsaba antes de que Jira validara, y la pestaña en segundo plano no dejaba ver lo que pasaba.

- RT-32: la pestaña se abre en primer plano y su ventana pasa al frente (`chrome.windows.update`).
- RT-33: cada campo se deja como al pulsar Tab con 300 ms de pausa; 1 s de espera antes de «Save»; si 1 s después el diálogo sigue abierto con un error, otra pulsación tras 1,5 s, hasta 3. Un error de antes de pulsar ya no detiene el registro.
- La extensión pasa a la versión 1.1.0: hay que descargarla otra vez, descomprimirla en la misma carpeta y pulsar «Actualizar» en `chrome://extensions`.
- Pruebas: `worklogExtension.test.ts` pasa a 12 (la espera antes de guardar, el reintento que funciona, el que agota las 3 pulsaciones, el error previo y la ventana al frente). `./mvnw verify` en verde: 611 de backend (19 omitidas en Windows) y 536 de interfaz.

### Registro masivo (ADR-0040)

Pedido por el usuario durante el sprint, antes del commit.

- **Especificación:** RT-17 a RT-19, RT-25, RT-46 y RT-47 nuevos; cambian RT-11 (`batchId` y `cancelled`), RT-13, RT-15, RT-40 y RT-42 («En cola» y «Cancelado»).
- **Servidor:**
  - Migración `V002__batches.sql`: tabla `batch` y columna `entry.batch_id`.
  - `Entries.batch` lee el texto: líneas en blanco y con `#` ignoradas, fecha `d/mmm/aa` con el mes en español, errores con su número de línea, y nada se crea si hay alguno.
  - `createBatch` y `stop`.
  - `finishBatch` da la notificación única del lote; los registros de un lote no notifican uno a uno.
  - El texto tiene como mucho 20 000 caracteres, para que quepa en el estado de la mini app (P-14).
- **Interfaz:**
  - `BatchSection.tsx`: el texto en `useAppState`, los errores por línea, el último lote con su recuento y «Parar lote», que vuelve a pedir la lista antes de confirmar para contar los que siguen en cola.
  - `parts.tsx`: la tabla y la confirmación, compartidas con «Registrar».
- **Pruebas:** `./mvnw verify` en verde: 618 de backend (19 omitidas en Windows) y 540 de interfaz.
  - `WorklogAppTest` pasa a 28: el lote en orden, los errores por línea, los límites, de uno en uno con un error que no lo detiene, parar con uno en marcha, la notificación única y los desconocidos.
  - `worklogApp.test.tsx` pasa a 19.
- **Recorrido con la aplicación arrancada** (puerto 47912, datos aislados, extensión simulada con `curl`):
  - Un texto con `AT-01` dijo «Línea 2: «Ticket» debe ser una clave de Jira…» y no creó nada.
  - El texto bueno (comentario, línea en blanco, `#`) creó el lote 1 con 3 registros «En cola».
  - La extensión registró el primero y tomó el segundo. «Parar lote» contó 1 en cola; el segundo terminó con error y el tercero quedó «Cancelado · Lote parado».
  - Llegó una sola notificación, «Lote 1 terminado», con «1 registrados, 1 con error, 1 cancelados».

### Pendiente

- Que el usuario pruebe la versión 1.1.0 en su Jira y confirme que los registros se guardan a la primera o al reintento, y que la fecha queda bien.
- La copia del diálogo de las pruebas es inventada: si el usuario pasa el HTML real del diálogo, rehacerla con él.
- Probar en Ubuntu el build y la descarga del zip desde la ventana de la aplicación.
