# ADR-0036: Enlaces a Cajón de sastre desde fuera

- Estado: aceptada (2026-11-29, con las respuestas y la aprobación del plan del usuario, sprint 20)
- Requisitos: C-17, C-18, C-19, N-18, JR-54 y RG-46 (nuevos); cambian C-01, C-07, C-11, C-15 y P-33
- No cambia la lista de destinos autorizados (principio 4): el enlace llega de fuera y no sale nada de la máquina

## Contexto

El usuario quiere llamar a Cajón de sastre desde fuera de la aplicación, con un enlace que abra la aplicación si está cerrada, o traiga al frente la ventana si ya está abierta, y muestre lo que pide el enlace: por ejemplo, un ticket de «Tableros Jira» como si se hubiera pulsado su tarjeta, o una tarea de «Gestask».

Dentro de la ventana ya existe todo lo necesario: las rutas `#/apps/<id>/<subruta>` (N-01), `openApp` (P-33), que monta la mini app o pasa a ella si ya está abierta (N-05), y las subrutas de entrada de «Tableros Jira» (`/ticket/<clave>`, JR-70) y de «Gestask» (`/ticket/<clave>` y `/new?…`, GT-122, GT-123). Faltaba la puerta de entrada desde fuera y que esa entrada reutilice la ventana abierta en lugar de abrir otra.

## Decisión

Respuestas del usuario (2026-11-28):

- **Un esquema propio, `cajonsastre://` (C-17, C-19).** `cajonsastre://<mini app>/<subruta>` equivale a `#/apps/<mini app>/<subruta>`, y `cajonsastre://` a Inicio. El lanzador lo declara como `x-scheme-handler/cajonsastre` y el instalador lo registra, así que un enlace en Chrome, en un chat, en un correo o con `xdg-open` en un terminal abre Cajón de sastre.
- **Reutilizar la ventana y traerla al frente (C-18, N-18).** Si la aplicación ya tiene una ventana conectada, esa ventana navega al enlace como con `openApp`: monta la mini app si no está abierta o, si lo está, solo pasa a ella con la nueva subruta y conserva su estado. Después se intenta traerla al frente con `wmctrl`, si está instalado.
- **Las subrutas que ya existen y dos nuevas (JR-54, RG-46).** El tablero de «Tableros Jira» (`/board/<id>`) y el repositorio de «Repositorios» (`/repo/<nombre>`).

Decisiones del plan, aprobadas por el usuario:

- **El enlace es un argumento posicional (C-07).** `cajonsastre [--port N] [<enlace>]`. El lanzador usa `Exec=<comando> %u`, y al abrirlo sin enlace `%u` desaparece; con una opción como `--open %u` quedaría la opción sin valor.
- **El proceso nuevo avisa a la instancia en marcha (C-18).** Con el token de `instance.json` llama a `POST /api/open`. El servidor envía el evento `open` a la ventana conectada más reciente y responde si había alguna. Si no la hay, el proceso nuevo abre una ventana en la ruta del enlace, como al arrancar.
- **Un enlace solo navega (C-17).** Llega de fuera, también desde cualquier página web, así que ninguna subruta de entrada ejecuta una acción por sí sola: abre, elige o rellena, y el usuario decide. El enlace se valida antes de usarlo y el registro no guarda su ruta (S-21).
- **El tablero por su número y el repositorio por su nombre (JR-54, RG-46).** El número del tablero es el que ya se ve en `/boards/<id>`; el nombre del repositorio es lo que el usuario escribe, más fácil de poner en un enlace que su número.

## Alternativas descartadas

- **Solo la URL `http://127.0.0.1:47800/#/apps/…`.** Ya funciona, pero abre una pestaña del Chrome habitual, sin la ventana de la aplicación ni su perfil (C-03, C-16).
- **Solo la línea de comandos.** No sirve como enlace pulsable en una web o un chat.
- **Abrir siempre otra ventana.** Más simple, pero el usuario quiere que la ventana abierta pase a primer plano con lo pedido.
- **Traer la ventana al frente con `window.focus()`.** Chrome no deja que una página active su ventana sin un gesto del usuario.

## Consecuencias

- **El lanzador declara `MimeType=x-scheme-handler/cajonsastre;` y `Exec=<comando> %u`**, y el instalador ejecuta `xdg-mime` y `update-desktop-database` si existen. El desinstalador quita la asociación.
- **`wmctrl` es opcional**, como `notify-send` y `paplay` (P-24): sin él, la ventana cambia de ruta pero puede quedarse detrás de otras. En GNOME con Wayland, que la ventana use X11 (C-03) no garantiza que el escritorio deje activarla.
- **Chrome pregunta la primera vez** si abrir un enlace `cajonsastre://` con la aplicación externa, y el usuario puede recordar la respuesta.
- **Quedan fuera**: registrar el esquema en Windows, que solo se usa para desarrollo (ADR-0004), y elegir a qué ventana va el enlace cuando hay varias abiertas.
