# Mini app «Lootboxes»

Abre, con una animación breve, los cofres que el usuario compra en la tienda de «Inventario» ([inventory.md](inventory.md), ADR-0047). Hay cofres de orbes, de Pokémon de la primera generación (ADR-0046) y especiales de cada rareza, que garantizan un Pokémon que falta. Lo que dan vuelve a «Inventario». Es una mini app de ocio: una distracción breve para la Daily que no debe notarse durante el trabajo (ADR-0026).

Todo lo que se haga en ella cabe en 20 minutos al día como mucho. No hay temporizador: es un límite de diseño, y cada función nueva se mide contra el presupuesto de ADR-0026. Prefijo de requisitos: **LB**.

## Identidad

`lootboxes`, «Lootboxes», «Abre los cofres de tu inventario», icono `chest`, color `orange`, categoría `leisure`. Base de datos propia (P-08).

## Cofres

LB-01 a LB-06 (cofres conseguidos con los PE) dejan de existir: ahora los PE dan tokens, en «Inventario» (IN-30 a IN-35, ADR-0047).

| ID | Requisito |
|---|---|
| LB-07 | Al arrancar y antes de responder a `GET /chests`, lee sus mensajes pendientes (P-30). Cada mensaje `chests-bought` de `inventory` (IN-43) trae cofres comprados: `{"chests": [{"id", "kind"}]}`. Se guardan sin abrir, en el orden en que llegan. Un cofre que ya se conoce, abierto o no, se ignora (P-30). |
| LB-08 | Un mensaje de otro tipo o de otra mini app, sin lista de cofres, o con un cofre sin `id` o de un tipo desconocido (LB-30), se descarta entero y va al registro sin su contenido (S-21). Cada mensaje se guarda en una transacción y después se confirma (`ack`). |
| LB-09 | **Paso a tokens (ADR-0047).** Una base anterior a los tokens tiene cofres conseguidos con PE. En el primer arranque envía a `inventory` un mensaje `chests-to-tokens`: `{"startedOn": "AAAA-MM-DD", "days": [{"date", "earned", "unopened"}]}`, con la fecha de inicio y, de cada día, los cofres que dio y los que siguen sin abrir (IN-34). Los que estaban sin abrir dejan de existir como cofres. El mensaje se envía una vez; si no se pudo, se reintenta como en LB-15. Los mensajes `effort-points` de `gestask` que quedaran sin leer se pasan a `inventory` tal cual, detrás del anterior. |

## Apertura

| ID | Requisito |
|---|---|
| LB-10 | `POST /chests/{id}/open` abre un cofre sin abrir según su tipo (LB-30): sortea lo que da, guarda la apertura y las recompensas en una transacción y responde con ellas. El azar es del servidor (`SecureRandom`). Un cofre que no existe responde 404 `chest_not_found`, y uno ya abierto, 409 `chest_opened`. |
| LB-11 | `POST /chests/open-all` abre todos los cofres sin abrir del tipo que dice el cuerpo, `{"kind": "<tipo>"}`, del más antiguo al más nuevo, cada uno como en LB-10 y todos en una transacción, y responde con las recompensas de cada uno. Sin tipo, o con otro, responde 400 `invalid_kind`. Sin cofres de ese tipo responde con la lista vacía. |
| LB-12 | **Tabla de botín, versión 1.** Cada recompensa se sortea por separado con estos pesos, sobre 10 000. Un objeto nuevo en una versión futura cambia esta tabla y se registra en un ADR. |
| LB-13 | Un cofre de orbes o de Pokémon da 1, 2 o 3 recompensas, cada número con probabilidad 1/3. |
| LB-14 | Tras guardar una apertura, envía a `inventory` un mensaje `chest-rewards` con el identificador del cofre y sus objetos: `{"chest": "<id>", "items": [{"id", "name", "rarity"}]}` (IN-01). Un Pokémon lleva además `"pokemon": <número>` y su `id` es `pokemon-NNN`, con el número en tres cifras (IN-07). |
| LB-15 | Un cofre cuyo mensaje no se pudo enviar queda pendiente de entrega y se reenvía al arrancar y antes de responder a `GET /chests`, en el orden en que se abrieron. La apertura no falla por eso. |

| Objeto | `id` | Rareza | Peso | Probabilidad |
|---|---|---|---|---|
| Orbe blanco | `orb-white` | `common` | 8000 | 80 % |
| Orbe verde | `orb-green` | `uncommon` | 1600 | 16 % |
| Orbe azul | `orb-blue` | `rare` | 320 | 3,2 % |
| Orbe morado | `orb-purple` | `epic` | 65 | 0,65 % |
| Orbe dorado | `orb-gold` | `legendary` | 15 | 0,15 % |

