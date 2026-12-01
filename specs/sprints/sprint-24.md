# Sprint 24: «Reenviar PR» en Bitbucket Cloud

## Objetivo

Que «Reenviar PR» siga funcionando después de que el equipo migrara de Bitbucket Data Center a Bitbucket Cloud. La mini app pasa a la API REST 2.0 de Cloud con un token de API de la cuenta del usuario, y deja de anotar el PR rechazado, porque Cloud solo deja editar los abiertos (ADR-0043). Lo que se hace con `git` no cambia.

## Requisitos cubiertos

- Reenviar PR: RP-01, RP-02, RP-04 a RP-06, RP-10, RP-12, RP-13, RP-21, RP-24, RP-28, RP-32, RP-34, RP-36, RP-41 y RP-44 (cambiados), con «Fuera de alcance».
- Seguridad: S-15 (cambiado). Constitución: principio 4.

Documentos: [requisitos/resubmit.md](../requisitos/resubmit.md), [ADR-0043](../decisiones/ADR-0043-reenviar-pr-en-bitbucket-cloud.md), [ADR-0023](../decisiones/ADR-0023-mini-app-reenviar-pr.md) y [ADR-0024](../decisiones/ADR-0024-anotar-el-pr-anterior.md) (sustituida).

## Tareas

1. **Especificación.** ADR-0043, ADR-0024 sustituida, los requisitos, la constitución, S-15, la arquitectura, CLAUDE.md y este sprint.
2. **Servidor (`apps/resubmit/`):**
   - `ResubmitConfig`: `workspace`, `repoSlug`, `token`, `dir`, `targetBranch` y `branchPrefix`; sin `baseUrl`, `projectKey` ni `username`.
   - `ConfigStore`: la conexión antigua de Data Center conserva lo que sirve y pierde el token (RP-01).
   - `Bitbucket`: la API 2.0. El usuario de `GET /user`, la lista filtrada con `q` que sigue `next`, el detalle del PR, la creación y los errores de Cloud. Sin anotar.
   - `JobRunner`: pide el detalle antes de subir y deja de anotar. Sin `annotated`.
3. **Interfaz (`frontend/src/apps/resubmit/`):** el formulario con los campos nuevos y la ayuda del token; sin «PR anterior anotado».
4. **Pruebas:** `FakeBitbucket` simula la API 2.0; `ResubmitAppTest`, `ResubmitGitTest`, `BranchesTest` y `resubmitApp.test.tsx` se adaptan.
5. **Verificación.** `./mvnw verify` en verde y la aplicación arrancada con datos aislados.

## Criterios de aceptación

- `./mvnw verify` termina en verde.
- «Conexión» pide workspace, repositorio, token y carpeta, y explica qué token crear.
- «Probar conexión» dice el repositorio y el nombre del dueño del token.
- La lista y el trabajo solo llaman a `https://api.bitbucket.org/2.0`, con `Bearer`, y nunca a otra dirección aunque `next` apunte a ella.
- Un PR reenviado se crea con el título, la descripción con «Procede de: …» y los revisores del rechazado, que no se modifica.

## Resultado

Fecha: 2026-12-01. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows con datos aislados. Sin commit. Falta comprobarlo con el Bitbucket Cloud real del usuario.

### Hecho

- **Especificación.** ADR-0043; ADR-0024 sustituida y ADR-0023 enlazada a la nueva; `resubmit.md` reescrito para Cloud; constitución (principio 4), S-15, `arquitectura.md` y CLAUDE.md.
- **Servidor.**
  - `ResubmitConfig`: `workspace`, `repoSlug`, `token`, `dir`, `targetBranch` y `branchPrefix`. `legacy`/`fromLegacy` y `ConfigStore` leen la conexión de Data Center sin su token.
  - `Bitbucket`, sobre la API 2.0:
    - `user` (`GET /user`) y `repository`.
    - `pullRequests`: los cuatro estados, `q` por rama destino y `author.uuid`, `sort=-created_on` y `next` solo si es la misma ruta (`nextPage`).
    - `pullRequest` (el detalle) y `create`: un 400 con revisores se reintenta sin ellos.
    - Errores de Cloud (`error.message`). `annotate` desaparece.
  - `JobRunner`:
    - Pide el detalle del PR antes de crear la copia aparte.
    - Ya no anota el PR anterior: `PrResult` pierde `annotated` y el resumen pierde «sin anotar».
    - `origin` se compara con `<workspace>/<repositorio>`.
  - `Candidates` ya no da los revisores.
  - «Probar conexión» devuelve también el nombre del usuario.
- **Interfaz.**
  - El formulario tiene Workspace, Repositorio, Token, Carpeta, Rama destino y Prefijo, con la ayuda del token y sus permisos.
  - «Probar conexión» dice el repositorio y el usuario, y la lista indica de qué repositorio salen los PR.
  - Desaparece «PR anterior anotado».
- **Pruebas.**
  - `FakeBitbucket` simula la API 2.0: la lista sin revisores, `next`, hash abreviado y un PR cerrado que no se puede cambiar.
  - `BranchesTest` (9): lectura de un PR de Cloud, `nextPage`, `SUPERSEDED` y `origin` de bitbucket.org.
  - `ResubmitAppTest` (11): la conexión antigua y un `next` ajeno.
  - `ResubmitGitTest` (7): el PR rechazado no se toca, y si el detalle no se puede leer no se sube nada.
  - `resubmitApp.test.tsx` (11).

### Verificación

- `./mvnw verify` en verde: 651 pruebas del servidor (19 omitidas, como antes) y 554 de la interfaz.
- Aplicación arrancada con datos aislados y una conexión de Data Center en `config.json`:
  - Abre en «Conexión» con «Falta configurar: Workspace, Token».
  - Conserva repositorio, carpeta, rama destino y prefijo.
  - Al guardar workspace y token, el fichero queda en el formato nuevo, sin `baseUrl`, proyecto ni usuario, y el token no aparece en el registro.
- No se pulsó «Probar conexión» ni se listaron PR, para no contactar con Bitbucket Cloud con datos inventados. El filtro `q` por `author.uuid` y el `Bearer` con un token de API se han tomado de la documentación de Atlassian; falta confirmarlos con el Bitbucket real del usuario.
