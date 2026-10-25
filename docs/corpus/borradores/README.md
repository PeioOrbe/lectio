# Borradores del corpus curado

> **26-09-2026: empieza la ampliación.** `div-006` a `div-016` son los primeros textos escritos con
> `../encargo-redaccion.md` a partir de fuentes públicas; `div-007` a `div-016` son la oleada 1 y
> traen las variantes A, B y C. Cada uno tiene su ficha de fuentes en `fuentes/`, que **se lee la
> última**: nombra datos que preguntan los ítems. `div-017` y `div-018` son los dos del piloto del
> flujo barato (27-09-2026), traídos aquí desde `build/corpus/piloto2/ensamblado` el 25-10-2026.
> **Desde el 25-10-2026 los trece están en los assets de la app** (`docs/09` G932), como calidad B y
> para entrenar, por decisión tuya. Los temas que vienen, en `../temas-candidatos.md`.

> **25-10-2026, oleada 2: `div-019` a `div-028`**, informática, redes y ciberseguridad, escritos con el
> flujo mínimo v3 (`scripts/corpus/v3.py`, `docs/09` G935): una sola fuente de Wikipedia y sin
> verificación por otro modelo, así que **revisa sus hechos con más cuidado**. **Están en la app** desde el 25-10-2026, como calidad B y para entrenar, por decisión tuya.

> **25-10-2026, oleada 3: `div-029` a `div-078`**, cincuenta textos con el mismo flujo (`docs/09` G936), de
> informática, redes, ciberseguridad y otras áreas. **Están en la app** desde el 25-10-2026, como calidad B y para entrenar, por decisión tuya.

> **Al día 20-09-2026: el corpus del MVP está escrito.** Doce textos, 168 ítems, cero errores del
> validador. Lo que falta es tu revisión, que es lo que da la calidad A. **Empieza por
> `validacion-a4.md`**, que dice qué hay, qué está comprobado, qué no se puede comprobar a máquina y
> cómo se hace la parte que te toca. Lo que sigue es la historia del piloto de dos textos con el que
> se fijó el formato.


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

Por eso aquí hay tres cosas y falta la cuarta:

1. Los dos JSON, en el **esquema v1** y por su **revisión 2**: los ítems se rehicieron enteros el
   20-09-2026 con los 28 hallazgos del primer informe, y `nar-001` separa ya sus párrafos con una
   línea en blanco. `./gradlew validateCorpus -Pcorpus=docs/corpus/borradores` no encuentra ningún
   error: solo los dos avisos de que falta tu firma.
2. `validacion.md`: el primer informe, sobre la **revisión 1**. Encontró **28 problemas**, cinco de
   ellos para descartar el ítem entero —incluidas las dos preguntas trampa, cuya respuesta correcta
   («eso no aparecía en el texto») sí aparecía en el texto—. Ya no describe estos ficheros; describe
   los que quedaron congelados en `tools/corpus-authoring/src/test/resources/pilot/`.
3. `validacion-r2.md`: el segundo informe, sobre los ítems de ahora. Su titular es que un revisor
   independiente respondió los veintiocho **sin abrir el texto y los acertó todos**, y lo primero que
   hace el informe es explicar por qué eso **no** es un veredicto sobre los ítems: el filtro 1 mide una
   propiedad de **este** lector, no del ítem. Lo que sí dejó son doce defectos de forma y de fuga entre
   ítems, que se arreglaron, y siete cosas abiertas que te tocan a ti.
4. **Tu revisión**, que es la que convierte esto en calidad A. Ningún ítem entra en el corpus con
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