## Cofre de Pokémon

| ID | Requisito |
|---|---|
| LB-30 | **Tipos de cofre.** Cada cofre tiene un tipo desde que se compra: `basic`, de orbes; `pokemon`, de Pokémon de la primera generación, del 1 al 151; y `special-common`, `special-uncommon`, `special-rare`, `special-epic` y `special-legendary`, especiales de cada rareza (LB-39). |
| LB-31 | **Rarezas de los Pokémon, versión 1.** Cada uno de los 151 tiene una rareza fija, la de la tabla de abajo. Se calculó con los datos de PokéAPI del 2026-12-28: legendarios y singulares, `legendary`; del resto, ratio de captura de 45 o menos y suma de estadísticas base de 500 o más, `epic`; los demás de 45 o menos, `rare`; de 46 a 100, `uncommon`, y más de 100, `common`. No cambia aunque cambien esos datos. |
| LB-32 | Un cofre de Pokémon da de 1 a 3 recompensas (LB-13). Para cada una se sortea la rareza con los mismos pesos de LB-12 y después un Pokémon entre los de esa rareza, todos con la misma probabilidad. |
| LB-33 | **Repetidos.** Un Pokémon que ya salió, en un cofre anterior o antes en la misma apertura, se cambia por el orbe (LB-12) o por la ball de su rareza (la tabla de abajo), con probabilidad 1/2 cada uno. La respuesta dice en ese objeto a qué Pokémon sustituye (`duplicateOf`). |
| LB-34 | **Descarga de la Pokédex.** `POST /pokedex/download` pide a PokéAPI los 151 con su nombre, su categoría, su descripción y sus tipos en español de España (`es`), su altura y su peso, con una sola consulta a `https://graphql.pokeapi.co/v1beta2`, y el sprite de cada uno a `https://raw.githubusercontent.com/PokeAPI/sprites/master/sprites/pokemon/<número>.png`, hasta seis a la vez. La descripción es la de la versión `lets-go-pikachu`, la más reciente que las tiene todas, con los saltos de línea cambiados por espacios. |
| LB-35 | La descarga es todo o nada: se guarda en una transacción cuando están los 151 completos y cada sprite es un PNG de 32 KB como mucho. Si no hay contacto, responde 502 `pokeapi_unreachable`; ante otro estado, una redirección o datos incompletos, 502 `pokeapi_error`. En los dos casos no se guarda nada y se puede repetir. |
| LB-36 | «Lootboxes» solo se conecta a esos dos servidores, solo cuando el usuario pulsa «Descargar la Pokédex» y sin enviar ningún dato suyo. Con la Pokédex ya guardada, `POST /pokedex/download` responde bien sin conectarse, y no se vuelve a descargar nunca. |
| LB-37 | Sin la Pokédex, abrir un cofre de Pokémon o especial responde 409 `pokedex_missing` y no cambia nada. Los de orbes se abren igual. |
| LB-38 | La Pokédex guardada se envía a `inventory` en mensajes `pokedex` de 25 Pokémon como mucho, menos si no caben en un mensaje (P-29): `{"entries": [{"number", "name", "genus", "description", "types", "height", "weight", "rarity", "sprite"}]}` (IN-06). La altura va en decímetros, el peso en hectogramos y el sprite como `data:image/png;base64,…`. Lo que no se pudo enviar se reintenta en los mismos momentos que en LB-15, y no retiene la entrega de los cofres. |
| LB-39 | **Cofre especial.** Da un Pokémon de su rareza que todavía no haya salido, de cualquiera de las generaciones que haya en la aplicación (hoy, la primera), todos con la misma probabilidad. |
| LB-40 | Si al abrir un especial ya salieron todos los de su rareza, porque alguno salió después de comprarlo, da las 5 balls de esa rareza que costó (IN-41). |

| Ball | `id` | Rareza |
|---|---|---|
| Poké Ball | `ball-poke` | `common` |
| Super Ball | `ball-super` | `uncommon` |
| Ultra Ball | `ball-ultra` | `rare` |
| Lujo Ball | `ball-luxury` | `epic` |
| Master Ball | `ball-master` | `legendary` |

