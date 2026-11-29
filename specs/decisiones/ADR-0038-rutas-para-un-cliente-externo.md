# ADR-0038: Rutas de una mini app para un cliente externo

- Estado: aceptada (2026-11-29, con la aprobación del plan del usuario, sprint 21)
- Requisitos: P-34 (nuevo); cambian S-12 y S-13; RT-20 a RT-22
- Modifica: el contrato de las mini apps (`AppRoutes`, `diseno/mini-apps.md`) y el filtro de seguridad del servidor (`LocalSecurity`). No cambia la lista de destinos (principio 4): las peticiones llegan a 127.0.0.1 desde la propia máquina

## Contexto

La extensión de «Registrar trabajo» (ADR-0037) vive en el Chrome habitual del usuario y tiene que pedir al servidor los registros pendientes y darle su resultado. Hoy toda llamada a `/api` exige el token de sesión (S-12), que solo conoce la página de la aplicación y que cambia en cada arranque, y toda petición que cambia algo exige el Origin de la propia aplicación (S-13). La extensión no tiene ni lo uno ni lo otro.

## Decisión

- **Una mini app puede declarar un cliente externo (P-34)**, uno como mucho: `routes.external(origen, comprobarClave)` devuelve un registro de rutas que cuelgan de `/api/apps/<id>/external/`. Con dos usos de verdad se generalizaría; hoy hay uno y la excepción es la del contrato de mini apps (principio 8).
- **Esas rutas no aceptan el token de sesión, sino una clave**: la cabecera `X-CajonSastre-Key`, que comprueba la propia mini app. Sin clave o con otra, 403. El token del shell no sirve en ellas, y la clave no sirve en ninguna otra ruta.
- **El origen es el del cliente**, del tipo `chrome-extension://<32 letras de la a a la p>`, y se exige en todos los métodos, también en `GET`. Sin Origin se acepta, como en S-13, porque la clave sigue siendo obligatoria. La cabecera Host se sigue validando (S-11) y no se emiten cabeceras CORS: la extensión tiene permiso de acceso al servidor y Chrome no las pide.
- **La plataforma conoce la ruta antes que la mini app**: el filtro de seguridad decide con la ruta de la petición, antes de que llegue a su manejador. Una mini app en `failed` no tiene cliente externo, así que sus rutas externas piden el token como cualquier otra y, sin él, responden 403.

## Alternativas descartadas

- **Dar a la extensión el token de sesión.** Cambia en cada arranque y vale para toda la API del shell y de todas las mini apps.
- **Mensajería nativa de Chrome** (`nativeMessaging`). Chrome arranca un programa de la máquina que habla con la extensión: no hace falta clave, pero exige instalar un manifiesto en la carpeta de Chrome y un ejecutable más, y probarlo en Windows y en Ubuntu.
- **Cabeceras CORS para el origen de la extensión.** No hacen falta con el permiso de acceso, y abrirían la puerta a que otra página leyera las respuestas si el origen se comprobara mal.

## Consecuencias

- **Un secreto más por mini app que lo use**, guardado por ella en su carpeta de configuración con permisos 600 (S-20), que no aparece en el registro (S-21).
- **Quien tenga la clave puede llamar a esas rutas**, y solo a esas, desde la propia máquina (S-10).
