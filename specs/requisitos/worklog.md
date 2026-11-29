# Requisitos de «Registrar trabajo»

La mini app «Registrar trabajo» (`worklog`) registra en Jira Cloud el tiempo dedicado a un ticket. No llama a la API de Jira: deja el registro como encargo, y una extensión propia instalada en el Chrome habitual del usuario abre el ticket con su sesión de Jira, pulsa «⋯» → «Log work», rellena el diálogo y lo guarda. Las decisiones están en [ADR-0037](../decisiones/ADR-0037-mini-app-registrar-trabajo.md) y, para la pestaña visible y la espera antes de guardar, en [ADR-0039](../decisiones/ADR-0039-pestana-visible-y-reintento-al-guardar.md); el registro masivo, en [ADR-0040](../decisiones/ADR-0040-registro-masivo.md); y las rutas para la extensión, en [ADR-0038](../decisiones/ADR-0038-rutas-para-un-cliente-externo.md).

El sitio se escribe en la mini app: no está en el código ni en el repositorio (S-30, S-32). Los ejemplos usan marcadores. Prefijo de requisitos: **RT**.

Términos:

- **Sitio**: la URL de Jira Cloud de la empresa, `https://<sitio>.atlassian.net`.
- **Registro**: lo que el usuario pide registrar en un ticket: la clave, el tiempo, la fecha y un comentario opcional.
- **Extensión**: la extensión de Chrome de la mini app (RT-30). Se descarga desde la propia mini app (RT-24).
- **Lote**: los registros que se crean a la vez desde un texto con una línea por registro (RT-17). Se registran en su orden, de uno en uno.
- **Clave de la extensión**: el secreto que la mini app genera y mete en la extensión al descargarla, con el que la extensión se identifica ante el servidor (RT-03, P-34).

## Conexión

| ID | Requisito |
|---|---|
| RT-01 | La configuración se guarda en `<config>/apps/worklog/config.json` (P-09), con permisos 600 (S-20) y sustituyendo el fichero de golpe. Tiene el sitio (`siteUrl`), con el formato de JR-02 («Sitio»), y la clave de la extensión (`extensionKey`): 32 bytes aleatorios de `SecureRandom` en Base64 URL sin relleno (43 caracteres). Si el fichero no existe, no se puede leer o no cumple esto, se parte de un sitio vacío y una clave nueva, que se guarda en el acto, sin registrar el contenido del fichero (S-21). |
| RT-02 | `GET /config` devuelve `siteUrl` y `missing` (`["siteUrl"]` mientras el sitio esté vacío), nunca la clave. `PUT /config` con `{"siteUrl": …}` valida el formato (la barra final se quita; vacío o `null` lo borra) y responde lo mismo que `GET`; un sitio incorrecto responde 400 `invalid_config` con `details.field`. Guardar no contacta con Jira y no cambia la clave. |
| RT-03 | `POST /extension/key` genera otra clave y la guarda. Desde ese momento la extensión con la anterior deja de recibir registros (P-34): hay que descargarla otra vez (RT-24) y recargarla en Chrome. Responde 204. |

## Registros

