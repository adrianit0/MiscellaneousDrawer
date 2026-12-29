# Mini app «Inventario»

Lo que se consigue con el trabajo y lo que se compra con ello: los tokens que dan los PE cerrados en «Gestask», los cofres sin abrir, los orbes y las balls que salen de los cofres de «Lootboxes» ([lootboxes.md](lootboxes.md)), la Pokédex con los Pokémon conseguidos (ADR-0046) y la Tienda, donde se gasta (ADR-0047). Es una mini app de ocio (ADR-0026): se mira de un vistazo. Prefijo de requisitos: **IN**.

## Identidad

`inventory`, «Inventario», «Tokens, cofres, objetos, Pokédex y tienda», icono `inventory`, color `violet`, categoría `leisure`. Base de datos propia (P-08).

## Recepción

| ID | Requisito |
|---|---|
| IN-01 | Al arrancar y antes de responder a cualquiera de sus rutas, lee sus mensajes pendientes (P-30). Cada mensaje `chest-rewards` de `lootboxes` (LB-14) trae un cofre y sus objetos: `{"chest": "<id>", "items": [{"id", "name", "rarity"}]}`. Cada objeto suma 1 a su cantidad, y el cofre deja de estar sin abrir (IN-43). |
| IN-02 | Cada cofre se suma una sola vez: se guarda su identificador, y un mensaje de un cofre ya recibido se confirma sin sumar nada (P-30). |
| IN-03 | El nombre y la rareza de un objeto son los del último mensaje que lo trajo. Una rareza fuera de la lista de LB-26 se guarda como `common`, para no perder el objeto. |
| IN-04 | Un mensaje de otro tipo, de otra mini app, sin cofre, con un objeto sin `id` o sin nombre, con un número de Pokémon fuera de 1 a 151, o con una ficha de la Pokédex incompleta, se descarta entero sin sumar nada y va al registro sin su contenido (S-21). Los de los tokens tienen sus propias comprobaciones (IN-32). |
| IN-05 | Cada mensaje se procesa y se guarda en una transacción, y después se confirma (`ack`). |
| IN-06 | Cada mensaje `pokedex` de `lootboxes` (LB-38) trae fichas de la Pokédex, que se guardan por su número. Una ficha repetida sustituye a la anterior. «Inventario» no se conecta a internet: es la única forma de recibirlas. |
| IN-07 | Un objeto de un cofre con `pokemon` (LB-14) es un Pokémon conseguido: se guarda su número con la fecha y no cuenta como objeto (IN-10). Uno que ya se tenía conserva su fecha. No depende de que su ficha haya llegado antes. |

## Tokens

Sustituyen a los cofres que daban los PE (LB-01 a LB-06, ADR-0047).

| ID | Requisito |
|---|---|
| IN-30 | En su primer arranque con tokens guarda la fecha local de ese día como fecha de inicio. Los días anteriores nunca dan tokens, salvo los que traiga el paso de los cofres antiguos (IN-34). |
| IN-31 | Cada mensaje `effort-points` de `gestask` (GT-120) dice los PE cerrados de un día: `{"date": "AAAA-MM-DD", "points": N}`. Los tokens de ese día son `min(8, ⌊N⌋)`. Si son más que los que ya dio ese día, se suman los que faltan; si son menos, no se quita ninguno. Procesar dos veces el mismo mensaje no da más tokens (P-30). También se aceptan los que pasa `lootboxes` (LB-09). |
| IN-32 | Un mensaje con un día anterior a la fecha de inicio o posterior a hoy, con `points` que no es un número mayor o igual que 0, o de otra mini app, se descarta sin dar tokens y va al registro sin su contenido (S-21). |
| IN-33 | Un token conseguido el día D se desbloquea a las 8:00, hora local, del día D+1. Hasta entonces se ve como bloqueado, con cuántos son y cuándo se desbloquean, y no se puede gastar. Los desbloqueados no caducan. |
| IN-34 | **Paso de los cofres antiguos.** El mensaje `chests-to-tokens` de `lootboxes` (LB-09) se aplica una sola vez. La fecha de inicio pasa a ser la de «Lootboxes» si es anterior. Cada día cuenta como que ya dio los tokens de sus cofres (`earned`), y los de los cofres abiertos (`earned − unopened`) cuentan como gastados: así quedan disponibles, o bloqueados hasta su hora, tantos tokens como cofres había sin abrir, y un día ya contado no vuelve a dar tokens. |
| IN-35 | Conseguir un token no se anuncia en ningún sitio: ni notificaciones (P-21), ni consolas (P-25), ni avisos, ni marcas en el lanzador o en «Gestask». Solo se ve al entrar en «Inventario». |

