# Requisitos de seguridad

CajonSastre es un único proceso que sirve su interfaz en la propia máquina. Estas protecciones valen para el shell y para todas las mini apps; ninguna mini app las relaja.

## Servidor local

| ID | Requisito |
|---|---|
| S-10 | El servidor escucha solo en 127.0.0.1. |
| S-11 | Se valida la cabecera Host (`127.0.0.1:puerto` o `localhost:puerto`); cualquier otra se rechaza con 403. |
| S-12 | Al arrancar se genera un token aleatorio. Se entrega en el HTML inicial y es obligatorio en la cabecera `X-CajonSastre-Token` de toda llamada a `/api`, salvo `GET /api/health` y las rutas externas de una mini app (`/api/apps/<id>/external/…`, P-34), que exigen en su lugar la clave de su cliente en `X-CajonSastre-Key` y no aceptan el token (ADR-0038). |
| S-13 | Se valida Origin en las peticiones que modifican estado (POST, PUT, PATCH, DELETE): solo `http://127.0.0.1:puerto` o `http://localhost:puerto`. Sin Origin (clientes que no son navegador) se acepta y el token sigue siendo obligatorio. En las rutas externas de una mini app (P-34), con cualquier método, el único Origin admitido es el de su cliente, y sin Origin se acepta con su clave. No se emiten cabeceras CORS. |
| S-14 | Cabecera CSP: `default-src 'self'; img-src 'self' data:`. Ningún recurso se carga de internet: todo va empaquetado. |
| S-15 | Sin telemetría ni llamadas a servicios externos, salvo los destinos autorizados (constitución, principio 4). La búsqueda de actualizaciones solo contacta con GitHub si el usuario ha guardado la URL de su repositorio y pulsa un botón, y no envía ningún dato suyo (R-11, R-12, R-20 a R-22). Ocho mini apps tienen un destino autorizado. «Gestask» lee y guarda las tareas del usuario en el proyecto de Supabase escrito en su «Conexión», solo en `auth-login` y en una lista cerrada de funciones, y guarda su contraseña en un fichero privado (GT-01, GT-17, ADR-0020). «Base de datos» lee de S3 con el comando `aws` del usuario, solo dentro de un trabajo que él inicia, y no guarda credenciales (BD-20, ADR-0011). «Repositorios» trae cambios de los servidores git de los repositorios configurados con el comando `git` del usuario (`fetch`, `pull` y `clone`), solo dentro de un trabajo que él inicia, sin enviar nada y sin guardar credenciales (RG-21, RG-22, ADR-0019). «Reenviar PR» lista los PR del usuario y crea los nuevos en Bitbucket Cloud (`api.bitbucket.org`), en el workspace y el repositorio escritos en su «Conexión», con un token que guarda en un fichero privado, sin cambiar los rechazados, y sube al servidor git del repositorio solo las ramas nuevas que crea, sin forzar ni sustituir ninguna, con el comando `git` del usuario y solo dentro de un trabajo que él inicia (RP-03, RP-10, RP-27, RP-28, RP-36, ADR-0023, ADR-0043). «Seguimiento de PR» lee de Bitbucket Cloud (`api.bitbucket.org`), solo con `GET`, el usuario del token y los PR abiertos de los repositorios escritos en su «Conexión», con un token que guarda en un fichero privado, y no cambia nada en Bitbucket; lo hace al pulsar «Actualizar», al abrirse y cada 5 minutos sin que el usuario pulse nada (SP-03, SP-06, SP-10, SP-14, ADR-0044). «Tableros Jira» consulta proyectos, estados y tickets en el sitio de Jira Cloud escrito en su «Conexión», solo con `GET`, la búsqueda `POST /rest/api/3/search/jql` y el historial `POST /rest/api/3/changelog/bulkfetch`, con un token que guarda en un fichero privado, y no cambia nada en Jira; además, cada 5 minutos y sin que el usuario pulse nada, consulta los tickets de los tableros en los que él marcó «Avisar de cambios», con esas mismas llamadas (JR-03, JR-05, JR-24, JR-100, JR-101, ADR-0027, ADR-0041, ADR-0042). «Registrar trabajo» no se conecta a Jira: su extensión, en el Chrome del usuario y con la sesión de este, abre los tickets del sitio escrito en su «Conexión» y registra en ellos el trabajo que el usuario pidió, sin token y sin otros cambios (RT-30 a RT-33, ADR-0037). «Lootboxes» descarga de PokéAPI (`graphql.pokeapi.co` y `raw.githubusercontent.com`) los datos y los sprites de los 151 Pokémon de la primera generación, una sola vez, cuando el usuario pulsa «Descargar la Pokédex», y no envía ningún dato suyo (LB-34 a LB-36, ADR-0046). |
| S-16 | Una mini app solo puede registrar rutas dentro de su espacio `/api/apps/<id>/` (P-06). |

## Credenciales y registro

| ID | Requisito |
|---|---|
| S-20 | Los ficheros con secretos (`instance.json` y los que guarde una mini app en su carpeta de configuración) se escriben con permisos 600 en sistemas POSIX (P-09). |
| S-21 | El registro no contiene datos del usuario de ninguna mini app; solo identificadores, estados y errores. |

## Reglas del repositorio público

| ID | Requisito |
|---|---|
| S-30 | Ningún dato real: ni nombres de bases de datos, tablas, tareas o personas reales. |
| S-31 | Ejemplos y pruebas usan datos inventados y genéricos. |
| S-32 | Sin nombres de máquina, usuarios, contraseñas ni rutas personales. Los ejemplos usan marcadores. |
| S-33 | El README describe qué hace la aplicación de forma genérica. No menciona su origen, su motivo ni otros proyectos. |
| S-34 | `.gitignore` excluye datos, configuración, registros, `*.db`, exportaciones `*.zip`, claves `*.pem` y `.env`. La clave privada de firma de las versiones solo está en un secreto de GitHub Actions (R-04). |
| S-35 | Mensajes de commit neutros y en español. |