| Rareza | Pokémon | Números |
|---|---|---|
| `common` | 56 | 10, 11, 13, 14, 16, 17, 19, 20, 21, 23, 25, 27, 29, 30, 32, 33, 35, 37, 39, 41, 43, 44, 46, 48, 50, 52, 54, 56, 58, 60, 61, 63, 66, 69, 70, 72, 74, 75, 77, 79, 81, 84, 86, 88, 90, 92, 96, 98, 100, 104, 109, 111, 116, 118, 120, 129 |
| `uncommon` | 35 | 22, 24, 26, 28, 38, 40, 42, 47, 49, 51, 53, 55, 57, 59, 64, 65, 67, 73, 78, 80, 82, 87, 89, 91, 93, 97, 99, 101, 102, 105, 110, 112, 117, 119, 121 |
| `rare` | 36 | 1, 2, 4, 5, 7, 8, 12, 15, 18, 36, 45, 71, 76, 83, 85, 95, 106, 107, 108, 113, 114, 115, 122, 124, 125, 126, 128, 132, 133, 137, 138, 139, 140, 141, 147, 148 |
| `epic` | 19 | 3, 6, 9, 31, 34, 62, 68, 94, 103, 123, 127, 130, 131, 134, 135, 136, 142, 143, 149 |
| `legendary` | 5 | 144, 145, 146, 150, 151 |

## Interfaz

| ID | Requisito |
|---|---|
| LB-20 | Una sola pantalla, sin secciones: el número de cofres para abrir («3 cofres para abrir»), los tipos que hay (LB-28), un cofre dibujado, «Abrir» y «Abrir todos (N)», con los del tipo elegido. Los dos botones están desactivados sin cofres y mientras se abre uno. Sin cofres: «No hay cofres para abrir. Se compran con tokens en la Tienda del inventario.», con el enlace «Ir a la Tienda» (`#/apps/inventory/shop`). |
| LB-21 | «Abrir» abre el cofre más antiguo del tipo elegido (LB-10). Si la llamada falla, se dice el error con un aviso (U-05), el cofre sigue en la lista y no se muestra ninguna animación. |
| LB-22 | **Animación de un cofre.** El cofre tiembla, se abre con un destello del color de la mejor rareza obtenida y las recompensas aparecen una tras otra, cada una con su orbe, su ball o su Pokémon (LB-42), su nombre y su rareza. Dura 3 s como mucho. Pulsar, Enter, Espacio o Esc la salta al resultado final. |
| LB-23 | **«Abrir todos».** Pide confirmación diciendo cuántos cofres son y de qué tipo («Se abrirán 3 cofres de Pokémon.»), los abre (LB-11) y muestra un resumen con cuántos de cada objeto salieron, de la mejor rareza a la peor, con una animación de 2 s como mucho que también se puede saltar. |
| LB-24 | Con `prefers-reduced-motion`, o con la mini app oculta (N-05), no hay animación: se muestra directamente el resultado. |
| LB-25 | El resultado se queda a la vista, con el cofre que se abrió, hasta abrir otro o cerrar la mini app. Tiene el enlace «Ver inventario» (`#/apps/inventory`) o, si el cofre era de Pokémon o especial, «Ver Pokédex» (`#/apps/inventory/pokedex`). |
| LB-26 | Los colores de las rarezas son los del tema: `common` el texto, `uncommon` `green`, `rare` `blue`, `epic` `violet` y `legendary` `gold` (U-01). La rareza también se dice con texto («Común», «Poco común», «Raro», «Épico», «Legendario»), no solo con el color. |
| LB-27 | Si la carga falla, la pantalla dice el error con «Reintentar». Al volver a mostrarse la mini app (N-05), vuelve a pedir los cofres. No hay sondeos. |
| LB-28 | **Tipo de cofre.** Una opción por cada tipo del que haya cofres, con cuántos hay («Pokémon ×3»), en el orden de LB-30; el cofre dibujado cambia con la elegida, y «Abrir» y «Abrir todos» la usan. Está elegida la última que eligió el usuario (P-14) o, si no quedan de ese tipo, la primera. No se puede cambiar mientras se abre un cofre. |
| LB-41 | Sin la Pokédex (LB-34), se explica qué se descarga y de dónde, con el botón «Descargar la Pokédex»; con un cofre de Pokémon o especial elegido, «Abrir» y «Abrir todos» están desactivados. Mientras se descarga, el botón dice «Descargando…». Si falla, se dice el error con un aviso (U-05) y se puede volver a pulsar. |
| LB-42 | Un Pokémon conseguido se muestra con su sprite, su nombre, su rareza y su número («N.º 025»). Un repetido se muestra como el orbe o la ball que da, con «Pikachu repetido». En el resumen de «Abrir todos», si salió algún orbe o alguna ball de cofres de Pokémon, se dice «Los orbes y las balls son de Pokémon repetidos.» Si un especial devolvió sus balls (LB-40), se dice «Ya tenías todos los Pokémon de esa rareza: recuperas las balls.» |

## API de la mini app

Prefijo `/api/apps/lootboxes`.