## Tienda y cofres

| ID | Requisito |
|---|---|
| IN-40 | `POST /shop/{producto}/buy` compra la cantidad que dice el cuerpo, `{"quantity": N}`, y responde con la Tienda actualizada. El precio se descuenta y lo comprado se añade en una transacción: o todo o nada. Un producto que no existe responde 404 `product_not_found`; una cantidad que no es un entero mayor que 0, 400 `invalid_quantity`, y sin tokens desbloqueados o balls suficientes, 409 `not_enough`. |
| IN-41 | **Productos y precios, versión 1.** Los de la tabla de abajo. Cambiar un precio o añadir un producto cambia esta tabla y se registra en un ADR. |
| IN-42 | **Límite de los especiales.** De cada rareza solo se pueden comprar tantos cofres especiales como Pokémon falten de ella, descontando los especiales de esa rareza sin abrir. Por encima responde 409 `none_missing`. Sin la Pokédex descargada no se sabe cuáles faltan, y responde 409 `pokedex_missing`. |
| IN-43 | Un cofre comprado tiene un UUID y su tipo (LB-30), se guarda en el inventario como sin abrir y se envía a `lootboxes` en un mensaje `chests-bought` de 500 cofres como mucho: `{"chests": [{"id", "kind"}]}` (LB-07). Los que no se pudieron enviar se reenvían al arrancar y antes de responder a cualquiera de sus rutas; la compra no falla por eso. Está sin abrir hasta que llega lo que dio (IN-01). |
| IN-44 | **Canje.** 3 balls de una rareza se cambian por 1 de la siguiente. La Master Ball no se puede cambiar. |

| Producto | Nombre | Precio | Qué da |
|---|---|---|---|
| `basic` | Cofre de orbes | 1 token | 1 cofre `basic` |
| `pokemon` | Cofre de Pokémon (1.ª generación) | 1 token | 1 cofre `pokemon` |
| `special-common` | Cofre especial común | 5 Poké Ball | 1 cofre `special-common` |
| `special-uncommon` | Cofre especial poco común | 5 Super Ball | 1 cofre `special-uncommon` |
| `special-rare` | Cofre especial raro | 5 Ultra Ball | 1 cofre `special-rare` |
| `special-epic` | Cofre especial épico | 5 Lujo Ball | 1 cofre `special-epic` |
| `special-legendary` | Cofre especial legendario | 5 Master Ball | 1 cofre `special-legendary` |
| `ball-super` | Super Ball | 3 Poké Ball | 1 Super Ball |
| `ball-ultra` | Ultra Ball | 3 Super Ball | 1 Ultra Ball |
| `ball-luxury` | Lujo Ball | 3 Ultra Ball | 1 Lujo Ball |
| `ball-master` | Master Ball | 3 Lujo Ball | 1 Master Ball |

## Interfaz

