# Borradores del corpus curado

Dos textos escritos el 20-09-2026, al cerrar la fase 2, como **piloto del corpus de `docs/06` §2**:
sirven para fijar el formato antes de la fase 3, donde hay que escribir doce (12 textos × 2 variantes
× 6 preguntas que puntúan, más su trampa: 168 ítems escritos y 144 que puntúan, `docs/06` §2.4). El
corpus es el riesgo principal del proyecto (`docs/08` §9) y lo que más tarda, así que empieza aquí.

| Fichero | Género | Palabras | De qué va |
|---|---|---|---|
| `div-001.json` | Divulgación | 586 | Por qué se hunde el suelo de una llanura de regadío cuando se bombea su acuífero más deprisa de lo que se repone |
| `nar-001.json` | Narrativa sencilla | 519 | Una panadera, un vecino y un mirlo con un ala mal; lo que cambia entre ellos |

Los dos textos son **originales, escritos para esto** (`"license": "PROPIO"`): así no hay licencia que
verificar ni procedencia que rastrear, que es lo que complica usar dominio público.

## Esto son borradores, no corpus

`docs/06` §2.4 es explícito: un ítem generado y no revisado **nunca es calidad A**, lo haya escrito
quien lo haya escrito. Y la skill `/corpus` añade la consecuencia práctica: quien valida **no arregla**
los ítems, porque un ítem arreglado por una máquina sigue sin pasar por una persona.

Por eso aquí hay dos cosas y falta la tercera:

1. Los dos JSON. **Siguen en el formato anterior al esquema v1** hasta que la tarea A3 los rehaga con
   los hallazgos de `validacion.md`: les faltan `schemaVersion`, `revision`, `author`, `sourceUrl` y
   la firma de la revisión, y llevan `wordCount`, `difficultyScore` y `_pendiente`, que ya no existen.
2. `validacion.md`: el informe de un validador independiente contra los tres filtros de `docs/06` §2.3.
   Encontró **28 problemas**, cinco de ellos para descartar el ítem entero —incluidas las dos preguntas
   trampa, cuya respuesta correcta («eso no aparecía en el texto») sí aparecía en el texto—.
3. **Tu revisión**, que es la que convierte esto en calidad A. Ningún ítem entra en el corpus con
   `answerableWithoutText: false` hasta que alguien haya hecho la prueba de taparlo y responder.

## Qué se decidió (20-09-2026, al abrir la fase 3)

Los cuatro huecos que dejó el piloto están cerrados, y el formato entero está en `docs/06` §2.2:

- **La pregunta trampa es un campo, no un séptimo tipo.** El JSON lleva `"trap": true` junto al tipo
  real del ítem, y se guarda en `QuestionEntity.isTrap`, que `docs/03` §2.5 ya tenía. Así no se tocan
  ni la tabla de pesos de §6 ni el enum que persiste Room, y un lector que ignore el campo no puede
  colar la trampa en la comprensión: el lector del esquema es estricto y una clave desconocida falla.
- **`wordCount` y `difficultyScore` salen del fichero.** Los mide `:engine:difficulty` al cargar, con
  su `difficultyFormulaId`, y el validador los imprime. Desaparece el centinela imposible del `0`.
- **El MVP escribe A y B.** La C es de la fase 7 (`docs/10` §177d). Y hay un matiz que el piloto no
  vio: una medida comparable son **dos conjuntos del mismo texto** (§77d), así que entrenar con un
  texto lo inutiliza para la línea base. De ahí `reservedFor`, con `BASELINE` además de `TRANSFER`.
- **`MAIN_IDEA` puede no apuntar a ningún tramo**, porque la idea central no está en ninguna frase
  suelta. En los demás tipos el tramo es obligatorio, y en la trampa está prohibido.

Y dos que el piloto tampoco vio: cada conjunto revisado lleva **`textSha256`**, la huella del cuerpo
que se revisó —sin ella, que el texto no cambie no se puede comprobar—, y los seis ítems que puntúan
son **uno de cada tipo**, de modo que Σpesos vale 7,3 en todo el corpus y la comprensión es comparable
entre textos sin renormalizar.

## Cómo revisarlos

Empieza por el validador, que te quita de encima lo mecánico:

```bash
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores/div-001.json
./gradlew validateCorpus -Pcorpus=docs/corpus/borradores
```

Lo que no hace, y no va a hacer: decidir. Después, por ítem —esto es el **filtro 1** de `docs/06`
§2.3 y el juicio que pide el **2**; el 3 es el rendimiento observado, y para eso el ítem tiene que
haberse usado varias veces—:

1. **Tapa el texto** y responde solo con el enunciado y las opciones —para eso está `--hoja-tapado
   --semilla N`, que además las baraja—. Si aciertas, el ítem mide conocimiento o sentido común, no
   comprensión: se descarta o se reescribe.
2. Mira la **forma**: correcta más larga o más corta que las demás, distractores absurdos, opciones
   que se descartan por gramática, la correcta siempre en la misma posición.
3. Mira los **distractores**: que sean del mismo tipo que la correcta (si la correcta es una causa,
   causas; si es una cifra, cifras).

Y después, con el texto delante —`--evidencia` lo imprime al lado de cada ítem—: que el tipo declarado
sea el que es, que la `RETENTION` pregunte por el primer tercio, y que la trampa diga algo que de
verdad no está.

Lo que sobreviva a eso sí es calidad A. Entonces se firma el conjunto con `reviewedBy`, `reviewedAt` y
`textSha256`, y el fichero se mueve a `docs/corpus/aceptados/`.

## Y la copia congelada

`tools/corpus-authoring/src/test/resources/pilot/` tiene estos dos ficheros migrados al esquema v1 y
**con sus 28 defectos intactos**. No se arreglan nunca: son el golden que fija qué encuentra el
validador sobre unos ítems cuyos problemas revisó una persona. Cuando A3 rehaga estos borradores,
aquellos seguirán rotos, que es justo lo que hace falta.
