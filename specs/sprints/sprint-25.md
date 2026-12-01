# Sprint 25: mini app «Seguimiento de PR»

## Objetivo

Una mini app nueva, «Seguimiento de PR» (`prchecks`), que lee de Bitbucket Cloud los PR abiertos del usuario en los repositorios que configure. En cada uno, el usuario marca cómo van sus cinco comprobaciones: CR Automático, Sonar, CR Manual, QA y Demo. Los PR que se cierran pasan a un historial (ADR-0044).

## Requisitos cubiertos

- Seguimiento de PR: SP-01 a SP-45.
- Seguridad: S-15 (cambiado). Constitución: principio 4.

Documentos: [requisitos/prchecks.md](../requisitos/prchecks.md) y [ADR-0044](../decisiones/ADR-0044-mini-app-seguimiento-de-pr.md).

## Tareas

1. **Especificación.** Los requisitos, ADR-0044, la constitución, S-15, la arquitectura, CLAUDE.md y este sprint.
2. **Servidor (`apps/prchecks/`):**
   - `PrChecksConfig` y `ConfigStore`: el token y los repositorios.
   - `Transport`, `HttpTransport` y `Bitbucket`: solo `GET`, siguiendo `next` solo si apunta a la misma ruta.
   - `PullMapper`, `Pulls` y la migración `db/apps/prchecks/V001__initial.sql`.
   - `Refresher`: la actualización, todo o nada, y su hilo cada 5 minutos.
   - `PrChecksApp` con sus rutas, y su manifiesto en `AppCatalog`.
3. **Interfaz (`frontend/src/apps/prchecks/`):** «Abiertos», «Cerrados» y «Conexión»; el icono `prchecks.svg`.
4. **Pruebas:** `FakeBitbucket`, `PrChecksAppTest`, `AppCatalogTest` y `prChecksApp.test.tsx`.
5. **Verificación.** `./mvnw verify` en verde y la aplicación arrancada con datos aislados.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- «Conexión» pide el token y los repositorios, y explica qué token crear.
- La mini app solo hace `GET` a `https://api.bitbucket.org/2.0`, con `Bearer`, y nunca a otra dirección aunque `next` apunte a ella.
- Un PR nuevo aparece con sus cinco comprobaciones en «No hecho»; cambiar una la guarda en el momento y sigue ahí al reiniciar.
- Un PR mezclado o rechazado pasa a «Cerrados» con sus marcas; un fallo de Bitbucket no cambia nada.

## Resultado

Fecha: 2026-12-01. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows con datos aislados. Sin commit. Falta comprobarlo con el Bitbucket Cloud real del usuario.

### Hecho

- **Especificación.** `requisitos/prchecks.md` (SP-01 a SP-45), ADR-0044, la constitución (principio 4), S-15, `arquitectura.md`, CLAUDE.md y el README.
- **Servidor (`apps/prchecks/`).**
  - `PrChecksConfig` y `ConfigStore`: el token y de 1 a 20 repositorios, sin repetir.
  - `Transport` solo tiene `get`, así que la mini app no puede escribir en Bitbucket. `HttpTransport` no sigue redirecciones.
  - `Bitbucket`: `GET /user`, el repositorio, los PR abiertos del dueño del token (`q=author.uuid=…`, hasta 200 por repositorio, y `next` solo si es la misma ruta) y un PR por su número.
  - `PullMapper` y `Pulls`, sobre `V001__initial.sql`: un PR por repositorio y número, con sus cinco comprobaciones.
  - `Refresher`:
    - Una actualización cada vez, todo o nada, con el último error y la hora en memoria.
    - Al guardar la conexión, los PR abiertos de los repositorios quitados pasan al historial («Fuera de seguimiento»).
    - Hilo `prchecks-refresh` cada 5 minutos (`cajonsastre.prchecks.refreshSeconds` para las pruebas manuales).
  - `PrChecksApp` y su manifiesto en `AppCatalog`.
- **Interfaz (`frontend/src/apps/prchecks/`).**
  - «Abiertos», «Cerrados» y «Conexión».
  - Una celda por comprobación con el color de su estado, guardado en el momento y devuelto al estado anterior si falla. «Listo» con las cinco en verde.
  - «Vaciar historial» con confirmación.
  - El icono `prchecks.svg`.
  - Una respuesta en vuelo no pisa un cambio local: si una actualización llega tarde, se vuelve a pedir la lista.
- **Pruebas.**
  - `FakeBitbucket` propio.
  - `PrChecksAppTest` (19): conexión, formato, `Bearer`, errores, `next` ajeno, PR de otro autor, cierre por número, todo o nada, el hilo, repositorios quitados y vueltos a añadir, marcas que sobreviven a un reinicio e historial.
  - `AppCatalogTest` (once mini apps).
  - `prChecksApp.test.tsx` (14).

### Verificación

- `./mvnw verify` en verde: 670 pruebas del servidor (19 omitidas, como antes) y 568 de la interfaz.
- Aplicación arrancada con datos aislados, con cinco PR inventados escritos en su base y un proxy que no existe (`-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=9`), para que nada saliera a Bitbucket:
  - Sin conexión abre en «Conexión» con «Falta configurar: Token, Repositorios».
  - Al guardar, las líneas en blanco se ignoran y el fichero queda con el token y los repositorios. El token no aparece en el registro.
  - «Probar conexión» y «Actualizar» dicen «No hay contacto con Bitbucket», y la lista guardada se sigue viendo con el error. El hilo, cada 20 s, registra solo `bitbucket_unreachable`.
  - Los colores de cada estado, «Listo», el cambio de una marca que se conserva al recargar, el historial con su estado y su fecha, un repositorio quitado que pasa a «Fuera de seguimiento» y «Vaciar historial».
- No se ha contactado con Bitbucket Cloud. El filtro `q=author.uuid` y el `Bearer` con un token de API son los mismos que usa «Reenviar PR» (ADR-0043); falta confirmarlos con el Bitbucket real del usuario.