| ID | Requisito |
|---|---|
| IN-10 | Sección «Objetos»: el total de lo que se tiene (tokens desbloqueados, cofres sin abrir, balls y orbes) y una cuadrícula por grupo, sin los grupos vacíos: «Tokens y cofres», «Balls» y «Orbes». Cada tarjeta muestra su dibujo, el nombre y la cantidad («×12»). Las balls y los orbes van de la mejor rareza a la peor, con el color de su rareza (LB-26) y su nombre en texto; los cofres, en el orden de IN-41. De lo que ya no queda ninguno no hay tarjeta. |
| IN-11 | Sin nada, ni siquiera tokens bloqueados: «Tu inventario está vacío. Los tokens se consiguen con los PE cerrados en Gestask y se gastan en la Tienda.» |
| IN-12 | Al pasar el ratón o con el foco en la tarjeta de un orbe o una ball, se ve la fecha en que se consiguió el primero y el último (U-02). |
| IN-13 | Tres secciones, «Objetos» (la subruta vacía), «Pokédex» (`/pokedex`) y «Tienda» (`/shop`), con la elegida en la miga de pan (N-07). |
| IN-14 | Sección «Pokédex»: cuántos hay conseguidos («37 / 151») y una cuadrícula con los 151 en orden numérico. Uno conseguido muestra su número («N.º 025»), su sprite, su nombre y su rareza con texto y color (LB-26). |
| IN-15 | Uno que falta muestra su número, solo su silueta en gris y «???» por nombre, y no se puede pulsar. La API no da de él nada más que el número y el sprite. |
| IN-16 | Pulsar uno conseguido abre su ficha: número, nombre, sprite, categoría, tipos, descripción, altura en metros, peso en kilos, rareza y la fecha en que se consiguió (U-02). Se cierra con «Cerrar», con Esc o pulsando fuera. |
| IN-17 | Sin la Pokédex descargada: «La Pokédex todavía no está descargada. Se descarga en Lootboxes.», con el enlace «Ir a Lootboxes» (`#/apps/lootboxes`). |
| IN-18 | La tarjeta de los tokens dice cuántos hay desbloqueados y, por cada día, los bloqueados: «5 bloqueados hasta el 29/12/2026 08:00» (IN-33, U-02). Con cofres sin abrir, el grupo tiene el enlace «Abrir cofres» (`#/apps/lootboxes`). |
| IN-22 | Sección «Tienda»: arriba, los tokens desbloqueados y las balls de cada tipo; debajo, los productos en tres grupos, «Cofres», «Cofres especiales» y «Canjear balls». Cada producto muestra su dibujo, su nombre, qué da y su precio. |
| IN-23 | Cada producto tiene «Comprar», que compra 1, y «Comprar todo (N)», con los que alcanzan (IN-40, IN-42); en el canje dicen «Canjear» y «Canjear todo (N)». Los dos están desactivados si no alcanza para ninguno y mientras se compra. «Comprar todo» y «Canjear todo» piden confirmación diciendo qué se gasta y qué se recibe. |
| IN-24 | Tras una compra se dice con un aviso (U-05) y se actualizan los números. Tras comprar cofres, la Tienda tiene el enlace «Abrir cofres» (`#/apps/lootboxes`). Si falla, se dice el error con un aviso y se vuelven a pedir los datos. |
| IN-25 | Un cofre especial dice cuántos Pokémon faltan de su rareza («Te faltan 12»). Si no se puede comprar por eso, dice por qué: «Ya tienes todos los de esta rareza», «Tus cofres sin abrir ya cubren los que te faltan» o «Falta descargar la Pokédex en Lootboxes». |
| IN-20 | Si la carga falla, la pantalla dice el error con «Reintentar». |
| IN-21 | Al volver a mostrarse la mini app (N-05), vuelve a pedir los datos de su sección: así aparecen los de un cofre abierto en «Lootboxes» con el inventario abierto en otra pestaña. No hay sondeos. |

## API de la mini app

Prefijo `/api/apps/inventory`.

