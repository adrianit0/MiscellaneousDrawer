# Requisitos de «Seguimiento de PR»

La mini app «Seguimiento de PR» (`prchecks`) lleva la cuenta de lo que falta por hacer en cada pull request abierto del usuario. Lee de Bitbucket Cloud sus PR abiertos en los repositorios que configure. Por cada uno, el usuario marca el estado de cinco comprobaciones: CR Automático, Sonar, CR Manual, QA y Demo. Cuando un PR se cierra, pasa al historial con sus marcas. Las decisiones están en [ADR-0044](../decisiones/ADR-0044-mini-app-seguimiento-de-pr.md).

El servidor es Bitbucket Cloud, con su API REST 2.0 en `https://api.bitbucket.org/2.0` (en adelante, «la API»). La mini app solo lee de ella: **nunca cambia nada en Bitbucket** (constitución, principio 4). La conexión (el token y los repositorios) se escribe en la mini app: no está en el código ni en el repositorio (S-30, S-32). Los ejemplos usan marcadores. Prefijo de requisitos: **SP**.

Términos:

- **Repositorio**: `<workspace>/<repositorio>`, como en `bitbucket.org/<workspace>/<repositorio>`.
- **Comprobación**: una de las cinco cosas que hay que dar por buenas en cada PR (SP-20).
- **Abierto** y **cerrado**: un PR guardado está abierto mientras Bitbucket lo da como abierto y su repositorio está configurado. Si no, está cerrado y forma parte del **historial**.
- **Actualización**: la consulta a la API que pone al día los PR guardados (SP-10 a SP-14).

## Conexión

| ID | Requisito |
|---|---|
| SP-01 | La conexión se guarda en `<config>/apps/prchecks/config.json` (P-09), con permisos 600 (S-20) y sustituyendo el fichero de golpe. Nace vacía. Un fichero que no se puede leer o no cumple SP-02 se trata como si no existiera. |
| SP-02 | Al guardar se valida el formato de cada valor escrito (tabla siguiente); un campo vacío no se comprueba, para poder guardar a medias. Un valor incorrecto impide guardar e indica el campo: 400 `invalid_config` con `details.field`. Guardar no contacta con Bitbucket. |
| SP-03 | El token no sale nunca del servidor: `GET /config` devuelve `tokenSet` en su lugar. Al guardar, un token que no viene o es `null` conserva el guardado, y la cadena vacía lo borra. Ni el token ni la cabecera que lo lleva aparecen en el registro (S-21). |
| SP-04 | `GET /config` devuelve en `missing` los campos obligatorios que siguen vacíos (`token`, y `repositories` si la lista está vacía). Mientras falte alguno, lo que contacta con Bitbucket responde 409 `not_configured` con `details.missing`, y el hilo de SP-14 no hace nada. |
| SP-05 | «Probar conexión» (`POST /connection/test`) pide a la API el dueño del token (`GET /user`) y cada repositorio configurado (`GET /repositories/<workspace>/<repositorio>`), y responde `{"ok": true, "user": "<nombre>", "repositories": ["<workspace>/<repositorio>", …]}` o el error de SP-06 del primero que falle. |
| SP-06 | Cada llamada a la API es un `GET` con `Authorization: Bearer <token>` y `Accept: application/json`. Un error se responde como 502 `bitbucket_error` con un mensaje para el usuario: «El token no es válido o ha caducado» (401), «Al token le faltan permisos de lectura del usuario, los repositorios o sus PR» (403), «No existe el repositorio <workspace>/<repositorio>» (404 de un repositorio o de su lista de PR) o el `error.message` de la respuesta; y como 502 `bitbucket_unreachable` con «No hay contacto con Bitbucket» si no hay respuesta. |
| SP-07 | Al guardar una conexión que ya no tiene un repositorio, los PR abiertos de ese repositorio pasan al historial en la misma transacción, con el estado «Fuera de seguimiento» (`UNTRACKED`), la hora como fecha de cierre y sus marcas. Si el repositorio se vuelve a añadir, la siguiente actualización devuelve a abiertos los que sigan abiertos en Bitbucket (SP-11). |

| Campo | Clave | Obligatorio | Formato |
|---|---|---|---|
| Token | `token` | Sí | Un token de API de la cuenta Atlassian del usuario, con los permisos `read:user:bitbucket`, `read:repository:bitbucket` y `read:pullrequest:bitbucket`: 1 a 500 caracteres visibles, sin espacios |
| Repositorios | `repositories` | Sí | Una lista de 1 a 20 textos `<workspace>/<repositorio>`, sin repetir (sin distinguir mayúsculas). El workspace tiene de 1 a 100 letras, números, `.`, `_` o `-`; el repositorio, de 1 a 128 |