| ID | Requisito |
|---|---|
| RT-10 | `POST /entries` crea un registro con `{"ticket", "timeSpent", "date", "comment"}`. La clave del ticket se pasa a mayúsculas, sin los espacios de los extremos, y cumple JR-63. El tiempo, sin los espacios de los extremos, es una o más partes de `w`, `d`, `h` y `m`, en ese orden y sin repetir, cada una un número de 1 a 3 cifras sin ceros a la izquierda seguido de su letra, separadas o no por espacios, y no todas cero; se guarda con las partes separadas por un espacio (`1h30m` → `1h 30m`). La fecha es un día que existe, en `AAAA-MM-DD`, no posterior a hoy ni anterior a 365 días (fecha local). El comentario es opcional, hasta 2000 caracteres sin los espacios de los extremos; vacío es `null`. Un valor incorrecto responde 400 `invalid_entry` con `details.field`. Sin sitio responde 409 `not_configured` con `details.missing`. Responde 201 con el registro en estado `pending`. |
| RT-11 | Un registro tiene su identificador (`id`), su lote (`batchId`, o `null` si se creó suelto), `ticket`, `timeSpent`, `date`, `comment`, estado (`status`), mensaje (`message`: el motivo del error o del estado desconocido, o `null`), y las fechas de creación (`createdAt`) y de cambio (`updatedAt`). Los estados son `pending` (espera a la extensión), `running` (la extensión lo está registrando), `done` (Jira lo guardó), `failed` (no se registró) `unknown` (no se sabe si se registró) y `cancelled` (su lote se paró antes de llegar a él, RT-18). `GET /entries` devuelve los 100 más recientes, del más nuevo al más antiguo. |
| RT-12 | `DELETE /entries/<id>` cancela un registro `pending`: lo borra y responde 204. En otro estado responde 409 `entry_not_pending`, y si no existe, 404 `not_found`. |
| RT-13 | `POST /entries/<id>/retry` vuelve a dejar en `pending`, sin mensaje, un registro `failed` o `unknown`, y responde el registro. Un registro `cancelled` no se vuelve a intentar: se vuelve a crear. En otro estado responde 409 `entry_not_retryable`, y si no existe, 404 `not_found`. |
| RT-14 | La mini app nunca vuelve a intentar un registro por sí sola, para no registrar dos veces el mismo trabajo en Jira. Un registro `running` que lleva 120 s sin resultado pasa a `unknown` con «La extensión no respondió: comprueba en Jira si se registró». Se comprueba en cada llamada a la mini app, sin hilos propios. |
| RT-15 | Al pasar a `done`, la mini app notifica «Trabajo registrado en <clave>», con «<tiempo> el <DD/MM/AAAA>», de tipo `success` (P-21). Al pasar a `failed` o a `unknown`, «No se pudo registrar el trabajo en <clave>» o «No se sabe si se registró el trabajo en <clave>», con el mensaje, de tipo `error`. Las notificaciones no llevan el comentario. Los registros de un lote no notifican uno a uno: notifica el lote al terminar (RT-19). |
| RT-16 | En el registro del shell solo quedan el número de cada registro y sus cambios de estado; ni la clave del ticket, ni el tiempo, ni el comentario, ni el sitio, ni la clave de la extensión (S-21). |

## Lotes

| ID | Requisito |
|---|---|
| RT-17 | `POST /batches` con `{"text": <hasta 20 000 caracteres>}` crea un lote. Cada línea, sin los espacios de los extremos, se ignora si está vacía o empieza por `#`; las demás son `<ticket> <tiempo> <fecha> [<comentario>]`, separados por espacios: la clave, el tiempo (una o más partes, como `2h 30m`), la fecha como `<día>/<mes>/<año>`, con el día de 1 o 2 cifras, el mes abreviado en español sin distinguir mayúsculas (`ene`, `feb`, `mar`, `abr`, `may`, `jun`, `jul`, `ago`, `sep`, `oct`, `nov`, `dic`) y el año con 2 cifras (`26` es 2026), y el comentario, que es el resto de la línea y es opcional. Cada valor cumple RT-10. Si alguna línea no cumple esto, responde 400 `invalid_batch` con `details.lines`: cada línea con error, por su número en el texto (`line`, desde 1) y su motivo (`message`), y no crea nada. Sin ninguna línea que registrar, o con más de 100, también responde 400 `invalid_batch`. Sin sitio responde 409 `not_configured`. Si todo vale, crea los registros en el orden del texto, en estado `pending` y con el número del lote, y responde 201 con `{"batchId", "entries"}`. |
| RT-18 | `POST /batches/<id>/stop` para un lote: sus registros `pending` pasan a `cancelled`, con «Lote parado» como mensaje. El que está `running` sigue hasta su resultado (RT-22). Responde `{"cancelled": <cuántos>}`, y 404 `not_found` si el lote no existe. Parar un lote ya terminado no cambia nada. |
| RT-19 | Un lote termina cuando ninguno de sus registros está `pending` ni `running`. Entonces notifica una vez «Lote <id> terminado», con los números de «registrados», «con error», «desconocidos» y «cancelados» que no son cero, separados por comas (por ejemplo «28 registrados, 2 con error»), de tipo `success` si todos se registraron y `error` si no. El paso a desconocido (RT-14) y el resultado tardío (RT-22) cuentan igual. |
| RT-25 | Los registros se toman de uno en uno y en el orden en que se crearon, también los de un lote (RT-21): mientras uno está `running` los demás esperan `pending`, y uno que acaba `failed` o `unknown` no detiene a los siguientes. |

