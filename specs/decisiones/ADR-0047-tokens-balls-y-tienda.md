# ADR-0047: Tokens, balls y Tienda en «Inventario»

- Estado: aceptada (2026-12-28, con las respuestas del usuario y la aprobación del plan del sprint 27)
- Requisitos: LB-07 a LB-09, LB-39, LB-40, IN-18, IN-22 a IN-25, IN-30 a IN-35 e IN-40 a IN-44 (nuevos); desaparecen LB-01 a LB-06; cambian LB-10, LB-11, LB-13, LB-14, LB-20 a LB-22, LB-25, LB-28, LB-30, LB-33, LB-37, LB-41, LB-42, IN-01, IN-04, IN-10 a IN-13, IN-17 y GT-120
- Modifica: ADR-0026 (los PE daban cofres, y los bloqueados no se veían) y ADR-0046 (el tipo se elegía al abrir, un repetido daba siempre un orbe, y no había ayudas para conseguir los que faltan)

## Contexto

El usuario probó la Pokédex (2026-12-28) y le pareció correcta, pero demasiado difícil de completar para algo complementario: una recompensa por hacer tareas en el trabajo. Pidió:

1. Que un Pokémon repetido dé, al 50 %, un orbe o una ball de su rareza, y que 5 balls iguales garanticen un Pokémon de esa rareza que falte, de cualquier generación que haya.
2. Que las tareas den tokens en lugar de cofres, bloqueados hasta las 8:00 del día siguiente y guardados en el inventario.
3. Una Tienda en «Inventario»: un cofre de orbes o de Pokémon por 1 token, y un cofre especial de cada rareza por 5 balls. Los cofres se guardan en el inventario, y «Lootboxes» muestra los que se pueden abrir.

## Decisión

Preguntas hechas al usuario y sus respuestas (2026-12-28):

1. **Se añade el canje de 3 balls por 1 de la rareza siguiente.** Con la propuesta tal cual, completar los 151 apenas mejoraba, porque casi nunca se repite un épico o un legendario. El usuario eligió este canje entre cuatro opciones, con sus números (véase «Dificultad»).
2. **Los tokens bloqueados se ven en el inventario**, con la hora a la que se desbloquean. Siguen sin anunciarse en ningún sitio (IN-35).

Aprobadas con el plan:

- **Los cofres sin abrir se convierten en tokens, uno por uno**, y los bloqueados conservan su hora.
- **Límite de los especiales** (IN-42): solo tantos como Pokémon falten, descontando los especiales sin abrir.
- **Si al abrir un especial ya no falta ninguno, se recuperan las 5 balls** (LB-40).
- **Los orbes siguen sin poder gastarse**, y los repetidos anteriores no dan balls.
- **Los nombres de las balls son los oficiales en español**, y se dibujan con CSS, sin imágenes.

Decisiones tomadas sin preguntar, por ser lo más conservador o lo más simple:

- **«Inventario» es el dueño de todo lo que se tiene**: tokens, cofres sin abrir, balls y orbes. Así una compra es una transacción en una sola base. «Gestask» le envía a él los PE (GT-120).
- **«Lootboxes» solo abre.** Recibe los cofres comprados por el buzón (`chests-bought`) y devuelve lo que dan, como antes. Sigue sabiendo qué Pokémon salieron, así que es quien elige el de un cofre especial. «Inventario» cuenta los que faltan con su propia Pokédex para limitar las compras.
- **El paso de los cofres antiguos va también por el buzón** (`chests-to-tokens`), porque una mini app no lee la base de otra (P-18). Lleva los cofres que dio cada día, para que un día ya contado no vuelva a dar tokens cuando «Gestask» envíe otra vez el mes.
- **Los PE que «Gestask» hubiera dejado para «Lootboxes» sin leer se le pasan a «Inventario»** (LB-09). Sin eso, se perderían los de un día en el que no se abrió «Lootboxes» antes de actualizar.
- **«Comprar todo» y «Canjear todo» piden confirmación**, como «Abrir todos», porque una compra no se deshace.

## Dificultad

Medias de una simulación, en cofres de Pokémon, comprando los especiales en cuanto se puede:

| Regla | La mitad | El 90 % | Los 151 |
|---|---|---|---|
| Antes: un repetido da un orbe | 84 | 1190 | 5600 |
| 5 balls por un especial, sin canje | 74 | 1070 | 4000 |
| Canje de 2 por 1 | 74 | 540 | 1000 |
| **Canje de 3 por 1 (elegida)** | **74** | **700** | **1750** |
| Especiales a 5, 4, 3, 2 y 1 balls, sin canje | 73 | 970 | 2900 |

Con 8 tokens al día, los 151 son unos 220 días de trabajo.

## Presupuesto de tiempo

Comprar son dos pulsaciones con «Comprar todo», y abrir cuesta lo mismo que antes. Sigue cabiendo en los 20 minutos (ADR-0026).

## Alternativas descartadas

- **Que «Lootboxes» fuera dueña de los cofres y los tokens, y la Tienda preguntara por el buzón.** Una compra tocaría dos bases sin transacción común, y el usuario pidió que todo esté en el inventario.
- **Cambiar las probabilidades del cofre.** El usuario pidió mantenerlas.
- **Conservar los cofres antiguos sin tipo.** Habría dos clases de cofre y dos formas de abrir para siempre.

## Consecuencias

- **«Gestask» ya no envía nada a «Lootboxes».**
- **Las dos bases tienen una migración nueva** (V003), con su copia previa (P-08). La de «Lootboxes» resume los cofres sin abrir por día antes de quitarlos.
- **El precio de un especial está en las dos mini apps**: «Inventario» lo cobra y «Lootboxes» lo devuelve. Si cambia, hay que cambiar los dos.
- **Una generación nueva** será un cofre más en la Tienda y más Pokémon para los especiales de su rareza.
- **Si se pierde la base de «Inventario»**, se pierden también los tokens y los cofres sin abrir.