## Actualización

| ID | Requisito |
|---|---|
| SP-10 | Una actualización pide a la API el dueño del token (`GET /user`, su `uuid`) y, por cada repositorio configurado y en su orden, los PR abiertos de los que es autor: `GET /repositories/<workspace>/<repositorio>/pullrequests?state=OPEN&q=author.uuid="<uuid>"&pagelen=50`, hasta 200 por repositorio. Las páginas siguientes son las que da `next`, y solo si apuntan a esa misma ruta de la API: si no, la lista de ese repositorio termina ahí, para que el token no vaya a otro sitio. Un PR de otro autor que llegue en la respuesta se descarta. |
| SP-11 | De cada PR se guarda el repositorio, su número, su título, la rama de origen, la rama destino, el enlace (`links.html.href`) y la fecha de creación (`created_on`). Un PR que no estaba guardado se añade con sus cinco comprobaciones en «No hecho» (SP-20). Uno que ya estaba guardado actualiza esos datos y conserva sus marcas; si estaba en el historial, vuelve a abiertos con sus marcas. Un PR es el mismo si tiene el mismo repositorio y el mismo número. |
| SP-12 | Un PR abierto guardado de un repositorio configurado que ya no llega en la lista se pide por su número (`GET /repositories/<workspace>/<repositorio>/pullrequests/<número>`). Si está mezclado (`MERGED`), rechazado (`DECLINED`) o sustituido (`SUPERSEDED`), pasa al historial con ese estado, la fecha de su última actualización (`updated_on`) como fecha de cierre y sus marcas. Si sigue abierto, se queda como está. Si no existe (404), pasa al historial como «No encontrado» (`MISSING`), con la hora. |
| SP-13 | **Todo o nada.** La actualización reúne lo que necesita de la API antes de escribir, y lo escribe en una sola transacción. Si una llamada falla, no cambia nada de lo guardado y su error (SP-06) queda como último error de la actualización. Una actualización correcta borra el último error y guarda su hora. Los dos datos solo viven en memoria. |
| SP-14 | Hay una actualización al pulsar «Actualizar» o al abrir la mini app (`POST /refresh`) y otra cada 5 minutos, en un hilo propio del servidor: la primera a los 10 segundos de arrancar y cada una 5 minutos después de terminar la anterior. Solo hay una a la vez: si se pide mientras hay otra en marcha, espera a que termine. Un fallo en el hilo no lo para: se registra sin su contenido y el hilo sigue con la siguiente. La propiedad de sistema `cajonsastre.prchecks.refreshSeconds` (1 a 3600) cambia el intervalo, solo para las pruebas manuales. |
| SP-15 | La mini app no emite notificaciones ni abre consolas. En el registro del shell solo queda cuántos PR se han añadido, actualizado y cerrado; ni el token, ni repositorios, ni títulos, ni ramas, ni URL (S-21). |

## Comprobaciones

| ID | Requisito |
|---|---|
| SP-20 | Cada PR tiene cinco comprobaciones, en este orden: CR Automático (`autoReview`), Sonar (`sonar`), CR Manual (`manualReview`), QA (`qa`) y Demo (`demo`). Cada una tiene uno de cuatro estados: «No hecho» (`todo`, gris), «Requiere trabajo» (`rework`, amarillo), «Completado» (`done`, verde) y «No aplica» (`na`, verde). Todas empiezan en «No hecho», también Demo, y cualquiera puede quedar en «No aplica». |
| SP-21 | `PUT /pulls/<id>/checks/<comprobación>` con `{"status": "done"}` guarda ese estado en el momento y devuelve el PR (SP-30). Sirve para los abiertos y para los del historial. Una comprobación desconocida responde 400 `invalid_check`; un estado desconocido o un cuerpo que no es JSON, 400 `invalid_status`; un PR que no existe, 404 `not_found`. No contacta con Bitbucket. |
| SP-22 | Un PR está **listo** (`ready`) si sus cinco comprobaciones están en «Completado» o «No aplica». |

## Lista e historial