## Extensión: rutas

| ID | Requisito |
|---|---|
| RT-20 | La mini app declara la extensión como su cliente externo (P-34), con el origen `chrome-extension://koiljnngnckpcbigmbobbfcooicfhaon`, que sale de la clave pública fija de su manifiesto (RT-30), y la clave de RT-01 como cabecera `X-CajonSastre-Key`. Sus rutas son las de RT-21 y RT-22. |
| RT-21 | `GET /external/next` da a la extensión el siguiente registro. Si hay uno `running`, o no hay sitio, responde `{"entry": null}`. Si no, toma el `pending` más antiguo, lo pasa a `running` y responde `{"entry": {"id", "ticket", "timeSpent", "date", "comment", "url"}}`, con `url` igual a `<sitio>/browse/<clave>`. Si no hay ninguno, espera hasta 25 s a que llegue uno antes de responder `{"entry": null}`. Cada llamada apunta la hora en la memoria del servidor (RT-23). |
| RT-22 | `POST /external/entries/<id>/result` con `{"ok": true}` o `{"ok": false, "message": <1 a 300 caracteres>}` pasa el registro a `done` o a `failed` con ese mensaje, y responde 204. Vale para un registro `running` y también para uno `unknown`, porque el resultado tardío dice lo que pasó de verdad. En otro estado responde 409 `entry_not_running`; si no existe, 404 `not_found`; y un cuerpo que no cumple esto, 400 `invalid_result`. |
| RT-23 | `GET /extension/status` responde `{"lastSeen": <fecha o null>, "connected": <true si la extensión llamó en los últimos 60 s>}`. Es una ruta de la interfaz, con el token del shell. |
| RT-24 | `GET /extension/package` responde `{"filename": "cajonsastre-registrar-trabajo.zip", "content": <el zip en Base64>}`. El zip se arma en cada descarga con los ficheros de la extensión, que van en los recursos de la aplicación (`apps/worklog/extension/`), y un `config.json` con `{"server": "http://127.0.0.1:<puerto>", "key": <la clave actual>}`. El puerto es el del servidor que responde. No necesita sitio. |

## Extensión: comportamiento

