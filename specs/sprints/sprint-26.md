# Sprint 26: cofre de Pokémon y Pokédex

## Objetivo

Al abrir un cofre se elige su tipo: el básico, que da orbes como hasta ahora, o el de Pokémon, que da los 151 de la primera generación con las mismas probabilidades por rareza. Un repetido se cambia por el orbe de su rareza. «Inventario» gana la Pokédex, con la silueta gris y «???» en los que faltan (ADR-0046).

## Requisitos cubiertos

- Lootboxes: LB-28, LB-30 a LB-38, LB-41 y LB-42 (nuevos); LB-10, LB-11, LB-14, LB-20 a LB-23 y LB-25 (cambiados).
- Inventario: IN-06, IN-07 e IN-13 a IN-17 (nuevos); IN-01, IN-04, IN-10 e IN-21 (cambiados).
- Seguridad: S-15 (cambiado). Constitución: principio 4.

Documentos: [requisitos/lootboxes.md](../requisitos/lootboxes.md), [requisitos/inventory.md](../requisitos/inventory.md) y [ADR-0046](../decisiones/ADR-0046-cofre-de-pokemon.md).

## Tareas

1. **Especificación.** Los requisitos, ADR-0046, la constitución, S-15, la arquitectura, el diseño de mini apps y este sprint.
2. **Servidor de «Lootboxes»:**
   - `PokemonTable`: la rareza de cada número y el sorteo dentro de ella.
   - `Transport`, `HttpTransport` y `PokeApi`: la descarga, con validación completa antes de guardar.
   - `Pokedex`: guardarla todo o nada y enviarla a «Inventario» en lotes.
   - `Chests`: abrir por tipo, repetidos y entrega. Migración `V002__pokemon.sql`.
3. **Servidor de «Inventario»:** recepción de las fichas y de los Pokémon conseguidos, `GET /pokedex` y la migración `V002__pokedex.sql`.
4. **Interfaz:** el tipo de cofre, la descarga y los Pokémon en «Lootboxes»; las secciones, la cuadrícula y la ficha en «Inventario».
5. **Pruebas:** `FakePokeApi` con criaturas inventadas, las de las dos mini apps y las de interfaz.
6. **Verificación.** `./mvnw verify` en verde y la aplicación arrancada con datos aislados y la descarga real.

## Criterios de aceptación

- `./mvnw verify` termina en verde y ninguna prueba contacta con un servidor.
- El cofre básico da lo mismo que antes, y una base con cofres y orbes de antes los conserva tras la migración.
- Sin descargar la Pokédex, el cofre de Pokémon no se puede abrir; con un fallo a mitad de la descarga no queda nada guardado.
- Un cofre de Pokémon da de 1 a 3; un repetido da el orbe de su rareza y lo dice, también dentro del mismo cofre.
- La Pokédex muestra los 151 en orden numérico, con silueta gris y «???» en los que faltan, y la ficha en español de los conseguidos.
- Solo «Lootboxes» se conecta, solo a `graphql.pokeapi.co` y `raw.githubusercontent.com`, y solo al pulsar el botón.

## Resultado

Fecha: 2026-12-28. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows con datos aislados y la descarga real de PokéAPI. Sin commit.

### Hecho

- **Especificación.** Los requisitos de las dos mini apps, ADR-0046, la constitución (principio 4), S-15, la arquitectura, el diseño de mini apps, CLAUDE.md y el README.
- **Servidor de «Lootboxes».**
  - `PokemonTable`: la rareza fija de cada número y el sorteo dentro de ella.
  - `Transport`, `HttpTransport` y `PokeApi`: una consulta y 151 sprites, seis a la vez, con todo validado antes de guardar.
  - `Pokedex`: se guarda en una transacción y se envía a «Inventario» en lotes que caben en un mensaje.
  - `Chests`: abrir como `basic` o `pokemon`, y los repetidos, también dentro del mismo cofre y del mismo «Abrir todos».
  - Migración `V002__pokemon.sql`.
- **Servidor de «Inventario».** Fichas y Pokémon conseguidos en tablas aparte, en cualquier orden de llegada; `GET /pokedex`, que de los que faltan solo da el número y el sprite. Migración `V002__pokedex.sql`.
- **Interfaz.** El tipo de cofre, que se recuerda, con su dibujo; la descarga; los Pokémon y los repetidos en el resultado y en el resumen. En «Inventario», las secciones «Objetos» y «Pokédex» y la ficha de cada conseguido.
- **Pruebas.** `FakePokeApi` y `ScriptedRandom`; `PokemonTableTest` (4), 12 nuevas en `LootboxesAppTest`, 4 en `InventoryAppTest`, 7 en `lootboxesApp.test.tsx` y 5 en `inventoryApp.test.tsx`.

### Verificación

- `./mvnw verify` en verde: 690 pruebas del servidor (19 omitidas en Windows, como antes) y 586 de la interfaz. Tras los últimos retoques se repitieron las dos partes por separado, también en verde.
- Aplicación arrancada con bases del esquema anterior (208 cofres, uno ya abierto, y un orbe dorado): se migran con su copia previa, y los cofres y el orbe siguen ahí.
- Descarga real: 151 fichas completas en español de España en 5 s (29 s con los sprites de uno en uno, antes de pedirlos en paralelo). La segunda llamada responde sin conectarse.
- Un cofre de Pokémon, «Abrir todos» con 206 cofres, la Pokédex con 99 de 151, la ficha, los orbes de repetidos en «Objetos», el tipo recordado al recargar, y los errores `pokedex_missing` e `invalid_kind`. Sin avisos en el registro, sin errores en la consola y con el buzón vacío al final.

### Desviaciones y decisiones

- **El README decía seis conexiones a internet** y faltaba la de «Seguimiento de PR» (sprint 25). Ahora dice ocho.
- **El límite de cada sprite es de 32 KB**, para que siempre quepa en un mensaje del buzón. Los reales ocupan 3,3 KB como mucho.
