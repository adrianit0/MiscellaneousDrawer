# Sprint 22: Métricas de flujo en «Tableros Jira»

## Objetivo

Ver cómo fluye el trabajo de cada tablero sin salir de «Tableros Jira»: cuánto tardan los tickets en terminarse desde que se crean y desde que se empiezan, cuántos se terminan cada semana, en qué columnas se quedan más tiempo y qué tickets en curso llevan demasiado (ADR-0041).

Es el segundo de los tres sprints que el usuario ordenó el 2026-11-24 (ADR-0031). Los avisos de cambios vienen en el sprint 23.

## Requisitos cubiertos

- Tableros Jira: JR-80 a JR-85 y JR-90 a JR-96 (nuevos); JR-14, JR-24, JR-30 y JR-33 (cambiados), con «Datos», «API» y «Fuera de alcance».
- Seguridad: S-15 (cambiado).

Documentos: [requisitos/jira.md](../requisitos/jira.md), [requisitos/seguridad.md](../requisitos/seguridad.md), [ADR-0041](../decisiones/ADR-0041-metricas-de-flujo-en-tableros-jira.md) y el «Resultado» del [sprint 21](sprint-21.md).

## Tareas

1. **Especificación.** ADR-0041, los requisitos nuevos y cambiados, CLAUDE.md y este sprint.
2. **Servidor (`apps/jira/`):**
   - `Board`: `start` en cada columna, con su validación (JR-14).
   - `IssueQuery`: el JQL de las métricas, con el mismo armado por proyecto que el del tablero (JR-80).
   - `Jira`: el `id` de cada ticket y la llamada a `changelog/bulkfetch` con sus páginas (JR-81).
   - `FlowHistory`: los tramos de cada ticket, sus entradas en columnas, `doneAt`, `startedAt`, `enteredAt` y los tiempos (JR-82, JR-83).
   - `JiraApp`: `GET /boards/{id}/metrics?weeks=`, con la respuesta de JR-84 y el registro de JR-85.
3. **Interfaz (`frontend/src/apps/jira/`):**
   - El editor: «Aquí empieza el trabajo» en cada columna salvo la final (JR-33).
   - La caché del tablero se generaliza para servir también a las métricas, por tablero y periodo (JR-96).
   - `metrics.ts`: la mediana, el percentil 85, las semanas, los tiempos por columna y el envejecimiento (JR-91 a JR-95).
   - La sección «Métricas» con sus cuatro bloques y sus barras en HTML y CSS (JR-30, JR-90 a JR-95).
4. **Pruebas:**
   - Backend: el periodo inválido; la columna de inicio en el tablero (una, no la final, y los tableros antiguos); el JQL con y sin columna de inicio; bulkfetch con páginas, con el tope y con fechas en las tres formas; la historia con reaperturas, estados sin columna, tickets que nunca pasan por una columna de trabajo y tickets sin cambios; el periodo; las épicas fuera; los errores; el registro sin datos de los tickets.
   - Interfaz: la mediana y el percentil 85, las semanas y sus límites, los tiempos por columna, el envejecimiento y su marca, el filtro guardado aplicado, la casilla del editor, los mensajes sin columna de inicio y la caché por periodo.
5. **Verificación.** `./mvnw verify` en verde y los criterios de aceptación recorridos con la aplicación arrancada, con datos aislados y un Jira simulado.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- En el editor se marca «Aquí empieza el trabajo» en una columna; marcar otra desmarca la primera, y la final no tiene casilla.
- «Métricas» muestra, del tablero elegido y con el periodo elegido, la entrega y el ciclo (mediana, percentil 85 y número de tickets), las barras de rendimiento por semana, la mediana de días en cada columna y la tabla de envejecimiento, con los tickets por encima del percentil 85 destacados.
- Cambiar el filtro guardado activo cambia las cifras sin consultar Jira; cambiar de periodo consulta una vez, y volver al periodo anterior no consulta.
- Un tablero sin columna de inicio muestra la entrega, el rendimiento y el tiempo en cada columna, y pide marcarla en «Ciclo» y en «Envejecimiento».
- Jira solo recibe `GET`, `POST /rest/api/3/search/jql` y `POST /rest/api/3/changelog/bulkfetch`. El registro dice «Métricas del tablero N consultadas: M tickets», sin datos de los tickets ni token.

## Resultado

Fecha: 2026-11-30. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows contra un Jira simulado. Sin commit. Falta comprobar bulkfetch con el Jira real del usuario.

### Hecho

- **Especificación.** ADR-0041; JR-80 a JR-85 y JR-90 a JR-96 nuevos; JR-14, JR-24, JR-30 y JR-33 cambiados, con «Datos», «API» y «Fuera de alcance»; S-15 y CLAUDE.md.
- **Servidor.**
  - `Board.Column.start`, con `startIndex()` y `workColumns()`.
  - `IssueQuery` arma con el mismo código el JQL del tablero y el de las métricas.
  - `Jira.statusChanges` pide bulkfetch por páginas, y `Jira.instant` entiende las tres formas de fecha.
  - `FlowHistory` rehace los tramos de cada ticket.
  - `GET /boards/{id}/metrics?weeks=`.
- **Interfaz.**
  - La casilla «Aquí empieza el trabajo» del editor.
  - `useBoardCache`, la caché de JR-46 generalizada por tablero y variante. Sirve al tablero y a las métricas.
  - `metrics.ts`: mediana, percentil 85, semanas, tiempos por columna y envejecimiento.
  - `MetricsView`, con barras en HTML y CSS.
  - `BoardTabs` y `FilterStrip` salen de `BoardView` para servir a las dos secciones.
- **Pruebas.** `JiraMetricsTest` (13) en el servidor y `jiraMetrics.test.tsx` (12) en la interfaz. Se ajustaron dos pruebas del editor, que ahora envían `start`.

### Verificación

- `./mvnw verify` en verde.
- **Recorrido con la aplicación arrancada**, con datos aislados y un Jira simulado en `http://127.0.0.1:8089`: un script fuera del repositorio con diez tickets inventados, una épica, una subtarea, una reapertura y un estado fuera de las columnas.
  - En el editor, la columna final no tiene casilla y solo quedó marcada «En curso».
  - «Métricas» dio, con 4 semanas, las cifras calculadas a mano: entrega con mediana de 10 días y p85 de 24 (5 tickets); ciclo con 9 y 19 (4 tickets); 0, 2, 0 y 3 terminados por semana; 5, 9 y 2 días en «Por hacer», «En curso» y «Sin columna»; y tres tickets en curso, con el de 20 días destacado. La épica no entró.
  - Pasar a 12 semanas consultó una vez; volver a 4 no consultó.
  - Jira recibió solo `GET`, `POST /rest/api/3/search/jql` y `POST /rest/api/3/changelog/bulkfetch`. El registro dice «Métricas del tablero 1 consultadas: 8 tickets», sin datos de los tickets ni token.

### Pendiente

- Con el Jira real: que bulkfetch responde con la cuenta del usuario, y en qué forma da `created`. El OpenAPI de Atlassian lo describe como fecha y hora, pero su ejemplo es un número; el servidor acepta las dos.
- El sprint 23: los avisos de cambios.