| ID | Requisito |
|---|---|
| RT-30 | La extensión es de Manifest V3 y se llama «Cajón de sastre · Registrar trabajo». Su manifiesto lleva una clave pública fija (`key`), así que su identificador es siempre el de RT-20. Pide solo los permisos `alarms` y `scripting`, y acceso a `https://*.atlassian.net/*` y a `http://127.0.0.1/*`. No carga código de fuera y no tiene página de opciones: el servidor y la clave salen de su `config.json` (RT-24). |
| RT-31 | Su service worker pide `GET /external/next` con la cabecera de su clave al arrancar, cada 30 s con `chrome.alarms` y justo después de terminar un registro, y nunca dos a la vez. Un fallo de red o una respuesta que no es 200 se ignora hasta la siguiente vez. |
| RT-32 | Con un registro, comprueba que su `url` es `https://<sitio>.atlassian.net/browse/<clave>` y abre con ella una pestaña en primer plano y trae su ventana al frente, para que el usuario vea lo que se hace (ADR-0039). Cuando termina de cargar (60 s como mucho), si la pestaña no está en el mismo host (Jira la llevó a iniciar sesión), el resultado es `failed` con «Inicia sesión en Jira en tu Chrome y vuelve a intentarlo». Si sí lo está, ejecuta en ella el script de RT-33 y envía su resultado (RT-22). La pestaña se cierra siempre al terminar. Si todo el registro tarda más de 90 s, el resultado es `failed` con «Jira no respondió a tiempo». |
| RT-33 | El script de la página espera a que aparezca cada elemento, 20 s como mucho: pulsa «⋯» (las acciones del ticket) y «Log work»; en el diálogo escribe el tiempo en «Time spent», la fecha en «Date» con el formato que espera el campo y el comentario en «Comment», cada uno seguido de su salida del campo y de una pausa de 300 ms, y deja marcada «Adjust remaining automatically». Espera después 1 s, para que Jira termine de validar, y pulsa «Save». Si 1 s después de pulsar el diálogo sigue abierto y muestra un error, como «Unable to save worklog. Correct the validation errors before saving», Jira no ha guardado nada: espera 1,5 s y vuelve a pulsar «Save», hasta 3 pulsaciones en total (ADR-0039). El resultado es `done` si el diálogo se cierra, y `failed` con el texto del último error de Jira (hasta 300 caracteres), con «Jira no cerró el diálogo después de guardar» o con «No se encontró <elemento> en la página de Jira» si no aparece un elemento. Fuera del diálogo abierto no se repite nada (RT-14). Los selectores y textos de cada elemento están en una tabla del script, tomada de la página real del sitio. |

## Interfaz

| ID | Requisito |
|---|---|
| RT-40 | La mini app tiene cuatro secciones: «Registrar», «Registro masivo», «Extensión» y «Conexión». Mientras falte el sitio abre en «Conexión» y lo dice. |
| RT-41 | «Registrar» tiene un formulario con «Ticket», «Tiempo» (con el ejemplo `1h 30m`), «Fecha» (hoy al abrir, sin pasar de hoy) y «Comentario» (opcional), y «Registrar». Un error de RT-10 se muestra junto a su campo. Al crear el registro avisa «Enviado a la extensión» y vacía el formulario salvo la fecha. Si la extensión no está conectada (RT-23), encima del formulario dice «La extensión no está conectada: el trabajo se registrará cuando se conecte», con un enlace a «Extensión». |
| RT-42 | Debajo, la lista de RT-11 con el ticket (enlazado a `<sitio>/browse/<clave>`, C-16), el tiempo, la fecha (`DD/MM/AAAA`), el comentario y el estado: «En cola», «Registrando», «Registrado», «Error», «Desconocido» o «Cancelado», con su mensaje. «Cancelar» en los pendientes (RT-12) y «Volver a intentar» en los fallidos y desconocidos (RT-13); en un desconocido pide antes confirmación, porque puede que ya esté en Jira. Mientras haya alguno `pending` o `running` y la mini app esté visible, la lista y el estado de la extensión se piden cada 3 s. |
| RT-43 | Abrir la mini app en `/new?ticket=<clave>` (P-33, C-17) muestra «Registrar» con esa clave en «Ticket» y el foco en «Tiempo»; después la subruta pasa a vacía sin dejar la de entrada en el historial. No crea nada: el usuario pulsa «Registrar». |
| RT-46 | «Registro masivo» tiene un cuadro de texto con el formato de RT-17 y un ejemplo, y «Registrar lote». Lo escrito se recuerda al cambiar de sección o de mini app (`useAppState`). Si el servidor responde `invalid_batch`, lista cada error como «Línea <n>: <motivo>» y deja el texto como estaba. Si crea el lote, avisa «Lote <id> en cola: <n> registros» y vacía el cuadro. |
| RT-47 | Debajo, el último lote creado en esta sección (recordado con `useAppState`): cada registro con su ticket, su tiempo, su fecha, su comentario y su estado como en RT-42, y el recuento de cada estado. Mientras tenga alguno `pending` muestra «Parar lote», que pide confirmación con cuántos se cancelarán y después llama a RT-18. Se actualiza como la lista de RT-42. |
| RT-44 | «Extensión» dice si está conectada, desde cuándo no lo está, o que nunca se ha conectado (RT-23), y tiene «Descargar extensión» (RT-24), que guarda el zip con su nombre. Explica cómo instalarla: descomprimir el zip en una carpeta que no se vaya a borrar, abrir `chrome://extensions`, activar «Modo de desarrollador», pulsar «Cargar descomprimida» y elegir la carpeta; y para una versión nueva, descomprimir en la misma carpeta y pulsar «Actualizar» en `chrome://extensions`. Avisa de que el zip lleva la clave y no se debe compartir. «Generar otra clave» (RT-03) pide confirmación y después pide descargar la extensión otra vez. |
| RT-45 | «Conexión» tiene el sitio, «Guardar» y una explicación: es el mismo sitio que en «Tableros Jira»; la mini app no usa el token, sino la sesión de Jira del Chrome habitual. |

