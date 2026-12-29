# ADR-0046: Cofre de Pokémon en «Lootboxes» y Pokédex en «Inventario»

- Estado: aceptada (2026-12-28, con las respuestas del usuario y la aprobación del plan del sprint 26). Los tokens, las balls y la Tienda llegan con [ADR-0047](ADR-0047-tokens-balls-y-tienda.md)
- Requisitos: LB-28, LB-30 a LB-38, LB-41, LB-42, IN-06, IN-07 e IN-13 a IN-17 (nuevos); cambian LB-10, LB-11, LB-14, LB-20 a LB-23, LB-25, IN-01, IN-04, IN-10 e IN-21
- Modifica: ADR-0026 (un solo tipo de cofre y un inventario sin secciones) y el principio 4 de la constitución y S-15 (destino nuevo: PokéAPI)

## Contexto

El usuario pidió (2026-12-28) que haya varios tipos de cofre. El básico sigue dando orbes como hasta ahora. El nuevo sirve para conseguir los 151 Pokémon de la primera generación:

1. Los datos salen de una API pública, en español de España.
2. Cada Pokémon tiene una rareza, de común a legendario. La probabilidad de cada rareza es la de los orbes, y el Pokémon es aleatorio dentro de ella.
3. Un repetido da en su lugar un orbe de su rareza.
4. «Inventario» muestra la Pokédex en orden numérico. Los que faltan se ven bloqueados: solo el contorno en gris y «???» por nombre.

## Decisión

Preguntas hechas al usuario y sus respuestas (2026-12-28):

1. **El tipo se elige al abrir.** Un cofre no tiene tipo hasta ese momento, así que sirve también para los que ya estaban sin abrir. Se le avisó de que el de Pokémon es siempre igual o mejor que el básico, porque un repetido da el mismo orbe.
2. **De 1 a 3 Pokémon por cofre**, como el básico.
3. **Los datos y las imágenes se descargan en el equipo del usuario**, no van en el repositorio, que es público y con licencia MIT: las imágenes y los textos de Pokémon tienen derechos de autor. El usuario autoriza el destino nuevo, solo para leer.
4. **Imágenes: el sprite pixelado** de 96 píxeles.

Aprobadas con el plan:

- **Rareza por ratio de captura y estadísticas** (LB-31), porque PokéAPI no da una rareza. Quedan 56 comunes, 35 poco comunes, 36 raros, 19 épicos y 5 legendarios. La lista es fija por número, para que no cambie si PokéAPI corrige un dato.
- **`graphql.pokeapi.co` en lugar de la API REST de `pokeapi.co`**: una consulta de unos 55 KB frente a 302 de unos 60 MB. Los sprites solo están en `raw.githubusercontent.com`.

Decisiones tomadas sin preguntar, por ser lo más conservador o lo más simple:

- **Solo «Lootboxes» se conecta a internet.** Necesita el nombre y el sprite para enseñar lo que sale, e «Inventario» los 151 para las siluetas. Una mini app no lee los datos de otra (P-18), así que «Lootboxes» descarga la Pokédex y se la envía por el buzón en mensajes de 25 fichas, unos 36 KB cada uno, por debajo del límite de 64 KB (P-29).
- **Se descarga con un botón, una sola vez y todo o nada** (LB-34 a LB-36). Después funciona sin red. Si PokéAPI falla o cambia, el cofre básico sigue igual.
- **«Lootboxes» sabe qué Pokémon salieron** por sus propias recompensas, sin preguntar a «Inventario». Un repetido se detecta también dentro del mismo cofre y del mismo «Abrir todos».
- **De los que faltan, la API de «Inventario» solo da el número y el sprite**, para no enseñar el nombre por descuido.
- **El último tipo elegido se recuerda** (P-14).

## Presupuesto de tiempo

La apertura dura lo mismo que antes (ADR-0026). La Pokédex es una pantalla con desplazamiento y una ficha por Pokémon. Sigue cabiendo de sobra en los 20 minutos.

Con las probabilidades de los orbes, completar los 151 es muy largo. Medias de una simulación: la mitad en unos 84 cofres de Pokémon, el 90 % en unos 1200 y todos en unos 5800. Con 8 al día son unos 11, 150 y 730 días de cofres. El usuario lo aprobó con esos números.

## Alternativas descartadas

- **Sortear el tipo al conseguir el cofre, alternarlo o dar uno de cada.** El usuario prefirió elegir.
- **Incluir los datos en el repositorio.** Publicaría material con derechos de autor.
- **La ilustración oficial o el modelo 3D**: unos 20 MB y 17 MB frente a unos 125 KB.
- **Que cada mini app descargue lo suyo.** Duplicaría el código y los destinos.
- **Un servicio de la plataforma para compartir datos.** El buzón ya basta (principio 8).

## Consecuencias

- **La API de abrir cofres exige el tipo** (`kind`).
- **Las dos bases tienen una migración nueva** (V002), con su copia previa (P-08). Los cofres y los orbes no cambian.
- **La consulta usa la API GraphQL de PokéAPI, que está en versión beta.** Si cambia antes de que el usuario descargue la Pokédex, la descarga falla sin guardar nada y hay que adaptar la consulta.
- **Si se pierde la base de «Inventario»**, se pierde también su Pokédex, como los orbes: «Lootboxes» no la vuelve a enviar.
- **Las pruebas usan una PokéAPI simulada** con criaturas inventadas (S-31).
