# ADR-0044: mini app «Seguimiento de PR»

- Estado: aceptada (2026-12-01)
- Requisitos: SP-01 a SP-45; S-15; constitución (principio 4)
- Relacionada: ADR-0043, que lleva «Reenviar PR» a Bitbucket Cloud

## Contexto

El usuario abre muchos PR en Bitbucket Cloud. Cada uno pasa después por varias comprobaciones: el code review automático, Sonar, el code review manual, QA y, en algunos, una demo para que el cliente lo valide. Con tantos PR a la vez, pierde la cuenta de qué falta en cada uno. Quiere una mini app que lea sus PR abiertos, y solo los suyos, y le deje marcar el estado de cada comprobación.

## Decisión

El usuario respondió a estas preguntas (2026-12-01):

1. **Autoriza Bitbucket Cloud como destino de esta mini app, solo para leer.** Solo `GET` a `api.bitbucket.org` con un token de API de su cuenta. Las marcas se guardan en la máquina.
2. **Repositorios concretos.** Se configura una lista de repositorios y solo se miran esos, no un workspace entero.
3. **Los PR cerrados pasan a un historial** con sus marcas, en la sección «Cerrados».
4. **El historial no se borra solo.** Se puede quitar un PR o vaciarlo entero.
5. **La lista se actualiza al abrir la mini app, con un botón y cada 5 minutos** en un hilo del servidor.
6. **Demo empieza en «No hecho»**, como las demás: así decide en cada PR si aplica.
7. **Sin notificaciones.**

Los cuatro estados de cada comprobación los dio el usuario: «No hecho» (gris), «Requiere trabajo» (amarillo), «Completado» (verde) y «No aplica» (verde).

Diseño:

- **Quién es el usuario lo dice `GET /user` con el token**, como en «Reenviar PR» (ADR-0043). El usuario ofreció escribir su identidad en la conexión si el token no la daba; con el permiso `read:user:bitbucket` sí la da, así que no hay campo para ella (constitución, principio 2). Si falta el permiso, el error lo dice.
- **Conexión propia**, con su token: una mini app no lee la de otra (P-18). El usuario puede usar el mismo token en las dos.
- **Base propia.** Las marcas son datos del usuario que no deben perderse (constitución, principio 7): se guardan en una base SQLite con su copia antes de migrar, y cada cambio se guarda en el momento.
- **Un PR cerrado se distingue pidiéndolo por su número.** La lista solo trae los abiertos. Un PR guardado que deja de aparecer se consulta para saber si se mezcló, se rechazó o se sustituyó. Así no hace falta pedir todos los estados en cada vuelta.
- **Todo o nada.** Si una llamada falla, la actualización no cambia nada. Así un fallo de red no manda al historial los PR que no ha podido leer.
- **Quitar un repositorio de la conexión** manda sus PR abiertos al historial como «Fuera de seguimiento», con sus marcas. Si se vuelve a añadir, los que sigan abiertos vuelven a abiertos con ellas.
- **Las páginas siguen el enlace `next` solo si apunta a la misma ruta**, como en ADR-0043, para que el token no acabe en otra dirección.
- **La fecha de cierre es `updated_on`**, porque Bitbucket Cloud no da otra (ADR-0043).

## Alternativas descartadas

- **Un workspace entero** (`GET /workspaces/<workspace>/pullrequests/<usuario>`): el usuario prefiere decir los repositorios.
- **Escribir la identidad en la conexión**: no hace falta con `read:user:bitbucket`. Se añadirá con su ADR si un token real no puede leerla.
- **Leer el resultado de Sonar o de los pipelines desde Bitbucket**: el usuario quiere marcarlo él, y obligaría a pedir más permisos.
- **Borrar los PR cerrados**: el usuario quiere consultarlos en un historial.
- **Reutilizar la conexión de «Reenviar PR»**: rompería el aislamiento entre mini apps (constitución, principio 3).
- **Avisar de los PR nuevos o cerrados**: el usuario no lo quiere.

## Consecuencias

- **Bitbucket Cloud pasa a tener dos usos**: «Reenviar PR», que lee y crea PR, y «Seguimiento de PR», que solo lee. La constitución, S-15 y CLAUDE.md lo recogen.
- **El usuario crea un token de API** con `read:user:bitbucket`, `read:repository:bitbucket` y `read:pullrequest:bitbucket`. Le vale también el de «Reenviar PR», que tiene esos permisos y uno más.
- **Cada 5 minutos, con la conexión completa, la aplicación consulta Bitbucket sin que el usuario pulse nada**: una llamada para el usuario, una por repositorio y una por cada PR que haya dejado de estar abierto.
- **Las pruebas no contactan con ningún servidor**: un `FakeBitbucket` propio de la mini app simula la API 2.0.
