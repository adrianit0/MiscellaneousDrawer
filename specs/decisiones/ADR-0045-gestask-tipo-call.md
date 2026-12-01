# ADR-0045: tipo `Call` y «Copiar para Jira» sin hora en «Gestask»

- Estado: aceptada (2026-12-01)
- Requisitos: GT-25, GT-32, GT-36, GT-38, GT-44 y GT-45 (nuevos), GT-70, GT-75, GT-77
- Relacionada: ADR-0020, que fija que la mini app usa el mismo backend que la web sin cambiarlo

## Contexto

La web de Gestask cambió después de la última adaptación de la mini app (commits del 27 y el 29 de noviembre de 2026, FE-026 y FE-027 de su backlog):

- **Nuevo tipo de tarea `Call`**, con el workflow de `Task` (sin PR: `Need to Impute` → `Imputed`). Las llamadas se registran ya hechas: `tasks-create` las crea en `Done` / `Need to Impute`, con `finished_date` (la indicada o la de asignación) y sin puntos de orden.
- **Parámetro `project-call-ticket`**: un ticket fijo que el formulario pone al elegir `Call`, sin bloquear el campo y sin avanzar el contador de tickets.
- **«Copiar para Jira» sin la hora**: las líneas pasan a `TICKET 3h 30m 08/oct/26`; la extensión de Jira aplica `08:00 AM` a las líneas sin hora. El popup «Hora Jira» de una tarea mantiene la hora.

El usuario pidió aplicar esos cambios a la mini app (2026-12-01).

## Decisión

- Se porta el comportamiento del formulario de la web tal cual: catálogo con `Call`, ticket de llamada que se pone y se quita, fecha de finalización habilitada y puntos de orden deshabilitados al crear una llamada, y `Done` al elegir `Call` al editar. La interfaz envía `task_status`, `pr_status`, `order_points: null` y `finished_date` al crear una llamada, como la web, aunque `tasks-create` lo fuerza también.
- La lista de tipos sin PR (`Task` y `Call`) vive en un solo sitio (`usesTaskWorkflow`) en lugar de comparar con `Task`, como en la web.
- `Call` toma el color ámbar de la web (`--warning`) en la etiqueta de tipo y en el calendario.

## Consecuencias

- **El servidor de la mini app no cambia**: las funciones son las mismas (GT-11) y el reenvío no interpreta los campos (ADR-0020). Las reglas nuevas de Supabase (`script-012.sql`, Edge Functions) las despliega la web.
- **`project-call-ticket` se escribe en la web**: la mini app todavía no edita parámetros (sigue fuera de alcance), solo lo lee de `configuration-list`.
- El multiplicador `scoring_tipo_call` lo aplica Supabase: la mini app no calcula scoring.
