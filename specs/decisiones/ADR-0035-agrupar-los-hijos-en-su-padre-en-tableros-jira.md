# ADR-0035: Agrupar los hijos en su padre en «Tableros Jira»

- Estado: aceptada (2026-11-28, con las respuestas y la aprobación del plan del usuario, sprint 19)
- Requisitos: JR-39 (nuevo); cambian JR-14, JR-20, JR-21, JR-33, JR-41, JR-43 y «Fuera de alcance» de `requisitos/jira.md`
- No cambia la lista de destinos autorizados (principio 4): la consulta sigue siendo la misma, con un campo más

## Contexto

El usuario ha pasado de incidencias a desarrollo. En su tablero tiene una épica con muchas historias y subtareas, y ve en el tablero tanto la épica como cada uno de sus hijos, lo que llena las columnas de tarjetas que pertenecen al mismo trabajo. Pidió una opción en el editor del tablero para agrupar los hijos en su padre y ver solo el padre.

En Jira Cloud el campo `parent` de un ticket es su padre directo: el de una subtarea es su historia o tarea, y el de una historia o tarea es su épica.

## Decisión

Respuestas del usuario (2026-11-28):

- **Opción por tablero, desactivada por defecto (JR-14, JR-33).** «Agrupar los hijos en su padre» se guarda con el tablero como `groupChildren`. Un tablero guardado antes de esta opción la tiene desactivada, así que nada cambia sin que el usuario la active.
- **En cadena hasta el padre que se ve (JR-39).** Se oculta cualquier ticket cuyo padre se ve en el tablero: las subtareas bajo su historia y las historias bajo la épica. Si la épica se ve, solo se ve la épica.
- **El hijo se ve si su padre no se ve (JR-39).** Un ticket cuyo padre no está en el tablero (su estado no está en ninguna columna, se cerró hace más de 14 días o es de otro proyecto) se sigue viendo, así que ningún ticket desaparece sin rastro.
- **La tarjeta del padre dice cuántos agrupa (JR-41).** Una línea «N tickets agrupados» con el número de tickets que oculta, contando toda la cadena.

Decisión del plan, aprobada por el usuario:

- **La agrupación se hace en la interfaz, después de los filtros (JR-39, JR-43).** «Que el padre se ve» significa que pasa el filtro de texto y el filtro guardado activo. Así, con un filtro «Mis tickets», las subtareas del usuario no quedan ocultas bajo una épica asignada a otra persona que el filtro ya oculta. Por eso el servidor solo añade la clave del padre a cada ticket (JR-20, JR-21) y no oculta nada.

## Alternativas descartadas

- **Agrupar solo las subtareas.** Las historias seguirían junto a la épica, que es justo lo que molesta al usuario.
- **Ocultar todo ticket que tenga padre.** Un hijo cuyo padre no está en el tablero no se vería en ningún sitio.
- **Agrupar en el servidor.** Los filtros, que se aplican en la interfaz (JR-43, JR-49), podrían ocultar el padre y, con él, todos sus hijos.
- **Pedir a Jira los padres que no están en el tablero.** Más consultas para mostrar tickets que el tablero no incluye por sus columnas.

## Consecuencias

- **Un campo más en la consulta (`parent`)** y uno más en cada ticket. Sin migraciones: `groupChildren` va en la `definition` del tablero.
- **El número de las columnas y de las filas cuenta solo las tarjetas que se ven**, como ya hacían los filtros.
- **Quedan fuera**: desplegar los hijos dentro de la tarjeta del padre y listar los hijos de una épica en el detalle, que sigue mostrando solo las subtareas que da Jira (JR-61).
