# Borradores del corpus curado

Dos textos escritos el 20-09-2026, al cerrar la fase 2, como **piloto del corpus de `docs/06` §2**:
sirven para fijar el formato antes de la fase 3, donde hay que escribir doce (12 textos × 2 variantes
× 6 preguntas = 144 ítems, `docs/06` §2.4). El corpus es el riesgo principal del proyecto (`docs/08`
§9) y lo que más tarda, así que empieza aquí.

| Fichero | Género | Palabras | De qué va |
|---|---|---|---|
| `div-001.json` | Divulgación | 586 | Por qué se hunde el suelo de una llanura de regadío cuando se bombea su acuífero más deprisa de lo que se repone |
| `nar-001.json` | Narrativa sencilla | 519 | Una panadera, un vecino y un mirlo con un ala mal; lo que cambia entre ellos |

Los dos textos son **originales, escritos para esto** (`"license": "propio"`): así no hay licencia que
verificar ni procedencia que rastrear, que es lo que complica usar dominio público.

## Esto son borradores, no corpus

`docs/06` §2.4 es explícito: un ítem generado y no revisado **nunca es calidad A**, lo haya escrito
quien lo haya escrito. Y la skill `/corpus` añade la consecuencia práctica: quien valida **no arregla**
los ítems, porque un ítem arreglado por una máquina sigue sin pasar por una persona.

Por eso aquí hay dos cosas y falta la tercera:

1. Los dos JSON, en el formato de `docs/06` §2.2.
2. `validacion.md`: el informe de un validador independiente contra los tres filtros de `docs/06` §2.3.
   Encontró **28 problemas**, cinco de ellos para descartar el ítem entero —incluidas las dos preguntas
   trampa, cuya respuesta correcta («eso no aparecía en el texto») sí aparecía en el texto—.
3. **Tu revisión**, que es la que convierte esto en calidad A. Ningún ítem entra en el corpus con
   `answerableWithoutText: false` hasta que alguien haya hecho la prueba de taparlo y responder.

## Qué decidir antes de la fase 3

El piloto dejó a la vista cuatro huecos del formato, que conviene cerrar antes de escribir los doce:

- **La pregunta trampa no cabe en el esquema.** `docs/10` §78b pide una por conjunto, fuera del
  porcentaje; `QuestionType` (`core/model`) tiene seis valores y el esquema de §2.2 no tiene dónde
  marcarla. Aquí va como `"trap": true` con `"type": "LITERAL"`, que es un apaño: un lector que ignore
  el campo la contaría en la comprensión, justo lo que §3.1 prohíbe. Decidir entre un séptimo valor del
  enum (toca la tabla de pesos de §6 y el enum que Room persiste) o un campo propio.
- **`wordCount` y `difficultyScore` valen 0** con una nota `_pendiente`: los mide `:engine:difficulty`,
  no se estiman a ojo. Pero 0 no es un centinela distinguible de un valor real, y el esquema no tiene
  ese campo. Decidir el centinela, como se hizo con `lexiconId = "NONE"`.
- **Solo hay variantes A y B**, que es el MVP de la fase 3. `docs/06` §7 reparte las ventanas de
  retención entre A y C: con dos variantes, las dos pruebas diferidas se quedan sin conjunto propio.
- **Los offsets de `MAIN_IDEA`** apuntan a un tramo largo, porque la idea central no está en ninguna
  frase suelta. Si se quieren fragmentos cortos en todos los ítems, ese tipo necesita otro convenio.

## Cómo revisarlos

Por ítem, en este orden, que es el de `docs/06` §2.3:

1. **Tapa el texto** y responde solo con el enunciado y las opciones. Si aciertas, el ítem mide
   conocimiento o sentido común, no comprensión: se descarta o se reescribe.
2. Mira la **forma**: correcta más larga que las demás, distractores absurdos, opciones que se
   descartan por gramática, la correcta siempre en la misma posición.
3. Mira los **distractores**: que sean del mismo tipo que la correcta (si la correcta es una causa,
   causas; si es una cifra, cifras).

Y después, con el texto delante: que el tipo declarado sea el que es, que la `RETENTION` pregunte por
el primer tercio, y que la trampa diga algo que de verdad no está.

Lo que sobreviva a eso sí es calidad A.
