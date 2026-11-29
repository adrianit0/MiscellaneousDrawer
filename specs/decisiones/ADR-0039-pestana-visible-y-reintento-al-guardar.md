# ADR-0039: Pestaña visible y reintento al guardar en «Registrar trabajo»

- Estado: aceptada (2026-11-29, a petición del usuario tras probar la extensión en su Jira, sprint 21)
- Requisitos: cambian RT-32 y RT-33
- Modifica: ADR-0037 («Pestaña en segundo plano») y la regla de pulsar «Save» una sola vez. No cambia RT-14: la mini app sigue sin repetir un registro por sí sola

## Contexto

Con la extensión instalada en su Chrome y su sitio de Jira, el usuario vio dos problemas:

1. **No se ve lo que pasa.** La pestaña se abría en segundo plano y el usuario no podía seguir lo que hacía la extensión.
2. **Falla en torno al 80 % de las veces** con «Unable to save worklog. Correct the validation errors before saving». La extensión escribía los campos y pulsaba «Save» al instante, antes de que Jira terminara de validarlos. Al pulsar otra vez, un momento después, se guarda bien.

## Decisión

Lo pidió el usuario (2026-11-29):

- **La pestaña se abre en primer plano** y su ventana pasa al frente (`chrome.windows.update` con `focused`), para que el usuario vea el ticket y el diálogo. Se sigue cerrando al terminar.
- **Pausa antes de guardar.** Cada campo se rellena, se deja (como al pulsar Tab) y se espera 300 ms; después de rellenar todo se espera 1 s antes de pulsar «Save».
- **Reintento de «Save» dentro del diálogo.** Si 1 s después de pulsar el diálogo sigue abierto y muestra un error, se espera 1,5 s y se pulsa otra vez, hasta 3 pulsaciones. Un error visible con el diálogo abierto significa que Jira no ha guardado: volver a pulsar no puede duplicar el registro. Si el diálogo se cierra, se da por guardado y no se pulsa más.

Decisiones propias, dentro de lo pedido: los tiempos (300 ms, 1 s, 1,5 s) y el tope de 3 pulsaciones, para que un error que no es de la carrera (un tiempo que Jira no acepta) termine con su mensaje en unos segundos. Van en la tabla del script y se pueden ajustar sin cambiar nada más.

## Alternativas descartadas

- **Solo esperar más antes de guardar.** Reduce los fallos, pero no sabemos cuánto tarda la validación de Jira; el reintento cubre lo que la espera no.
- **Volver a hacer el registro entero** (otra pestaña, otro diálogo). Si el primero llegó a guardarse, duplicaría el trabajo en Jira (RT-14).

## Consecuencias

- La extensión le quita el foco al usuario mientras registra, unos segundos por registro.
- Un registro tarda unos 3 s más, y hasta unos 8 s más si hay que reintentar; sigue muy por debajo del tope de 90 s (RT-32).