| Método | Ruta | Qué hace |
|---|---|---|
| GET | /items | Lee los mensajes (IN-01) y devuelve lo que hay: `{"tokens": {"available", "locked": [{"count", "unlocksAt"}]}, "chests": [{"kind", "name", "count"}], "items": [{"id", "name", "rarity", "count", "firstAt", "lastAt"}]}` |
| GET | /pokedex | Lee los mensajes (IN-01) y devuelve la Pokédex en orden numérico: `{"entries": [{"number", "sprite", "caught"}]}`. `caught` es `null` si falta (IN-15) o `{"name", "genus", "description", "types", "height", "weight", "rarity", "caughtAt"}`. Sin descargar, `entries` está vacía (IN-17) |
| GET | /shop | Lee los mensajes (IN-01) y devuelve la Tienda: `{"tokens", "balls": [{"id", "name", "rarity", "count"}], "products": [{"id", "name", "price": {"id", "name", "count"}, "max", "missing", "blocked"}]}`. `max` es cuántos se pueden comprar; `missing`, solo en los especiales, cuántos Pokémon faltan de su rareza, y `blocked`, por qué no se puede comprar un especial (IN-25): `complete`, `covered` o `pokedex_missing` |
| POST | /shop/{producto}/buy | Compra con `{"quantity"}` (IN-40) y devuelve la Tienda, como `GET /shop` |

## Datos

```sql
-- V001 (db/apps/inventory/V001__initial.sql)
CREATE TABLE item (
  id       TEXT PRIMARY KEY,       -- el de la tabla de botín (LB-12)
  name     TEXT NOT NULL,
  rarity   TEXT NOT NULL,          -- common, uncommon, rare, epic o legendary
  count    INTEGER NOT NULL,
  first_at TEXT NOT NULL,          -- ISO-8601 UTC
  last_at  TEXT NOT NULL
);

CREATE TABLE received_chest (
  chest_id    TEXT PRIMARY KEY,    -- UUID del cofre (LB-14)
  received_at TEXT NOT NULL
);

-- V002 (db/apps/inventory/V002__pokedex.sql)
CREATE TABLE pokedex_entry (
  number      INTEGER PRIMARY KEY,   -- 1 a 151
  name        TEXT NOT NULL,
  genus       TEXT NOT NULL,
  description TEXT NOT NULL,
  types       TEXT NOT NULL,         -- uno o dos nombres, separados por comas
  height      INTEGER NOT NULL,      -- decímetros
  weight      INTEGER NOT NULL,      -- hectogramos
  rarity      TEXT NOT NULL,
  sprite      TEXT NOT NULL          -- data:image/png;base64,…
);

CREATE TABLE caught_pokemon (
  number    INTEGER PRIMARY KEY,     -- 1 a 151; sin clave ajena: puede llegar antes que su ficha (IN-07)
  caught_at TEXT NOT NULL            -- ISO-8601 UTC
);

-- V003 (db/apps/inventory/V003__shop.sql)
CREATE TABLE meta (
  key   TEXT PRIMARY KEY,            -- started_on (IN-30), tokens_spent (IN-40) y chests_converted (IN-34)
  value TEXT NOT NULL
);

CREATE TABLE day_tokens (
  day    TEXT PRIMARY KEY,           -- AAAA-MM-DD
  tokens INTEGER NOT NULL            -- los que dio ese día, de 0 a 8 (IN-31)
);

CREATE TABLE chest (                 -- los que están sin abrir (IN-43)
  seq  INTEGER PRIMARY KEY AUTOINCREMENT,
  id   TEXT NOT NULL UNIQUE,         -- UUID
  kind TEXT NOT NULL,                -- LB-30
  sent INTEGER NOT NULL DEFAULT 0    -- 1 cuando el mensaje a «Lootboxes» quedó guardado
);
```

Los tokens disponibles son los de los días ya desbloqueados menos los gastados (`tokens_spent`).

## Fuera de alcance

- Un uso para los orbes: todavía no compran nada.
- Vender, devolver o borrar objetos, y deshacer una compra.
- Historial de aperturas y de compras.
- Buscar o filtrar en la Pokédex, y pistas sobre los que faltan.
- Pokémon de otras generaciones.
- Tokens que no vengan de los PE de «Gestask».