| ID | Requisito |
|---|---|
| SP-30 | `GET /pulls` devuelve `{"open": […], "closed": […], "refreshedAt": …, "error": …}`: los abiertos del más antiguo al más reciente por fecha de creación, el historial del más reciente al más antiguo por fecha de cierre, la hora de la última actualización correcta (o `null`) y el último error (o `null`, SP-13). De cada PR: su identificador en la mini app (`id`), `repository`, `number`, `title`, `sourceBranch`, `destinationBranch`, `link`, `createdOn`, `state` (`OPEN`, `MERGED`, `DECLINED`, `SUPERSEDED`, `UNTRACKED` o `MISSING`), `closedAt`, `checks` con el estado de cada comprobación y `ready` (SP-22). No contacta con Bitbucket. `POST /refresh` hace una actualización y devuelve lo mismo, o el error de SP-06. |
| SP-31 | El historial no se borra solo. `DELETE /closed/<id>` quita un PR del historial: 404 `not_found` si no existe y 409 `pull_open` si está abierto. `DELETE /closed` vacía el historial y devuelve `{"deleted": <n>}`. Si un PR quitado vuelve a llegar abierto (por ejemplo, al volver a añadir su repositorio), se añade como nuevo (SP-11). |

## Interfaz

| ID | Requisito |
|---|---|
| SP-40 | La mini app tiene tres secciones: «Abiertos», «Cerrados» y «Conexión». Mientras falte algún campo obligatorio, abre en «Conexión» y lo dice. |
| SP-41 | «Conexión» muestra el token y los repositorios, uno por línea, con «Guardar» y «Probar conexión». El token no se muestra nunca: si hay uno guardado, el campo lo dice y dejarlo vacío lo conserva; si no, explica qué token crear y con qué permisos. Las líneas en blanco se ignoran. Un error de formato se muestra junto a su campo. |
| SP-42 | «Abiertos» muestra al abrirse lo guardado y lanza una actualización (`POST /refresh`); «Actualizar» lanza otra. Indica la hora de la última actualización correcta («Sin actualizar todavía» si no hay ninguna) y, si falló, su error. La tabla tiene «PR» (el título, que enlaza al PR, y debajo el repositorio, el número y las ramas) y una columna por comprobación, con su estado en el color de SP-20. Un PR listo se marca «Listo» y no cambia de sitio. Sin ninguno, dice «No tienes PR abiertos en los repositorios configurados». |
| SP-43 | El estado de una comprobación se cambia en su celda, y se guarda en el momento (SP-21). Si no se puede guardar, la celda vuelve al estado anterior y se avisa con el error (U-05). |
| SP-44 | «Cerrados» muestra el historial con la misma tabla, el estado de cierre («Mezclado», «Rechazado», «Sustituido», «Fuera de seguimiento» o «No encontrado»), la fecha de cierre y «Quitar» en cada fila; arriba, «Vaciar historial», que pide confirmación. Sin ninguno, dice «No hay PR cerrados». |
| SP-45 | Mientras la mini app está a la vista vuelve a pedir `GET /pulls` cada 60 segundos, para mostrar lo que trae el hilo de SP-14; oculta, no pide nada (N-05). Al volver a verse, pide los PR y lanza una actualización. |

## API

Todas las rutas cuelgan de `/api/apps/prchecks` (P-06) y siguen A-01 a A-03.

| Método | Ruta | Descripción |
|---|---|---|
| GET | /config | La conexión sin el token, con `tokenSet` y `missing` (SP-01 a SP-04) |
| PUT | /config | Guarda la conexión (SP-02, SP-07). 400 `invalid_config` |
| POST | /connection/test | Prueba la conexión (SP-05). 409 `not_configured`, 502 `bitbucket_error` o `bitbucket_unreachable` |
| GET | /pulls | Los abiertos y el historial (SP-30) |
| POST | /refresh | Una actualización (SP-10 a SP-14); responde como `GET /pulls`. 409 `not_configured`, 502 |
| PUT | /pulls/{id}/checks/{check} | `{"status": "done"}` (SP-21). 400 `invalid_check` o `invalid_status`, 404 `not_found` |
| DELETE | /closed/{id} | Quita un PR del historial (SP-31). 404 `not_found`, 409 `pull_open` |
| DELETE | /closed | Vacía el historial (SP-31) |

## Datos

Base propia `data.db` (P-08), migraciones en `db/apps/prchecks/`:

- `pull`: un PR por repositorio y número (`UNIQUE (repository, number)`), con el repositorio en minúsculas, los datos de SP-11, el estado, la fecha de cierre y una columna por comprobación con su estado (`todo` por defecto).

## Fuera de alcance

- Cambiar, comentar o aprobar nada en Bitbucket.
- Leer de verdad el resultado de Sonar, de los pipelines o de las revisiones: las marcas las pone el usuario.
- PR de otros autores, o de un workspace entero sin decir los repositorios.
- Comprobaciones configurables, notas o comentarios por PR.
- Notificaciones o avisos de PR nuevos o cerrados.
- Bitbucket Data Center, GitHub, GitLab y otros servidores.
- Compartir la conexión con «Reenviar PR»: cada mini app guarda la suya (P-18).
