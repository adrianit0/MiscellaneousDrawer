# Mini app «Inventario»

Los objetos conseguidos en los cofres de «Lootboxes» ([lootboxes.md](lootboxes.md)), con cuántos hay de cada uno, y la Pokédex de la primera generación con los Pokémon conseguidos (ADR-0046). Es una mini app de ocio (ADR-0026): se mira de un vistazo. Prefijo de requisitos: **IN**.

## Identidad

`inventory`, «Inventario», «Los objetos conseguidos en los cofres», icono `inventory`, color `violet`, categoría `leisure`. Base de datos propia (P-08).

## Recepción

| ID | Requisito |
|---|---|
| IN-01 | Al arrancar y antes de responder a `GET /items` y a `GET /pokedex`, lee sus mensajes pendientes (P-30). Cada mensaje `chest-rewards` de `lootboxes` (LB-14) trae un cofre y sus objetos: `{"chest": "<id>", "items": [{"id", "name", "rarity"}]}`. Cada objeto suma 1 a su cantidad. |
| IN-02 | Cada cofre se suma una sola vez: se guarda su identificador, y un mensaje de un cofre ya recibido se confirma sin sumar nada (P-30). |
| IN-03 | El nombre y la rareza de un objeto son los del último mensaje que lo trajo. Una rareza fuera de la lista de LB-26 se guarda como `common`, para no perder el objeto. |
| IN-04 | Un mensaje de otro tipo, de otra mini app, sin cofre, con un objeto sin `id` o sin nombre, con un número de Pokémon fuera de 1 a 151, o con una ficha de la Pokédex incompleta, se descarta entero sin sumar nada y va al registro sin su contenido (S-21). |
| IN-05 | Cada mensaje se procesa y se guarda en una transacción, y después se confirma (`ack`). |
| IN-06 | Cada mensaje `pokedex` de `lootboxes` (LB-38) trae fichas de la Pokédex, que se guardan por su número. Una ficha repetida sustituye a la anterior. «Inventario» no se conecta a internet: es la única forma de recibirlas. |
| IN-07 | Un objeto de un cofre con `pokemon` (LB-14) es un Pokémon conseguido: se guarda su número con la fecha y no cuenta como objeto (IN-10). Uno que ya se tenía conserva su fecha. No depende de que su ficha haya llegado antes. |

## Interfaz

| ID | Requisito |
|---|---|
| IN-10 | Sección «Objetos»: el total de objetos y una cuadrícula con una tarjeta por objeto, de la mejor rareza a la peor y, dentro, por nombre. Cada tarjeta muestra el orbe con el color de su rareza (LB-26), el nombre, la rareza con texto y la cantidad («×12»). |
| IN-11 | Sin objetos: «Todavía no tienes objetos. Se consiguen abriendo cofres en Lootboxes.», con el enlace «Ir a Lootboxes» (`#/apps/lootboxes`). |
| IN-12 | Al pasar el ratón o con el foco en una tarjeta, se ve la fecha en que se consiguió el primero y el último (U-02). |
| IN-13 | Dos secciones, «Objetos» (la subruta vacía) y «Pokédex» (`/pokedex`), con la elegida en la miga de pan (N-07). |
| IN-14 | Sección «Pokédex»: cuántos hay conseguidos («37 / 151») y una cuadrícula con los 151 en orden numérico. Uno conseguido muestra su número («N.º 025»), su sprite, su nombre y su rareza con texto y color (LB-26). |
| IN-15 | Uno que falta muestra su número, solo su silueta en gris y «???» por nombre, y no se puede pulsar. La API no da de él nada más que el número y el sprite. |
| IN-16 | Pulsar uno conseguido abre su ficha: número, nombre, sprite, categoría, tipos, descripción, altura en metros, peso en kilos, rareza y la fecha en que se consiguió (U-02). Se cierra con «Cerrar», con Esc o pulsando fuera. |
| IN-17 | Sin la Pokédex descargada: «La Pokédex todavía no está descargada. Se descarga en Lootboxes, al elegir el cofre de Pokémon.», con el enlace «Ir a Lootboxes» (`#/apps/lootboxes`). |
| IN-20 | Si la carga falla, la pantalla dice el error con «Reintentar». |
| IN-21 | Al volver a mostrarse la mini app (N-05), vuelve a pedir los datos de su sección: así aparecen los de un cofre abierto en «Lootboxes» con el inventario abierto en otra pestaña. No hay sondeos. |

## API de la mini app

Prefijo `/api/apps/inventory`.

| Método | Ruta | Qué hace |
|---|---|---|
| GET | /items | Lee los mensajes (IN-01) y devuelve los objetos: `{"items": [{"id", "name", "rarity", "count", "firstAt", "lastAt"}]}` |
| GET | /pokedex | Lee los mensajes (IN-01) y devuelve la Pokédex en orden numérico: `{"entries": [{"number", "sprite", "caught"}]}`. `caught` es `null` si falta (IN-15) o `{"name", "genus", "description", "types", "height", "weight", "rarity", "caughtAt"}`. Sin descargar, `entries` está vacía (IN-17) |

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
```

## Fuera de alcance

- Usar, vender, combinar o borrar objetos.
- Historial de aperturas.
- Buscar o filtrar en la Pokédex, y pistas sobre los que faltan.
- Pokémon de otras generaciones.
- Objetos que no vengan de «Lootboxes».