## Datos

La base de la mini app (`<datos>/apps/worklog/data.db`, P-08) tiene una tabla:

- `batch`: identificador, fecha de creación y si ya se notificó su final (RT-19). Migración `db/apps/worklog/V002__batches.sql`.
- `entry`: identificador, lote (o nada), ticket, tiempo, fecha, comentario, estado, mensaje, el momento en que pasó a `running` y las fechas de creación y de cambio. Migración `db/apps/worklog/V001__initial.sql`.

La configuración no va en la base sino en su fichero privado (RT-01). La hora de la última llamada de la extensión solo está en la memoria del servidor (RT-23).

## API

Todas las rutas cuelgan de `/api/apps/worklog` (P-06) y siguen A-01 a A-03. Las de `/external/…` son de la extensión (P-34); las demás, de la interfaz, con el token del shell (S-12).

| Método | Ruta | Descripción |
|---|---|---|
| GET | /config | El sitio y `missing` (RT-02) |
| PUT | /config | Guarda el sitio. 400 `invalid_config` |
| POST | /extension/key | Genera otra clave (RT-03). 204 |
| GET | /extension/status | Si la extensión está conectada (RT-23) |
| GET | /extension/package | El zip de la extensión en Base64 (RT-24) |
| GET | /entries | Los 100 registros más recientes (RT-11) |
| POST | /entries | Crea un registro. 201; 400 `invalid_entry`, 409 `not_configured` (RT-10) |
| DELETE | /entries/{id} | Cancela un registro pendiente. 204; 404, 409 `entry_not_pending` (RT-12) |
| POST | /entries/{id}/retry | Vuelve a dejar pendiente un registro fallido o desconocido. 404, 409 `entry_not_retryable` (RT-13) |
| POST | /batches | Crea un lote desde el texto. 201; 400 `invalid_batch`, 409 `not_configured` (RT-17) |
| POST | /batches/{id}/stop | Para un lote: sus pendientes pasan a cancelados (RT-18). 404 |
| GET | /external/next | El siguiente registro para la extensión (RT-21) |
| POST | /external/entries/{id}/result | El resultado de la extensión. 204; 400 `invalid_result`, 404, 409 `entry_not_running` (RT-22) |

## Fuera de alcance

- Llamar a la API REST de worklogs de Jira con el token: el usuario eligió pulsar los botones de la página (ADR-0037).
- Editar, borrar o listar los registros de trabajo que ya están en Jira, y elegir la hora del registro o cambiar a mano el tiempo restante.
- Registrar en varios tickets a la vez y reintentar sin que lo pida el usuario.
- Tomar las horas o la fecha de «Gestask» (ADR-0037), y aceptar en un lote una hora después de la fecha, como «08:00 AM» (ADR-0040).
- Parar el registro que está en marcha, reanudar un lote parado y volver a intentar un registro cancelado (ADR-0040).
- Publicar la extensión en la Chrome Web Store, instalarla sin el modo de desarrollador y actualizarla sola.
- Otros navegadores.
