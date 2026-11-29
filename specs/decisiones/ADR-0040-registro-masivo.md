# ADR-0040: Registro masivo en «Registrar trabajo»

- Estado: aceptada (2026-11-29, con las respuestas y la aprobación del plan del usuario, sprint 21)
- Requisitos: RT-17, RT-18, RT-19, RT-25, RT-46 y RT-47 (nuevos); cambian RT-11, RT-13, RT-15, RT-40 y RT-42
- No cambia los destinos (principio 4) ni la extensión: los registros de un lote son registros normales

## Contexto

El usuario quiere registrar de una vez el trabajo de varios días o tickets pegando un texto, una línea por registro:

```text
# Semana 45
AT-1 1h 03/nov/26 Comentario de pruebas

AT-2 2h 30m 04/nov/26
```

El comentario es opcional; las líneas en blanco y las que empiezan por `#` se ignoran. Los registros se hacen de uno en uno: mientras uno se registra, los demás esperan «En cola», y no se pasa al siguiente hasta que el actual queda «Registrado» o «Error». El lote se puede parar, y lo que no se haya registrado queda «Cancelado».

## Decisión

Respuestas del usuario (2026-11-29):

1. **Al parar, el que está en marcha termina.** La extensión ya está en el diálogo de Jira; cortarlo podría dejarlo guardado y marcado como cancelado. Solo los que esperan pasan a «Cancelado».
2. **Una línea mal impide todo el lote.** Se listan los errores con su número de línea y no se crea nada hasta que todas valen.
3. **Solo su formato.** Una hora después de la fecha, como el «08:00 AM» de «Copiar para Jira» de Gestask, no se acepta: el usuario cambia ese formato en Gestask.
4. **Dentro del sprint 21**, que aún no tenía commit.

Decisiones del plan, aprobadas por el usuario:

- **Una sola cola.** Los registros de un lote son registros normales con su número de lote, y la extensión ya los toma de uno en uno por orden de creación (RT-21). «En cola» es el nombre de `pending` para todos.
- **Un error o un desconocido no detienen el lote**: es lo que pidió el usuario para «Error», y «Desconocido» llega cuando la extensión no responde (RT-14), así que tampoco bloquea.
- **Una notificación por lote**, al terminar, con el recuento. Con 30 líneas serían 30 notificaciones de escritorio. Los registros sueltos siguen avisando uno a uno.
- **Hasta 100 registros por lote**, los que caben en la lista (RT-11).
- **Un cancelado no se vuelve a intentar**: se vuelve a pegar su línea en otro lote.
- **El texto se recuerda** al cambiar de sección (`useAppState`), para no perder lo pegado. Por eso el texto tiene como mucho 20 000 caracteres: el estado de una mini app cabe en 64 KB (P-14), y 100 líneas de 200 caracteres son suficientes.
- **Mes abreviado en español y año de 2 cifras**, como en el ejemplo del usuario y en «Hora Jira» de Gestask (GT-75).

## Alternativas descartadas

- **Registrar las líneas buenas y apartar las malas.** El usuario prefirió no registrar nada hasta que todo esté bien.
- **Que la interfaz vaya enviando los registros de uno en uno.** Si se cierra la mini app, el lote se quedaría a medias; en el servidor la cola sobrevive.
- **Cortar el registro en marcha al parar.** Puede quedar guardado en Jira y marcado como cancelado.

## Consecuencias

- La extensión no cambia: abre una pestaña por registro, uno detrás de otro.
- Las claves con cero inicial (`AT-01`) no valen, como en el formulario (JR-63): Jira no las tiene.
