# ADR-0042: Avisos de cambios en «Tableros Jira»

- Estado: aceptada (2026-11-30, con las respuestas del usuario y la aprobación del plan del sprint 23)
- Requisitos: JR-100 a JR-107 y JR-110 (nuevos); cambian JR-14, JR-33, JR-75, «Datos» y «Fuera de alcance» de `requisitos/jira.md`, y S-15 de `requisitos/seguridad.md`
- Deja sin efecto, solo para los avisos, el «sin sondeo periódico» de ADR-0027
- No cambia la lista de destinos autorizados (principio 4) ni JR-24: los avisos usan las mismas llamadas de lectura al mismo sitio de Jira

## Contexto

En la lluvia de ideas del 2026-11-24 el usuario ordenó tres mejoras de «Tableros Jira»: el detalle del ticket (sprint 17, ADR-0031), las métricas de flujo (sprint 22, ADR-0041) y los avisos de cambios. Los avisos se fueron retrasando y llegan en el sprint 23. La especificación solo los nombraba, así que se preguntó qué son.

Preguntas resueltas con el usuario (2026-11-30):

- **Qué cambios**: los cuatro propuestos. Cambio de estado, comentario nuevo, ticket nuevo en el tablero y cambio de asignado.
- **De qué tickets**: de los tableros que el usuario marque, con una casilla por tablero en el editor.
- **Cómo**: con notificaciones del shell (P-21): la campana y, según los ajustes, la notificación de escritorio y el sonido. Sin marcas en las tarjetas.
- **Cuándo**: el servidor comprueba Jira cada 5 minutos mientras la aplicación está en marcha, aunque la mini app esté cerrada.

## Decisión

Plan del sprint 23, aprobado por el usuario (2026-11-30):

- **Casilla por tablero (JR-14, JR-33).** Cada tablero lleva `watchChanges`. Va en la definición del tablero, así que no hay migración; un tablero guardado antes no avisa.
- **Comprobación en el servidor cada 5 minutos (JR-100).** Un hilo propio de la mini app, que se para al apagar (P-10). La primera vuelta es poco después de arrancar. Sin la conexión completa, o sin tableros marcados, no contacta con Jira.
- **Las mismas llamadas de lectura (JR-24, JR-101).** De cada tablero marcado, los estados de sus proyectos y la misma búsqueda que el tablero (JR-20, JR-21), con el campo `creator` además. De los tickets que cambiaron, su historial de estado y de asignado con `changelog/bulkfetch` y sus últimos comentarios con `GET`. Y, una vez por conexión, `GET /myself` para saber el `accountId` del usuario.
- **Referencia en memoria (JR-102).** La primera vuelta de cada tablero solo toma la referencia: qué tickets muestra y su fecha de actualización. Lo mismo al arrancar, al marcar la casilla, al cambiar el tablero en el editor o al cambiar la conexión. No se guarda en disco (JR-46): lo que cambia con la aplicación apagada no se avisa.
- **Qué es un cambio (JR-103).** Lo ocurrido después de la vuelta anterior y hecho por otra persona: no se avisa de lo que hace el propio usuario.
  - **Ticket nuevo**: creado después de la vuelta anterior y en el tablero.
  - **Estado**: el último cambio de estado. Un ticket que entra en el tablero desde un estado sin columna se avisa así.
  - **Asignado**: el último cambio de asignado.
  - **Comentario nuevo**: quién lo escribió, sin su texto.
  - El momento de la vuelta anterior es, para un ticket que ya estaba, su fecha de actualización de entonces, que es la hora de Jira; y para uno que no estaba, la hora local de la vuelta anterior.
- **Una notificación por ticket y vuelta (JR-104).** El título lleva el cambio más importante (nuevo, estado, asignado, comentario) y el texto, el resumen del ticket y los demás cambios. Lleva a `/ticket/<clave>`, el detalle (JR-70). Un ticket en dos tableros marcados se avisa una vez.
- **Topes (JR-105).** Como mucho 10 notificaciones por vuelta: si hay más, la décima es «N cambios más en Jira» y lleva a «Tableros». Los comentarios se miran en 20 tickets por vuelta como mucho.
- **Errores (JR-106).** Se anotan en el registro con su código y se reintenta en la vuelta siguiente, sin perder la referencia. Tras 3 vueltas seguidas con error llega una sola notificación de error, que no se repite hasta que una vuelta salga bien.
- **El detalle se vuelve a consultar a los 5 minutos (JR-75).** La notificación lleva a `/ticket/<clave>`, y el detalle que estaba en memoria puede ser anterior al cambio. La subruta de una notificación no admite `?` (P-06, P-21), así que no puede llevar la fecha de actualización. Por eso, al abrir un ticket, si su detalle se consultó hace más de 5 minutos, se vuelve a consultar.
- **Intervalo para las pruebas manuales.** La propiedad de sistema `cajonsastre.jira.changesSeconds` cambia los 5 minutos, solo para recorrer los criterios de aceptación sin esperar. No es un ajuste de la interfaz.

## Alternativas descartadas

- **Comparar solo al consultar un tablero.** No gasta peticiones, pero solo avisa con la mini app abierta y mirando ese tablero. El usuario eligió el sondeo.
- **Marcar las tarjetas que cambiaron.** El usuario eligió solo las notificaciones.
- **Avisar solo de lo asignado al usuario, de los tickets que siga o de sus tareas de Gestask.** El usuario eligió los tableros marcados.
- **Guardar la referencia en disco** para avisar de lo cambiado con la aplicación apagada. JR-46 y ADR-0029 decidieron no guardar tickets, y al arrancar podrían llegar decenas de avisos viejos.
- **Deducir los cambios comparando dos consultas** sin pedir el historial. No dice quién hizo el cambio, así que avisaría de lo que hace el propio usuario.
- **Llevar la fecha de actualización en la subruta** (`/ticket/<clave>?updated=…`). P-06 y P-21 no admiten `?` en la subruta de una notificación.

## Consecuencias

- **Primer sondeo de la aplicación hacia fuera.** Mientras haya tableros marcados, «Tableros Jira» contacta con Jira cada 5 minutos sin que el usuario pulse nada. Cambia S-15.
- **Las notificaciones guardan la clave y el resumen de los tickets** en la base del shell (D-04), como hasta 50 notificaciones (P-22). No van al registro (S-21).
- **Sin rutas nuevas ni migraciones.** `watchChanges` va en la definición del tablero.
- **«Fuera de alcance» cambia**: sale «Sondeo periódico, notificaciones»; quedan fuera los avisos de otros cambios (prioridad, resumen, descripción, adjuntos, enlaces), los de tickets que salen del tablero, el texto del comentario en el aviso, las marcas en las tarjetas y elegir el intervalo en la interfaz.
- **Pendiente con el Jira real**: que bulkfetch da `author.accountId` en cada cambio y que la búsqueda da `creator`.
