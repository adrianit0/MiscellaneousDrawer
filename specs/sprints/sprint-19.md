# Sprint 19: Agrupar los hijos en su padre en «Tableros Jira»

## Objetivo

Que un tablero de desarrollo no se llene de las historias y subtareas de una misma épica: una opción del tablero oculta cada ticket cuyo padre se ve y deja en la tarjeta del padre el número de tickets que agrupa (ADR-0035).

El usuario lo pidió el 2026-11-28, al pasar de incidencias a desarrollo. Va antes de las métricas de flujo y los avisos de cambios, que pasan a los sprints 20 y 21.

## Requisitos cubiertos

- Tableros Jira: JR-39 (nuevo); JR-14, JR-20, JR-21, JR-33, JR-41, JR-43, «Datos» y «Fuera de alcance» (cambiados).

Documentos: [requisitos/jira.md](../requisitos/jira.md), [ADR-0035](../decisiones/ADR-0035-agrupar-los-hijos-en-su-padre-en-tableros-jira.md) y el «Resultado» del [sprint 18](sprint-18.md).

## Tareas

1. **Especificación.** ADR-0035, los requisitos nuevos y cambiados, y este sprint.
2. **Servidor:**
   - `Board`: `groupChildren`, que es `false` si falta o es `null` (JR-14).
   - `Jira.search` pide `parent`, y `Jira.Issue` lleva la clave del padre si cumple JR-63 (JR-21). `JiraApp` la devuelve como `parent` (JR-20).
3. **Interfaz:**
   - `Editor.tsx`: la casilla «Agrupar los hijos en su padre» (JR-33).
   - `types.ts`: la agrupación después de los filtros, con el número de tickets que agrupa cada uno (JR-39).
   - `BoardView.tsx`: los números de columnas y filas y la línea «N tickets agrupados» (JR-41, JR-43).
4. **Pruebas:**
   - Backend: `groupChildren` guardado, que falta y que no es booleano; `parent` en la consulta y en los tickets, con una clave válida, sin padre y con una clave que no cumple JR-63.
   - Interfaz: la casilla en el editor; la cadena épica, historia y subtarea en columnas distintas; un padre que no está en el tablero; un padre oculto por el filtro de texto y por un filtro guardado; los números de columnas y filas; un ciclo; y un tablero sin la opción.
5. **Verificación.** `./mvnw verify` en verde y los criterios de aceptación recorridos con la aplicación arrancada, datos aislados y Jira simulado.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- En el editor del tablero se marca «Agrupar los hijos en su padre», se guarda y se vuelve a ver marcada.
- Con la opción, de una épica con historias y subtareas en el tablero solo se ve la épica, con «N tickets agrupados», y los números de las columnas no cuentan los ocultos.
- Un hijo cuyo padre no está en el tablero, o no pasa el filtro activo, se sigue viendo.
- Sin la opción, y en los tableros guardados antes, el tablero se ve como antes.

## Resultado

Fecha: 2026-11-28. Hecho en el código, probado con las pruebas y con la aplicación arrancada contra un Jira simulado. Sin commit.

### Hecho

- **Especificación:**
  - ADR-0035, aceptada.
  - Requisito nuevo: JR-39 (agrupar los hijos en su padre).
  - Requisitos cambiados: JR-14, JR-20, JR-21, JR-33, JR-41 y JR-43, y «Términos», «Datos» y «Fuera de alcance» de `requisitos/jira.md`.
  - `README.md` y `CLAUDE.md`.
- **Servidor:**
  - `Board`: `groupChildren`, `false` si falta o es `null`, y 400 `invalid_board` con `field: groupChildren` si no es booleano. Se guarda en `definition`, sin migración.
  - `Jira.search` pide `parent`, y `Jira.Issue` lleva la clave del padre solo si cumple JR-63. `JiraApp` la devuelve como `parent`. El servidor no oculta nada.
- **Interfaz:**
  - `Editor.tsx`: el grupo «Épicas, historias y subtareas» con la casilla «Agrupar los hijos en su padre» y su explicación.
  - `types.ts`: `groupChildren` oculta los tickets cuyo padre está entre los que pasan los filtros, cuenta los ocultos en el primero que se ve de su cadena y deja a la vista los de un ciclo. `groupedLabel` da «1 ticket agrupado» o «N tickets agrupados».
  - `BoardView.tsx`: agrupa después del filtro de texto y del filtro guardado. Los números de columnas y filas cuentan lo que se ve, y la tarjeta lleva la línea de los agrupados al final.
- **Pruebas:** `./mvnw verify` en verde: 569 de backend, con las mismas 19 omitidas en Windows, y 498 de interfaz.
  - Backend: 2 pruebas nuevas en `JiraAppTest`: el padre en los tickets, y `groupChildren` guardado, nulo, inválido y en una definición antigua. `FakeJira` da el padre de cada ticket como Jira. Cambian las dos que comprobaban la lista exacta de `fields`.
  - Interfaz: 5 pruebas nuevas en `jiraApp.test.tsx`: la cadena y el ciclo; la épica sola con su número y los de las columnas y filas; el filtro de texto y el guardado; sin la opción; y la casilla del editor. Cambian los datos de ejemplo y el cuerpo esperado al guardar un tablero.
  - Se corrigió la prueba de JR-38 del icono de Jira, que fallaba una de cada tres veces también sin estos cambios: a veces encontraba el icono propio antes de que llegara el de Jira. Ahora espera a la imagen.
- **Recorrido con la aplicación arrancada** en Windows, con datos aislados y un Jira simulado de 7 tickets: una épica, dos historias suyas, dos subtareas de una de ellas, una historia cuyo padre no está y una tarea suelta.
  - En el editor de un tablero nuevo la casilla salió desmarcada. Se marcó, se guardó y al volver a abrir el editor seguía marcada.
  - Con la opción, solo se vieron la épica, con «4 tickets agrupados», la historia sin padre en el tablero y la tarea suelta. Los números de las columnas fueron 2, 1 y 0.
  - Con el filtro de texto «cobro», que no cumple la épica, apareció su historia de cobro.
  - Se desmarcó la casilla y el tablero volvió a mostrar los 7 tickets, sin ninguna línea de agrupados.
  - Jira recibió solo `GET` y `POST /rest/api/3/search/jql`, con `parent` en `fields`. El registro dice «Tablero 1 consultado: 7 tickets», sin datos de los tickets.

### Pendiente

- Probar con el Jira Cloud real del usuario que las historias traen su épica en `parent`. En los proyectos que aún usan el antiguo «Epic Link» en lugar del padre, las historias no se agruparían en su épica.
