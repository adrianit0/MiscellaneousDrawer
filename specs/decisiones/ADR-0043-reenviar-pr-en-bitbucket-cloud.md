# ADR-0043: «Reenviar PR» pasa a Bitbucket Cloud

- Estado: aceptada (2026-12-01)
- Requisitos: RP-01, RP-02, RP-04 a RP-06, RP-10, RP-12, RP-13, RP-21, RP-24, RP-28, RP-32, RP-34, RP-36, RP-41 y RP-44 (cambiados); S-15; constitución (principio 4)
- Modifica: ADR-0023, que elegía Bitbucket Data Center. Sustituye a ADR-0024: el PR rechazado ya no se anota. No cambia lo que se hace con `git`, ni la plataforma ni las otras mini apps

## Contexto

El equipo del usuario ha migrado de Bitbucket Data Center a Bitbucket Cloud, y «Reenviar PR» solo hablaba con la API REST 1.0 de Data Center. Bitbucket Cloud tiene otra API, la 2.0, en `https://api.bitbucket.org/2.0`, con diferencias que cambian el comportamiento:

- Un repositorio se nombra por workspace y repositorio, no por proyecto y repositorio, y la dirección de la API es la misma para todos.
- Los usuarios no tienen nombre de usuario en la API: se identifican por `uuid` o `account_id`.
- **Solo se pueden editar los PR abiertos** («Only open pull requests can be mutated»): anotar la descripción del rechazado (ADR-0024) ya no es posible.
- La lista de PR no trae los revisores; solo los trae el PR pedido por su número.
- No hay fecha de cierre, solo `created_on` y `updated_on`.
- El último commit de la rama de origen llega abreviado.
- Los errores tienen la forma `{"type": "error", "error": {"message": …}}`.

## Decisión

El usuario respondió a dos preguntas (2026-12-01):

1. **No se anota el PR rechazado.** Se le ofreció dejar la nota como comentario; prefirió no tocar el PR rechazado. El enlace al PR nuevo se ve en la mini app, y el nuevo lleva «Procede de: <enlace al rechazado>» como hasta ahora.
2. **Token de API de la cuenta del usuario, como `Bearer`, sin email.** Los PR siguen a su nombre. Un token de acceso de repositorio los dejaría a nombre de un usuario robot.

Diseño:

- **Solo Bitbucket Cloud.** No se mantiene Data Center: el equipo ya no lo usa (constitución, principio 8).
- **La conexión pierde la URL, el proyecto y el usuario, y gana el workspace.** La dirección de la API es fija, y quién es el usuario lo dice `GET /user`, con el token. «Probar conexión» lo pide también, para descubrir antes un token sin el permiso de leer el usuario.
- **Los PR del usuario se piden filtrados por la API** (`q=destination.branch.name="…" AND author.uuid="…"`), con los cuatro estados, y se descarta también aquí cualquier PR de otro autor.
- **Las páginas siguen el enlace `next` solo si apunta a la misma ruta de la API**, para que el token nunca acabe en otra dirección.
- **La fecha de rechazo es `updated_on`.** Es una aproximación: un comentario posterior en el PR rechazado la mueve. Solo afecta al orden y al plazo de 30 días.
- **Los revisores y la descripción salen del PR pedido por su número, antes de subir la rama.** Si esa llamada falla, no se sube nada.
- **Un 400 al crear con revisores se reintenta sin ellos.** Bitbucket Cloud responde 400, y no 409 como Data Center, cuando un revisor no vale (el autor o una cuenta dada de baja).
- **`SUPERSEDED` cuenta como cerrado**, como el mezclado: la clave no tiene nada pendiente.
- **Una conexión antigua no se pierde entera.** Se conservan la carpeta, el repositorio, la rama destino y el prefijo; el token de Data Center se descarta porque no sirve en Cloud, y el usuario escribe el workspace y el token nuevos.

## Alternativas descartadas

- **Mantener las dos versiones, Data Center y Cloud.** El equipo ya no usa Data Center: sería código sin uso.
- **Anotar el rechazado con un comentario.** Ofrecido; el usuario prefiere no tocarlo.
- **Reabrir, editar y volver a rechazar.** Bitbucket Cloud no deja reabrir un PR rechazado.
- **Autenticación `Basic` con el email y el token.** Funciona igual, pero añade un dato personal a la configuración sin necesidad.
- **Un token de acceso de repositorio.** Los PR quedarían a nombre de un usuario robot, y RP-10 dejaría de encontrar los del usuario.
- **Pedir el detalle de cada PR al listar**, para tener los revisores en la tabla. Una llamada más por PR para un dato que la interfaz no muestra: se pide solo al reenviar.

## Consecuencias

- **El destino autorizado pasa a ser Bitbucket Cloud** (`api.bitbucket.org`) junto con el servidor git del repositorio; se deja de enviar la nota a la descripción de los rechazados. La constitución, S-15 y CLAUDE.md lo recogen.
- **El usuario tiene que crear un token de API** con los permisos `read:user:bitbucket`, `read:repository:bitbucket`, `read:pullrequest:bitbucket` y `write:pullrequest:bitbucket`, y volver a escribir la conexión.
- **Las ramas de los PR anteriores ya no quedan marcadas** «Pendiente de eliminar esta rama»: el usuario las identifica por el «Procede de:» de los PR nuevos o por la mini app.
- **Las credenciales de git no cambian**: siguen siendo las del usuario, que ya apuntan al remoto de Bitbucket Cloud.
- **Las pruebas siguen sin contactar con ningún servidor**: `FakeBitbucket` simula la API 2.0.
