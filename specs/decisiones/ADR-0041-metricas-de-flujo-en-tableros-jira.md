# ADR-0041: Métricas de flujo en «Tableros Jira»

- Estado: aceptada (2026-11-30, con las respuestas del usuario y la aprobación del plan del sprint 22)
- Requisitos: JR-80 a JR-85 y JR-90 a JR-96 (nuevos); cambian JR-14, JR-24, JR-30, JR-33, «Datos», «API» y «Fuera de alcance» de `requisitos/jira.md`, y S-15 de `requisitos/seguridad.md`
- No cambia la lista de destinos autorizados (principio 4): el historial se pide al mismo sitio de Jira, y la llamada nueva no cambia nada en él

## Contexto

En la lluvia de ideas del 2026-11-24 el usuario ordenó tres mejoras de «Tableros Jira»: el detalle del ticket (sprint 17, ADR-0031), las métricas de flujo y los avisos de cambios. Las métricas se fueron retrasando por otros sprints y llegan en el 22. La especificación solo las nombraba, así que se preguntó qué son.

Preguntas resueltas con el usuario (2026-11-30):

- **Qué métricas**: las cuatro propuestas. Tiempo de ciclo y de entrega, rendimiento (cerrados por semana), tiempo en cada columna y envejecimiento de lo que está en curso.
- **Dónde**: en una sección nueva, «Métricas». El tablero no cambia.
- **Cuándo empieza el trabajo**: cada tablero marca en el editor la columna en la que empieza.
- **Periodo**: a elegir entre 2, 4 y 12 semanas.
- **Tipos**: sin épicas, que duran meses y deforman los tiempos. Entran las subtareas.
- **Filtros**: se aplica el filtro guardado activo, el mismo de «Tableros» (JR-48).
- **Desglose**: ninguno; para mirar una parte, el filtro guardado.
- **Historial**: con `POST /rest/api/3/changelog/bulkfetch`, que trae el historial de hasta 1000 tickets de una vez.

## Decisión

Plan del sprint 22, aprobado por el usuario (2026-11-30):

- **Columna de inicio en el tablero (JR-14, JR-33).** Cada columna lleva `start`. Como mucho una lo tiene, y nunca la final. Va en la definición del tablero, así que no hay migración; un tablero guardado antes no tiene ninguna. Sin columna de inicio, el ciclo y el envejecimiento piden que se marque; la entrega, el rendimiento y el tiempo en cada columna se calculan igual.
- **Una ruta nueva, `GET /boards/<id>/metrics?weeks=<2|4|12>` (JR-80).** Pide a Jira los tickets que están en las columnas de trabajo (de la de inicio a la anterior a la final) y los de la columna final actualizados en el periodo, con el mismo JQL por proyecto que el tablero (JR-21). Después pide su historial de estados. Las épicas se quitan al recibirlas, por su `hierarchyLevel`.
- **El historial, con `changelog/bulkfetch` (JR-24, JR-81).** Es un `POST` de solo lectura, con el permiso «Browse projects», como la búsqueda. Se piden solo los cambios del campo `status` de los tickets por su identificador numérico, y se siguen sus páginas. La forma de la llamada sale del OpenAPI publicado por Atlassian (`swagger-v3.v3.json`): `issueIdsOrKeys` (1 a 1000), `fieldIds` (hasta 10), `maxResults` (hasta 10 000) y `nextPageToken`; la respuesta da `issueChangeLogs[].issueId` y `changeHistories[]` con `created` e `items[]` (`fieldId`, `from`, `to`), del cambio más antiguo al más reciente.
- **El servidor rehace la historia de cada ticket y la interfaz agrega (JR-82, JR-83).** De cada ticket, el servidor da su columna actual, cuándo empezó y cuándo terminó, cuándo entró en su columna actual y cuánto pasó en cada columna. La interfaz aplica el filtro guardado y calcula las cifras. Así, cambiar de filtro no consulta Jira (JR-48).
- **Definiciones (JR-83, JR-91 a JR-94).**
  - Un ticket termina cuando entra por última vez en la columna final. Si se reabre y se vuelve a cerrar, cuenta el último cierre.
  - Empieza la primera vez que entra en una columna de trabajo. Si nunca pasó por una, cuenta en la entrega pero no en el ciclo.
  - Entrega: de la creación al final. Ciclo: del inicio al final. Las dos con mediana y percentil 85, en días con un decimal.
  - Rendimiento: los tickets terminados en cada semana del periodo, contadas hacia atrás desde el momento de la consulta.
  - Tiempo en cada columna: la mediana de los días de los tickets terminados en el periodo que pasaron por ella. El tiempo en estados que no están en ninguna columna va a «Sin columna».
  - Envejecimiento: los tickets que están ahora en una columna de trabajo, del que empezó antes al que empezó después, con los días desde que empezó y los que lleva en su columna. Se destacan los que superan el percentil 85 del ciclo.
- **Gráficos sin dependencias (principio 2).** Barras con HTML y CSS, con los números escritos al lado: no hace falta leer el gráfico para tener el dato.
- **Caché en memoria por tablero y periodo (JR-95)**, como la del tablero (JR-46): se reutiliza el mismo mecanismo, que ya tiene dos usos.

## Alternativas descartadas

- **Un `GET /issue/<clave>/changelog` por ticket.** No cambiaba JR-24, pero con 12 semanas pueden ser cientos de llamadas y Jira limita (429). El usuario eligió bulkfetch.
- **`expand=changelog` en la búsqueda.** Jira solo da ahí los cambios más recientes de cada ticket, y los que faltan habría que pedirlos uno a uno.
- **Calcular las cifras en el servidor.** Obligaría a aplicar allí el filtro guardado, que hoy solo aplica la interfaz (JR-49), o a consultar Jira al cambiar de filtro.
- **Deducir la columna de inicio** (la segunda, o por la categoría de Jira). El usuario prefirió marcarla.
- **Desglose por proyecto o por asignado.** El filtro guardado ya permite mirar una parte.
- **Guardar el historial en disco.** Como los tickets (JR-46, ADR-0029), solo en memoria.

## Consecuencias

- **JR-24 cambia**: además de `GET` y la búsqueda, `POST /rest/api/3/changelog/bulkfetch`, que tampoco cambia nada en Jira. Cambia S-15 con él.
- **Una ruta nueva, `GET /boards/{id}/metrics`.** Sin migraciones: `start` va en la definición del tablero.
- **«Tableros Jira» pasa a tener cinco secciones (JR-30)**: «Tableros», «Métricas», «Configurar tableros», «Filtros» y «Conexión».
- **«Fuera de alcance» cambia**: el diagrama de flujo acumulado, los desgloses, los avisos (sprint 23), el historial de estados en el detalle y las métricas de las épicas.
- **Pendiente con el Jira real**: comprobar bulkfetch con la cuenta del usuario, en especial el formato de `created`. El OpenAPI lo describe como fecha y hora, pero su ejemplo es un número; el servidor acepta las dos formas.