| Método | Ruta | Qué hace |
|---|---|---|
| GET | /chests | Lee los mensajes (LB-07, LB-15) y devuelve los cofres sin abrir, del más antiguo al más nuevo, y si la Pokédex está descargada: `{"chests": [{"id", "kind"}], "pokedex": true}` |
| POST | /chests/{id}/open | Abre un cofre (LB-10): `{"chest": "<id>", "items": [{"id", "name", "rarity"}]}`. Un Pokémon lleva además `number` y `sprite`; un orbe o una ball que sustituye a un repetido, `duplicateOf` con el nombre del Pokémon (LB-33) |
| POST | /chests/open-all | Abre todos los de un tipo con `{"kind"}` (LB-11): `{"opened": [{"chest", "items"}]}` |
| POST | /pokedex/download | Descarga la Pokédex si falta (LB-34 a LB-36): `{"pokedex": true}` |

## Datos

```sql
-- V001 (db/apps/lootboxes/V001__initial.sql)
CREATE TABLE meta (
  key   TEXT PRIMARY KEY,          -- started_on, hasta el paso a tokens (LB-09)
  value TEXT NOT NULL
);

CREATE TABLE day_points (
  day    TEXT PRIMARY KEY,         -- AAAA-MM-DD
  points REAL NOT NULL,            -- los mayores PE recibidos para ese día
  chests INTEGER NOT NULL          -- cofres creados para ese día, de 0 a 8
);

CREATE TABLE chest (
  id         TEXT PRIMARY KEY,     -- UUID (LB-14)
  earned_on  TEXT NOT NULL,        -- AAAA-MM-DD
  seq        INTEGER NOT NULL,     -- 1 a 8 dentro del día
  opened_at  TEXT,                 -- ISO-8601 UTC; null si no se ha abierto
  delivered  INTEGER NOT NULL DEFAULT 0,  -- 1 cuando el mensaje a «Inventario» quedó guardado
  UNIQUE (earned_on, seq)
);

CREATE TABLE reward (
  chest_id TEXT NOT NULL REFERENCES chest (id),
  position INTEGER NOT NULL,       -- 1 a 5
  item_id  TEXT NOT NULL,          -- de la tabla de botín (LB-12), una ball (LB-33) o pokemon-NNN (LB-14)
  PRIMARY KEY (chest_id, position)
);

-- V002 (db/apps/lootboxes/V002__pokemon.sql)
CREATE TABLE pokemon (               -- vacía hasta la descarga (LB-34) y después con los 151
  number      INTEGER PRIMARY KEY,   -- 1 a 151
  name        TEXT NOT NULL,
  genus       TEXT NOT NULL,         -- la categoría, como «Pokémon Ratón»
  description TEXT NOT NULL,
  types       TEXT NOT NULL,         -- uno o dos nombres, separados por comas
  height      INTEGER NOT NULL,      -- decímetros
  weight      INTEGER NOT NULL,      -- hectogramos
  sprite      TEXT NOT NULL,         -- data:image/png;base64,…
  delivered   INTEGER NOT NULL DEFAULT 0  -- 1 cuando el mensaje a «Inventario» quedó guardado (LB-38)
);

-- V003 (db/apps/lootboxes/V003__bought_chests.sql): los cofres se compran en «Inventario» (ADR-0047)
CREATE TABLE legacy_day (            -- lo que falta por pasar a tokens (LB-09); vacía después
  day      TEXT PRIMARY KEY,         -- AAAA-MM-DD
  earned   INTEGER NOT NULL,         -- cofres que dio el día
  unopened INTEGER NOT NULL          -- los que seguían sin abrir
);
-- se llena con day_points y chest, y se borran day_points y los cofres sin abrir

CREATE TABLE chest (                 -- sustituye a la de V001, con los cofres ya abiertos
  seq       INTEGER PRIMARY KEY,     -- el orden de llegada (LB-07)
  id        TEXT NOT NULL UNIQUE,    -- UUID (IN-43)
  kind      TEXT NOT NULL,           -- LB-30
  opened_at TEXT,                    -- ISO-8601 UTC; null si no se ha abierto
  delivered INTEGER NOT NULL DEFAULT 0  -- 1 cuando el mensaje a «Inventario» quedó guardado
);
```

Los Pokémon que ya salieron son las recompensas `pokemon-NNN` de `reward` (LB-33).

## Fuera de alcance

- Juegos, objetos o cofres distintos de los de LB-30.
- Volver a descargar la Pokédex, o descargarla en otro idioma.
- Comprar cofres desde aquí: se compran en la Tienda de «Inventario».
- Un temporizador o una ventana horaria de uso.
- Sonido.
