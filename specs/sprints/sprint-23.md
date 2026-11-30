# Sprint 23: Avisos de cambios en «Tableros Jira»

## Objetivo

Enterarse de lo que cambia en los tickets sin tener abierto «Tableros Jira»: cada 5 minutos, el servidor comprueba los tableros marcados y avisa con una notificación del shell de los tickets nuevos, los cambios de estado y de asignado y los comentarios nuevos que hicieron otras personas. La notificación abre el detalle del ticket (ADR-0042).

Es el último de los tres sprints que el usuario ordenó el 2026-11-24 (ADR-0031).

## Requisitos cubiertos

- Tableros Jira: JR-100 a JR-107 y JR-110 (nuevos); JR-14, JR-33 y JR-75 (cambiados), con «Datos» y «Fuera de alcance».
- Seguridad: S-15 (cambiado).

Documentos: [requisitos/jira.md](../requisitos/jira.md), [requisitos/seguridad.md](../requisitos/seguridad.md), [ADR-0042](../decisiones/ADR-0042-avisos-de-cambios-en-tableros-jira.md) y el «Resultado» del [sprint 22](sprint-22.md).

## Tareas

1. **Especificación.** ADR-0042, los requisitos nuevos y cambiados, CLAUDE.md y este sprint.
2. **Servidor (`apps/jira/`):**
   - `Board`: `watchChanges`, con su validación (JR-14).
   - `Jira`: el `accountId` de `/myself`, `creator` en la búsqueda, el historial de varios campos con su autor y los últimos comentarios de un ticket (JR-101).
   - `ChangeWatcher`: la referencia de cada tablero, los cambios de cada ticket, las notificaciones con sus topes y los errores (JR-102 a JR-107).
   - `JiraApp`: el hilo que lanza cada vuelta y se para al apagar (JR-100).
3. **Interfaz (`frontend/src/apps/jira/`):**
   - El editor: la casilla «Avisar de cambios» con su explicación (JR-110).
   - El detalle: se vuelve a consultar si se consultó hace más de 5 minutos (JR-75).
4. **Pruebas:**
   - Backend: la casilla en el tablero; la referencia sin avisos y cuándo se vuelve a tomar; cada tipo de cambio; los del usuario fuera; el título y el texto, y sus cortes; un ticket en dos tableros; los topes; los errores y su notificación; el registro sin datos de los tickets; las llamadas a Jira.
   - Interfaz: la casilla del editor y la nueva consulta del detalle.
5. **Verificación.** `./mvnw verify` en verde y los criterios de aceptación recorridos con la aplicación arrancada, con datos aislados, un Jira simulado y `cajonsastre.jira.changesSeconds` corto.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- En el editor, «Avisar de cambios» se marca, se guarda y se ve al volver a editar el tablero.
- Con un tablero marcado, la primera vuelta no avisa. Después, crear un ticket, cambiarle el estado o el asignado o comentarlo desde otra cuenta trae una notificación en la campana, y pulsarla abre su detalle con los datos nuevos.
- Lo que hace la cuenta del usuario no se avisa.
- Con más de 10 tickets cambiados en una vuelta llegan 9 avisos y «N cambios más en Jira».
- Sin contacto con Jira, tras tres vueltas llega una notificación de error, y solo una.
- Jira solo recibe `GET`, `POST /rest/api/3/search/jql` y `POST /rest/api/3/changelog/bulkfetch`. El registro dice «Cambios de Jira comprobados: N tableros, M avisos», sin datos de los tickets ni token.

## Resultado

Fecha: 2026-11-30. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows contra un Jira simulado. Sin commit. Falta comprobarlo con el Jira real del usuario.

### Hecho

- **Especificación.** ADR-0042; JR-100 a JR-107 y JR-110 nuevos; JR-14, JR-33 y JR-75 cambiados, con «Datos» y «Fuera de alcance»; S-15 y CLAUDE.md.
- **Servidor.**
  - `Board.watchChanges`. La validación de las opciones del tablero pasa a `Board.flag`, que ya tiene dos usos.
  - `Jira.accountId`, la búsqueda con campos extra (`creator`) y `Jira.changes`, que da el historial de varios campos con su autor. `statusChanges`, el de las métricas, se apoya en él.
  - `Jira.latestComments`.
  - `ChangeWatcher`, con `check()` (una vuelta) y `run()` (la del hilo, que no deja escapar nada).
  - `JiraApp`: el hilo `jira-changes`, que se para en `stop()`, y `JiraApp.search`, que comparten el tablero y los avisos.
- **Interfaz.**
  - La casilla «Avisar de cambios» del editor.
  - `DetailCache.stale`: al abrir un ticket consultado hace más de 5 minutos, `IssuePanel` lo vuelve a consultar.
- **Pruebas.** `JiraChangesTest` (17) en el servidor; en la interfaz, una de la casilla en `jiraApp.test.tsx` y una de JR-75 en `jiraDetail.test.tsx`. Se ajustaron dos pruebas del editor, que ahora envían `watchChanges`. Las del detalle fijan `Date.now`, porque sus datos son de una fecha fija.

### Verificación

- `./mvnw verify` en verde: 648 pruebas del servidor (19 omitidas, las de solo Linux) y 554 de la interfaz.
- **Recorrido con la aplicación arrancada**, con datos aislados, `-Dcajonsastre.jira.changesSeconds=20` y un Jira simulado en `http://127.0.0.1:8089`: un script fuera del repositorio, con tickets inventados y rutas para cambiarlos como otra persona o como el usuario.
  - En el editor, «Avisar de cambios» se marcó, se guardó y se vio marcada al volver a editar el tablero.
  - La primera vuelta no avisó.
  - Hubo cuatro cambios de otra persona (un estado, un comentario, una asignación al usuario y un ticket nuevo) y dos del usuario. En la vuelta siguiente llegaron cuatro notificaciones: «PA-1 pasó a En curso», «Comentario de Ana Inventada en PA-2», «PA-3 se te asignó» y «Nuevo en Equipo: PA-50», cada una con el resumen del ticket. Los dos cambios del usuario no se avisaron.
  - Pulsar la de PA-1 abrió «Tableros» con su detalle en `/ticket/PA-1`, ya en «En curso».
  - Con 12 tickets nuevos en una vuelta llegaron 9 avisos y «3 cambios más en Jira».
  - Con el Jira simulado parado, las cinco vueltas siguientes fallaron. Llegó una sola notificación de error, «No se pueden comprobar los cambios de Jira», con «No hay contacto con Jira».
  - Jira recibió solo `GET`, `POST /rest/api/3/search/jql` y `POST /rest/api/3/changelog/bulkfetch`, y `/myself` una sola vez.
  - El registro dice «Cambios de Jira comprobados: 1 tableros, N avisos» y «No se pudieron comprobar los cambios de Jira: jira_unreachable». No tiene claves, resúmenes, sitio ni token.
  - `--stop` apagó la aplicación con el hilo de avisos en marcha.

### Pendiente

- Con el Jira real: que bulkfetch da `author.accountId` en cada cambio y `toString` en los de estado y asignado, y que la búsqueda da `creator`.
- La nueva consulta del detalle a los 5 minutos solo se probó con las pruebas: en el recorrido no se esperaron 5 minutos.
