# Sprint 27: tokens, balls y Tienda

## Objetivo

Los PE cerrados dan tokens en lugar de cofres. En la Tienda de «Inventario» se cambian por cofres de orbes o de Pokémon, que se guardan en el inventario y se abren en «Lootboxes». Un Pokémon repetido da un orbe o una ball, y las balls compran cofres especiales, que garantizan un Pokémon que falta (ADR-0047).

## Requisitos cubiertos

- Inventario: IN-18, IN-22 a IN-25, IN-30 a IN-35 e IN-40 a IN-44 (nuevos); IN-01, IN-04, IN-10 a IN-13 e IN-17 (cambiados).
- Lootboxes: LB-07 a LB-09, LB-39 y LB-40 (nuevos); LB-10, LB-11, LB-13, LB-14, LB-20 a LB-22, LB-25, LB-28, LB-30, LB-33, LB-37, LB-41 y LB-42 (cambiados); LB-01 a LB-06 (desaparecen).
- Gestask: GT-120 (cambiado).

Documentos: [requisitos/inventory.md](../requisitos/inventory.md), [requisitos/lootboxes.md](../requisitos/lootboxes.md) y [ADR-0047](../decisiones/ADR-0047-tokens-balls-y-tienda.md).

## Tareas

1. **Especificación.** Los requisitos, ADR-0047, la arquitectura, el diseño de mini apps y este sprint.
2. **Servidor de «Inventario»:**
   - `Tokens`: los PE de cada día, el desbloqueo, el gasto y el paso de los cofres antiguos.
   - `Shop`: productos, precios, límites, compra y envío de los cofres a «Lootboxes».
   - Migración `V003__shop.sql`.
3. **Servidor de «Lootboxes»:** recibir los cofres comprados, abrirlos por su tipo, las balls de los repetidos y los cofres especiales. Migración `V003__bought_chests.sql`, con el paso a tokens.
4. **«Gestask»:** los PE van a «Inventario».
5. **Interfaz:** los tipos de cofre con su cantidad en «Lootboxes»; los grupos de «Objetos» y la «Tienda» en «Inventario».
6. **Pruebas** de las tres mini apps y de las migraciones.
7. **Verificación.** `./mvnw verify` en verde y la aplicación arrancada con datos aislados que vienen del esquema anterior.

## Criterios de aceptación

- `./mvnw verify` termina en verde y ninguna prueba contacta con un servidor.
- Una base con cofres sin abrir queda con el mismo número de tokens, los de hoy siguen bloqueados hasta su hora, y volver a recibir los PE del mes no da ninguno de más.
- No se pierden los PE que «Gestask» hubiera dejado para «Lootboxes» antes de actualizar.
- Una compra descuenta el precio exacto o no cambia nada, y los cofres comprados aparecen en «Lootboxes».
- Un repetido da un orbe o una ball de su rareza y lo dice.
- Un cofre especial da siempre un Pokémon de su rareza que faltaba; si ya no falta ninguno, devuelve las 5 balls. No se pueden comprar más de los que faltan.
- Los tokens bloqueados se ven en «Inventario» y no se anuncian en ningún otro sitio.

## Resultado

Fecha: 2026-12-29. Hecho en el código, probado con las pruebas y con la aplicación arrancada en Windows con datos aislados y la descarga real de PokéAPI. Sin commit.

### Hecho

- **Especificación.** Los requisitos de las tres mini apps, ADR-0047, la arquitectura, el diseño de mini apps, CLAUDE.md y el README.
- **Servidor de «Inventario».**
  - `Tokens`: los de cada día, su desbloqueo, el gasto y los cofres antiguos.
  - `Shop`: productos, límites, compra en una transacción y envío de los cofres.
  - `Inbox`: la recepción de mensajes, que antes estaba en `InventoryApp`.
  - Migración `V003__shop.sql`.
- **Servidor de «Lootboxes».** `Kind` con los siete tipos de cofre, las balls de los repetidos, los especiales con devolución y el paso a tokens. Migración `V003__bought_chests.sql`.
- **«Gestask».** Los PE se envían a «Inventario».
- **Interfaz.** En «Lootboxes», solo los tipos de los que hay cofres, con cuántos. En «Inventario», los grupos de «Objetos» y la «Tienda». Las balls, los tokens y los cofres se dibujan con CSS.
- **Pruebas.** 12 más en el servidor y 12 más en la interfaz, además de las que cambian con los requisitos. Todos los requisitos LB e IN tienen al menos una que los cita.

### Verificación

- En verde, por partes: 702 pruebas del servidor (19 omitidas en Windows, como antes), 598 de la interfaz y la compilación.
- Bases del esquema anterior con 215 cofres sin abrir y desbloqueados, 3 de hoy y un mensaje de PE sin leer que añadía uno de ayer: quedan 208 tokens disponibles, 8 bloqueados hasta las 8:00 de hoy y 3 hasta las 8:00 de mañana. Se hace la copia previa de las dos bases.
- 208 cofres comprados con «Comprar» y «Comprar todo», y 207 de Pokémon abiertos: 106 especies nuevas, y los repetidos dan 152 orbes y 156 balls.
- Seis cofres especiales de tres rarezas: cada uno da un Pokémon de su rareza que faltaba. Con todos los comunes conseguidos, el especial común ya no se puede comprar y dice por qué.
- Canjes de 46 y 17 balls, errores `not_enough` y `pokedex_missing`, y el mismo contenido tras reiniciar. Sin avisos en el registro ni errores en la consola, y con el buzón vacío al final.
- Solo con pruebas, no con la aplicación arrancada: el paso de las 8:00 (con un reloj que se mueve), la devolución de las 5 balls y los PE leídos de Gestask (con `FakeSupabase`). Falta probarlo en Ubuntu.

### Desviaciones y decisiones

- **Los PE sin leer se reenvían.** Los que «Gestask» dejó para «Lootboxes» antes de actualizar se habrían perdido: «Lootboxes» se los pasa a «Inventario» detrás de `chests-to-tokens` (LB-09).
- **El número de orden de los cofres no se reutiliza** (`AUTOINCREMENT`): al borrar los abiertos, uno nuevo podía quedar delante de otro más antiguo.
