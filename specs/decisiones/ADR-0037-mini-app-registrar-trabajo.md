# ADR-0037: Mini app «Registrar trabajo» con una extensión de Chrome

- Estado: aceptada (2026-11-29, con las respuestas y la aprobación del plan del usuario, sprint 21)
- Requisitos: RT-01 a RT-45 (nuevos), JR-55 (nuevo), S-15, P-02 (icono nuevo `clock`), constitución (principio 4)
- Modifica: constitución (principio 4), que autoriza a registrar trabajo en el sitio de Jira Cloud a través del Chrome del usuario; S-15; ADR-0027, cuyo «solo lectura» sigue valiendo para «Tableros Jira». Depende de ADR-0038

## Contexto

El usuario registra a mano el tiempo de sus tickets en Jira Cloud: abre el ticket en Chrome, pulsa «⋯» arriba a la derecha y «Log work», y el diálogo pide «Time spent» (`1h 30m`), «Date» (un día, sin hora), «Comment» y la casilla «Adjust remaining automatically», que tiene que estar marcada. Pidió una mini app que lo haga por él.

## Decisión

Respuestas del usuario (2026-11-29):

1. **Automatizar el diálogo de Jira en Chrome**, en lugar de la API REST de worklogs con el token de «Tableros Jira».
2. **Una mini app nueva**, no una sección de «Tableros Jira».
3. **Una extensión en su Chrome habitual.** Desde Chrome 136, Chrome no admite el control remoto (`--remote-debugging-port`) sobre el perfil por defecto; un perfil propio obligaba a iniciar sesión aparte.
4. **El ticket se elige de dos formas**: escribiendo la clave en la mini app o con «Registrar trabajo» en el detalle de un ticket de «Tableros Jira» (JR-55), que abre la mini app con la clave puesta (P-33).
5. **La mini app guarda sola**: la extensión pulsa «Save» sin esperar al usuario.
6. **El tiempo lo escribe el usuario**, sin relación con las horas de «Gestask», y la hora la pone el diálogo de Jira. «Gestask» no cambia.
7. **El encargo llega a la extensión por el servidor**: la extensión pregunta a Cajón de sastre por los registros pendientes y le devuelve el resultado, así la mini app sabe si se registró.
8. **La extensión pulsa los botones** de la página, en lugar de hacer desde ella la misma llamada que el diálogo.
9. **El comentario es opcional.**
10. **La extensión va dentro de la aplicación** y se descarga desde la mini app.
11. **Sprint 21.** Las métricas de flujo y los avisos de cambios de «Tableros Jira» pasan a los sprints 22 y 23.

Diseño, presentado con el plan del sprint 21 y aprobado por el usuario (2026-11-29):

- **Identidad**: `worklog`, «Registrar trabajo», «Registra en Jira Cloud el tiempo de un ticket a través de tu Chrome», icono nuevo `clock`, color `cyan` (el de «Tableros Jira») y categoría `productivity`.
- **La configuración es solo el sitio** y la clave de la extensión. La mini app no tiene token: manda la sesión de Jira del Chrome del usuario.
- **Los registros son datos del usuario** y van en la base de la mini app, con sus estados, para que la lista diga qué pasó con cada uno.
- **Nunca se reintenta solo.** Registrar trabajo no es idempotente: un reintento podría duplicarlo en Jira. Si la extensión no responde en 120 s, el registro queda «desconocido» y el usuario decide si vuelve a intentarlo, con confirmación.
- **La extensión pregunta, el servidor no la llama.** Chrome no deja que un programa llame a una extensión, y la ventana de Cajón de sastre usa otro perfil de Chrome (C-08), así que no la ve. La extensión espera hasta 25 s cada pregunta y repite con `chrome.alarms`, porque el service worker de Manifest V3 se duerme.
- **La clave viaja dentro del zip.** El zip se arma en cada descarga y lleva un `config.json` con la dirección del servidor y la clave: no hay que copiar ningún código. Si el zip se comparte, «Generar otra clave» anula el anterior.
- **Un identificador fijo para la extensión.** El manifiesto lleva una clave pública fija, así que el identificador es siempre el mismo y el servidor puede exigir su origen (ADR-0038). La clave privada no se guarda en ningún sitio: una extensión descomprimida no la necesita.
- **Pestaña en segundo plano y cerrada al terminar**, para no quitarle al usuario lo que está mirando. Cambiado por ADR-0039: la pestaña se abre en primer plano.
- **Los selectores salen de la página real.** Los nombres y la estructura del diálogo dependen del idioma del usuario y de cómo los cambie Atlassian: se toman una vez de la página de un ticket del sitio con el diálogo abierto, solo leyendo, y van en una tabla del script.

## Alternativas descartadas

- **La API REST de worklogs** (`POST /rest/api/3/issue/<clave>/worklog?adjustEstimate=auto`) con el token. Más robusta y sin extensión, pero el usuario prefirió el diálogo de Jira en su Chrome.
- **La misma llamada hecha desde la página por la extensión**, con la sesión del usuario. No depende del aspecto de la página; el usuario prefirió los botones.
- **Un perfil de Chrome propio controlado con CDP.** Sin extensión, pero con otra sesión de Jira que iniciar y mantener.
- **Abrir Jira con los datos en la URL** para que la extensión los lea. Sin cambiar el servidor, pero la mini app no sabría el resultado y cualquier enlace podría registrar trabajo sin una firma.
- **Dentro de «Tableros Jira».** El usuario quiso una mini app aparte.
- **Que la mini app use la conexión de «Tableros Jira».** Las mini apps no comparten datos (P-18), y con Chrome no hace falta el token.

## Consecuencias

- **El sitio de Jira Cloud recibe datos del usuario**: la clave, el tiempo, la fecha y el comentario de cada registro, desde su Chrome y con su sesión. La aplicación no se conecta a Jira; solo la extensión, en el Chrome del usuario. Es la primera vez que algo de Cajón de sastre escribe en Jira, y solo registros de trabajo.
- **Es frágil frente a los cambios de Atlassian.** Si cambia la página del ticket o el diálogo, la extensión no encuentra un elemento y el registro falla con un mensaje claro; nunca pulsa «Save» si no ha rellenado el diálogo. Arreglarlo es actualizar la tabla de selectores y descargar otra vez la extensión.
- **Instalación a mano.** Sin la Chrome Web Store, se carga descomprimida con el modo de desarrollador, y cada versión nueva se descomprime en la misma carpeta y se recarga. Un Chrome gestionado por la empresa puede impedirlo con una política.
- **El zip lleva un secreto.** Quien tenga la carpeta de la extensión puede pedir registros pendientes y dar resultados, pero solo desde la propia máquina, porque el servidor escucha en 127.0.0.1 (S-10).
- **Las pruebas no contactan con Jira**: el servidor se prueba con su API, y el script de la página con una copia del diálogo.
