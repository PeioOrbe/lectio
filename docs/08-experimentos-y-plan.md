# 08 — Experimentos, transferencia, eye tracking, tests y plan por fases

---

## 1. Por qué esta parte no es opcional

El punto 35 del encargo pide que la app responda a preguntas como *"¿RSVP me funciona mejor que la lectura normal?"*. Eso no se contesta mirando un gráfico: se contesta con un diseño experimental. Con N=1 no hay estadística de grupo, pero sí hay un buen diseño intra-sujeto, y la diferencia entre "tengo una impresión" y "tengo un resultado" está entera ahí.

Los tres enemigos de un experimento N=1, y lo que hace la app contra cada uno:

| Enemigo | Cómo se cuela | Defensa |
|---|---|---|
| **Aprendizaje** | Mejoras en la condición B porque va después de A, no porque B sea mejor | Contrapeso ABBA; alternancia; orden aleatorizado con semilla guardada |
| **Diferencias de material** | La condición B tocó textos más fáciles | Asignación aleatoria de textos equiparados por `difficultyScore`; ítems de calidad A |
| **Expectativa** | El usuario cree en el ORP y se esfuerza más | Preregistro de la predicción; modo ciego cuando es posible; medir también las sesiones "que no cuentan" |

---

## 2. Preregistro

Antes de la primera sesión de cualquier experimento hay que rellenar, y queda bloqueado:

```
┌───────────────────────────────────────┐
│  Nuevo experimento                    │
├───────────────────────────────────────┤
│  Nombre     ¿Me sirve el ORP?         │
│                                       │
│  Hipótesis                            │
│  ┌───────────────────────────────────┐│
│  │ Con ORP activo obtendré una       ││
│  │ velocidad efectiva mayor que sin  ││
│  │ ORP, al mismo WPM nominal.        ││
│  └───────────────────────────────────┘│
│                                       │
│  Predicción concreta                  │
│  ┌───────────────────────────────────┐│
│  │ Diferencia ≥ 20 WPM efectivos a   ││
│  │ favor de ORP ON.                  ││
│  └───────────────────────────────────┘│
│                                       │
│  Diseño      ABBA contrapesado        │
│  Sesiones    12 por condición         │
│  Género      Divulgación              │
│                                       │
│  ⚠ Una vez empieces no podrás cambiar │
│    la hipótesis ni la predicción.     │
│                       [ Empezar ]     │
└───────────────────────────────────────┘
```

Esto es un preregistro casero y es la única defensa realista contra el "ya me lo imaginaba" retrospectivo, que es la forma más eficaz de que un experimento N=1 no sirva para nada.

---

## 3. Los cinco experimentos base

Vienen preconfigurados, con su hipótesis sugerida y la predicción que se deriva del documento 01.

| | Experimento | Condiciones | Predicción a partir de la literatura |
|---|---|---|---|
| **A** | Lectura convencional (línea base) | Solo modo 1 | Referencia. 200–260 WPM con 85–90 % |
| **B** | RSVP vs. convencional | Modo 2 al WPM del preregistro vs. modo 1 a tu ritmo | **Sin ventaja de RSVP, o desventaja en comprensión literal** (Benedetto et al., 2015) |
| **C** | ORP ON vs. OFF dentro de RSVP | Modo 3 vs. modo 2 | **Sin diferencia clara**; posible ventaja pequeña en palabras largas |
| **D** | Grupos vs. palabra a palabra | Modo 4 vs. modo 2, mismo WPM nominal | Abierta. Es la apuesta más interesante del proyecto |
| **E** | Fijaciones guiadas vs. convencional | Modo 5 vs. modo 1 | Abierta. Es la condición más parecida a la lectura real |

**Una corrección de la tabla, de la fase 8:** la fila de **B** decía «mismo WPM objetivo», y eso **no se puede cumplir**: el modo 1 es la condición de control y no lleva marcapasos —el ritmo lo pone quien lee, que es justo lo que se mide (§4.2, doc. 07 §2.4)—. Lo que B compara es el RSVP al WPM que congela el preregistro contra la lectura normal al ritmo del lector, que es la comparación de Benedetto et al. (2015) y la que la velocidad efectiva hace comparable. El WPM congelado sí es el mismo en las doce sesiones del brazo de RSVP, que es lo que la decisión 10 de §8 garantiza.

**En la v1 se ejecutan B y D** (doc. 10 §176d). **A** es la línea base y se hace siempre. **C** no se ejecuta como experimento preregistrado y, con el corpus del MVP, **tampoco tiene datos que analizar**: la idea era que cada sesión de entrenamiento con texto curado dejara una observación pareada con y sin ORP (doc. 07 §7.1), gratis y como análisis exploratorio, pero el par de la sesión completa son dos trozos **seguidos del mismo texto** y cada texto curado es de un solo trozo, así que el par lee siempre un texto **propio** con preguntas generadas y la regla de oro de doc. 06 §1 lo deja fuera (doc. 06 §2.5, y el resumen de la sesión lo dice). **C se retira de la v1** (26-09-2026, al abrir la fase 8): la salida que quedaba —que el par admitiera dos curados de la misma familia de género— cuesta dos conjuntos por sesión y está fuera del presupuesto de doc. 06 §2.5. Queda descrito y sin poderse empezar, como **E**, y el catálogo de la fase 8 lo dice con esas palabras (`ExperimentAvailability.NO_DATA_SOURCE`). **E** queda preconfigurado para cuando el corpus dé de sí. El motivo del recorte es el presupuesto de corpus del doc. 06 §2.5, y el de elegir B y D es que B pone a prueba la afirmación central del método y D es la única condición cuyo resultado el doc. 01 no se atreve a predecir.

**Que las predicciones de B y C sean negativas es intencionado.** Si el experimento las confirma, el usuario habrá aprendido algo verdadero sobre su propia lectura. Y si las refuta, habrá aprendido algo más interesante todavía. En ambos casos gana. Una app que predijera "el ORP te hará leer más rápido" estaría montando un experimento cuyo resultado ya ha decidido.

### 3.1 Diseño de cada ejecución

```kotlin
class ExperimentRunner(private val seed: Long) {
    fun plan(arms: List<String>, sessionsPerArm: Int, texts: List<TextSegment>): List<PlannedSession> {
        // reproducible también entre versiones de Kotlin, que no garantizan la secuencia de
        // Random(seed): el mismo generador que el reparto A/B del ORP (G20, fase 1)
        val rng = SplitMix64Random(seed)

        // 1. Contrapeso ABBA por bloques de 4 → neutraliza tendencias lineales de aprendizaje
        val order = buildList {
            repeat(sessionsPerArm / 2) {
                val (a, b) = if (rng.nextBoolean()) arms[0] to arms[1] else arms[1] to arms[0]
                addAll(listOf(a, b, b, a))
            }
        }

        // 2. Textos equiparados por dificultad, emparejados y repartidos.
        //    Hacen falta 2 × sessionsPerArm segmentos curados nunca leídos: 24 con 12 por condición
        //    (presupuesto en doc. 06 §2.5)
        require(texts.size >= 2 * sessionsPerArm) { "corpus insuficiente para este experimento" }
        val pool = texts.sortedBy { it.difficultyScore }.chunked(2)
        //    de cada par, uno a cada condición: las dos ven la misma dificultad media

        // 3. Variantes de preguntas rotadas: nunca la misma variante dos veces seguidas
        return /* ... */
    }
}
```

**Cómo quedó en la fase 8** (capa B, 27-09-2026; las decisiones, en doc. 09 §15). Lo de aquí abajo es el reparto y el preregistro como **casos de uso de `:domain`**: sin implementación de Room detrás de sus puertos y sin pantalla que los llame, así que **hoy no se puede preregistrar nada desde la app** (§8). El esbozo de arriba es de antes de implementarlo, y **tres cosas suyas no sobrevivieron tal cual**:

- **El `require` es una negativa del preregistro y no una excepción.** Que falte corpus es el caso normal —hoy, el único— y una excepción no se puede enseñar: `PreregisterExperiment` devuelve `NotEnoughTexts(needed, available, genre)`, con las dos cifras, y **no escribe nada**. El `require` sigue en `ExperimentRunner.plan`, y las dos cosas no son la misma: allí es una guarda de error de programación —llegar al reparto sin corpus no puede pasar desde la pantalla— y en el preregistro es lo que el lector lee.
- **No se sortea con `rng.nextBoolean()`.** El comentario del esbozo promete «reproducible también entre versiones de Kotlin» y `nextBoolean` es de la biblioteca estándar, construido encima de `nextBits`: hoy dan lo mismo y mañana puede que no, así que el esbozo incumplía lo que él mismo prometía. El reparto sortea **solo** con `SplitMix64Random.nextBits(1)`, un bit por sorteo, y **el orden de los sorteos es parte del reparto**: un bit por bloque en su orden y después un bit por pareja en su orden. Cambiarlo cambiaría el reparto de todas las semillas ya guardadas, y con él lo que ya se leyó deja de coincidir con lo que la fila dice que tocaba.
- **El emparejamiento por dificultad acota la diferencia de medias; no la anula.** «De cada par, uno a cada condición: las dos ven la misma dificultad media» dice más de lo que hace: la diferencia de medias es la media de las diferencias **dentro de** cada pareja con el signo que le tocó a cada una, así que el emparejamiento la **acota** por lo que se parecen las parejas y solo la anula si empatan. Es lo más que se puede hacer sin elegir los textos a mano, y es esa cota —no la igualdad— lo que el test prueba.

Y **tres reglas que el esbozo no decía**:

- **Los trozos que sobran.** Si hay más de `2 × sesiones por condición`, se quedan fuera **los más difíciles** y **no se sortea** cuáles entran: lo que tiene que poder reconstruirse con la semilla es qué lee cada plaza, y lo que hace comparables los dos brazos es el emparejamiento, no cuál sea el tramo de dificultad del corpus. A igualdad de dificultad manda el identificador del trozo, para que el reparto no dependa del orden en que la base los devuelva.
- **Qué trozos entran.** Del corpus curado, del género del formulario, **nunca leídos** (`lastReadAt` nulo, empezados o no: media lectura contamina un texto como medida nueva igual que una entera), no reservados para otra medida y con alguna variante de **calidad A sin usar**; y **un trozo por texto**, para que un experimento no lea dos trozos del mismo, que metería el recuerdo del texto dentro de la comparación. Con el corpus de hoy la lista sale **vacía** —los doce textos viajan como calidad B— y la negativa lo dice con las dos cifras.
- **Las variantes de preguntas no las reparte nadie, y no hace falta** (el punto 3 del esbozo). Las preguntas de una plaza las sirve su paso cuando toca, y para `Purpose.EXPERIMENT` el resolutor solo admite `CuratedSource.findUnused` (doc. 06 §1): una variante usada no vuelve **nunca**, que es más fuerte que «no dos veces seguidas».

**Las ocho negativas del preregistro**, cada una con el dato que la pantalla necesita para explicarse sin volver a preguntar: `NotRunnable(id, availability)` —A es la línea base, C y E no se pueden empezar—, `AnotherInProgress(run)` —como mucho hay uno (doc. 03 §2.9); el `run` es **nulable**, porque el otro puede cerrarse entre que la transacción lo ve y la negativa lo va a buscar—, `NotEnoughTexts(needed, available, genre)`, `IncoherentPrediction`, `EmptyHypothesis`, `OddSessionsPerArm(n)` —que cubre también el 0 y los negativos: no dan bloques ABBA completos y no son un experimento—, `WpmTooHighForGroups(targetWpm, maxWpm, fixedCostMillis)` y `MissingChunkSize` —que cubre también el 1: con una palabra por presentación no hay grupos, así que D compararía el modo 4 contra sí mismo—. Ninguna escribe nada, y las del formulario se comprueban **antes** que las de la base: son lo que el lector puede arreglar en la pantalla en la que está.

**La precondición del experimento D, prevenida en el preregistro y no filtrada en el informe.** Doc. 09 G63 y G93 dejaron abierto que la igualdad de duración entre el modo 4 y el modo 2 al mismo WPM nominal tiene una precondición (`ChunkFit.exact`) y que esta fase tenía que «recalcularla y filtrar por ella, o decir que no la filtra». Se resuelve antes, y la aritmética es exacta: `RsvpPlan.grouped` reparte el bloque con `duración(grupo) = a + b·caracteres` y `b ≥ 0` contra un objetivo de `palabras × baseMillis(WPM)`, así que el bloque cabe si `a × grupos ≤ palabras × baseMillis(WPM)`. El caso peor es que **todos** los grupos sean de una palabra —pasa siempre en los finales de párrafo, que son frontera dura (doc. 04 §4.2)—, y entonces la condición que vale **para cualquier texto** es

```
fixedCostMillis ≤ baseMillis(targetWpm)   ⟺   targetWpm ≤ 60 000 / fixedCostMillis
```

Con el coste fijo de aparición por defecto, 80 ms (doc. 10 §49b, y una conjetura 🟦 de la fase 4: doc. 09 §11 punto 3), el tope son **750 WPM**, y el preregistro rechaza por encima de él diciendo el tope, el WPM pedido y el coste fijo que aplicó (`maxChunkedWpm`). **El tope es necesario y no suficiente, y la primera versión de esta línea decía otra cosa**: afirmaba que por debajo cuadran todos los bloques «sea cual sea su texto», y es falso. Con `FixedPlusLinear` las pausas de frase y de párrafo van al **mismo** presupuesto fijo (`GroupShape.of` las pone en la parte que no escala), así que un texto de frases muy cortas puede no caber aunque el WPM esté por debajo del tope. Lo encontró la revisión de la capa B. Un tope que de verdad fuera suficiente tendría que restar la pausa por palabra del caso peor —una frase por palabra— y caería a unos 200 WPM, rechazando experimentos que en un texto normal se miden perfectamente. Así que el tope **rechaza lo imposible** y el informe **dice que no filtra** por `fit.exact`, con el tope que se aplicó: esa es la mitad que G63 dejaba elegir. Tres límites que hay que escribir: esto **no** garantiza que un bloque concreto no se aparte del objetivo por el **suelo** de 60 ms por ítem, que es otra cosa y no se puede saber sin el texto delante; con `ChunkTiming.Proportional` no hay coste fijo y la condición **no aplica**, porque allí se escala todo por un factor; y la temporización de los grupos **no se congela en la fila**, así que el tope se comprueba con la que hubiera puesta al preregistrar y un cambio posterior del coste fijo puede dejar un experimento ya empezado por encima de su tope —eso lo tiene que ver el informe—.

**Lo que la fila congela** (`experiment_run`, doc. 03 §2.9): la plantilla, el nombre, la hipótesis, la predicción estructurada, el diseño y los brazos del catálogo, las sesiones por condición, la semilla del reparto, el género, el WPM objetivo, las palabras por fijación —**null si ningún brazo agrupa**, diga lo que diga el formulario: la fila describe la condición—, el modelo del móvil y la versión de la app (decisión 8 de §8), y el `startedAt` del reloj. Nada de eso se puede reescribir después (G337).

### 3.2 El informe

Al terminar, la app presenta los resultados y **no dice cuál es mejor**. *Una nota de la fase 4:* la fila de retrocesos solo compara dos condiciones que tengan ←. Contra el modo 1 —el experimento B— no la hay: lo que el modo 1 guarda son marcas de relectura (doc. 03 §2.4), que van en su propia fila y no al lado de los retrocesos.

```
┌────────────────────────────────────────┐
│  ¿Me sirve el ORP?          12 + 12 s. │
├────────────────────────────────────────┤
│                  ORP ON      ORP OFF   │
│  WPM real         441          438     │
│  Comprensión      84 %         86 %    │
│  Vel. efectiva    371          377     │
│  Retrocesos/100   1,2          1,0     │
│  Fatiga visual    4,1          3,8     │
│                                        │
│  Diferencia en vel. efectiva: −6       │
│  Dispersión entre sesiones:  ±34       │
│                                        │
│  ⚠ La diferencia observada (−6) es     │
│    mucho menor que la variación normal │
│    entre tus sesiones (±34). Estos     │
│    datos no distinguen las dos         │
│    condiciones.                        │
│                                        │
│  Tu predicción: diferencia ≥ +20 a     │
│  favor de ORP ON. → No se cumple.      │
│                                        │
│  Tu conclusión ______________________  │
│                        [ Guardar ]     │
└────────────────────────────────────────┘
```

Dos decisiones deliberadas:

1. **Se compara la diferencia con la dispersión propia**, no con un valor p. Con 12 sesiones por condición, un contraste formal daría una falsa sensación de rigor. "La diferencia es menor que tu variación normal" es informativo, honesto y comprensible.
2. **La conclusión la escribe el usuario.** La app pone los números; interpretarlos es del que investiga.

**Qué es la «dispersión entre sesiones: ±34»** (fase 8, capa B; G350). Hasta esta fase la cifra estaba en el dibujo de arriba y **en ningún documento decía de qué serie sale**, que es un hueco grande: la diferencia se lee contra ella. Se define como la **desviación típica de muestra agrupada dentro de cada brazo** (*pooled within-arm SD*) de la medida predicha, sobre las sesiones que entran en el informe:

```
SD = sqrt( ( Σ (x_i − media₁)² + Σ (y_j − media₂)² ) / (n₁ + n₂ − 2) )
```

🟦 **Es una elección de esta app** (doc. 01 §2.15), no una definición de la literatura. Se elige la de **dentro** de cada condición porque es contra lo que tiene sentido comparar una diferencia **entre** condiciones: es la variación normal del lector leyendo lo mismo de la misma manera. La desviación de las 24 juntas incluiría el efecto que se busca y taparía justo lo que se mide. Es de muestra —divide por `n₁ + n₂ − 2`, una media estimada por brazo— porque con doce sesiones por condición dividir por el número de sesiones subestimaría la variación precisamente cuando hay pocas. Y con **menos de dos** valores en algún brazo **no hay dispersión: es nula, no un cero** —un brazo con un solo valor no dice nada sobre la variación de dentro de su condición, y la fórmula agrupada con `n₁ = 1` devolvería la desviación del **otro** brazo y la presentaría como la de los dos—; el informe dice entonces que no se puede comparar.

**El veredicto de la predicción y el «no distinguen» son dos cosas distintas**, y no colapsarlas es la mitad del valor del informe (G351). Una predicción se puede **cumplir** con una diferencia más pequeña que la variación normal del lector —se cumple y los datos no separan las condiciones— y se puede **incumplir** con una diferencia que sí las separa: el informe tiene que poder decir las dos cosas, y una sola bandera diría una y taparía la otra. Las reglas, tal cual:

- **«A favor de un brazo»** se cumple si la diferencia **orientada al brazo favorecido** llega a la diferencia mínima preregistrada. Si va en contra, **no se cumple**; que no es lo mismo que no poderse decir.
- **«Sin diferencia»** se cumple si `|diferencia|` se queda **por debajo** del mínimo. Con el mínimo justo, no se cumple.
- **«No se puede decir»** es un tercer veredicto y no un «no se cumple», con su motivo: un brazo **sin datos** —se arregla leyendo— o una predicción que **no se puede comprobar** contra estos brazos —no se arregla leyendo: es el caso de los retrocesos contra el modo 1 (G345)—. Una predicción que no se puede comprobar **nunca** está refutada.
- **«Distinguen»** es `|diferencia| ≥ dispersión`, y **«no distinguen»** su negación: la diferencia no llega a la variación normal del lector, que es la frase del informe de arriba —«la diferencia observada es mucho menor que la variación normal entre tus sesiones»—. La primera versión de esta viñeta lo tenía **al revés** y esta sección es de donde la pantalla copia: lo encontró la revisión de la capa B. Con dispersión 0 cualquier diferencia distingue, así que quien lo enseñe enseña la dispersión al lado.
- **Ninguna función ordena los dos brazos** (doc. 10 §132b): el signo de la diferencia es el del orden que congeló el preregistro. Consecuencia que conviene saber: decidir que en fatiga visual o en retrocesos «a favor» significa *menos* sería la app diciendo qué es mejor, así que una predicción de «este brazo cansará menos» se escribe hoy **nombrando al otro brazo** (G353).

**Qué sesiones entran, y lo que el informe tiene que contar.** Las que cumplen las tres: su plaza está cumplida, **la lectura está medida** y **no está excluida del análisis**. Cada exclusión **se cuenta y se dice con su motivo**, como ya hace el panel: un informe que promedia sobre lo que queda sin decir cuánto dejó fuera no se puede leer. Y no vuelve a calcular ninguna comprensión ni ninguna velocidad efectiva: las trae del panel, con **una sola fórmula de puntuación** para toda la serie, diciendo cuántas lecturas dejó fuera por usar otra (G331: una prueba igual de buena valía otro número según el ajuste que tuvieras puesto).

**La divergencia de configuración** (G336). `experiment_run` congela solo lo que define la condición, así que de que ningún **otro** ajuste se moviera a mitad se encarga el informe: compara los `SessionConfigSnapshot` de las lecturas del experimento **dentro de cada brazo** y dice **cuántas divergen de la primera**. No excluye nada y no dice qué campo cambió —eso sería de la pantalla—: dice que la condición no fue la misma tantas veces, que es lo que hay que saber antes de creerse la diferencia.

**El periodo de fotograma** (doc. 09 G172, que esta fase tenía que decidir). El informe **no filtra** por `session_block.framePeriodNanos` y **no inventa ningún umbral**: cuenta cuántas lecturas del experimento traen periodo medido y, de esas, la **mayor desviación relativa** respecto del declarado, y lo dice. Excluir la mitad de un experimento por un umbral que nadie ha medido sería peor que dar el dato; inventarse el umbral, también.

**Qué de todo esto existe hoy.** El informe entero se arma en `:domain` (`experimentReportOf`, G374) desde las sesiones, los pasos, las plazas y los informes de fatiga que el panel ya lee, y la **aritmética** —las dos medias, la diferencia, la dispersión agrupada, el «distinguen» y el veredicto— es una pieza pura de `:engine:metrics`. Las cinco filas están siempre y la que no compara viene sin números y con su motivo (G375). Quien lo enseña es la pantalla de `:feature:experiments` (capa D). Lo que no hay es **un experimento de verdad**: sin corpus de calidad A no se puede medir ninguno (ver el requisito previo de la fase 8), así que el informe solo se ha visto sobre los datos de sus tests y de sus capturas.

**Tres cosas que el informe dice desde la auditoría del 02-10-2026**, y que antes afirmaba este documento sin que el código las hiciera:

- **Las lecturas de otro móvil se apartan.** `experiment_run` congela el modelo del móvil en que se preregistró; las lecturas de las plazas que se hicieron en otro —porque el experimento siguió vivo tras un cambio de dispositivo— se quitan **antes** de calcular series, medias, exclusiones, periodo de fotograma y temporización de grupos, y se cuentan en una nota propia con cuántas son y de qué modelos. **No** van a las que quedaron fuera de las medias: son otra cosa, y la nota lo dice.
- **El tope de WPM del brazo con grupos se lee de lo congelado por cada lectura**, no de lo que el preregistro supone: `experiment_run` no guarda la temporización de grupos, así que la nota cuenta cuántas lecturas del brazo se presentaron con coste fijo y cuántas con la proporcional, leyendo el `chunkTimingId` del `SessionConfigSnapshot` de cada una, y dice que el tope lo pone el preregistro y la fórmula la guarda cada lectura. Antes el informe afirmaba un tope que el preregistro no podía haber aplicado.
- **El periodo de fotograma se calcula de verdad.** La cuenta de lecturas con periodo medido y la mayor desviación relativa salen ya de `session_block.framePeriodNanos`, agrupando los fragmentos por lectura, y la desviación se pinta **con un decimal**: un 0,3 % redondeado a «0 %» diría que se midió y cuadró exacto.

---

## 4. Transferencia

La parte más importante del encargo (punto 36) y la que casi ninguna app de lectura rápida tiene, porque es la que puede demostrar que no funciona.

### 4.1 Las seis pruebas

| # | Prueba | Cuándo | Qué demostraría |
|---|---|---|---|
| 1 | RSVP, texto nuevo | Cada 10 sesiones | Mejora dentro del formato entrenado |
| 2 | **Texto convencional** | Cada 10 sesiones | **Que la mejora sale del formato** |
| 3 | Texto nuevo, género no entrenado | Cada 20 sesiones | Que no es específica del tema |
| 4 | Texto difícil (dificultad > 0,7) | Cada 20 sesiones | Que aguanta bajo carga |
| 5 | Comprensión a 10 min | Dentro de cada prueba | Que no es memoria inmediata |
| 6 | Retención a 24 h | Al día siguiente | Que queda algo |

**La prueba 2 es el juez del proyecto.** Si después de 40 sesiones la velocidad efectiva en texto convencional no se mueve, el entrenamiento ha mejorado el manejo de la app y nada más. La app debe ser capaz de decirlo y debe decirlo con estas palabras.

**Cómo quedó el calendario en la fase 8** (capa B; las decisiones, en doc. 09 §15). Es **función de lo que ya está guardado** y no se escribe en ninguna columna: ni el calendario ni el veredicto del nivel 7 pueden contradecir a las filas, porque salen de ellas cada vez. Lo consultan la tarjeta de la ronda y la de «faltan N sesiones» de `:feature:experiments` desde el cierre de la fase 8; lo que no hay todavía es **una sola fila de `transfer_test`**, porque la primera ronda medible pide corpus de calidad A (§8). Las cuatro primeras pruebas son las que tienen fila en esa tabla y las dos últimas no, porque son **ventanas de retención de esas mismas lecturas** y ya tienen su sitio desde la fase 7 (G341).

- **Contra qué se cuenta el «cada 10 sesiones».** Contra las sesiones de entrenamiento **cerradas**: las que planificó quien entrena o el programa del nivel (`FREE` y `LEVEL_PROGRAM`). La línea base, los experimentos y las propias pruebas de transferencia **no entrenan** y no mueven el calendario; una sesión abierta tampoco, porque todavía puede abandonarse y adelantaría el hito. Este recuento es a la vez el eje del gráfico de §4.3 y el reloj del calendario, así que **tiene que tener una sola casa**: si el panel contara unas sesiones y el calendario otras, el gráfico pondría una prueba en la sesión 23 y la app diría que toca a las 20 (G364). **Lo que no mira es si se leyó algo**, y la auditoría del 02-10-2026 lo dejó así a propósito: una sesión libre cerrada sin presentar **ni una palabra** cuenta igual, así que diez entradas y salidas del lector adelantarían una ronda. Arreglarlo cambia el reloj del calendario y no es un arreglo de un defecto, así que queda pendiente de decidir; si se decide, es que `trainingSessionsIn` ignore las sesiones con `wordsPresented == 0`.
- **Una tanda de lectura de corrido cuenta como una sola sesión** (fase 9, doc. 09 G442). Leyendo un libro de corrido hay una sesión `FREE` **por trozo**, así que contar filas haría de una tanda de 150 trozos 150 sesiones de entrenamiento: una sola tarde dispararía la ronda que toca «cada 10» y estiraría el eje de §4.3 por el tamaño de los trozos y no por lo entrenado. Las sesiones de una tanda comparten `session.sittingId` (v11, doc. 03 §2.3) y el recuento las cuenta una vez (`trainingSessionsIn`, que cuenta `sittingId ?: id` distintos); las que no lo tienen —todas las anteriores a la v11, lo leído trozo a trozo y la sesión que una tanda **retoma** al empezar, que se lee encadenada pero conserva su propio id, nulo o de otra tanda— cuentan cada una, como hasta ahora. Una sentada que empieza retomando puede sumar así dos. Una tanda cuenta **en cuanto tiene un trozo cerrado**: su último trozo puede quedarse abierto, porque salir sin confirmar es el punto de guardado de siempre, y la tanda ya se entrenó. Es el mismo recuento en los tres sitios que lo usan —el calendario, el eje del panel y la tarjeta «faltan N sesiones» de Experimentos—, y con la fase 9 el panel dejó su copia privada del par de orígenes y lee de ahí.
- **Una ronda no se repite, y no hace falta ninguna bandera.** Lo que decide que una prueba está pendiente es que **no haya ninguna de su número desde su último hito**, siendo el hito el múltiplo de su periodo ya pasado (0 antes del primero). Con 24 sesiones cerradas, la 1 y la 2 se hicieron en la 20 y no vuelven hasta la 30. Así la pregunta se puede hacer tantas veces como quiera la pantalla y siempre da lo mismo, y una prueba que **se saltó por falta de texto** sigue pendiente en su hito siguiente sin que nadie tenga que acordarse de ella.
- **Toda la ronda es una sola sesión**, con las pruebas que tocan en **orden sorteado** con semilla y cada una con su paso de lectura y su paso de preguntas, como la línea base. Partirla en varias sesiones repartiría la misma ronda en dos momentos del día, que es justo la variación que la condición de la hora de §4.2 quiere acotar; y un orden fijo haría que la última prueba se leyera siempre con más cansancio encima, que con N=1 es grande comparado con lo que se busca.
- **La ronda puede ser parcial**, y es una decisión (G365): una prueba sin texto **no impide las otras**, y se dice qué le falta. Si fuera todo o nada, la 3 —que pide el reservado del género no entrenado, y el corpus del MVP no tiene ninguno— dejaría sin hacer **para siempre** las rondas de cada 20 sesiones.
- **La ventana de 10 minutos (prueba 5) no es hoy un paso de la ronda**, y hay que decir por qué: una medida comparable enseña las **dos variantes curadas del texto juntas** en la prueba inmediata (doc. 06 §2.4 y §7), así que no queda ninguna para preguntar a los diez minutos —la variante C no está escrita—. Un paso diferido nacería sin nada que preguntar y se saltaría solo, llenando los datos de ventanas «sin medir» que no dicen nada de la retención. Es la misma decisión que tomó la línea base por el mismo motivo (doc. 07 §6.2) y espera a la variante C. La de 24 h es una sonda de `retention_probe`, y sobre texto curado tampoco se programa ninguna todavía (G252).
- **Una fila con un número de prueba que esta versión no conozca no cuenta como hecha**, igual que una prueba cuya sesión no esté: un volcado de otra versión tiene que poder entrar sin tumbar el calendario.

### 4.2 Condiciones estrictas

- **Siempre con corpus curado**, variante nunca usada antes por ese usuario (doc. 06 §1).
- **Siempre en modo 1** para la prueba 2, sin marcapasos, sin guía, sin nada. Una página normal.
- **Textos equiparados** con el de la prueba anterior por dificultad (±0,05) y longitud (±10 %).
- **Misma hora del día ±3 h** cuando sea posible: la velocidad de lectura varía con la hora y el cansancio, y con N=1 esa variación es grande comparada con el efecto que se busca.
- La app **no avisa de cuál es la prueba clave**, para no provocar un esfuerzo extra en la prueba 2.

**Cómo quedó en la fase 8** (el plan de la ronda, en la capa B; la sesión que la mide y sus filas de `transfer_test`, en el cierre, ver §8).

- **El modo de cada prueba.** La **1** en RSVP **palabra a palabra y con el ORP apagado**, al objetivo vigente de su bucket: es el modo 2 congelado, igual en todas las rondas, **sin** la guía ni los grupos que el nivel tenga puestos. §4.1 solo dice «RSVP», y si el paso siguiera la palanca del nivel la serie de §4.3 compararía condiciones distintas entre rondas, que es lo que esta sección existe para evitar; el WPM sí es el objetivo vigente, que es lo que la prueba mide (G369). Y **nunca es un sondeo**: un sondeo lee al 115 % del techo a propósito (doc. 04 §6.5), así que una prueba sondeada mediría el sondeo y su punto en la serie estaría movido sin que nada lo dijera. Las **2, 3 y 4** en el modo 1, **una columna, sin marcapasos y sin guía** —una página normal—, sin WPM objetivo: el ritmo lo pone quien lee, que es lo que se mide.
- **Los ítems** son los que pide la línea base, y por el mismo motivo: las dos variantes curadas del mismo texto **a la vez y sin reparto**, que es lo que doc. 06 §2.4 llama una medida comparable. Es la misma clase de medida, así que el número tiene **una sola casa**; y lo que de verdad se enseña son las variantes que al trozo le queden sin usar, que lo resuelve el paso al prepararse.
- **Qué texto admite cada prueba.** Todas: corpus curado, **calidad A**, con variante nunca usada y **sin leer** —ninguna lectura empezada, terminada o no—. Además, la **3** pide un texto **reservado para la transferencia** (el género no entrenado de doc. 06 §2.5) y la **4**, dificultad **por encima** de 0,7, estricto, medida sobre el trozo. Las **1, 2 y 4** solo usan textos **sin reserva**: gastar en ellas el reservado de la 3 dejaría a la 3 sin texto para siempre, y los de la línea base no se tocan nunca (G368).
- **En qué orden eligen texto: 3 → 4 → 1 → 2**, las exigentes primero. Si la 1 se llevara el único texto difícil que hay, la 4 se quedaría sin él aunque a la 1 le sirviera cualquiera. No es el orden en que se leen, que se sortea.
- **Qué es «el más cercano»** cuando ninguno cumple las tolerancias (decisión 12 de §8). La distancia se mide **en unidades de tolerancia** y es la **peor de las dos**, no la suma: así «cumple» es exactamente `distancia ≤ 1` y el mínimo nunca deja fuera un texto que cumplía para quedarse con uno que no —con la suma, dos desvíos de media tolerancia sumarían más que uno de una sola y el que cumple perdería—. Empate por identificador de trozo, para que el reparto no dependa del orden en que la biblioteca devuelva los textos. Es una elección de esta app (🟦, doc. 01 §2.15).
- **Las tres formas de `matched`.** `false` es «ninguno cumplía y se usó el más cercano», y la prueba se hace y la fila lo dice; **nulo es «no había con qué equiparar»**, que es la primera prueba de cada número, y entonces las dos cifras también son nulas. `difficultyDelta` es la dificultad de esta menos la de la referencia, con signo, y `lengthRatio` las palabras de esta entre las de la referencia (G342, G343).
- **La hora del día se dice y no se impone.** El plan lleva cuándo empezó la ronda anterior, para poder sugerir las ±3 h, y **no bloquea nada**: la hora es una condición del momento de leer, no del plan, y bloquear una ronda por ella costaría la medida entera de ese hito.
- **Los minutos de una prueba** —5 de lectura y 3 de preguntas— son los de una lectura de la línea base y son 🟦: §4 no le pone duración a ninguna prueba, y como en el resto de los planes cada lectura lee su texto entero y los minutos solo se enseñan antes de empezar.
- **Si no hay texto que cumpla, se dice qué falta y no se rellena con calidad B** (regla 8). Con el corpus de hoy **ese es el camino normal**, y la cifra que lo acompaña separa los dos casos: cuántos textos sin leer cumplen lo demás que la prueba pide pero **no tienen variante de calidad A sin usar**, que es lo que falta hoy —tu firma, A5— frente a que no haya texto que cumpla, que es ampliar el corpus.

### 4.3 Presentación

```
Velocidad efectiva en texto convencional  (prueba de transferencia)

420 ┤
    │                                        ●
390 ┤                            ●      ●
    │                  ●
360 ┤        ●   ●
    │  ●
330 ┤
    └──┬─────┬─────┬─────┬─────┬─────┬─────┬──
       0    10    20    30    40    50    60  sesiones de entrenamiento

Línea base (sesión 0): 341     Última: 418     +23 %
```

Junto al gráfico, siempre, la misma nota: *«Un solo usuario, sin grupo de control. La mejora puede deberse al entrenamiento, a la práctica de hacer estos tests, o a las dos cosas. La comparación más informativa es con tu propia línea base, y aun así es una observación, no una demostración.»*

**Qué entra en la serie** (auditoría del 02-10-2026). La tarjeta del panel que dibuja esto filtra por **el modo 1 a una columna**, que es la condición de la prueba 2 (§4.2): antes metía en la misma serie la prueba 1 —que es RSVP al objetivo y mide otra cosa— y las lecturas en dos columnas del ejercicio de columnas, y el escalón entre ellas no era del lector. Lo que **sí** comparten serie son las pruebas 2, 3 y 4, que son las tres el modo 1 a una columna: la 4 lee a propósito un texto de dificultad > 0,7, así que **bajará la curva en las rondas de cada 20** sin que eso signifique un retroceso. No está separado por número de prueba, y conviene saberlo al leer el gráfico.

**El eje cuenta tandas, no trozos** (fase 9). «Sesiones de entrenamiento» es el recuento de §4.1, así que una tanda de lectura de corrido es **un** punto del eje aunque haya dejado una sesión por trozo, y cae donde empezó su primer trozo cerrado: una tanda no se parte en dos puntos del eje. Lo que el eje **no** dice es cuánto se leyó en cada sesión: una tanda de un libro entero y la lectura de un solo trozo valen un punto cada una.

### 4.4 Control de práctica de la prueba

Hacer una prueba de comprensión 6 veces te hace mejor haciendo pruebas de comprensión. Una forma barata de estimar ese efecto: repetir la línea base **antes** de empezar el entrenamiento, dos veces separadas por una semana. La diferencia entre esas dos medidas, sin entrenamiento de por medio, es una estimación del efecto de práctica de la propia prueba. Cuesta dos sesiones y vale mucho.

---

## 5. Eye tracking (fase 10, experimental)

### 5.1 La interfaz se define ya, en fase 1

```kotlin
interface GazeSource {
    val id: String
    val isExperimental: Boolean
    val nominalHz: Float
    suspend fun calibrate(points: List<GazePoint>): CalibrationResult
    fun samples(): Flow<GazeSample>
    fun stop()
}
```

Definirla en la fase 1 cuesta media hora y evita reescribir el lector en la fase 10. La implementación `NoOpGazeSource` es la que se usa hasta entonces. Está en `:tracking:api` desde la fase 1; los puntos son `GazePoint(x, y)` en píxeles y no el `Offset` de Compose, para que el módulo siga siendo Kotlin puro.

### 5.2 Lo que se mediría

Posición de mirada, fijaciones (detectadas por dispersión: umbral de ~1° durante ≥ 100 ms), duración de fijación, sacadas, **regresiones**, estabilidad respecto al ancla, y distancia entre la fijación y el OVP estimado.

Esta última es la que cerraría el círculo del ORP: permitiría comprobar si el usuario **de verdad** está fijando donde el algoritmo coloca el ancla. Si no lo hace, el modo ORP no está haciendo lo que cree.

### 5.3 Advertencia, con todas las letras

Una webcam frontal de móvil da una precisión del orden de **1–2 grados en el mejor caso**, con buena iluminación, cabeza quieta y calibración reciente. Eso son varios caracteres a distancia de lectura. Es insuficiente para localizar la fijación **dentro de una palabra**, que es precisamente lo que haría falta para validar el ORP.

Consecuencias, y no son negociables:

- El eye tracking con webcam se etiqueta **EXPERIMENTAL** en toda la interfaz.
- Sus datos van a una base de datos aparte y **no alimentan el algoritmo adaptativo**.
- Las métricas derivadas se muestran con su error estimado y con la calidad de la calibración.
- Sirve para lo grueso: ¿la mirada se queda en la zona del ancla o se va? ¿cuántas veces vuelve atrás en lectura convencional? Eso sí es medible con 1–2° de error.
- Todo el procesamiento en el dispositivo. Ningún fotograma sale del móvil ni se guarda. El permiso de cámara se pide solo al activarlo y se puede revocar.
- Hueco para hardware externo (`ExternalGazeSource`) si algún día hay acceso a un eye tracker de verdad, que es la única vía a precisión suficiente.

---

## 6. Tests

### 6.1 Reparto

| Tipo | Dónde | Qué cubre |
|---|---|---|
| **Unitarios JVM** | `:engine:*`, `:domain` | Toda la lógica. Meta: > 85 % en `:engine:*` |
| **Basados en propiedades** | `:engine:*` con kotest-property | Invariantes (§6.2) |
| **Golden / regresión** | `:data:ingest-*` | Fixtures de PDF y EPUB contra `.expected.txt` |
| **Room** | `:core:database` | Migraciones con bases reales de versiones anteriores |
| **Compose UI** | `:feature:*` | Estados, intents, navegación |
| **Captura de pantalla (Roborazzi)** | cada `:feature:*` (doc. 10 §156b) | Una captura por pantalla en `src/test/screenshots/`; la de `:feature:reader` es la **estabilidad del ancla ORP** (doc. 04 §3.3) |
| **En dispositivo real** | bloque de calibración, a mano | Timing real (§7). En la fase 1 no hay tests instrumentados |
| **Simulación** | `tools/simulator` | Convergencia del adaptativo |

### 6.2 Las invariantes que más valor tienen

```kotlin
class ChunkingProperties : StringSpec({
    "ningún grupo parte una palabra" {
        checkAll(textGen, chunkConfigGen) { text, config ->
            val tokens = tokenize(text)
            Chunker(config, monospaceWidth).chunk(tokens).forEach { r ->
                tokens[r.first].start shouldBeGreaterThanOrEqual 0
                text[tokens[r.first].start] shouldNotBe ' '
            }
        }
    }
    "la unión de todos los grupos reconstruye el texto" { /* ... */ }
    "ningún grupo excede el ancho máximo" { /* ... */ }
})

class OrpProperties : StringSpec({
    "el índice está siempre dentro de la palabra" {
        checkAll(wordGen, strategyGen) { w, s -> s.anchorIndex(w) shouldBeInRange 0..w.lastIndex }
    }
    "palabras más largas nunca dan ancla más a la izquierda" { /* monotonía */ }
})

class TimingProperties : StringSpec({
    "modo natural: el WPM efectivo se mantiene dentro del ±2 % del nominal" {
        checkAll(textGen, Arb.int(100..900)) { text, wpm ->
            val d = schedule(text, wpm, TimingMode.Natural(defaults))       // DoubleArray, ms
            val effective = text.wordCount * 60_000.0 / d.sum()
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }
    "modo constante: dentro del ±0,5 %" { /* igual, con TimingMode.Constant */ }
    "tras cuantizar a 60, 90 y 120 Hz el WPM del bloque sigue dentro del ±2 %" {
        // el test que habría detectado el redondeo por duración de doc. 02 §2.3
        checkAll(textGen, Arb.int(100..900), Arb.element(60, 90, 120)) { text, wpm, hz ->
            val scheduler = PresentationScheduler(itemsFor(text, wpm), frameNanos = 1_000_000_000L / hz)
            val effective = text.wordCount * 60e9 / scheduler.totalNanos
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }
    "ningún instante cuantizado se aleja más de medio fotograma del nominal" { /* ... */ }
})

class SyllableProperties : StringSpec({
    "casos canónicos del español" {
        forAll(
            row("país", 2), row("aéreo", 4), row("cuidado", 3), row("día", 2),
            row("ciudad", 2), row("pingüino", 3), row("concentración", 4), row("buitre", 2),
            row("ahí", 2),
            // RAE (G10, fase 1): la h intercalada no separa y dos débiles son diptongo con tilde
            row("prohibir", 2), row("cuídate", 3),
        ) { w, n -> SpanishSyllables.count(w) shouldBe n }
    }
})

class MetricsProperties : StringSpec({
    "la comprensión corregida nunca supera la bruta" { /* ... */ }
    // Solo para chance_corrected_v1 y thresholded_v1: linear_v1 (wpm × c) no descuenta el azar
    // y da un número positivo en el nivel de azar, que es justo su defecto (doc. 04 §7.2)
    "velocidad efectiva = 0 cuando la comprensión está en el nivel de azar" { /* ... */ }
    "la escalera converge a la tasa de acierto objetivo con 3 y con 6 preguntas por bloque" { /* doc. 04 §6.1 */ }
})
```

En `TimingProperties`, `text.wordCount` son las palabras que escribió el generador de textos, no las que cuenta el plan: el plan renormaliza hacia su propio recuento, así que dividir por él solo comprobaría que la bisección converge. Por lo mismo, los instantes cuantizados se comparan con la suma acumulada de las duraciones del plan, no con los instantes nominales del propio planificador. El modo constante tiene también su versión cuantizada, dentro del ±0,5 %. Así está en el código, y el test se probó con mutación (revisión de los motores, fase 1).

Y el test que vigila la honestidad del producto:

```kotlin
class ForbiddenClaimsTest : StringSpec({
    val forbidden = listOf(
        // (?<!…) excluye la negación: «No amplían tu campo visual» es un aviso obligatorio (doc. 07 §4),
        // no una afirmación prohibida. Sin ella, el test rompería el build con el copy honesto
        Regex("(?<!\\bno )(?<!\\bnunca )amplía?\\w* (tu |el )?campo visual", IGNORE_CASE),
        Regex("garantiza\\w* (una )?(mejor|mayor)", IGNORE_CASE),
        Regex("científicamente (demostrado|probado)", IGNORE_CASE),
        Regex("\\b(1|2|3)\\.?\\d{3} (palabras por minuto|wpm)", IGNORE_CASE),
        Regex("como una foto(grafía)? de la página", IGNORE_CASE),
    )
    /** Excepciones explícitas, cada una con su motivo (doc. 10 §158). Ejemplo legítimo: un texto
     *  🟩 EVIDENCIA que cite a Brysbaert (2019) sobre la imposibilidad de pasar de 1.000 WPM. */
    val allowed: Map<String, String> = mapOf(
        // "help_evidence_speed_ceiling" to "cita de evidencia: niega la cifra, no la promete",
    )
    "ninguna cadena de la app hace afirmaciones prohibidas" {
        allStringResources()
            .filterKeys { it !in allowed }
            .forEach { (key, value) ->
                forbidden.forEach { rx -> withClue(key) { rx.containsMatchIn(value) shouldBe false } }
            }
    }
    "el aviso de campo visual no dispara el test" {
        forbidden.none { it.containsMatchIn("No amplían tu campo visual") } shouldBe true
    }
})
```

Estos cinco patrones eran el punto de partida y dejaban pasar cinco de las ocho frases de doc. 00 §4; «El método de Campayo está demostrado científicamente», por ejemplo, por el orden de las palabras. El test real, en `:core:i18n`, tiene una entrada por frase más la garantía de mejora, en español y en inglés, con las negaciones de las dos lenguas, y comprueba que cada frase literal y su traducción lo disparan y que los avisos que las niegan no (fase 0).

---

## 7. Verificación del timing en dispositivo real

No se puede automatizar en CI, y hay que hacerlo en **cada dispositivo** que se use para experimentos. El procedimiento paso a paso, con las órdenes de `adb`, el formato del registro y la hoja de resultados, está en `docs/timing-verification.md`. Las cuentas las hace `scripts/timing/timing_check.py`: `logcat` para el registro interno, `video` y `compare` para la grabación. Desde el 07-10-2026, en el móvil se verifica la **compilación de publicación**, la que instala `scripts/movil/instalar.sh` y la que mide; la de depuración es otra app, `app.lectio.trainer.debug`, depurable y más lenta en Compose (doc. 09 G550, y «Instalación en el móvil», al final de §8). En resumen:

1. Modo desarrollador → **Perfilar renderizado GPU** activado.
2. Bloque de calibración (Ajustes → Diagnóstico → Verificación de timing, o `lectio://calibration`): 200 palabras a 400 WPM en modo constante, sin ORP y con el tema oscuro, con una marca de alto contraste en la esquina que alterna blanco y negro en cada cambio de ítem. No deja sesión. Por `adb` se lanza con `--activity-clear-task`: sin él, Navigation reabre la actividad y el tirón salta una palabra (G24, fase 1).
3. Grabar la pantalla con otro móvil a 240 fps (cámara lenta) y contar los fotogramas entre cambios.
4. Comparar con el registro interno de `TimingRecorder`, que el bloque deja en logcat con la etiqueta `LectioTiming`: por ítem, el instante nominal, el real y su diferencia (`nominalOnsetNanos`, `actualOnsetNanos`, `onsetErrorNanos`), desde el inicio del segmento; en la cabecera, `interactions` y `pauses`, que tienen que ser 0, y desde la fase 6 tres campos más —`measuredFrameNanos`, `intervals` y `framePeriodValid`— con el periodo de fotograma **medido** durante el bloque y su veredicto contra el declarado: sin cámara no se mide la latencia hasta la pantalla, pero sí si el refresco declarado es el real, y si no lo es, `frameNanos` miente y con él todos los milisegundos del informe (doc. 02 §2.3). `timing_check.py` **los lee desde la auditoría del 02-10-2026**: enseña el periodo medido frente al declarado con su desviación y cuántos intervalos lo midieron, dice «no se midió» cuando llega -1 y saca un AVISO con `framePeriodValid=false`, **sin cambiar el veredicto** de los criterios del punto 5, que son los de los instantes. Los tres campos son opcionales: un registro anterior a la fase 6 se analiza igual. Con una pausa, aunque sea la del panel o un diálogo, la grabación cuenta un tiempo que el registro no cuenta y ya no se pueden comparar (G24, G25).
5. Criterio: error medio < 1 fotograma, jitter p95 < 1,5 fotogramas, ambos **sobre instantes absolutos** desde el inicio del segmento (doc. 02 §2.3; con la velocidad sin tocar, el bloque tiene un solo segmento, G1), no sobre duraciones sueltas, que esconden la deriva acumulada.
6. Repetir con la pantalla a 60, 90 y 120 Hz si el dispositivo lo permite, y con el ahorro de batería activado — **el ahorro de batería limita la tasa de refresco y arruina la medición**; si está activo, la app avisa antes de empezar a leer y la sesión lo guarda en `powerSaveActive` (G5).

Sin este procedimiento, cualquier afirmación sobre "leí a 600 WPM" es un acto de fe.

**En la fase 1, sin cámara.** Por decisión del usuario (19-09-2026), la verificación de la fase 1 fue solo la **interna**: el registro de `TimingRecorder` del bloque de calibración en su móvil, sin la grabación del paso 3 ni la comparación del paso 4. El registro dice en qué fotograma del reloj de Compose apareció cada ítem, no cuándo lo enseñó la pantalla. Sin la cámara no se mide la latencia entre el reloj de fotogramas y la pantalla: una latencia constante no importa, pero una variable (composición, modo de pantalla, un fotograma que el sistema tira) no la ve el registro, y si existe, el registro interno pasa aunque la presentación no. `timing_check.py video` y `compare` quedan para quien haga la verificación externa más adelante, que sigue siendo la única que cierra esa duda en cada dispositivo.

---

## 8. Plan por fases

Cada fase termina con algo utilizable. Las estimaciones suponen trabajo a tiempo parcial y son orientativas.

### Fase 0 — Esqueleto (1 semana)
Proyecto Gradle multimódulo, convention plugins, catálogo de versiones, CI, tema base, navegación vacía, `:core:model`.
**Entregable:** compila, pasa el CI, arranca.
**Estado:** cerrada el 18-09-2026 y fusionada en `main`.

### Fase 1 — MVP de lectura ★ (2–3 semanas)
Pegar texto · tokenizador español con sílabas · `PresentationScheduler` con `withFrameNanos` · RSVP constante y natural · ORP con las 5 estrategias y anclaje medido · controles completos (gestos + teclado) · progreso · guardado local de la sesión · panel de control.
**Entregable:** se puede entrenar de verdad. Cubre 9 de los 15 puntos del MVP del encargo.
**Criterio de aceptación:** `TimingProperties` en verde y verificación en dispositivo real superada.
**Estado:** cerrada el 19-09-2026, en la rama `fase-1-lector`. El criterio se dio por cumplido así: `TimingProperties` en verde en el CI y probada con mutación (§6.2); verificación **interna** en el móvil real del usuario, con el registro de `TimingRecorder` del bloque de calibración y sin grabación a cámara lenta (§7). La hoja de resultados de `docs/timing-verification.md` tiene la fila de ese móvil sin cifras, porque no se registraron, y la pasada del emulador, que no vale para experimentos: la próxima verificación en un dispositivo real debería dejar sus cifras. Además de la lista de arriba, la fase dejó la pantalla de inicio con retomar la sesión (doc. 10 §103d), los ajustes, el bloque de calibración, las fuentes Atkinson Hyperlegible Next y Mono empaquetadas (doc. 10 §109a y §110b), la lista de frecuencias del español para las palabras raras (P7: FrequencyWords 2018, doc. 04 §5.2), las muestras de timing en su propia base, `timing.db`, fuera del respaldo en la nube (doc. 03 §5.1), y la interfaz `GazeSource` que pide §5.1. Sus sesiones se guardan con `plannedBy = FREE` y sin nivel, y no cuentan para niveles ni series (doc. 10 §168). Lo que quedó sin hacer **ya está**: la poda de las muestras de timing a los 6 meses (doc. 10 §29b) la llama `LectioApplication` al arrancar desde la fase 2, y abrir el panel al pausar (doc. 10 §107d) lo hizo la fase 4. Y una cosa que esta fase dejó mal y no se vio hasta la auditoría del 02-10-2026: la ventana de 30 minutos de doc. 10 §103 se miraba **solo al entrar por el inicio**, así que una pantalla restaurada tras matar el proceso retomaba su sesión sin mirar el reloj (ver la auditoría, al final de esta sección). Las decisiones que la fase tomó sobre la marcha (G1–G25) están en doc. 09 §8.

### Fase 2 — Ingesta (2 semanas)
PDF con PdfBox + cadena de limpiadores · TXT/Markdown · pantalla de revisión · biblioteca · selección de páginas y capítulos · métrica de calidad de extracción.
**Entregable:** entrenar con los propios libros. **MVP del encargo completo salvo comprensión.**
**Criterio de aceptación:** los fixtures de doc. 05 §7 (sin EPUB) contra su `.expected.txt`, un PDF del usuario importado, revisado y leído por trozos en su móvil, y el CI entero en verde.
**Estado:** en cierre el 20-09-2026, en la rama `fase-2-ingesta`, que sale de `main` con la fase 1 fusionada. De los tres criterios, los fixtures y el CI están comprobados; la lectura del PDF propio en el móvil del usuario es la que queda, y es la que puede mandar a recalibrar la métrica de calidad y el troceo, porque todo lo demás se ha medido con prosa generada.

Qué dejó la fase 2:

- **Cuatro módulos nuevos**: `:engine:ingest` (el modelo intermedio, los nueve limpiadores, la composición, el troceo y la calidad, Kotlin puro), `:data:ingest-pdf` (PdfBox tras el puerto de `:domain`), `:data:ingest-text` (TXT, Markdown y texto compartido) y `:feature:library`. Con ellos, 30 módulos (doc. 02 §3).
- **La cadena de ingesta entera** de doc. 05: extracción con coordenadas, los nueve limpiadores con su orden corregido (§1.3), la composición reversible, el troceo por programación dinámica (§5.2) y la métrica de calidad (§7), toda ella detrás de puertos y sin Android en el motor.
- **Las pantallas**: importar un fichero con su revisión, la biblioteca, la ficha de cada texto, el inicio rehecho (doc. 07 §8), el lector leyendo trozos (doc. 05 §5.3) y la sección Entrenamiento de Ajustes (doc. 07 §9). Compartir con Lectio desde otra app (doc. 02 §4).
- **La base de datos v2 y v3** (doc. 03 §4): `text_segment` con capítulos y trozos, el borrado lógico, la procedencia de la importación y `charCount` por segmento, cada salto con su migración y su test.
- **H6 cerrado**: `SpanishSyllables.isPlausible` valida ataques, núcleos y codas sílaba a sílaba (doc. 04 §1.1), y la lista de frecuencias pasa a las 50.000 formas para poder preguntar si una palabra existe sin cambiar qué palabras son raras (doc. 04 §5.2).
- **Sin OCR y sin EPUB**, a propósito: el PDF escaneado se detecta y se dice (doc. 05 §2.1); el EPUB es de la fase 9.

Qué queda abierto al cerrarla, por orden de urgencia:

1. **El editor de la revisión con un libro entero** (doc. 05 §4): el campo maqueta todo el texto y con 300 páginas la pantalla se queda colgada al abrirlo. Hay que decidir si el editor trabaja por capítulo o por trozo, o si se pone un tope, y medirlo con el PDF real del criterio de aceptación. *Decidido en la auditoría del 02-10-2026, en su forma mínima: un tope de 60.000 caracteres (🟦, doc. 01 §2.17). Por encima el editor no abre y el botón sale desactivado diciendo por qué; el texto se importa igual o se recorta eligiendo menos páginas. Medirlo con un PDF real sigue pendiente.*
2. **Con qué fórmula se midió la dificultad congelada de cada sesión** (doc. 03 §2.3): decisión, no arreglo, y hay que tomarla antes de tocar la fórmula.
3. **Recalibrar la calidad de la extracción y sus umbrales** con los fixtures y con PDF reales antes de usar `extractionQualityLow` para excluir sesiones (doc. 05 §7).
4. **La heurística de género** no se ha comparado con ningún género corregido a mano todavía; `genreSuggested` guarda desde ahora lo que hace falta para hacerlo (doc. 03 §2.1).
5. **El salto entre dos páginas que no son seguidas** (doc. 05 §3.4 y §5.1): el flujo del cuerpo encadena las líneas sin mirar el número de página, así que con un rango con huecos («12-18, 25») la última palabra cortada de la 18 se une con la primera de la 25, y el salto de párrafo se decide como si fueran seguidas. La especificación prometía lo contrario desde antes de escribir el código; lo que falta es que el flujo lo sepa, en un solo sitio para §3.4 y §3.5.
6. **El compuesto cortado por una sílaba solo se recorta por la izquierda** (doc. 05 §3.4): `franco-ale-` / `mán` sale bien y `teó-` / `rico-práctico` deja «teó-rico-práctico», porque la unión se juzga con la segunda parte entera y ninguna regla reconoce una cadena con guion. Es raro y no rompe nada más que esa palabra. *Arreglado en la auditoría del 02-10-2026: la unión se juzga también partiendo la segunda mitad, así que «teó-» / «rico-práctico» da «teórico-práctico». Con él, el otro límite abierto de la ingesta: el guion blando ya no se cuela en el texto final con el limpiador de uniones apagado, porque `DocumentComposer.tidy` lo escribe como «-» cuando acaba una línea y lo quita en los demás sitios. De los tres que esa deuda juntaba, el tercero —enseñar la bibliografía apartada en su hoja— estaba hecho desde el 20-09-2026 y lo desfasado era el documento (doc. 05 §6).*
7. De la fase 1 siguen pendientes la poda de las muestras de timing (doc. 10 §29b), la ventana de 30 minutos para retomar, que cuenta desde el comienzo de la sesión y no desde la última lectura (§103d), y abrir el panel al pausar (§107d). *La poda la cerró la fase 2 y §107d la fase 4.*
8. La búsqueda en el texto completo, que espera a tener más de treinta textos (doc. 05 §6), y `MIN_STEM = 3` en los sufijos de abstracción, que deja fuera «acción» y «nación» (doc. 04 §5.2).

Las decisiones que la fase tomó sobre la marcha están en doc. 09 §9.

### Fase 3 — Comprensión ★ (2–3 semanas)
Corpus curado inicial (12 textos × 2 variantes × 6 preguntas = 144 ítems) · generador heurístico local con sus 6 tipos · puerta de calidad · pantalla de test · puntuación con corrección por azar · velocidad efectiva · resumen de sesión · estadísticas básicas.
**Entregable:** **MVP del encargo completo.** A partir de aquí ya se mide, no solo se lee.
**Nota:** el corpus es el trabajo dominante de esta fase. Conviene empezarlo durante la fase 2.
**Criterio de aceptación:** los 168 ítems revisados por el usuario contra los tres filtros de doc. 06 §2.3, una sesión medida de principio a fin en el móvil, el resumen con los tres números de doc. 10 §123 y el CI entero en verde.
**Estado (20-09-2026):** la máquina está entera y el corpus, escrito pero **sin firmar**. Hecho: el esquema del corpus y su validador de veintiuna reglas (A1–A2), los doce textos con cero errores (A3–A4), `lectio.db` v4 con las tres tablas de la comprensión y v5 con la reserva de texto, `:engine:metrics` con las dos escalas y las tres fórmulas, `:qgen:api` con la puerta de calidad, `:qgen:local` con los seis tipos de §3.1, `:qgen:curated` con la regla de la calidad A, el `QuestionResolver` con la regla de oro, `:data:corpus` cargando el corpus del APK, `:feature:comprehension` con el cuestionario y la corrección, el modo 1, `:feature:stats` y las tres palancas de Ajustes.
Fusionada en `main` con el PR #6 el 20-09-2026. Falta **A5**, la revisión humana de los 168 ítems, que es lo único que los sube a calidad A. Mientras tanto viajan como **B**: se puede entrenar con ellos y **no** se puede hacer una línea base, porque la regla de oro no la admite. Lo que eso arrastra está en doc. 09 §10.

### Fase 4 — Grupos y fijaciones (2 semanas)
Agrupación por programación dinámica · modo grupos · modo fijaciones guiadas · 2 y 3 fijaciones por línea · niveles de guía · lectura convencional cronometrada.
**Estado:** **cerrada el 21-09-2026 y fusionada en `main` con el PR #10**; la rama `fase-4-grupos` se conserva. Salió de la rama de la fase 3 antes de que se fusionara, y llevaba ya `main` con ella (PR #6) y las subidas de Dependabot. No estaba en el camino corto de la v1 (doc. 10 §166d) y se hizo porque la pidió el usuario. Hecho: `:engine:chunking` con el `Chunker` por programación dinámica en píxeles y el `LineZoner`; el modo 4, con los grupos en la misma línea temporal que el RSVP, así que el modo 4 y el 2 duran lo mismo al mismo WPM cuando el tiempo da para los grupos; el modo 5, con las zonas como grupos sobre la página del modo 1; de 1 a 3 fijaciones por renglón y los cuatro niveles de guía; y el modo 1 entero —páginas, marcas de relectura y el marcapasos como modo aparte—, que mide el tiempo de quien lee sin el segundo plano. Además, las estadísticas por modo y dos pendientes de la fase 1 (doc. 10 §39d y §107d). Tres revisiones adversariales, y el CI entero en verde con 137 suites y 1.201 tests.
Falta **probarlo en el móvil**: nada de la fase se ha visto fuera de los tests y de las capturas de Robolectric. Lo que queda abierto, y las 34 decisiones tomadas sobre la marcha (G62–G95), están en doc. 09 §11. La auditoría de datos del cierre añadió las tres últimas: la letra del lector ya no sigue la escala del sistema (G94), el bloque del modo 1 guarda su segmento y sus muestras, y el reparto del tiempo de los grupos se recalcula en vez de guardarse (G93).

### Fase 5 — Adaptativo y niveles (2–3 semanas)
Escalera micro · ajuste psicométrico meso · detección de meseta y sondeos · modulación por fatiga · 9 niveles con desbloqueo · pantalla de fatiga · perfil de usuario · `tools/simulator` con sus criterios de aceptación.
**Entregable:** entrenador completo. **Fin de la v1 propuesta.**
**Estado:** cerrada el 23-09-2026 en la rama `fase-5-adaptativo`, que sale de `main` con la fase 4 fusionada (PR #10), y **fusionada en `main` con el PR #11 el 24-09-2026** (merge `a185b03`); la rama se conserva. Hecho, en tres oleadas de agentes con revisión adversarial y el CI entero en verde tras cada integración: `:engine:adaptive` —la escalera, la curva psicométrica con su prior y su ±, las reglas, la fatiga, la meseta y el sondeo, los nueve niveles como datos y el controlador que explica cada ajuste—; `lectio.db` v6, con `session.role` y cinco tablas (`fatigue_report`, `adaptive_state`, `adaptive_update`, `level_progress` y `user_profile`); en `:domain`, el cierre idempotente y transaccional de cada sesión, el barrido de pendientes, `SuggestedStart` y `PlanProgramSession`; las pantallas de fatiga y de resumen con «Qué cambia», `:feature:profile` con «Entrenar», y `:tools:simulator` con los criterios de doc. 04 §6.5 como tests del CI.
**El criterio no se cumple entero, y es una decisión:** los criterios del adaptativo se cumplen en tres pares de nueve, y el usuario decidió el 23-09-2026 que el algoritmo entre igualmente, con lo que no se cumple escrito en doc. 04 §6.5 y su causa (doc. 10 §159). La sesión del programa **era** un solo bloque en el modo 5 (histórico): la de varios bloques de doc. 07 §7.1 pasó a la fase 6, el mismo día, y allí esa sesión de un bloque desapareció. Falta probarla en el móvil. Las decisiones que tomó el código (G96–G140), en doc. 09 §12.

### Fase 6 — Ejercicios (2 semanas)
Campo visual con escalera · lectura en columnas · los 6 ejercicios de procesamiento · calentamiento visual · sesiones completas de 27 min y cortas de 8 min.
**Arrastraba:** de la fase 5, la sesión de varios bloques —pasos con su texto y su configuración, el par con y sin ORP del resumen y la palanca de grupos de los niveles 2 y 4 (doc. 09 G133)—; de la fase 3, los dos ejercicios de la línea base (doc. 10 §84d). Hecho todo, con una salvedad: **G133 se cierra solo por fuera**, porque el paso de grupos no lleva preguntas y el criterio de los niveles 2 y 4 sigue midiéndose en el modo 5 (doc. 07 §6, doc. 09 §13).
**Criterio de aceptación** (fijado al abrirla, el 23-09-2026): cada ejercicio converge a su umbral con un observador simulado y es reproducible por semilla; ningún estímulo que se desvía un fotograma pasa sin quedar marcado; una sesión completa y una corta de principio a fin en el emulador, y retomadas tras matar el proceso a mitad; el par con y sin ORP en el resumen; la migración v6 → v7 con su test y el CI entero en verde. Y del usuario, una sesión completa en su móvil.
Las decisiones de la apertura, en la cabecera de doc. 10.

**Estado:** **cerrada el 24-09-2026** en la rama `fase-6-ejercicios`, que salió de `fase-5-adaptativo` antes de su fusión y a la que se trajo `main` con la fase 5 ya dentro (PR #11). Hecho, en cinco oleadas de agentes con revisión adversarial de tres lentes por tarea y el CI entero en verde tras cada integración: **`:engine:drills`** (el ensayo en fotogramas con su comprobación exacta, la escalera al 80 % con su umbral censurado, los ocho generadores con semilla, la geometría del campo visual, los niveles y el calentamiento); **`lectio.db` v7** con `session_step`, el espejo del paso 0 de las sesiones de un texto, `drill_result` y `drill_trial`; en **`:domain`**, `PlanTrainingSession`, `PlanBaselineSession`, `StartTrainingSession`, `NextStep`, `FinishTrainingSession`, la lectura y las preguntas de un paso, y el adaptativo y los niveles **por pasos**; y las pantallas: `:feature:drills` (módulo **40**, los ocho ejercicios y el calentamiento), el lector y el modo 1 leyendo un paso, el texto continuo en dos columnas, el cuestionario sobre un paso, el **anfitrión** `TrainingSession` con la navegación entera, el resumen y la fatiga por pasos, las estadísticas por pasos con su apartado de ejercicios, «Entrenar», Ajustes, el inicio, la ficha del texto y la tarjeta de la **línea base** en el perfil. Un módulo nuevo: **40** en total. Las decisiones que tomó el código (G153–G220), en doc. 09 §13; las conjeturas 🟦, en doc. 01 §2.13.

**El criterio de aceptación, punto por punto** (comprobado el 24-09-2026):

| Criterio | Veredicto |
|---|---|
| Cada ejercicio converge a su umbral con un observador simulado y es reproducible por semilla | **Cumplido.** `ConvergenceTest`: las ocho escaleras dejan la tasa real a menos de 0,02 del 0,80 en 2.000 ensayos, y en 100 pasadas el 90 % da un umbral a menos de un ancho de la zona de transición del verdadero. Reproducible: cada ensayo sortea con una semilla derivada de la de la pasada y su índice, con `SplitMix64Random` y `SeededDraws` sobre `nextBits` (no sobre los helpers de la biblioteca estándar, que pueden cambiar entre versiones de Kotlin), y hay un vector fijo en los tests. **Es convergencia en simulación, no una medida**: los números son conjeturas (doc. 01 §2.13). |
| Ningún estímulo que se desvía un fotograma pasa sin quedar marcado | **Cumplido.** `TrialRun.evaluate()` compara cada estímulo por su ítem, en fotogramas **y** en tiempo con 1,25 ms de tolerancia, y en una serie compara cada estímulo y no la suma; un ensayo marcado no mueve la escalera y se repite con otro estímulo. Tests de propiedad con pérdidas de fotogramas al azar contra una verdad calculada aparte. Lo que esto **no** cubre, y el código no finge lo contrario: que el compositor pierda su plazo después de que la app entregó el fotograma (doc. 02 §2.3). |
| Una sesión completa y una corta de principio a fin en el emulador, y retomadas tras matar el proceso a mitad | **Cumplido, y solo después de arreglar un defecto bloqueante.** Emulador Pixel 7, API 36, APK de depuración, la app en español. Se recorrieron enteras la completa (once pasos), la corta (cuatro) y la línea base (seis), más un ejercicio suelto y la lectura en columnas; se retomó tras `force-stop` en una lectura, en unas preguntas y en un ejercicio, y las tres se comportaron como prometen (la lectura reempieza su trozo, las preguntas son las mismas, el ejercicio empieza de nuevo); cero excepciones de la app en el logcat. **Tal como estaba la rama, el criterio fallaba al primer toque**: el puente de navegación de la oleada 3 seguía ahí y «Empezar» no llevaba a ninguna parte (doc. 09 §13). Se borró, y con él la prueba pasa. |
| El par con y sin ORP en el resumen | **Cumplido.** El resumen de una completa enseña «RSVP sin ORP 2 de 3 · con ORP 3 de 3 · los dos a 350 WPM», en recuentos y no en porcentajes (doc. 07 §7.4), con el aviso de que tres preguntas no permiten comparar. **Con una salvedad que cambia lo que el par sirve**: hoy el par lee siempre un texto propio con preguntas generadas, así que **no cuenta para el experimento C**, y el resumen lo dice (doc. 06 §2.5). |
| La migración v6 → v7 con su test | **Cumplido.** `MIGRATION_6_7` con fixtures de fragmento, tramo, evento y respuesta, y el paso 0 de cada sesión comprobado campo a campo contra la suya, incluida una sesión cerrada e incompleta. **No se ha ejecutado en un dispositivo ni con datos reales**: el test corre con el SQLite de Robolectric, más nuevo que el 3.18 de la API 26; la migración no usa nada posterior al 3.18 (sin `UPDATE … FROM`), pero eso es una lectura del código y no una prueba. |
| El CI entero en verde | **Cumplido.** `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`: **269 suites y 2.373 tests**, 0 fallos (la fase empezó con 177 y 1.569). El manifiesto fusionado sigue sin declarar `INTERNET` (regla 7, comprobado a mano). |
| **Y del usuario, una sesión completa en su móvil** | **No cumplido.** La fase se ha recorrido en el **emulador**, no en un dispositivo real, y este criterio es del usuario. Lo que el emulador no puede decir: si el timing de una exposición breve se sostiene en su pantalla, si 20 sp es el tamaño adecuado para los estímulos, si la distancia a mano da grados creíbles y si la letra y los márgenes se leen bien. La verificación de timing de §7 **no tiene ninguna fila nueva**: ningún dispositivo de la fase 6 se ha medido. |

**Lo que queda abierto** está en doc. 09 §13: A5 —sin ella la línea base no puede medir nada—, el experimento C sin fuente de datos, G133 cerrado solo por fuera, los números 🟦 sin calibrar y que nada recorre la app componiendo pantallas.

### Fase 7 — Retención y dashboard (2 semanas)
Pruebas diferidas con WorkManager · variantes paralelas · dashboard completo, dibujado con un `Canvas` de Compose y **sin Vico** (26-09-2026: de las cinco capas que pide doc. 07 §8.1, Vico 3 trae hecha una; la biblioteca se queda en el catálogo sin usar) · gráfico WPM×comprensión con curva ajustada · exportación CSV/JSON/paquete de investigación.
**Entregable:** el proyecto deja de medir solo el momento de leer y empieza a medir lo que queda después; y los datos salen de la app en un formato que se puede analizar fuera.
**Criterio de aceptación** (esta fase no lo traía, a diferencia de las fases 1, 2 y 3; se le pone al abrirla): una sonda de 24 h **programada, disparada y respondida** en el móvil del usuario; el paquete de investigación abierto en R o Python con su diccionario de variables, y un `lectio-full.json` restaurado sin perder nada; el gráfico de doc. 07 §8.1 dibujado sobre sesiones reales, con la curva de la fase 5; y el CI entero en verde.
**Estado:** abierta el 24-09-2026 en la rama `fase-7-retencion`, que salió de `fase-5-adaptativo` —la fase 5 estaba cerrada y en revisión con el PR #11— y no de `main`, como la fase 4 salió de la 3; **cerrada el 26-09-2026 y fusionada en `main` con el PR #14** (merge `f28ab93b`), que es la base de la que salió la fase 8.

**El criterio de aceptación, punto por punto** (26-09-2026, con los grupos 1, 2 y 3 cerrados):

| Punto | Veredicto |
|---|---|
| Una sonda de 24 h **programada, disparada y respondida** en tu móvil | **Cumplido por dentro; falta lo tuyo.** La cadena entera existe y se recorre en los tests: al cerrar una lectura se anotan sus dos citas (G324), `WorkManagerRetentionScheduler` las encola con un trabajo único por sonda, `RetentionProbeWorker` despierta y avisa —el primer aviso del proyecto, con su canal y su permiso—, el toque abre la pantalla de responder por enlace profundo, y responderla cierra la sonda con su comprensión bruta. Apagar el interruptor cancela lo encolado y el arranque respeta el estado. **Lo que ningún test sustituye**: que en tu móvil el aviso llegue a la hora que pusiste y que la sonda esté ahí al día siguiente |
| El paquete de investigación **abierto en R o Python** con su diccionario | **Cumplido por dentro; falta lo tuyo.** Ya tiene botón: Ajustes → Datos exporta el paquete, el volcado y las sesiones en CSV, y cada uno dice para qué es y en qué se diferencia del de al lado. **Nadie lo ha abierto todavía en R ni en Python**, que es el punto |
| Un `lectio-full.json` **restaurado** sin perder nada | **Cumplido por dentro; falta lo tuyo.** Botón de restaurar, con las tres negativas de `BackupRefusal` dichas cada una a su manera y el informe de qué entró, qué ya estaba y qué se dejó fuera con su motivo. Y desde esta fase el volcado lleva la **marca de discontinuidad** (G320): restaurar en un tercer móvil ya no pierde el salto anterior. **Ningún fichero real se ha restaurado** |
| El gráfico de doc. 07 §8.1 sobre sesiones reales, con la curva de la fase 5 | **Cumplido por dentro; falta lo tuyo.** El gráfico existe, con selector de bucket, curva reajustada, banda del 95 %, la línea de objetivo **en la escala corregida** con los dos números (G329) y la sostenible con su ±; y dice dónde deja de ser sus datos (G330). **Sobre sesiones reales, no**: las capturas se dibujan con fixtures |
| El CI entero en verde | **Cumplido.** `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`: **311 suites y 2.866 tests**, 0 fallos (la fase empezó con 269 y 2.373). La regla 7 comprobada a mano sobre el manifiesto fusionado: no hay `INTERNET` (G323) |

De los cinco puntos, **uno cumplido y cuatro cumplidos por dentro**: lo que falta de los cuatro es lo
mismo, **que los uses tú**, y es lo que ningún test puede sustituir. La fase deja de estar bloqueada por
el entorno —la máquina de siempre compila, regraba capturas y llega a `dl.google.com`— y pasa a estarlo
por lo único que no se puede delegar.

**El barrido de honestidad** (`docs/00` §4) no encuentra ningún incumplimiento en las **1.284 claves por
idioma** de los once módulos, y `ForbiddenClaimsTest` pasa con su lista de excepciones vacía. Sí encontró
seis afirmaciones que fallan por P1, todas arregladas (G332, G333): la peor decía que una sonda tiene
tres o cuatro preguntas cuando pide seis, y justificaba no dar un porcentaje con que «diría más de lo que
miden» —que con seis ítems es falso—. Es el error simétrico de G315 en su forma más difícil de ver: no
exagera, se queda corta, y suena prudente.

**Qué queda para cerrarla** (25-09-2026), cruzando lo que esta sección, `docs/03` §5, `docs/06` §7 y
`docs/07` §8–§9 especifican contra lo que hay escrito. El orden lo manda una sola cosa: cualquier
cambio de pantalla deja `verifyRoborazziDebug` en rojo hasta que alguien regrabe las capturas, así que
todo lo que no es interfaz se escribe antes y las pantallas se hacen de una sentada.

**1. El desbloqueo — hecho el 25-09-2026**, en la máquina de siempre (Windows, con SDK y con
red). Era el cuello de botella de casi todo lo demás:

- ✅ **El `8.json` de `LectioDatabase`, comprometido.** No faltaba por `.gitignore`: faltaba
  porque el contenedor de la fase nunca compiló. Generado con `:core:database:kspDebugKotlin`
  (v8, 18 tablas, `identityHash` `a1755d46…`). La misma pasada reescribió `6.json` y `7.json`
  **byte a byte idénticos** —solo cambió su fecha—, que es la comprobación de que el
  esquema se genera igual aquí que en el CI. **La v9 ya se puede abrir** (G296).
- ✅ **Al catálogo, cinco versiones y no cuatro.** `androidx.work:work-runtime-ktx` y
  `work-testing` 2.12.0, `androidx.hilt:hilt-work` **y `hilt-compiler`** 1.4.0, y
  `com.patrykandpatrick.vico:compose-m3` 3.3.1. La quinta se descubrió al leer la
  documentación: `@HiltWorker` necesita **dos** procesadores, el de Dagger y el de AndroidX
  encima suyo, y sin el segundo el fallo no sale al compilar sino al inyectar (G295).
  Comprobado que las cinco **resuelven** con los repositorios y el Gradle del proyecto, no solo
  que existan; de Vico, además, que publica variante de Android (`compose-m3-android`). Y Vico
  estrena grupo en Dependabot, porque su grupo Maven no empieza por `androidx` y no caía en
  ninguno.
- ✅ **El trabajador de WorkManager vive en `:data:sessions`**, sin módulo nuevo: sigue en 41.
  Ya tiene `Context`, Hilt y el proveedor de `RoomRetentionRepository`, y el trabajador no
  decide nada —eso es `ScheduleRetention`, en `:domain`— sino que despierta y llama, así
  que un `:data:retention` propio lo habría separado del repositorio al que llama en cada
  disparo. Escrito en `docs/02` §3 (G294).

**2. Kotlin puro, que no necesita compilar — HECHO** (25-09 y 26-09-2026), en cuatro oleadas de
agentes con revisión adversarial y el CI entero en verde al integrar: **294 suites y 2.688 tests**, 0
fallos (el grupo empezó con 269 y 2.373). Las decisiones, **G297–G319** en `docs/09` §14.

- ✅ **El caso de uso que abre y cierra una sonda** (`OpenRetentionProbe` / `AnswerRetentionProbe`).
  La sonda **resuelve su propio conjunto**: `retention_probe.questionSetId` es el que gastó la
  inmediata, y servirlo preguntaría a las 24 h lo que el lector ya respondió (§97b). Cuatro cuidados de
  medida, con su test cada uno (G311).
- ✅ **El umbral de la ventana de gracia y la mitad «d» de §96**: `RetentionWindows` en
  `:engine:metrics`, el 25 % 🟦, y `elapsedProbes` con el filtro de tiempo dentro de la consulta
  (G297, G298, G302).
- ✅ **Los ajustes de las sondas en `UserSettings`**, cuatro y no dos, con el arreglo del P1 de Ajustes
  (G304, G305).
- ✅ **`ExportStateStore` y la copia diaria**, a `Documents/Lectio/lectio-full-AAAA-MM-DD.json` vía
  MediaStore; en la API 26–28 **no escribe y lo dice** (G307, G312). El disparo periódico es del grupo 3.
- ✅ **Los agregados del dashboard**, gráfico y tarjetas, con la curva **reajustada** desde
  `observedUpdatesOf` y el recuento de lo que cada uno deja fuera (G308, G314, G318).
- ✅ **Las contradicciones documentales**, que eran **seis** y no las dos contadas (G309).

**Lo que costó, y es dato para el grupo 3.** Las lentes adversariales encontraron **treinta** defectos
de medida —afirmaciones falsas, denominadores que faltan, ceros donde hay un «no se sabe»— que ningún
compilador habría visto; y en dos vueltas las tres lentes dijeron «probablemente compila» y no
compilaba. **Ninguna de las dos comprobaciones cubre a la otra** (G319). El defecto más caro fue el
**simétrico**: al arreglar «no digas que puedes medir lo que no mides» se introdujo «dice que no puede
medir una ventana que sí puede», que suena prudente y es igual de falso (G315).

**Lo que queda abierto de la tarjeta de retención**, y fue al grupo 3 a propósito: cuando se escribió,
esa tarjeta **no tenía ni un dato** —nada creaba sondas hasta que existiera el trabajador— ni pantalla
que la consumiera. El grupo 3 trajo las dos, pero lo que sigue sin haber son **sondas de verdad**, así
que su semántica fina no se puede contrastar contra nada. Tres iteraciones seguidas sobre ella
introdujeron cada una algo nuevo, que es lo que pasa al afinar a ciegas. Lo que los refutadores dejaron
señalado, para comprobarlo **con sondas de verdad delante**:

- Una sonda respondida **antes** de su cita pierde su punto: `elapsedProbes` solo devuelve citas
  vencidas, y el cruce de los puntos con el censo la descarta sin contarla en ninguna casilla.
- Sin hora de aviso —el valor de fábrica— **ninguna sonda llega a `Skipped`**: una respondida es
  `Answered` y una sin responder es `NeverNotified`, así que el censo de omisiones del lector está
  vacío por construcción mientras nadie avise.
- En una base que venga de la **v6**, `MIGRATION_6_7` no rellena `answer.answeredAt`, así que toda
  respuesta anterior cae en «retraso desconocido» y la ventana inmediata puede decir «aún no hay nada
  medido» teniendo datos.
- `CensusReach.Capped` se calcula una vez sobre todas las citas y vale igual para las dos ventanas
  diferidas; y `NeverAsked` no tiene campo de alcance, así que no puede decir desde cuándo cuenta.
- Las dos filas de una ventana diferida sin sondas llevan el mismo `elapsedWithoutNotice`, y quien las
  sume contará el doble. Se dejó así a propósito: colapsarlas rompía el invariante —una ventana con
  cita lleva sus dos filas— que `docs/07` §8.2 respalda con sus cuatro ventanas y que hay probado sobre
  el enum entero.

**3. Detrás del desbloqueo — HECHO** (26-09-2026), en tres oleadas de agentes con revisión adversarial
de tres lentes y el CI entero en verde al integrar. Las decisiones, **G320–G333** en `docs/09` §14:

- ✅ **WorkManager y los avisos.** `WorkManagerRetentionScheduler` (un trabajo único por sonda),
  `RetentionProbeWorker`, `DailyExportWorker` periódico, y `LectioApplication` como
  `Configuration.Provider` con `HiltWorkerFactory`. El primer aviso del proyecto: canal, permiso e
  icono, que no había ninguno. **`markNotified` solo se escribe si el aviso salió** (G321): esa señal
  distingue «avisó y no contestó» de «nunca avisó», y falsearla corrompería la tasa de respuesta.
  Quitar el inicializador por defecto de WorkManager del manifiesto es parte del cableado y no una
  opción: sin él la fábrica de Hilt no se usa nunca y el trabajador falla **al construirse**, y eso
  compila perfectamente (G322).
  Con ello se cablean por fin `ScheduleRetention` al cierre —por los **dos** caminos (G324)— y
  `RescheduleRetention` al arrancar. **La regla 7, rehecha a mano sobre el manifiesto fusionado**: no
  hay `INTERNET`. Lo que sí hay que saber: la app pasa de cero permisos a seis, y **cuatro llegan por
  fusión desde WorkManager** sin que nadie los escriba (G323).
- ✅ **Las pantallas.** La sección 7 «Datos» de Ajustes, con exportar, restaurar, las tres negativas de
  `BackupRefusal` y el informe de la restauración; la pantalla de responder una sonda, con enlace
  profundo desde el aviso y entrada desde dentro de la app; el gráfico de §8.1 y las nueve tarjetas de
  §8.2, en `:feature:stats`, que es donde `docs/02` §3 los pone; y **la entrada a `:feature:stats`**,
  que llevaba inalcanzable desde la fase 3 (G293) y que además solo se abría terminando una sesión
  (G326). 28 capturas nuevas o regrabadas.
- ✅ **La v9**: `device_discontinuity`, su migración, su test y el `9.json` en git. Sin la covarianza,
  que nada necesita (G320).

**Lo que costó, y es dato para la fase 8.** El defecto más caro de cada oleada no fue de código sino de
**reparto**: el cable que justificaba el grupo entero —anotar las citas al cerrar una lectura— se quedó
sin dueño porque el cierre vive en `feature/`, que estaba asignado a otros para sus pantallas. Lo
encontraron las tres lentes a la vez, y al arreglarlo apareció el defecto de debajo: con el bloque a
null la sonda se escribe y **no se puede abrir nunca** (G325). Ninguna de las dos cosas la habría visto
un compilador.

**4. Del usuario**, en paralelo con todo: **A5**, que no depende de nada y bloquea la línea base y la
fase 8 —empezando por los cuatro reservados, que no admiten segunda oportunidad—; `docs/10` §168–170;
y, ya con un APK, los tres puntos del criterio que ningún test sustituye.

**Por qué las sondas se cablearon al final y no antes** —era una decisión y no un olvido, y **ya está hecho**—: mientras `RetentionScheduler` no estuvo implementado, cablear `ScheduleRetention` al cierre de una sesión habría escrito filas de sondas que **nunca se disparan**. El lector no habría recibido el aviso, la cita habría quedado pendiente para siempre y `probes.csv` se habría llenado de sondas con `notifiedAt` vacío —que es justo la señal con la que ese fichero distingue «avisó y no contestó» de «nunca avisó»—. Ensuciar la medida es peor que no tener la función. El **grupo 3** trajo el trabajador y el aviso, y con ellos el cable por los **dos** caminos de cierre (G324): hoy una lectura cerrada anota sus dos citas y `WorkManagerRetentionScheduler` las encola con un trabajo único por sonda.

Cuatro decisiones al abrirla, todas preguntadas porque ninguna tenía recomendación simple:

1. **`lectio.db` v8, no v7.** La fase 6 se construye en paralelo, no tiene rama en el remoto y su tabla `drill_result` (doc. 03 §2.5) espera la v7. Dos migraciones a la v7 darían dos `7.json` con `identityHash` distinto y una base que Room no abre. La v7 es suya; `retention_probe` es la v8. El coste: esta rama no puede cerrar su esquema hasta que la 6 esté fusionada.
2. **Los 6 ítems de la variante C van enteros a la ventana de 24 h**, y la de 10 minutos espera a la fase 6. Su bloque anfitrión —el 9 de doc. 07 §7.1— se fue allí con la sesión multibloque al cerrar la fase 5, así que no hay «otro bloque» tras el cual pedirla. Resuelve además que doc. 06 §7 se contradiga consigo mismo (su tabla dice «tras otro bloque» y su esbozo de código programa un retraso real de 10 minutos) y que el reparto 3+3 de doc. 10 §177d incumpla el suelo de cuatro ítems de doc. 09 G51, que el código ya aplica en `LocalHeuristicGenerator.MIN_SCORING_ITEMS`.
3. **«Borrar» (doc. 07 §9, punto 7) sale de la fase** hasta que alguien escriba qué borra. Es la única operación de la fase capaz de destruir los «meses de entrenamiento irreemplazables» de la regla 3, y ningún documento la describe. Exportar, importar, tasa de muestreo y diagnóstico sí entran.
4. **`predictError` se añade a `:engine:adaptive`.** La banda de confianza de §8.1 y de doc. 10 §125b no se puede dibujar: la covarianza de `PsychometricFit` es privada y lo único público es `sustainableWpmError`, que es el ± de una sola velocidad.

**La variante C no existe:** los doce textos del corpus traen A y B. En texto curado la retención diferida dice «sin medir» —que es lo que doc. 06 §7 ya preveía— y en texto propio se mide con preguntas generadas. Escribirla son 72 ítems y va detrás de A5.

**El entorno de la fase no compila**, y eso manda sobre el orden: el contenedor no trae SDK de Android y su red deniega `dl.google.com`, donde vive AGP. La verificación la hace el CI, y cualquier cambio de pantalla deja `verifyRoborazziDebug` en rojo porque las capturas no se pueden regrabar. Por eso las capas van al revés de lo planeado: primero lo que no es interfaz —la entidad y su DAO, `Purpose.RETENTION`, `predictError`, la recarga del corpus, la máquina de sondas y la exportación—, y el dashboard y las notificaciones al final, en una máquina con Gradle.

### Fase 8 — Experimentos y transferencia (2 semanas)
Preregistro · `ExperimentRunner` con contrapeso · los 5 experimentos base · las 6 pruebas de transferencia · informes.
**Entregable:** el instrumento que el proyecto se propuso construir: el que puede decir, con los datos de este lector, si esto le sirve o no.

**Requisito previo, y hoy no se cumple.** Cada experimento pide **24 textos curados de calidad A, nunca leídos y del mismo género** —12 sesiones por condición, dos brazos, un texto por sesión (§3.1 y doc. 06 §2.5)—, y cada ronda de transferencia pide **dos** textos curados y sin usar a las diez sesiones y **cuatro** a las veinte, uno por prueba (§4.1 y §4.2). Hoy el corpus son **doce textos de calidad B**: B porque **A5 sigue sin hacer** —un ítem que el usuario no ha revisado no es calidad A (doc. 06 §2.4)— y cuatro de los doce están **reservados para la línea base**, que los necesita vírgenes. Dicho sin rodeos: **esta fase construye el instrumento y lo prueba con un corpus de pruebas, y no puede ejecutar ni un experimento ni una prueba de transferencia medida** hasta que A5 esté hecha y el corpus crezca (doc. 10 §176d: se ejecutan **B y D**, y el corpus crece promoviendo a calidad A conjuntos revisados, concentrando la ampliación en divulgación y narrativa sencilla). Lo que la fase deja es la máquina, sus tablas y sus pantallas; lo que las llena no es código.

**Estado:** **abierta el 26-09-2026** en la rama `fase-8-experimentos`, que sale de `main` con la **fase 7 ya dentro** (PR #14, merge `f28ab93b`) y no de la rama de la fase anterior, como sí hicieron las fases 4, 6 y 7. **Hechas las cuatro capas**: la **A** —los datos—, la **B** —el motor y `:domain`—, la **C** —los datos que salen— y la **D** —las tres pantallas, el corte del WPM en el lector y el cableado de Hilt—. Y hecho el **cierre** (30-09-2026): escribir la sesión, que es la pieza que las cuatro capas dejaron sin dueño. Con él el instrumento se puede **usar** de punta a punta: preregistrar un experimento, empezar la plaza que toca o la ronda que vence, leer el informe y cerrarlo. Lo que sigue sin poderse hacer es **medir uno**, y ya por **un solo** motivo, que no es código: el requisito previo de arriba —hacen falta 24 trozos de calidad A y el corpus es calidad B hasta A5—. Debajo de él, dos consecuencias: ninguna fila de `transfer_test` se ha escrito todavía —la primera ronda cae a las diez sesiones de entrenamiento— y el nivel 7 no se ha superado por un camino real.

**Las decisiones de la apertura** (26-09-2026), con su origen:

1. **El experimento D compara el modo 4 contra el modo 2** (§3), no contra el 1. Resuelve la contradicción que doc. 09 §11 punto 4 dejó abierta al cerrar la fase 4: doc. 01 §2.1 definía D contra la lectura convencional y esta sección contra palabra a palabra, y preregistrar exige elegir. Gana el modo 2 porque es el que aísla la palanca —los dos presentan en el mismo sitio y con el mismo reloj, y lo único que cambia es cuántas palabras van por fijación—; contra el modo 1 cambiarían además la página, el control del ritmo y los retrocesos, y eso ya es el experimento B. La transferencia sigue siendo lo que distingue haber entrenado a leer de haber entrenado el modo grupos, y doc. 01 §2.1 se corrigió.
2. **El preregistro se bloquea al empezar** (doc. 10 §129a) **y no hay borrador**: la fila nace en «Empezar» y ni la hipótesis ni la predicción se pueden reescribir nunca. No es que se bloqueen después; es que no existe el momento en que fueran editables (doc. 09 G337).
3. **12 sesiones por condición** (§130b), **sin parada anticipada**. La **d** de ese ítem —parar cuando la diferencia supere la dispersión— habría dejado la decisión de parar en manos de lo que se está midiendo.
4. **Sin valor p** (§131b): el informe compara la diferencia con la dispersión propia entre sesiones. No hay columna de p ni de intervalo de confianza en ninguna tabla.
5. **La app no declara ganador** (§132b): pone los números y la conclusión la escribe el usuario. `conclusion` es texto libre, nulo mientras no la escriba, y **se puede reescribir**, porque es una interpretación y no una medida.
6. **No se avisa de cuál es la prueba clave** (§134c): se avisa de que es una prueba, sin decir cuál. La prueba 2 es el juez del proyecto (§4.1) y decirlo provocaría un esfuerzo extra justo en ella.
7. **Los experimentos de la v1 son B y D** (§176d). **C se retira de la v1** (26-09-2026): con el corpus del MVP no tiene fuente de datos —el par de la sesión completa lee dos trozos seguidos del mismo texto, y cada texto curado es de un solo trozo, así que el par es siempre de un texto propio con preguntas generadas y la regla de oro lo deja fuera (§3, doc. 09 §13)—, y la salida que quedaba, dos curados de la misma familia de género, está fuera del presupuesto de doc. 06 §2.5. Queda **descrito y sin poderse empezar**, igual que **E**.
8. **Un experimento vale en un solo móvil** (§14a): el preregistro congela `deviceModel`, que es lo que permite decir si todas sus sesiones se leyeron en el mismo. Mezclar dispositivos sin verificar el timing es la forma silenciosa de arruinar seis meses de datos, y la política general —marcar la discontinuidad, que existe desde la v9 (doc. 03 §5.1)— no salva un experimento hecho a medias en dos pantallas.
9. **§179c, a partir de esta fase**: queda decidido que el WPM del lector **se oculte durante los bloques de un experimento**. La recomendación de ese ítem lo decía así —**a** para la fase 1 y **c** desde la 8— y §1 da el motivo: ver la velocidad mientras se mide es una fuente de expectativa. Fuera de un experimento no cambia nada (§179a sigue valiendo). La pantalla es de la capa D: hoy no hay ningún bloque de experimento que ocultar.
10. **El WPM de los brazos con marcapasos se congela en el preregistro** (`targetWpm`). Ningún documento decía de dónde sale el «mismo WPM objetivo» que §3 pide para B y D: si lo pusiera el adaptativo, subiría a mitad del experimento y las doce sesiones de una condición no serían la misma condición.
11. **Superar la prueba del nivel 7 es**: una prueba de transferencia **número 2** —texto convencional— **medida**, con comprensión **bruta ≥ 0,80**. doc. 07 §6 pedía «1 test de transferencia superado» y **ningún documento decía qué es superarlo**. Se elige la 2 porque es la que dice si la mejora sale del formato, y el 0,80 porque es el umbral de bajada de comprensión que ya gobierna el adaptativo, en la misma escala bruta (doc. 03 §3, doc. 10 §175a): no es una cifra nueva. Superarla es lo que completa el nivel 7 y abre el 8; sin ella el 8 **no se abre y no se salta**, y el veredicto dice qué falta (doc. 07 §6).
12. **Las tolerancias de §4.2** (±0,05 de dificultad y ±10 % de longitud): si ningún texto disponible las cumple **se usa el más cercano y la fila lo dice** (`matched = false`), en vez de no hacer la prueba. Una prueba con un texto algo distinto es una comparación más débil que hay que declarar; no hacerla es perder el punto de la serie.

**Criterio de aceptación.** Esta fase tampoco lo traía, como la 7: se le pone al abrirla, en seis puntos.

1. **`ExperimentRunner` reproducible por semilla**, con el contrapeso **ABBA** de §3.1 y los textos **emparejados por dificultad dentro del género**: la misma semilla da el mismo reparto, y de cada par de dificultad uno va a cada condición.
2. **Un experimento simulado de 24 sesiones, de punta a punta con Room** y un corpus de pruebas de calidad A: la hipótesis **no se puede cambiar** después de la primera sesión, el informe **da el veredicto de la predicción** («se cumple» / «no se cumple»), y con un lector simulado **sin efecto** dice «estos datos no distinguen las dos condiciones» mientras con uno de **efecto grande** no lo dice.
3. **La ronda de transferencia** a las 10 y a las 20 sesiones, **solo con corpus de calidad A**, y la **prueba del nivel 7 superada de verdad**, con el nivel 8 abriéndose por ella y no de otra manera (decisión 11).
4. **La migración v9 → v10 con su test**, y los experimentos **en la exportación y en la restauración**, con un viaje de ida y vuelta que los recupere.
5. **En el emulador:** que «Experimentos» **se abra desde la app**, con el preregistro, el estado de «faltan textos» y la tarjeta de la prueba de transferencia. Es la lección de la fase 6 y de G293, G326: declarado no es registrado, registrado no es enlazado y enlazado no es usable.
6. **El CI entero en verde**, con `verifyRoborazziDebug`.

**Las cuatro capas**, en el orden en que se pueden escribir:

- **A — los datos, hecha.** En `:core:model`, los registros de los tres tipos y el **catálogo de los cinco experimentos como datos**, sin una sola cadena para el usuario; en `:core:database`, la **v10** con `experiment_run`, `experiment_slot` y `transfer_test` (doc. 03 §2.9), su migración, sus dos DAO y sus tests. Las tres tablas **nacen vacías y nada las escribe todavía**: la capa A no se puede usar desde la app. Las decisiones que tomó, **G334–G349** en doc. 09 §15; su única conjetura 🟦 —los 20,0 WPM efectivos de la predicción sugerida de B y C—, en doc. 01 §2.15.
- **B — el motor y `:domain`, hecha.** `ExperimentRunner` con el contrapeso ABBA y el emparejamiento por dificultad (§3.1, con `SplitMix64Random`), el preregistro como caso de uso, el informe de §3.2 —incluida la comparación de los snapshots de las sesiones del experimento, que es lo que sustituye a congelar uno (G336)—, el calendario de las pruebas de §4.1 y la regla del nivel 7. Qué quedó escrito y qué no, justo debajo de esta lista.
- **C — los datos que salen, hecha.** Las dos implementaciones de Room de los puertos de la capa B; los **tres** ficheros que doc. 03 §5 prometía y que **ya viajan** —`experiments.csv`, `slots.csv` y `transfers.csv`—, con sus cabeceras en el `schema.json` y sus variables en el diccionario; y las **tres** tablas nuevas en el volcado y en la restauración, que es lo que hace que un experimento a medias sobreviva a un cambio de móvil. Qué quedó escrito y qué no, debajo de lo de la capa B.
- **D — la pantalla, hecha.** `:feature:experiments` (módulo **42**), que es donde vive **toda** la prosa: el nombre, la hipótesis sugerida y la predicción **redactada desde la estructura** (G334). Y tres cosas que no son pantalla y estaban en la misma capa porque nadie más las podía hacer: el **corte del WPM del lector** durante un bloque de experimento (decisión 9), los **proveedores de Hilt** de los casos de uso de la capa B y la **navegación** con sus guardas. Qué quedó escrito y qué no, al final de esta sección.

**Lo que la capa B dejó escrito** (27-09-2026; las decisiones, **G350–G373** en doc. 09 §15). Son casos de uso y aritmética pura, **sin una sola implementación de Room y sin una sola pantalla**, y eso hay que leerlo literalmente: nada de esto se puede usar todavía desde la app.

- **La comparación entre dos brazos**, en `:engine:metrics`: las dos medias, la diferencia, la **dispersión propia** (§3.2, definida en esta fase), el «no distinguen» y el veredicto de la predicción con sus tres valores. Aritmética sobre números y una predicción: no conoce sesiones, ni lecturas, ni Room.
- **El reparto y el preregistro**, en `:domain`: `ExperimentRunner`, determinista y con su reparto fijado por un vector de semilla, y `PreregisterExperiment` con las **ocho negativas** de §3.1, la precondición de D prevenida y todo lo que la fila congela.
- **El calendario de las pruebas de transferencia y el plan de una ronda**, en `:domain`: qué prueba toca y cada cuánto (§4.1), con qué texto y en qué modo se lee cada una (§4.2), la equiparación con su `matched` y la ronda parcial.
- **La regla del nivel 7** como función pura de las filas, más la clase que la lee de los puertos: es la forma en que el nivel puede sustituir su `TRANSFER_TEST_PASSED = false` (doc. 07 §6).

**Y lo que la capa B no deja, dicho para que no se lea de más:**

- **Detrás de los puertos no hay nada.** `ExperimentRepository` y `TransferRepository` son interfaces de `:domain` sin implementación de Room: los casos de uso están probados contra dobles, y hasta la capa C **ninguna fila se escribe ni se lee de verdad**.
- **El informe de §3.2 no lo arma nadie.** Existe su aritmética y están escritas sus reglas —qué sesiones entran, qué exclusiones se cuentan, la divergencia de configuración, el periodo de fotograma—, pero nada recorre las plazas de un experimento para construirlo.
- **Nadie escribe la sesión de una prueba de transferencia ni la de una plaza de experimento.** `PlanTransferSession` devuelve un plan y no escribe; quien sabe empezar una sesión solo sabe hacerlo con una línea base o una del programa. Sin eso, **ninguna fila de `transfer_test` existe**, así que la prueba del nivel 7 no está superada por nada y el nivel 8 no se abre: el veredicto dice qué falta.
- **La reserva de trozos está descontada en las tres puertas, y en la app todavía no descuenta nada.** Las tres que eligen texto la consultan, cada una con su test: el plan del nivel (`PlanProgramSession`), los pasos de lectura de la sesión completa (`PlanTrainingSession.pick`, que en los niveles 1–5 elige **antes** que el del nivel) y la ronda de transferencia (`PlanTransferSession.candidates`). Las dos últimas las encontró abiertas la revisión de la capa B: descontarla solo en el plan del nivel no servía de nada. Lo que **falta** es de fuera: el puerto llega con `null` por defecto y **ningún módulo de Hilt lo pasa**, porque nadie implementa `ExperimentRepository` hasta la capa C; mientras sea así, en la app no hay reserva que descontar —y tampoco hay experimentos que reserven—. Ninguna guarda automática comprueba que se pase. *Lo cerró la capa C el 29-09-2026: los dos parámetros perdieron su valor por defecto —el compilador es ahora esa guarda— y Hilt pasa las implementaciones de Room.*
- **Sigue sin haber pantalla**, que es la capa D y donde vive toda la prosa: hoy no se puede preregistrar un experimento ni ver una ronda.

**Lo que la capa C dejó escrito** (29-09-2026; las decisiones, **G380–G401** en doc. 09 §15). Es lo primero de la fase que llega al usuario, y llega por un solo sitio: los tres ficheros del paquete y las tres claves del volcado que Ajustes → Datos escribe. Todo lo demás sigue detrás del cableado y de la pantalla.

- **Las dos implementaciones de Room de los puertos**, en `:data:sessions`, con sus tests sobre Room en memoria: `RoomExperimentRepository` y `RoomTransferRepository`. Casi todo es traducción entre entidad y registro, y lo que no lo es son cinco cosas que sus tests fijan: `preregister` devuelve **false sin escribir nada** cuando ya hay otro en curso, y un `id` repetido **no** devuelve false, falla y deja la fila original; `linkSession` **no reasigna** una plaza cumplida y lo dice a quien llama; la reserva deja fuera lo leído y lo de un experimento cerrado; cerrar dos veces **no mueve la fecha del cierre**; y `setConclusion` es la única que reescribe. La prueba de transferencia **no se traga** el choque de su índice único, al contrario que la sonda de retención: una sonda repetida es el mismo hecho escrito dos veces, y una segunda prueba en el mismo paso sería **un punto de más** en la serie de §4.3.
- **Los tres ficheros del paquete de investigación**, con sus cabeceras y su sección del `README`: `experiments.csv` con la predicción en sus cuatro columnas, `slots.csv` con el reparto y `transfers.csv` con la equiparación. **Ninguno lleva una columna de resultado**, así que la regla 2 se cumple por «ninguna de las dos» y no por «las dos», que era la otra mitad elegible; hay un test que lo vigila sobre las tres cabeceras. El `schema.json` sigue saliendo de las cabeceras de verdad y de ningún otro sitio. El detalle, en doc. 03 §5.
- **El volcado lleva las tres tablas**, en el orden en que hay que insertarlas por la clave ajena, y el lector las devuelve sin comprobar su contenido: una fila incoherente de otra versión tiene que poder entrar y contarse.
- **La restauración decide qué entra de las tres**, con las cinco decisiones de doc. 03 §5 y **dos avisos nuevos**: cuántos experimentos entran **en curso** —porque mientras haya uno abierto no se puede preregistrar otro, y la restauración no pasa por la transacción que lo garantiza— y cuántas **plazas cumplidas entran sin su sesión**, que es la decisión que no es mecánica: la plaza conserva su `sessionId` y se cuenta, porque ponerlo a null diría que su trozo está sin leer.

**Y lo que la capa C no deja**, al 29-09-2026. Las cuatro viñetas que este sitio tenía escritas —los puertos sin implementación, nadie leyendo ni escribiendo las tres tablas desde Room, el recuento de experimentos ya presentes sin rellenar y la reserva sin descontar en la app— **describían el estado de antes de la propia capa C**, porque se escribieron en paralelo con ella. Son falsas y se corrigen aquí: el error simétrico de P1 (G315) en el documento del que sale el plan de la capa siguiente. Lo que de verdad falta:
- **Sigue sin haber pantalla**, que es la capa D y donde vive toda la prosa: **no se puede preregistrar un experimento ni ver un informe**, así que las tres tablas siguen vacías en cualquier base real y lo que el paquete y el volcado exportan hoy son **cero experimentos**. Lo que la capa C cambia es que, en cuanto los haya, salen. *Lo cerró la capa D el 29-09-2026: el preregistro escribe y el informe se lee, así que un experimento ya puede existir. Lo que **sigue** vacío en una base real es por el requisito previo —hacen falta trozos de calidad A—, no por falta de pantalla.*
- **`PlanTransferSession` no lo construye nadie en la app.** El plan de una ronda existe y está probado, y ningún módulo de Hilt lo provee todavía, porque no hay pantalla que lo pida. Su puerto ya está resuelto para cuando la haya. *Lo cerró la capa D el 29-09-2026: `ExperimentsModule` lo provee, junto con el preregistro, el plan de una plaza, el reparto y `ClaimExperimentSlot`.*
- **El nivel 7 no se puede superar todavía por un camino real**: la regla lee las pruebas por su puerto, y aquel día nadie escribía una fila de `transfer_test`. El **cierre** escribe la sesión de la ronda y sus filas, así que el camino existe; lo que lo sigue impidiendo es que la primera ronda cae a las diez sesiones y que la regla de oro solo admite calidad A. El veredicto dice qué falta, que es lo correcto.
- **Y nada de esto se ha ejecutado con datos reales**: lo que hay son tests sobre Room en memoria y sobre dobles. El primer experimento de verdad sigue bloqueado por A5 y por el tamaño del corpus, que es lo que dice el requisito previo de esta sección.

**Lo que la capa D dejó escrito** (29-09-2026; las decisiones, **G406–G427** en doc. 09 §15). Es la última capa, y la que convierte tres tablas, un motor y dos repositorios en algo que se puede **usar**: preregistrar un experimento, leer su informe y cerrarlo. Cuatro tareas en tres oleadas, y solo la primera es «la pantalla».

- **Las tres pantallas**, en `:feature:experiments` —la lista, el preregistro y el experimento con su informe—, con **199 claves por idioma**, que es casi toda la prosa de la fase: hasta aquí lo único que el usuario podía leer de un experimento eran los dos avisos que la restauración añadió a Ajustes. Qué enseña cada una y qué **no** dice, en doc. 07 §8.4. Lo que las tres comparten: ninguna declara ganador, ninguna dice qué mide cada lectura de una ronda de transferencia, y ninguna enseña un WPM de resultado sin su comprensión al lado —el informe pinta las cinco filas de §3.2 **juntas y en su orden**, así que la de WPM real no se puede pintar sin la de comprensión—. La **predicción** se redacta en prosa desde su estructura con **las mismas cadenas** en el preregistro y en el informe: la frase que se lee al decidir y la que se juzga son la misma, y no dos copias que puedan separarse (G334, G309).
- **El lector durante un bloque de un experimento** (decisión 9, doc. 10 §179c): el WPM **no se ve**, y la velocidad **tampoco se cambia**. Lo segundo no lo pedía la decisión y es lo que hace que lo primero tenga sentido: en una sesión de experimento `speedLocked` es falso —el par son dos pasos y un experimento lee un trozo—, así que el panel, los gestos, los atajos y las teclas de volumen seguían moviendo un número invisible. Y la velocidad **es** la condición que congeló el preregistro (§3.1). Va por el mecanismo que ya existía (`refuses` y `SessionBinding.locks`), y el dato sale de que la sesión sea `plannedBy = EXPERIMENT`, de nada más.
- **El cableado**: `ExperimentsModule` provee el reparto, el preregistro, el plan de una plaza, `ClaimExperimentSlot` y el plan de una ronda. Y se cierra de paso un cabo que la capa B dejó abierto y que no era de pantalla: `TransferRepository` llegaba a `ObserveLevelStatus` y a `ApplySessionOutcome` con `null` por defecto y **ningún módulo lo pasaba**, así que el criterio del nivel 7 entraba siempre como no superada. Con él se escribe una guarda para la **clase de defecto entera** (`OptionalPortsTest`), que lee el fuente de `:domain` y exige que el `@Provides` pida cada puerto opcional: sobre lo compilado no se vería, porque un parámetro omitido y uno pasado dejan la misma llamada.
- **La navegación**, con `ExperimentSetup(templateId)` y `ExperimentRun(runId)` nuevos, la entrada desde el inicio y el último `PendingScreen` del grafo fuera: ya no queda ningún destino sin su módulo. El detalle, en doc. 02 §4.

**Y lo que la capa D no dejaba** —queda como registro de aquel día, 29-09-2026; lo que de esto sigue
siendo verdad lo dice el cierre, más abajo—:

- **No se escribía la sesión de una plaza de experimento ni la de una ronda de transferencia** —lo hace el cierre—, y era la pieza que faltaba para que la fase **midiera** algo. `PlanExperimentSession` y `PlanTransferSession` planifican y no escriben, y `SessionPlanKind` no tiene ningún valor que describa una sesión de experimento. Las dos pantallas lo dicen en su sitio —qué plaza toca, qué trae la ronda— y que **todavía no se puede empezar desde ahí**, en vez de ofrecer un botón que no haría nada (G305 es el mismo argumento con las sondas de retención). En consecuencia: **ninguna fila de `experiment_slot` se cumple, ninguna de `transfer_test` se escribe y el nivel 7 sigue sin poder superarse por un camino real**, que es exactamente lo que ya decía la capa C.
- **Las 23 capturas de Roborazzi están escritas y no grabadas**: ningún agente de esta fase ejecuta Gradle. Hasta que alguien pase `recordRoborazziDebug`, `verifyRoborazziDebug` no puede estar en verde.
- **Nada de la fase se ha visto en el emulador ni en un móvil**, así que el punto 5 del criterio no lo puede dar por cumplido ningún test de los que hay.
- **Y no se ha ejecutado ningún experimento de verdad**, por el requisito previo del principio de esta sección: hacen falta 24 trozos de calidad A y hoy el corpus es de calidad B.

**El cierre de la fase** (30-09-2026; las decisiones, **G432–G438** en doc. 09 §15). Es la pieza que las
cuatro capas dejaron sin dueño, y es pequeña de código: **escribir la sesión**.

- **`StartExperimentSession` y `StartTransferRound`**, en `:domain`. Escriben la sesión con el
  `SessionConfigSnapshot` que congeló el preregistro y con `experimentRunId` y `experimentArm` en la
  fila, que `SessionOpening` no llevaba: la fila es **lo que el lector mira** para ocultar el WPM y
  bloquear la velocidad (G424), así que anotarlos después habría dejado la primera lectura de cada plaza
  con los controles vivos. La de una plaza toma un **cerrojo** antes de releerla: `nextSlot`, escribir la
  sesión y `linkSession` son tres operaciones, y el índice único protege de dos filas, no de dos
  sesiones. La de una ronda escribe además una fila de `transfer_test` **por prueba**, con lo que se sabe
  antes de leer —qué prueba es, con qué texto y cómo se equiparó—; cómo salió se lee de los pasos, así
  que una fila sin respuesta no dice «midió cero», que es el defecto que la fase 7 evitó no cableando las
  sondas.
- **`SessionPlanKind` gana `EXPERIMENT` y `TRANSFER`**, al final del enum y guardadas por su nombre: sin
  columna y sin migración. Lo que sí hubo son cinco `when` exhaustivos en cuatro módulos de pantalla que
  dejan de compilar hasta nombrarlas, que es la forma de que nadie se entere tarde, y ocho cadenas nuevas
  por idioma. La fatiga se pregunta **por el modo de lo que se leyó**, como en una lectura libre: las dos
  leen en una condición concreta, y la fila de fatiga visual del informe (§3.2) depende de que se
  pregunte.
- **Las dos pantallas ofrecen «Empezar»** en vez de decir que falta la parte que lo escribe, y una plaza
  que otro toque acaba de reclamar no da un error: se dice y se recarga, porque la siguiente puede ser
  del otro brazo y el contrapeso manda.
- **Y un defecto latente que encontró un test de propiedad**, no una lectura del código: `PreferencesMapper`
  guardaba la sesión por defecto por su `ordinal + 1`, así que cualquier valor nuevo del enum daba un
  número que el proto no conoce. No estaba vivo —`coherent()` devuelve a la completa lo que «Entrenar» no
  sabe ofrecer—, pero su hermano sí: como el número es el ordinal, una clase nueva tiene que ir **al
  final**, o los ajustes ya guardados se leerían como otros.

**Lo que el cierre no cambia, y es lo que queda de la fase:** ninguna de las dos sesiones se puede
empezar todavía **desde la app**, y no por falta de código. La de una plaza pide un experimento
preregistrado, y preregistrar pide 24 trozos de calidad A; la de una ronda pide diez sesiones de
entrenamiento. Comprobado en el emulador ese mismo día: la tarjeta de la ronda dice «faltan 10 sesiones»
y los cinco experimentos dicen cuántos trozos les faltan. El requisito previo del principio de esta
sección es, ahora sí, **lo único** que separa a la fase de medir.

**El criterio de aceptación, punto por punto** (30-09-2026, con las cuatro capas y el cierre):

| Punto | Veredicto |
|---|---|
| 1. `ExperimentRunner` reproducible por semilla, con contrapeso **ABBA** y textos emparejados por dificultad dentro del género | **Cumplido.** Capa B: el reparto es determinista y tiene un vector de semilla fijo en sus tests; de cada par de dificultad uno va a cada condición, y el orden de las condiciones sigue el contrapeso. Es de las pocas cosas de la fase que no dependen de nada externo |
| 2. Un experimento simulado de **24 sesiones de punta a punta con Room** y corpus de calidad A, con el veredicto de la predicción y el «no distinguen» apareciendo solo con un lector sin efecto | **No cumplido, y ya solo por el corpus.** El hilo que faltaba existe: `StartExperimentSession` escribe la sesión de la plaza, la reclama y lleva al anfitrión, así que un experimento **puede** avanzar. Lo que no hay es la pasada: los tests del caso de uso corren sobre dobles, ninguna sesión de experimento se ha escrito sobre Room, y en el emulador la plaza **no se alcanza** porque no se puede preregistrar sin 24 trozos de calidad A. Las tres mitades siguen probadas por separado —el reparto y el preregistro sobre Room, el informe con su veredicto y su «no distinguen», la pantalla que lo enseña— y lo que falta es ejecutarlas juntas con un corpus que hoy no existe |
| 3. La ronda de transferencia a las 10 y a las 20 sesiones, **solo con corpus de calidad A**, y la **prueba del nivel 7 superada de verdad** | **No cumplido, y ya solo por el corpus.** `StartTransferRound` escribe la sesión de la ronda y **una fila de `transfer_test` por prueba**, con su equiparación; el calendario, el plan, las tolerancias y la regla del nivel 7 están escritos y probados, y el puerto llega a los dos casos de uso que lo consultan. Pero ninguna ronda se ha empezado: la primera cae a las diez sesiones de entrenamiento —el emulador dice «faltan 10»— y la regla de oro solo admite calidad A, así que aunque se llegue, hoy no se podría **medir**. El veredicto del nivel 7 dice qué falta, que es lo correcto |
| 4. La migración **v9 → v10** con su test, y los experimentos en la **exportación y en la restauración**, con un viaje de ida y vuelta | **Cumplido por dentro.** La v10 con sus tres tablas, su migración y su test, y el `10.json` en git (capa A). Los tres ficheros del paquete con sus cabeceras en el `schema.json` y en el diccionario, y las tres tablas en el volcado y en la restauración (capa C), con un test que **vuelca una base y la restaura en otra** comprobando lo que las hace útiles: la predicción y la reserva de trozos. Lo que falta es lo de siempre: ningún fichero real se ha exportado ni restaurado con experimentos dentro, porque no hay experimentos |
| 5. **En el emulador:** que «Experimentos» se abra desde la app, con el preregistro, «faltan textos» y la tarjeta de la ronda | **Cumplido** (29 y 30-09-2026, Pixel 7 API 36, APK de depuración, cero excepciones en todo el recorrido). Desde el inicio se abre Experimentos con un toque; la lista enseña los cinco con su estado; el preregistro llega con el nombre prellenado, la predicción **redactada desde su estructura** y el aviso de §2; «Empezar» sin hipótesis da su negativa, y con ella da la de verdad: «faltan textos: hacen falta 24 trozos curados de calidad A, sin leer y de divulgación, y ahora mismo hay 0»; y la tarjeta de la ronda dice cuántas sesiones faltan y que la app **no dice qué mide cada lectura**. El 30 se comprobó además el camino que el defecto latente del cierre toca: Ajustes se abre, y la sesión por defecto se cambia y se vuelve a cambiar, que es lo que escribe ese ajuste con el enum ya crecido. Lo que este punto **no** cubre, y no puede: el informe de un experimento y los **dos «Empezar» nuevos**, que piden un experimento preregistrado o diez sesiones, y lo primero pide corpus de calidad A |
| 6. **El CI entero en verde**, con `verifyRoborazziDebug` | **Cumplido** (30-09-2026): `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`, **335 suites y 3.154 tests**, 0 fallos (la fase empezó con 311 y 2.866). Las **25 capturas** del módulo nuevo están grabadas y las del inicio regrabadas, porque le entró una tarjeta. La regla 7 sigue cumpliéndose por construcción: `:feature:experiments` no declara `INTERNET` ni depende de `:qgen:remote` |

De los seis: **tres cumplidos, uno cumplido por dentro y dos no cumplidos**. Los tres cumplidos son los que no dependen del corpus —el reparto, el CI y el recorrido en el emulador—; el que lo está por dentro es la v10 con su exportación y su restauración, a la que solo le falta un experimento de verdad que meter dentro. Y los dos que no cumplen han cambiado de causa con el cierre: hasta el 29-09-2026 les faltaba **código** —nadie escribía la sesión de una plaza ni la de una ronda— y desde el 30 les falta solo el **requisito previo** de esta sección, que es A5 y el tamaño del corpus. El instrumento está entero: se puede construir, enseñar, exportar y **usar**; lo que no hay es con qué medir.

**Y las dos cosas que esta fase arrastraba, las dos resueltas por la capa B:**

- **La precondición del experimento D** (doc. 09 G63 y G93): la igualdad de duración entre el modo 4 y el modo 2 al mismo WPM nominal tiene una precondición, `fit.exact`, que a mucha velocidad con grupos cortos es falsa. **Resuelta antes y no después** (G356): el preregistro rechaza un brazo con grupos por encima de `60 000 / coste fijo` —**750 WPM** con los 80 ms de partida—. El tope es **necesario y no suficiente** —las pausas de frase y de párrafo comen el mismo presupuesto, §3.1—, así que rechaza lo imposible y **el informe dice que no filtra** por `fit.exact`, que es la otra mitad que G63 dejaba elegir. La aritmética y los tres límites que esto **no** cubre, en §3.1.
- **Qué hacer con `session_block.framePeriodNanos`** (doc. 09 §13 punto 6, G172): guarda el periodo de fotograma medido de cada fragmento y **no entra en `timingValid`**, a propósito. **Decidido: el informe no filtra y no inventa umbral**; cuenta cuántas lecturas traen periodo medido y la mayor desviación relativa observada, y lo dice (§3.2).

### Fase 9 — LLM aplicado: leer un libro y responder sus preguntas (abierta el 30-09-2026)

El plan decía «EPUB y LLM opcional»: EPUB, generador remoto con clave del usuario, promoción de conjuntos a calidad A y evaluación del LLM en el dispositivo. **Se reduce, por decisión del usuario al abrirla, a una sola función**: leer un libro **de corrido** —la app lleva la cuenta de por dónde va, en qué capítulo y en qué página, sin que haya que decidir cuánto se lee— y, **al terminarlo, responder preguntas de opción múltiple** que genera un modelo local que corre en el PC del usuario con Ollama. Salen del plan el EPUB, el LLM en el dispositivo, la promoción a calidad A y cualquier API de pago (doc. 10, decisiones de la fase 9). Se hace en la rama `fase-9-llm-aplicado`.

**Cómo trabaja el modelo**, porque su contexto es pequeño: por **trozo** recibe el trozo y el resumen de lo anterior de su capítulo, y devuelve un resumen de unas 80 palabras y una o dos preguntas; por **capítulo**, con los resúmenes de sus trozos y no con el texto; por **libro**, con los de los capítulos. Las preguntas son de idea principal, inferencia y causa, nunca de fechas, cifras o nombres sueltos. Cada pregunta de trozo trae una **cita literal** que la app busca en el texto para enseñar la evidencia al corregir, y una **segunda llamada comprueba la clave**: en la prueba del 30-09-2026 sobre tres textos del corpus, `gemma4` marcó mal la respuesta correcta en tres de seis preguntas, y `qwen3.5:9b` —el elegido, unos 10 s por trozo en una RTX 3070— en ninguna. El modelo **no trabaja mientras el lector presenta palabras** (regla 4): la cola se procesa al cerrar el lector, al abrir la app y con reintentos si el PC no responde.

**Las preguntas del libro no son una medida.** No mueven el adaptativo, no entran en la línea base, la transferencia ni los experimentos (regla 8) y se etiquetan como generadas por un modelo. Las preguntas inmediatas de cada trozo siguen siendo las del heurístico local: el modelo del PC no entra en el `QuestionResolver`.

**Criterio de aceptación** (propuesto al abrirla, porque este documento no lo traía):

1. **Leer de corrido.** Al terminar un trozo se sigue con el siguiente sin resumen intermedio; al parar se guarda la palabra exacta y se retoma ahí otro día; el lector y la ficha dicen el capítulo, el porcentaje y, en los PDF importados desde esta fase, la página del original.
2. **La v10 → v11** con su migración y su test, y lo nuevo en el volcado y la restauración.
3. **Con un servidor falso en los tests:** la cola en orden (trozo, capítulo, libro), los reintentos, la cita convertida en posición, la verificación de la clave y la puerta de calidad; y ninguna llamada al modelo con un bloque en curso.
4. **Solo `:qgen:remote` declara `INTERNET`**, comprobado por una guarda automática, y HTTP sin cifrar solo hacia la red local.
5. **El cuestionario del libro** se ofrece al terminarlo y desde la ficha, corrige con la evidencia, da el resultado por capítulo y no toca el adaptativo ni las medias.
6. **En el emulador, contra el Ollama del PC** (`10.0.2.2`): importar un PDF, leerlo de corrido, cerrar, ver las preguntas generadas y responderlas.
7. **El CI entero en verde**, con las capturas nuevas.
8. **Del usuario:** leer un libro en su móvil contra su PC.

**Estado:** **hecha entera el 30-09-2026**, el mismo día en que se abrió, en la rama `fase-9-llm-aplicado`, que sale de `main` con la **fase 8 ya dentro** (PR #18, merge `09a8b745`). Tres contratos de área, una crítica que los cruzó antes de escribir una línea, cinco oleadas de agentes, una revisión adversarial con siete arreglos (R1–R7) y esta documentación, que va la última y después de compilar (doc. 09 G405). El CI entero en verde y la fase **probada en el emulador contra un Ollama de verdad**. De los ocho puntos del criterio, siete están cumplidos; el octavo es tuyo. Las decisiones que tomó el código, **G439–G502** en doc. 09 §16; las conjeturas 🟦, en doc. 01 §2.16.

**Cómo se repartió, y por qué importa.** Cada área escribió su contrato por separado —la lectura de corrido, la cola del modelo y el cuestionario del libro— y una crítica los cruzó **antes** de la primera oleada. Encontró diecisiete huecos, dieciséis contradicciones y diecinueve choques de ficheros o de nombres: dos puertas de la presentación con el mismo nombre en el mismo paquete, que no habrían compilado; dos juegos de ajustes con los mismos números del proto y distinto significado; dos «Probar conexión»; dos enums para el mismo nivel; dos diseños del mapa de páginas. Y tres piezas **sin dueño**, que es lo que más importa: nadie encolaba el primer trozo de un libro nuevo, nadie implementaba el estado de la generación que el cuestionario leía, y nadie hacía que importar un PDF abriera el lector de corrido, que es justo el recorrido del punto 6. Es la forma de G324 (fase 7) y de G374 (fase 8), la tercera fase seguida; esta vez se encontró antes de escribir el código y no después (doc. 09 G500).

**Las decisiones de la integración** (30-09-2026), tomadas al integrar la crítica sobre lo que doc. 10 no decía y los contratos dejaban abierto o decían de dos maneras; cada una con su porqué en doc. 09 §16:

1. **Una tanda de corrido cuenta como una sesión de entrenamiento** (§4.1 y §4.3): `session.sittingId` en la misma v11. Sin ella, una tanda de 150 trozos serían 150 sesiones y el calendario de transferencia se dispararía.
2. **Los volcados de la v10 se aceptan**, con una subida explícita que hace lo mismo que la migración. Sin ella, cada `lectio-full.json` escrito antes de actualizar habría dejado de poderse restaurar.
3. **La racha de fatiga que cada trozo encadenado pone a cero se escribe y no se arregla**: el motor no se toca (doc. 04 §6.7).
4. **Un trozo que nunca se leyó entero bloquea su capítulo**, y con él el libro: la regla literal del encargo, «todos sus trozos leídos y resumidos». Lo leído se puede preguntar igual.
5. **Encender la función no envía lo leído antes**: solo los libros que se leen desde que se confirmó el aviso, con los trozos ya leídos de esos mismos libros. No hay botón «Preparar preguntas».
6. **Un servidor lento no gasta intentos**: un plazo agotado es del servidor, no del trozo. La revisión lo afinó (R1): el trozo espera y su libro va detrás en la cola.
7. **El prompt va en español** y pide escribir en el idioma del texto: un texto en inglés recibe «escribe en inglés».
8. **La puerta de la presentación la sostienen las pantallas que presentan**, desde `PresentationWindowEffects`; ningún ViewModel toma un cerrojo.
9. **El cuestionario del libro no pide la seguridad** (desviación deliberada de doc. 10 §79b): la seguridad filtra el azar dentro de una medida, y esto no es una medida.
10. **La dirección del PC nace vacía**: `10.0.2.2` solo sirve en el emulador.
11. **Una fila fallida de la cola es final** en esta fase: sus preguntas no llegan nunca. El botón de reintentar no tenía pantalla que lo usara y salió.
12. **Sin botón «de corrido» en el modo 5**: lee de corrido una sesión guiada que se retoma, y la ficha no crece.

**Lo hecho, por oleadas** (30-09-2026; el detalle, en doc. 09 §16):

- **Oleada 1 — los cimientos.** La **v11** en una sola `MIGRATION_10_11` para las tres áreas, con un solo caso de su test y el `11.json` comprometido **al integrar esta oleada** y no al final, para que las cuatro siguientes validaran contra él (G501): `text.pageMap`, `continuedToEnd` y `sittingId` en `session` y en `session_step`, y tres tablas vacías, `text_summary`, `book_quiz` y `book_quiz_item`. El alineador de páginas y su mapa en `:engine:ingest`; los registros, la dirección del PC y los ajustes 110–113 en `:core:model` y en el proto; el puerto `BookQuestionModel` y las marcas de los conjuntos del libro en `:qgen:api`. **345 suites y 3.281 tests**, 0 fallos.
- **Oleada 2 — el progreso del libro y el cliente de Ollama.** El capítulo, la página y el porcentaje; el marcador de «Seguir leyendo», que no es una columna; la regla de seguir precisada; la puerta de la presentación; las continuaciones, que nunca son completas; el mapa de páginas al importar un PDF; el plan y el orden de la cola; la caché del resolutor, que deja de servir conjuntos del libro y de las sondas. Y **`:qgen:remote`**, el **módulo 43** y el único con `INTERNET` —el cliente de la API propia de Ollama con los prompts de trozo, capítulo y libro, el analizador, la cita convertida en posición, la comprobación de la clave y el filtro de trivialidades—, todavía fuera de `:app`.
- **Oleada 3 — la cola y el dominio del cuestionario.** Encolar, la pasada de la cola, «Probar conexión» y el estado de la generación de un libro; la selección de las preguntas, empezar, entregar y la oferta; el calendario de transferencia contando tandas; `PresentationWindowEffects` sosteniendo la puerta; la línea del lugar en el libro; el repositorio de Room de la cola.
- **Oleada 4 — lo que llega a la app.** El trabajador de WorkManager, un solo trabajo con red y reintentos, y la puerta que encola lo leído y despierta la cola; `:qgen:remote` entra en el grafo con **`NetworkPermissionOriginTest`**, la guarda automática de la regla 7; la sección **«Avanzado / experimental»** de Ajustes con el aviso de doc. 10 §147b; la pantalla del cuestionario, con «no son una medida» siempre a la vista. **380 suites y 3.700 tests**, 0 fallos.
- **Oleada 5 — leer de corrido.** El lector encadena trozos sin resumen, con la tarjeta del capítulo en la cuenta atrás, y al parar enseña el resumen de la tanda con su WPM real y «Comprensión: sin medir»; el inicio y la ficha, con «Seguir leyendo» y la tarjeta de las preguntas del libro; la navegación, con importar y pegar abriendo de corrido; y la exportación, con los dos ficheros del cuestionario, la cola en el volcado y los volcados de la v10. **386 suites y 3.827 tests**, 0 fallos.
- **La revisión adversarial.** Seis lentes y dos refutadores por hallazgo: **24 hallazgos, ninguno tumbado**, unos 20 distintos, arreglados en siete grupos (R1–R7), cada uno con su test. Los que más pesan: la cola **no distinguía por qué no avanzaba** —un Ollama anterior a la 0.5 quemaba tres intentos por fila y la pantalla decía «tu PC procesó lo leído» cuando el móvil no había enviado nada— (R1); encender la función **rellenaba libros que no se habían vuelto a tocar**, que es lo que el aviso promete no hacer (R3); dos textos con un trozo idéntico **compartían sus preguntas** (R4); y `http` pasaba por el proxy del sistema, que puede estar en Internet (R5). **386 suites y 3.896 tests**, 0 fallos.

**Lo que la fase no deja, dicho para que no se lea de más:**

- **Nada se ha leído en un móvil contra un PC de verdad.** El emulador llega al PC por `10.0.2.2`, que es el propio PC visto desde dentro, así que no necesita nada de lo que un móvil sí: que Ollama escuche en la red y no solo en el propio PC (`OLLAMA_HOST=0.0.0.0`, que no es lo que trae por defecto) y el puerto 11434 abierto en el cortafuegos. Es el punto 8.
- **Si solo lees de corrido, el adaptativo no aprende nada**: cada trozo se cierra sin medir, el sondeo anunciado espera y la racha de fatiga vuelve a cero (doc. 04 §6.7). Medir sigue a un toque, abriendo un trozo desde la ficha.
- **Un trozo sin leer entero bloquea su capítulo y el libro** (decisión 4), y la tarjeta de las preguntas no lo dice: ese capítulo no tiene fila en la cola y no cuenta como pendiente. Lo dicen la lista de trozos de la ficha, que marca los leídos, y el lector, que al llegar al final con huecos dice cuántos quedan.
- **Una fila fallida es final** (decisión 11), y un capítulo con todos sus trozos fallidos no se resume nunca; entonces el libro tampoco.
- **Un trozo de más de unas mil palabras no cabe** en el contexto del modelo y se cierra sin enviarse, cuando Ajustes deja pedir trozos de hasta 4.000 (doc. 01 §2.16). Si fue lo último que se intentó y de ese libro no hay ninguna pregunta, la tarjeta dice por qué y remite al tamaño del trozo; en otro caso, el trozo que no cupo no se nombra en ningún sitio.
- **Un PDF importado antes de la v11 no tiene páginas**, y no las tendrá: el mapa se calcula al importar y el original no se guarda (doc. 10 §28a). En las zonas editadas en la revisión, la página puede errar en ±1.
- **Los nombres de host con tildes no se entienden** (sin IDN): se escribe la IP o un nombre ASCII. Y un nombre `.local` lo puede contestar cualquiera de la red: es un riesgo aceptado.
- **El texto en claro está permitido en toda la app** por el manifiesto de `:qgen:remote`, porque un `network_security_config` no sabe nombrar rangos de direcciones: la barrera es `RemoteEndpoint`, en el código, antes de cada pasada y antes de cada conexión, y ninguna guarda de manifiesto la ve.
- **Todas las cifras de la cola y del cuestionario son conjeturas** medidas contra un modelo y un puñado de trozos (doc. 01 §2.16).

**El criterio de aceptación, punto por punto** (30-09-2026):

| Punto | Veredicto |
|---|---|
| 1. **Leer de corrido**: sin resumen entre trozos, la palabra exacta al parar y al volver, y el capítulo, el porcentaje y la página del original en el lector y la ficha | **Cumplido, por dentro y en el emulador.** Una sesión por trozo, encadenada sin navegar; parar enseña el resumen de la tanda; «Seguir leyendo» vuelve a la palabra —dentro de la ventana de 30 minutos, a la misma sesión; fuera, a una continuación que empieza en ella y nunca es completa—; el lugar sale de los trozos, de las palabras y, en un PDF importado desde la v11, de su mapa de páginas. En el emulador (30-09-2026): el PDF `libro-encabezado-repetido.pdf` importado y leído de corrido a 900 WPM. «Otro día» lo recorren los tests de las continuaciones, no el emulador |
| 2. **La v10 → v11** con su migración y su test, y lo nuevo en el volcado y la restauración | **Cumplido por dentro.** `MIGRATION_10_11` con un solo caso de `MigrationTest` que junta las tres áreas, y el `11.json` en git. En el volcado, la cola y el cuestionario; en el paquete, los dos ficheros del cuestionario y las dos columnas nuevas de sesiones y pasos; un viaje de ida y vuelta sobre Room, y un volcado de la v10 que se restaura con la misma subida que la migración. Lo que falta es lo de siempre: ningún fichero real se ha restaurado con estas tablas dentro |
| 3. **Con un servidor falso**: la cola en orden, los reintentos, la cita, la clave y la puerta de calidad, y ninguna llamada con un bloque en curso | **Cumplido por dentro, y visto funcionar en el emulador.** La pasada de la cola tiene sus tests con un modelo falso —el orden trozo, capítulo y libro; qué gasta intentos y qué no; la puerta ocupada antes, durante y al volver la respuesta—; el cliente, los suyos con un transporte falso —la cita, la clave, la puerta de calidad, las trivialidades, el presupuesto de contexto— y un servidor HTTP de verdad en `127.0.0.1` para la capa de red. En el emulador, contra un Ollama real, la cola generó 13 preguntas del PDF importado al cerrar el lector (punto 6) |
| 4. **Solo `:qgen:remote` declara `INTERNET`**, con guarda automática, y HTTP sin cifrar solo hacia la red local | **Cumplido.** `NetworkPermissionOriginTest` lee el informe del fusionado de manifiestos y exige que `INTERNET` y el texto en claro lleguen **solo** de `:qgen:remote`, y que ningún código de producción fuera de él abra conexiones; está probado en negativo con informes falsos. El texto en claro solo hacia la red local lo decide `RemoteEndpoint`, sin resolver nombres, en los ajustes, antes de cada pasada y en el transporte antes de cada conexión, y `http` no pasa por el proxy del sistema. Lo que la guarda no ve, y lo dice su KDoc: a qué host se conecta `:qgen:remote` |
| 5. **El cuestionario del libro**: al terminarlo y desde la ficha, con evidencia, por capítulo, sin tocar el adaptativo ni las medias | **Cumplido, por dentro y en el emulador.** Se ofrece desde la ficha siempre que el texto puede ir al PC, y desde el lector al llegar al final **con el libro entero leído** —con huecos, el lector dice cuántos trozos quedan y la ficha lo ofrece igual—. Corrige con la evidencia del trozo, da aciertos por capítulo y nunca un porcentaje, y sus respuestas viven en `book_quiz_item` y **no** en `answer` ni en `session`, con una guarda que lee los DAO (`BookQuizIsolationTest`). En el emulador, respondido con su evidencia |
| 6. **En el emulador, contra el Ollama del PC** (`10.0.2.2`) | **Cumplido** (30-09-2026): importar `libro-encabezado-repetido.pdf`, leerlo de corrido a 900 WPM, «Probar conexión» contra **Ollama 0.34.4** en `10.0.2.2`, **13 preguntas generadas en menos de un minuto** y el cuestionario respondido con su evidencia |
| 7. **El CI entero en verde**, con las capturas nuevas | **Cumplido** (30-09-2026): `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`, **386 suites y 3.896 tests**, 0 fallos (la fase empezó con 335 y 3.154). Las **26 capturas** nuevas o regrabadas —Ajustes, el cuestionario del libro, la ficha, el inicio y el lector de corrido— están en git |
| 8. **Del usuario:** leer un libro en su móvil contra su PC | **Pendiente, y es tuyo.** En el PC, Ollama con `OLLAMA_HOST=0.0.0.0` y el puerto 11434 abierto en el cortafuegos; en Ajustes → Avanzado / experimental, la dirección de tu PC en tu red (`http://192.168.x.y:11434`), «Probar conexión» y encender la función confirmando el aviso. Después, leer un libro tuyo y responder sus preguntas. Desde el 07-10-2026 hay camino para tener la app en el móvil y actualizarla sin perder datos (`scripts/movil/instalar.sh`, en «Instalación en el móvil», al final de esta sección); eso no cambia el veredicto: el punto sigue sin hacer |

De los ocho: **siete cumplidos y uno tuyo**. Tres se han visto además en el emulador contra un Ollama de verdad —leer de corrido, el cuestionario y el recorrido entero—, y el 3 y el 4 se vieron funcionar en ese mismo recorrido, que habló con el PC por `http` en la red local. Lo que ningún test ni el emulador sustituyen es el punto 8: un libro tuyo, en tu móvil, contra tu PC, que es lo que puede mandar a recalibrar el tamaño del trozo, el mapa de páginas y las cifras de la cola.

### Fase 10 — Eye tracking experimental (abierta)
Implementación con webcam, calibración, métricas gruesas, todo marcado como experimental.

### Auditoría posterior a la fase 9 (01 y 02-10-2026)

No es una fase: **no añade ninguna función**. Es una pasada sobre lo que ya había, cruzando lo que estos
documentos prometen con lo que el código hace en `main` y con lo que se vio en el emulador, para arreglar
lo que no coincidía. Se auditó por cinco áreas —**la copia de seguridad y la restauración**, **la
medida**, **el lector y la navegación**, **la red del modelo del PC** y **la interfaz**—, sobre el árbol
en `8013394c` (la fase 9 fusionada más tres arreglos posteriores). Son **24 arreglos** repartidos en **21
tareas y seis oleadas**, con una crítica que cruzó los diseños de las áreas antes de la primera,
correctores por tarea y el CI entero en verde al integrar cada oleada: **391 suites y 3.955 tests** tras
la primera y **399 suites y 4.189 tests** tras la última (la fase 9 cerró con 386 y 3.896). Nada del
esquema cambió: sigue la **v11**. Las decisiones que tomó el código, **G503–G542** en doc. 09 §17.

**Lo que pedía decisión de producto se decidió en su forma mínima**, porque arreglar un defecto y ampliar
la app son dos cosas: de los nueve casos que se preguntaron, ocho se resolvieron con la opción más
pequeña que quitaba la falsedad —y cinco de esas ocho llevan código: la relectura del modo 1 fuera de la
medida, el tope del editor de la revisión, el PDF mixto, el menú de la barra del inicio y la frase del
tamaño del trozo— y uno se dejó sin tocar. Dicho al revés: **cuatro de los nueve no cambian el código**,
y van abajo, en lo que la auditoría encontró y no arregló. Las líneas ✅ están en doc. 10 (§25, §30, §103,
§104, §119 y §147); las cifras nuevas, en doc. 01 §2.17.

**Copia de seguridad y restauración.**

- **Restaurar un volcado en una instalación nueva ya no tira las sesiones de los textos curados.** Los
  textos se **enlazan** por `contentHash` cuando **todos** sus trozos coinciden —todo o nada; un texto
  sin trozos no se enlaza, porque no hay con qué comprobarlo—, y las sesiones de la copia pasan a
  nombrar el texto y los trozos de aquí. Hay un aviso propio (`TextsRelinked`), el recuento de
  duplicados cuenta solo los que **no** se pudieron enlazar, y enlazar **no funde** la ficha: la fecha
  de última apertura o el género del móvil viejo no se traen, porque una restauración no es una fusión.
- **El corpus curado se repone.** Auto Backup deja fuera `files/texts/`, así que tras un cambio de móvil
  los doce textos curados quedaban ilegibles **para siempre** y no había nada que reimportar: no son
  documentos del usuario. Ahora la recarga del corpus repone el cuerpo desde el APK y lo dice en su
  registro.
- **La marca del cambio de dispositivo**, en lo que se pudo arreglar sin ampliar nada: doc. 10 §25.
- **La copia diaria.** Su marca ya no viaja en el respaldo —el móvil nuevo no escribía ninguna copia y
  Ajustes decía que ya había una—, una marca con fecha **futura** se trata como si no hubiera marca en
  vez de parar las copias hasta que el reloj real la alcance, y la copia **espera a la puerta de la
  presentación** antes de volcar la base: cientos de MB en memoria mientras el lector mide el timing
  habrían salido como un fallo de timing. Lo que la puerta no hace, y el KDoc lo dice: una pasada ya
  empezada no se cancela.
- **Un `user_settings.pb` ilegible ya no tumba la app en cada arranque**: se aparta a
  `user_settings.pb.corrupt`, se leen los valores de fábrica y queda apuntado el nombre del fichero y el
  tipo de la causa, sin el mensaje.
- **Un paso sobre un texto sin cuerpo** —lo que deja una restauración— **dice qué pasa** en vez de entrar
  en bucle explicándolo con un motivo falso: `TextBodyMissingException` y una frase que nombra la causa y
  el remedio (reimportar el documento), con la sesión todavía abierta. Y `datastore/export_state.pb` y
  `logs/` quedan fuera de Auto Backup y de la transferencia entre dispositivos, con su test.

**Medida.**

- **El panel y las estadísticas dejan de mezclar fórmulas y condiciones.** La tarjeta «Transferencia»
  filtra por el modo 1 a una columna (§4.3); el resumen de la pestaña de sesiones promedia con **una
  sola** fórmula de velocidad efectiva y dice cuántas lecturas deja fuera por usar otra (G331, que la
  fase 7 había aplicado solo al panel); y una lectura que no presentó **ni una palabra** deja de enseñar
  «WPM real: 0»: no entra en las medias y su fila dice que no se leyó.
- **Las sesiones de experimento y de transferencia dicen lo que son**, en vez de «se cerró antes del
  texto del nivel», que es la frase de una sesión de nivel abandonada. Y los recuentos se componen con
  plurales de verdad: «1 lecturas en 1 sesiones» era un literal escrito a mano.
- **El informe del experimento**, tres cosas que este documento afirmaba y el código no hacía: §3.2.
- **Bajar de nivel pide sesiones del programa seguidas** (doc. 10 §91). La propuesta contaba como
  seguidas sesiones separadas por las de otros niveles, así que reaparecía al volver a subir a mano sin
  ninguna sesión nueva de por medio. Solo cortan la racha los pasos que cuentan.
- **La equiparación de transferencia se decide en decimal exacto** (§4.2): en coma flotante un texto
  justo en el borde del ±10 % o del ±0,05 salía `matched = false`, y ahora el orden de elección mira
  `matched` antes que la distancia.

**Lector y navegación.**

- **La ventana de 30 minutos se mira en todas las puertas** y la relectura del modo 1 sale de la medida:
  doc. 10 §103 y §84b.
- **La pausa es por perder el foco**, no solo por pasar a segundo plano: doc. 10 §104.
- **Las palabras saltadas con → ya no pasan por vistas al retomar.** Una sesión restaurada daba por
  vistas las que el salto se había dejado atrás y se cerraba **completa**: ahora la completitud sale de
  `SessionProgress.sawEverything`, que exige además que no haya ningún hueco sin localizar, y el hueco se
  anota solo cuando lo confirman dos condiciones a la vez, para no llamar incompleta una continuación que
  empezó dentro de un grupo.
- **Un doble toque ya no deja dos lectores ni dos cuestionarios**: `launchSingleTop` en todas las
  funciones que abren una lectura o el modo 1 y en el paso del lector a las preguntas, más un cerrojo por
  sesión dentro del lector, para que dos «Medir» seguidos pidan un solo cuestionario. Antes, el segundo
  toque en «Seguir leyendo» dejaba un segundo lector que abría otra sesión al salir del primero. Lo que
  `launchSingleTop` no cubre, y queda dicho en su KDoc: un toque en el lector y otro en el modo 1 son
  destinos distintos y entre ellos no protege.
- **Nada de lo que escribe el lector se lleva el proceso.** El lector, el modo 1 y el cuestionario
  escriben por un ámbito con manejador: un fallo de Room se enseña diciendo que no se pudieron leer o
  guardar los datos, y se apunta en el registro **con el tipo y sin el mensaje**. El inicio tampoco muere
  por un fallo de Room al cerrar sesiones caducadas.
- **El cuestionario libre no vuelve a preguntar una lectura ya medida** ni sobrescribe su comprensión:
  enseña la corrección guardada, con la cifra de aquella sesión.
- Y lo pequeño que sostiene lo demás: las sesiones caducadas se cierran también desde el anfitrión, los
  ejercicios y el cuestionario; un paso ya hecho vuelve al anfitrión como hecho en vez de como un error;
  y los *callbacks* de las rutas pierden su valor por defecto, así que lo que vigila que estén conectados
  es el compilador.

**Red del modelo del PC.**

- **El consentimiento y las filas retenidas**: doc. 10 §147.
- **Un HTTP 400 ya no quema la cola entera.** Lo que contesta en esa dirección puede no entender la
  petición —un modelo que no conversa—, y eso no es culpa del trozo: es `SERVER_INCOMPATIBLE`, no gasta
  intentos y se sigue al cambiar los ajustes. Antes, cada fila gastaba sus tres intentos seguidos y la
  cola quedaba FAILED para siempre.
- **Antes de Android 12, una pasada que el sistema corta por tiempo ya no se repite desde cero.** Sin
  motivo de parada que leer, se deduce del tiempo (🟦 nueve minutos, doc. 01 §2.17) y la unidad en curso
  gasta un intento: sin eso, la cola la volvía a poner primera en cada pasada y se quedaba colgada.
- **Ajustes dice que un trozo grande no se envía** (decisión mínima de D5): la línea del tamaño máximo
  del trozo añade que, con el modelo del PC, uno de más de unas mil palabras no cabe en él y no se le
  envía. Sin cifra exacta, porque la que hay es una estimación (doc. 01 §2.16).

**Interfaz.**

- **Los iconos de las barras del sistema siguen el tema de la app** y no el del sistema (doc. 02 §3), la
  app estrena **icono adaptativo** en vector —con los colores del tema oscuro del lector y su marca en el
  35 %, la posición del ORP proporcional— y declara sus idiomas (`localeConfig`), para que Android 13+
  ofrezca el selector de idioma por app.
- **El aviso de TalkBack durante la presentación** (doc. 07 §10), pendiente desde que existe el lector:
  con un lector de pantalla activo —se mira la exploración táctil—, el lector y los ejercicios avisan
  antes de empezar de que las palabras y los estímulos cambian en una fracción de segundo y el lector de
  pantalla no puede decirlos, así que las dos cosas no se pueden usar a la vez; fuera de la presentación,
  la app sí.
- **Un PDF mixto se puede importar** (decisión mínima de E6a): el corte temprano por escaneado se aplica
  solo cuando **no** se eligió rango, un rango se rechaza solo si además ninguna de sus líneas de cuerpo
  tiene letras, y el rechazo ofrece **volver a elegir páginas** en vez de obligar a elegir otro fichero.
  Lo mismo un rango que sale vacío.
- **El editor de la revisión no se cuelga con un libro** (doc. 05 §4 y la fase 2, punto 1).
- **El registro local de fallos**, con su lectura y su «Compartir» desde Ajustes → Diagnóstico: doc. 10
  §30.
- **La barra del inicio con la letra al 200 %** recoge las tres acciones en un menú «⋮» en vez de cortar
  el título y partir palabras, y lo decide **midiendo** el título y las etiquetas, no con un umbral de
  escala; con la letra normal no cambia nada y las tres entradas siguen alcanzables siempre.
- Y fuera de la app, `timing_check.py` lee ya los tres campos del periodo de fotograma que la fase 6
  añadió al registro de calibración (§7).

**Lo que la auditoría encontró y no arregló**, con su motivo, que es lo que hay que leer antes de dar nada
por cerrado:

1. **La marca del cambio de dispositivo, entera** (doc. 10 §25d). Se hizo que la marca se escriba cuando
   de verdad hay corte; **no** se hizo marcarlo **al arrancar** —un cambio de móvil por Auto Backup, sin
   restaurar nada a mano, no deja marca—, ni cortar las series del panel, ni proponer remedir la línea
   base. Motivo: son tres piezas de dominio e interfaz con sus capturas, o sea una ampliación, y esto era
   una pasada de arreglos. **Queda pendiente de ti** decidir si entra.
2. **«Respuestas sospechosas» no existe.** Doc. 03 §2.3, el KDoc de `SessionEntity` y doc. 06 §9.4 la
   daban como causa de `excludedFromAnalysis`, y no hay campo, ni regla, ni umbral de tiempo escrito en
   ningún documento. Se quitó de los documentos y del KDoc y **el código no cambió**: aplicarla movería
   observaciones que el adaptativo ya aplicó, y nadie ha escrito qué se hace entonces con el historial.
   Hoy una sesión adivinada deprisa y con la trampa fallada **entra en la curva**, y la trampa solo se
   avisa en pantalla.
3. **El refresco de pantalla puede quedar congelado a 60 Hz.** El modo de más refresco se pide y se
   aplica de forma asíncrona, así que `deviceContext` puede congelar 60 en una pantalla de 90 o 120 y, al
   retomar, la sesión se cerraría por un refresco «distinto». No se toca: no se reproduce en el emulador,
   no hay datos de ningún móvil y el arreglo toca la infraestructura de timing de `:core:ui` sin poder
   verificarlo. Se mide en el móvil con el `framePeriodNanos` que ya se guarda (§7, G220).
4. **El reloj del calendario cuenta sesiones vacías** (§4.1): una sesión libre cerrada sin presentar
   nada cuenta como sesión de entrenamiento. Cambiarlo cambia el calendario de las pruebas de
   transferencia, así que es una decisión y no un arreglo.
5. **Nada impide pedir trozos que el modelo no puede resumir.** Se añadió la frase y no el tope: Ajustes
   sigue dejando trozos de hasta 4.000 palabras, y uno de más de unas mil se cierra sin enviarse. Bajar
   el tope cambiaría cómo se trocean los libros, que es otra cosa.
6. **La cola puede quedarse con filas que nadie enseña.** Un libro cuyas filas quedaron **retenidas** y
   que no se vuelve a leer las deja PENDING para siempre sin que ninguna pantalla lo diga; unas sesiones
   restauradas de otro móvil cuya última lectura es posterior a la confirmación de aquí **sueltan** sus
   filas; «Probar conexión» sigue diciendo «Conectado» con un modelo que no conversa; y si el único trozo
   enviado de un libro no dejó ninguna pregunta utilizable y los demás están retenidos, el cuestionario
   dice «no quedó ninguna pregunta utilizable» y calla que hay algo esperando a que vuelvas a leerlo. Lo
   último se dejó a propósito: las dos formas de arreglarlo desde donde se podía tocar introducían otra
   afirmación falsa.
7. **Guardar la corrección no es atómico.** `ScoreAnswers` mira si ya hay respuestas y después guarda:
   protege de lo que pasa en serie —un proceso restaurado, un segundo ViewModel— y no de dos escrituras a
   la vez. Hacerlo atómico pide una clave natural en `answer` o un método transaccional en el puerto, o
   sea esquema o contrato.
8. **Cuatro huecos de las guardas**, cada uno con su forma de cerrarse: quitar el manejador de corrupción
   de `user_settings.pb` no pone **nada** en rojo (haría falta un test con Robolectric en `:app`); quitar
   la llamada a `screenReaderActive(context)` de las rutas deja todo compilando y en verde, así que lo
   que conecta el aviso de TalkBack con la pantalla no lo vigila nadie; `EMPTY_TEXT` del modo 1 se quedó
   sin test, porque haría falta un texto importado sin palabras; y **el CI no ejecuta lint**, así que
   `localeConfig` y `<monochrome>` (API 33) con `minSdk` 26 no avisan de nada.
9. **Dos cosas que ya estaban y siguen.** En el modo 1, una ausencia que empieza entre el comienzo y el
   primer fotograma —una ventana de un fotograma— se sigue descontando de más. Y tras enlazar un texto al
   restaurar, los conjuntos del libro conservan el identificador del texto viejo en su
   `generatorVersion`: si la instalación nueva ya generó los suyos para el mismo trozo, el cuestionario
   del libro tendría dos conjuntos en la bolsa. No es una medida, pero conviene saberlo.
10. **Deuda de proceso, no de la app** (E10): quedan veinte worktrees viejos, y de las cuatro ramas con
    commits que no son ancestros de la rama de trabajo, tres tienen su contenido ya integrado —comprobado con `git
    cherry`, que compara parches y no hashes—. En `worktree-wf_701737d2-05a-4` queda un parche sin
    equivalente exacto, `41dae1d2` («cada paso guarda el tiempo que midió»), que hay que revisar a mano
    contra `feature/drills` antes de borrar nada. Borrar los worktrees falla por rutas largas.
11. **Lo que la auditoría no toca y sigue siendo tuyo:** **A5** —la revisión de los 168 ítems, que
    bloquea la línea base, los experimentos y las pruebas de transferencia—, doc. 10 §168–170, y probar
    en tu móvil lo que ningún test sustituye: una sonda de 24 h, el paquete abierto en R o Python, un
    `lectio-full.json` restaurado, el panel sobre sesiones reales, un PDF tuyo y un libro contra tu PC.
    Para eso la app está en tu móvil desde el 09-10-2026 —`scripts/movil/instalar.sh`, en «Instalación en el móvil»,
    abajo—, y ninguna de esas pruebas está hecha.

**Y dos cosas sobre el método**, que es lo que sirve para la próxima pasada. La **crítica previa**
encontró otra vez piezas con dos dueños y piezas sin ninguno, que es la forma de G324, G374 y G500: va
la cuarta vez seguida, y cazarla antes de escribir código cuesta una lectura y arreglarla después cuesta
una oleada. Y **un hallazgo se puede refutar contra el fichero equivocado**: varios de los que se
tumbaron lo fueron por leer `docs/`, donde la frase estaba bien, cuando el defecto estaba en un KDoc, que
puede afirmar en presente lo que nadie hace; al integrar hay que comprobar cada hallazgo **en el fichero
que nombra**, que es la lección de la capa B de la fase 8.

### Instalación en el móvil (07-10-2026)

Tampoco es una fase ni añade ninguna función a la app: es **el camino para tenerla en tu móvil y
actualizarla sin perder lo que lleva dentro**, que hasta el 07-10-2026 no existía. La compilación de
publicación no se firmaba —dejaba un `app-release-unsigned.apk` que Android no instala—, así que lo único
instalable era la de depuración, firmada con la clave de depuración del PC; y todas las compilaciones
decían `versionCode` 1, así que ningún número separaba un código de otro. Lo pediste tú, y aprobaste con
«hazlo» la propuesta: una firma propia que vive fuera del repositorio, un `versionCode` con su etiqueta
de git por cada versión que va al móvil, y un script que compila, comprueba e instala con
`adb install -r` sin desinstalar ni bajar de versión nunca. Se hizo en la rama `movil-instalacion`, que sale de
`fix-auditoria` (la fase 9 y la auditoría, sin fusionar en `main`, que sigue en el PR #18). Las
decisiones, **G543–G570** en doc. 09 §18 —las doce últimas, de la revisión adversarial que vino después
(«La revisión adversarial, y lo que cambió», abajo)—; el procedimiento, en doc. 02 §7, al que remiten los
scripts.

**Lo que hay, en tres piezas:**

- **La firma de publicación** (G543, G544). `app/build.gradle.kts` la firma con la clave de Lectio cuando
  `~/.gradle/gradle.properties` dice dónde está (`lectio.signing.storeFile`; el alias,
  `lectio.signing.keyAlias`, es `lectio` si no se dice) y llega la contraseña: por la variable
  `LECTIO_SIGNING_PASSWORD`, que pide `instalar.sh`, o por `lectio.signing.storePassword`, si elegiste
  guardarla allí. **Sin clave, `packageRelease` se para** con un mensaje que dice qué falta, en vez de dejar
  un APK sin firmar; compilar la variante de publicación y su `lintVitalRelease` siguen funcionando sin
  ella. La clave la crea **una vez en la vida de la app** `scripts/movil/crear-clave.sh`, que ejecutas tú
  porque la contraseña es tuya: `~/lectio-clave/lectio-release.jks` (PKCS12, RSA de 4.096 bits, 36.500
  días, «CN=Lectio, O=» y tu nombre de git), su huella SHA-256 en `scripts/movil/huella-clave.txt` —es
  pública y va al repositorio— y su ruta en `gradle.properties`, con barras normales. **Se niega a crear
  una segunda** si ya está el fichero, si la huella ya está en el repositorio o si `gradle.properties` ya
  apunta a una: con otra clave, ninguna versión entra encima de la instalada, y la única salida es
  desinstalar, que borra `lectio.db`. Pregunta si guardar la contraseña, y por defecto no; si lleva algo
  que no es ASCII o una «\», no la guarda aunque digas que sí, porque Gradle leería otra.
- **La versión** (G545). `versionCode` es `releaseNumber`, que empieza en **2**, y `versionName` es `0.N`;
  el 1 lo llevan todas las compilaciones hasta el 07-10-2026, también la de depuración de la fase 1 que
  se instaló en tu móvil, así que un 1 no dice con qué código se midió (G570). Cada sesión, cada pasada de
  ejercicio (`drill_result`) y cada experimento guardan ese número en `appVersionCode`, y el volcado y
  `sessions.csv`, `drills.csv` y `experiments.csv` lo llevan. No dice lo mismo en los tres: en una sesión,
  con qué código se abrió y se leyó, porque desde G571 no se retoma con otro (G568); en una pasada, con cuál se hizo; y en un experimento, con cuál se
  **preregistró**, mientras sus sesiones llevan la suya. Por eso cada versión que va al móvil es **un commit
  con su etiqueta anotada `movil-vN`**, un N instalado no se usa nunca para otro commit y no se instala un
  commit que no contenga lo último instalado (G559). `--nueva-version` sube el número en un commit propio,
  «chore(app): versión N para el móvil».
- **`scripts/movil/instalar.sh [--nueva-version] [-s SERIE] [--sin-copia]`** (G547–G549, G551, G552, G558,
  y los arreglos de la revisión, G559–G569). Localiza él solo el SDK, `adb`, `java`, `keytool` —junto a
  `java`— y `apksigner`, sin leer `local.properties`. **Antes de tocar el móvil** comprueba que la huella
  está commiteada; que los ficheros versionados no tienen cambios y que no hay ficheros sin seguimiento en
  lo que se compila (G561); que el commit contiene la última etiqueta `movil-vN` (G559); que hay un solo
  dispositivo, autorizado y con Android 8 o más —un emulador, solo si se nombra con `-s` o con
  `ANDROID_SERIAL`, que el script toma por una elección explícita, y con uno sin autorizar al lado no elige
  ninguno (G562)—; y, ya leído el móvil, la versión (G560): 2 o más, no menor que la última etiqueta, y un
  N ya etiquetado en otro commit no se reutiliza. Si Lectio ya está
  instalada, además: que la instalada no es más nueva; que el mismo número solo se reinstala **desde el
  mismo commit**, porque otro código con el mismo número podría traer otro esquema de Room; que no está en
  primer plano, porque `install -r` mata el proceso y cortaría una lectura; y que su certificado es el de
  la huella. Si no lo es, se para, y no dice lo mismo en los dos casos: con una que **no es depurable**,
  aconseja **no** desinstalarla y remite a doc. 02 §7.6, que dice qué se puede restaurar (volcados de la
  v10 y la v11); con una **depurable**, que reconoce por `DEBUGGABLE`, antes copia sus datos al PC con
  `run-as` y deja la decisión en tus manos —si no tiene nada que conservar, desinstalarla tú desde los
  ajustes del móvil— (G564). Y que la contraseña abre la clave (`keytool -list`). Después copia
  `/sdcard/Documents/Lectio` a `~/lectio-copias/<fecha>-antes-de-la-N/` y dice de cuándo es lo más reciente
  que había, si el móvil lo da (G567); sube el número si se pidió; compila `:app:assembleRelease` sin la
  caché de configuración (G565); **se para si compilar cambió algo, versionado
  o no, o si el commit o la rama cambiaron mientras compilaba** (G548, G561); comprueba el `versionCode`
  del APK y su firma contra la huella; vuelve a mirar que Lectio no esté en primer plano (G568); instala
  con `adb install -r`, ni `-d` ni `-t`; etiqueta el commit en cuanto Android dice `Success` (G560); guarda
  el APK en `~/lectio-copias/apk/` y comprueba la versión instalada. Al final recuerda
  `git push origin HEAD movil-vN` y, la primera vez, la verificación de timing y los avisos. Tras una
  actualización avisaba de que una sesión dejada a medias guardaba la versión con que se abrió (G568), y
  desde G571 ya no: la app no la retoma.

Y tres piezas pequeñas: la compilación de **depuración** pasa a otro paquete, `app.lectio.trainer.debug`
(`0.N-dev`), para que conviva con la de publicación y un «Run» de Android Studio con el móvil conectado no
acabe ofreciendo desinstalarla, ni las sesiones medidas con una compilación depurable caigan en la base
de verdad (G550), y en el lanzador se llama «Lectio dev» y deja su copia diaria en
`Documents/Lectio-dev`, para que no se confunda con la tuya (G563); `.claude/settings.json` niega a las
sesiones de Claude leer `*.jks` y `~/lectio-clave/` (G554); y la skill `/timing` ya no instala nada en el
móvil: verifica la de publicación que puso `instalar.sh` (§7).

**Lo que de verdad importa, en cuatro cosas:**

- **Doc. 04 §1 prometía una separación que los datos no tienen** (G546). Decía que las sesiones anteriores
  al cambio de sílabas de la fase 2 «quedan identificadas por su `appVersionCode`», y ese número fue 1 en
  todas las compilaciones hasta el 07-10-2026: `git log -S versionCode` solo da el commit de la fase 0. Lo
  que separa esas sesiones es la fecha; la versión distingue solo desde la 2. Es P1 en la documentación:
  una frase que daba por medida una distinción que el dato no permite hacer.
- **Android deja instalar el mismo número encima, y ahí estaba el hueco** (G547). Con la misma firma y el
  mismo `versionCode`, `adb install -r` entra; si el código es otro, puede traer otro esquema de Room, y la
  app no abriría su base, que es la forma de G431. Por eso el mismo número solo vale desde el commit que lo
  etiquetó.
- **Compilar puede cambiar el repositorio** (G548). Room escribe el esquema al compilar, y un APK con un
  esquema que no está en git no es ningún commit: en el móvil de verdad, eso es la base rancia de G431, que
  no se arregla sin borrar los datos. El script se para y dice qué fichero cambió. La revisión encontró que
  esa guarda no veía el caso normal —un esquema que una compilación de depuración anterior ya había
  dejado sin `git add`, igual antes y después de compilar—, y ahora lo para, antes de compilar, la
  comprobación de los ficheros sin seguimiento (G561).
- **Con `pipefail`, `| grep -q` y `| head -1` mueren de SIGPIPE** (G558). Dejan de leer antes de que el
  móvil termine de escribir, y la tubería «falla» aunque haya encontrado lo que buscaba: con la salida
  larga de `dumpsys`, una comprobación se podía dar por superada sin mirar, o el script morir sin decir
  nada. La salida del móvil se guarda entera y se filtra con un solo proceso.

**La revisión adversarial, y lo que cambió** (G559–G570). Escrito todo lo de arriba, cinco lentes
revisaron los dos scripts y lo que tocaron de la app, con tres refutadores por hallazgo, y quedaron **35
hallazgos en pie**. Sus arreglos cambiaron el código y corrigieron cuatro decisiones —G548, G550, G554 y
G555—. El emulador lo ha visto **dos veces**: el criterio de abajo se probó antes de la revisión y **otra
vez después**, con el código de los commits `467107ed` y `2a638539`; qué entró en esa segunda prueba y qué
no, en el propio criterio. Lo que cambió:

- **El commit** (G559, G561). No se instala uno que no contenga la última `movil-vN`: un número mayor no
  bastaba, y un commit de otra rama podía traer un esquema de Room más viejo que la base del móvil, que la
  app no abriría nunca más, porque no hay migraciones hacia abajo (regla 3). Se para también con ficheros
  sin seguimiento en lo que se compila —un `.kt`, un esquema, un JSON del corpus o un módulo de Hilt sin
  `git add` entraban en el APK—, con la huella sin commitear y si el commit o la rama cambian mientras
  compila, que es lo que haría otra sesión en el mismo checkout.
- **La versión** (G560). Se decide después de leer el móvil, y la etiqueta se pone en cuanto Android dice
  `Success`. Antes, una instalación que no llegaba a etiquetarse —un cable suelto, un Ctrl+C— dejaba un
  bucle sin salida, y el mensaje decía que esa versión «no se ha instalado nunca», que era falso.
- **El dispositivo** (G562, G568). Un emulador, solo si se nombra con `-s` o con `ANDROID_SERIAL`, y con un
  dispositivo sin autorizar al lado de otro no se elige ninguno: antes podía instalar en el emulador
  creyendo que era el móvil. Y la comprobación de Lectio en primer plano se repite justo antes de instalar,
  porque compilar tarda minutos.
- **La contraseña** (G565, G566). La compilación va con `--no-configuration-cache`: la caché de
  configuración, que el proyecto tiene encendida, guardaba la contraseña cifrada con una clave que está en
  el mismo PC, así que «no queda en claro» era cierto y no protegía nada. Eso vale para la compilación del
  script: si guardaste la contraseña en `~/.gradle/gradle.properties`, cualquier compilación con la caché
  encendida —`assembleDebug`, los tests, un «Run» de Studio— la lee al configurar y la deja en la caché, y
  da igual, porque ya está en claro en ese fichero. Y se lee con `IFS= read -r -s`: `read` recortaba los
  espacios de los extremos, y la clave habría quedado cifrada con otra contraseña que la de tu gestor.
- **La de depuración, aparte también en el móvil** (G563). Se llama «Lectio dev» y deja su copia diaria en
  `Documents/Lectio-dev`. Antes las dos escribían `lectio-full-AAAA-MM-DD.json` en la misma
  `Documents/Lectio`, el aviso de fecha del script podía tomar la suya por la tuya y al restaurar nada
  decía de cuál era cada una.
- **La copia** (G567). El aviso dice de cuándo es lo más reciente que hay en `Documents/Lectio` siempre que
  el móvil lo da (`stat`), con su nombre y su fecha y hora de modificación —la hora, en la zona horaria del
  PC—, y no solo cuando el nombre no es de hoy; y la exportación al minuto se guarda en esa carpeta, que es
  la que copia el script.
- **Los mensajes** (G569, G570). Sin `keytool` se dice eso, y no que la contraseña está mal; con
  `gradle.properties` sin apuntar a la clave —un PC nuevo, una clave recuperada de la copia—, los dos
  scripts dicen qué líneas añadir, y ninguno dice que Lectio «no tiene clave todavía». Y el comentario de
  `releaseNumber` decía que el 1 no se instaló en el móvil, cuando la de la fase 1 sí.
- **La sesión que se retoma tras actualizar** (G568, G571). Guardaba la versión con que se abrió, porque
  `appVersionCode` se escribe al crear la sesión y ni `session_step` ni `session_block` lo llevan: lo
  leído en ella después de actualizar contaba como de la versión anterior. El script lo decía al terminar
  una actualización. Después, el mismo día, la app dejó de retomarla —la cierra como incompleta, igual
  que una caducada— y el script dejó de decirlo (G571).

Lo que más pesa es lo primero que habrías visto si en tu móvil hubiera seguido la Lectio de la fase 1 —el
09-10-2026 ya no estaba, así que ese mensaje no salió—: el script te mandaba a exportar desde Ajustes → Datos, que esa compilación no tiene —llegó en la fase 7—,
y G555 daba ese camino por posible. Ahora copia antes sus datos tal cual al PC con `run-as`, en un `.tar`
en `~/lectio-copias/`, y dice lo que hay: que no existe un camino escrito para pasar sus sesiones a la de
publicación, y que si la conservas o la desinstalas lo decides tú (G564).

**Los límites, dichos para que no se lea de más:**

- **La copia previa no es una foto de ahora** (G549). Copia lo que la app exportó en `Documents/Lectio`:
  la copia diaria `lectio-full-AAAA-MM-DD.json`, que escribe un trabajo diario y solo los días con
  actividad —puede ir hasta unas 24 h por detrás—, que en Android 8 y 9 (API 26–28) no se escribe, que no
  rota ni borra y sobrevive a desinstalar, y que **no lleva los cuerpos de los textos propios ni los
  ajustes**. Ahora no hay botón para la copia diaria; la copia al minuto es Ajustes → Datos → «Exportar el
  volcado (.json)», guardada en `Documents/Lectio`, que es lo que copia el script (G567). Y `lectio.db` no
  se puede sacar por `adb`: la de publicación no es depurable y `run-as` no funciona. Solo copia si Lectio
  ya está instalada, y no copia `Documents/Lectio-dev`, la carpeta de la de depuración (G563).
- **El CI no compila la de publicación** (G553): `lintVitalRelease` solo corre dentro de
  `assembleRelease`, o sea en `instalar.sh` («No issues found» el 07-10-2026). Y `ExpiredTargetSdkVersion`
  es fatal ahí: el día que Google Play exija más que `targetSdk` 36, que está fijado a propósito,
  `assembleRelease` se parará aunque se instale por `adb`, y habrá que decidirlo entonces.
- **Con AGP 9 no hay `testReleaseUnitTest`** (G556): las guardas de `:app`, `NetworkPermissionOriginTest`
  entre ellas, miran `src/main` y el informe del fusionado de depuración, y valen para la de publicación
  porque ningún módulo tiene `src/release` ni `src/debug`. No hay que crearlos.
- **La app no pide el permiso de los avisos sola**: el interruptor de las sondas viene encendido y la hora
  del aviso, en «Sin aviso». Se da en Ajustes → Entrenamiento → «Hora del aviso» y «Permitir los avisos»,
  y `instalar.sh` lo recuerda la primera vez (G552).
- **Una clave perdida, o una instalada con otra firma, no tiene arreglo sin desinstalar** (G555), y
  desinstalar lo haces tú, nunca el script: exportar, desinstalar, instalar y restaurar, con los límites
  de la restauración —los cuerpos de los textos propios y los ajustes no vuelven con el volcado, y solo se
  restauran volcados de la v10 y la v11—. La de depuración de la fase 1 ni siquiera tiene eso: no tiene
  con qué exportar, y para ella no hay camino escrito; el script solo copia sus datos tal cual (G564).

**El criterio de aceptación, punto por punto** (propuesto al hacerlo, probado **dos veces** el 07-10-2026
en un emulador limpio, el AVD `Lectio_Prueba` con Android 16 / API 36: **antes de la revisión**, con dos
claves de usar y tirar creadas con `crear-clave.sh`, y **después**, con el `instalar.sh` de los commits
`467107ed` y `2a638539`, una clave de usar y tirar, desde un worktree aparte y con `ANDROID_HOME`; y al final
de la segunda, en el AVD `Pixel_7`, que tiene una Lectio de depuración vieja; y una **tercera el 09-10-2026
en el móvil de verdad**, un Pixel 7 físico con Android 17 / API 37 y sin ninguna Lectio instalada, con el
código de `3bfc60bc`: primera instalación de la 2, etiqueta `movil-v2` y el APK en `~/lectio-copias/apk/`.
Lo que esa tercera no pudo ejercitar, porque allí no había nada instalado: la copia previa, el rescate con
`run-as`, la parada por firma distinta, la segunda de primer plano y cualquier actualización):

| Punto | Veredicto |
|---|---|
| 1. **Sin clave no sale un APK** que Android no instale, y la contraseña no queda en claro | **Cumplido.** Antes de la revisión, en el PC: Gradle sin clave se para en `packageRelease` con su mensaje. Que la contraseña no quedara en claro en la caché de configuración de Gradle era cierto y no protegía nada: la caché la guardaba cifrada con una clave del mismo PC (G565). En la segunda prueba, `instalar.sh` compila sin la caché de configuración. Si la contraseña está guardada en `~/.gradle/gradle.properties`, cualquier otra compilación con la caché encendida la deja en ella, y da igual: ya está en claro en ese fichero |
| 2. **Una sola clave**, con su huella en el repositorio, contra la que se comprueba cada APK y la instalada | **Cumplido**: en el emulador, y para el APK y su huella también en el móvil de verdad. Antes de la revisión: se para con la instalada firmada con otra clave y con el APK firmado con otra. Después, en el AVD `Pixel_7`, con una Lectio de depuración vieja (`app.lectio.trainer`, versión 1, `DEBUGGABLE`, con datos): la reconoce como depurable, copia sus datos con `run-as` a un `.tar` en `~/lectio-copias` (2 MB, 41 entradas: `databases/lectio.db` y `timing.db` con sus `-wal` y `-shm`, `files/datastore/user_settings.pb`…), se para con el mensaje de G564 y la app queda intacta, en la versión 1. El **09-10-2026**, en el Pixel 7 físico, la pasada comparó el APK recién firmado contra la huella commiteada, y el APK sacado después del móvil con `apksigner verify --print-certs` dio **un solo firmante** con esa misma huella; la comprobación de la **instalada** con otra firma sigue siendo solo de emulador. De `crear-clave.sh` se recorrió primero el camino por variables de entorno, y ese día sus preguntas se contestaron en la terminal del usuario, con la clave de verdad y la lectura con `IFS= read` (G566). **Sin probar:** su negativa a crear una segunda clave, el PC nuevo, `keytool` que falta y los mensajes nuevos de `crear-clave.sh` (G569); la parada con la huella sin commitear (G561) no consta en la prueba |
| 3. **La versión**: un número por commit, con su etiqueta, que no se reutiliza ni baja | **Cumplido en el emulador, también con el código de ahora.** Antes de la revisión: el script se para con un número ya usado en otro commit y desde un commit más viejo que la última etiqueta; reinstalar la misma versión desde el mismo commit funciona; y Android rechaza la 2 encima de la 3 (`INSTALL_FAILED_VERSION_DOWNGRADE`). Después: `--nueva-version` con la 4 instalada sube a la 5 en un commit propio y la etiqueta en cuanto Android dice `Success` (G560); con la 5 instalada sin etiqueta, desde el mismo commit y sin la bandera, se para y da las dos salidas, y con `--nueva-version` sube a la 6 y la instala, sin el bucle de antes (G560); y con la última etiqueta en un commit que `HEAD` no contiene, se para con «Este commit no contiene lo último que se instaló» (G559) |
| 4. **Actualizar sin perder datos** | **Cumplido en el emulador, también con el código de ahora**: primera instalación de la 2, un texto pegado y leído —una sesión—, y el texto y su sesión siguen ahí tras 2 → 3 → 4 → 5 → 6; la 2 → 3, con el script de antes de la revisión, y la 4 → 5 y la 5 → 6, con el de después, que compila sin la caché de configuración, tiene las paradas nuevas y etiqueta en cuanto Android dice `Success`. La 4 → 5 tardó unos 3 min 40 s desde un worktree nuevo |
| 5. **Nunca desinstala ni baja, y se para antes de tocar el móvil** | **Cumplido en el emulador** en las paradas que se han provocado. Antes de la revisión: con Lectio en primer plano, con la instalada más nueva, sin contraseña y sin terminal, y con la contraseña equivocada, además de los casos de los puntos 2 y 3. Después: sin `-s` y con solo el emulador conectado, con «El único dispositivo conectado es un emulador» (G562); con `-s`, la 4 instalada y el commit diciendo 2, porque la instalada es más nueva; y con un fichero sin seguimiento en `data/export/src/main/kotlin`, que nombra (G561). La depurable del AVD `Pixel_7` queda intacta (G564). `bash instalar.sh -h` desde `scripts/movil` da la ayuda, que antes fallaba fuera de la raíz. **Sin probar con el código de ahora:** la parada si el commit o la rama cambian mientras compila (G561), la segunda comprobación de primer plano, la de justo antes de instalar (G568) —la primera sí, antes de la revisión—, un dispositivo sin autorizar junto a otro listo (G562) y `keytool` que falta (G569) |
| 6. **Copia previa** de lo exportado en el móvil, con aviso de su fecha | **A medias.** La copia de `Documents/Lectio` y su aviso funcionaron en el emulador antes de la revisión, con un fichero puesto a mano, porque WorkManager no deja adelantar la copia diaria; y en la segunda prueba, con la 4 instalada, `--nueva-version` copia `Documents/Lectio` y dice de cuándo es lo más reciente, con su nombre y su fecha y hora (G567). **Una copia diaria escrita por la app de verdad no se ha probado** |
| 7. **La depuración, aparte**, sin tocar la de publicación | **Cumplido.** En el emulador, antes de la revisión: `app.lectio.trainer.debug`, `0.3-dev` y `DEBUGGABLE`, instalada al lado de la de publicación sin tocarla. Con el código de ahora, el nombre visto en los APK con `aapt2`: la de publicación se llama «Lectio» (`app.lectio.trainer`, `0.6`) y la de depuración «Lectio dev» (`app.lectio.trainer.debug`, `0.2-dev`) (G563). La carpeta `Documents/Lectio-dev` la cubre su test de propiedad, `MediaStoreDocumentsFolderTest` (4 casos, en verde); **no se ha visto** a la de depuración escribir una copia diaria en un dispositivo |
| 8. **La verificación de timing**, en la de publicación | **Cumplido en el emulador, con el APK de antes de la revisión**: el enlace profundo lanza el bloque y deja `LectioTiming` en logcat. Sus cifras —0,251 y 0,478 fotogramas— no dicen nada del móvil. Con el APK de ahora no se ha repetido |
| 9. **El CI entero en verde** | **Cumplido, en local**: **399 suites y 4.189 tests** antes de la revisión y **400 y 4.193** con sus arreglos (el test nuevo de la carpeta de la copia), 0 fallos las dos veces. El CI no compila la de publicación (G553) |
| 10. **Del usuario:** la clave, la instalación en su móvil, la verificación de timing allí y los avisos | **A medias, y lo que falta sigue siendo tuyo.** Hechos el 09-10-2026: la clave, con su huella commiteada en `3bfc60bc`, y la **primera instalación en un móvil de verdad** —la versión 2 en un Pixel 7 físico con Android 17 (API 37), con su etiqueta `movil-v2`—. Pendientes: `git push origin HEAD movil-v2`, la verificación de timing allí (§7) y la hora del aviso en Ajustes → Entrenamiento, que el permiso del sistema ya está concedido. La app **no se ha abierto todavía** en el móvil |

De los diez, **ocho cumplidos y dos a medias** —el 6, por la copia diaria escrita por la app, y el 10, que
se hizo a medias el 09-10-2026—, y con la segunda prueba
casi todo con el `instalar.sh` del 07-10-2026 (`467107ed` y `2a638539`); el de ahora, `3bfc60bc`, solo ha
hecho una pasada, la del móvil. Lo que no: el 8 se comprobó con el APK de antes; el recuento del 9 es de
antes; y de aquel código quedan sin probar la parada si el commit o la rama cambian mientras compila, la
segunda comprobación de primer plano, un dispositivo sin autorizar junto a otro listo, `keytool` que falta
y los mensajes nuevos de `crear-clave.sh`. Y **lo del móvil de verdad empieza el 09-10-2026**: la primera instalación de la 2 entró en el
Pixel 7 físico del usuario (Android 17, API 37) con el código de `3bfc60bc`, y el móvil aceptó el `adb install -r` sin
rechazarlo; si Play Protect o el fabricante ponen algo por medio al arrancarla, no se sabe, porque allí no
se ha abierto. Lo demás sigue visto solo en el PC y en emuladores, y
por una razón concreta: allí **no había ninguna Lectio**, así que no se ejercitaron la copia previa, el
rescate con `run-as`, la parada por firma distinta, la segunda de primer plano ni ninguna actualización —la
única 2 → 3 → … → 6 es de emulador—. Y **no se ha visto una copia diaria escrita por la app**:
`Documents/Lectio` todavía no existe en el móvil. Lo que **solo lo dice tu móvil** y sigue sin decirse es el
timing allí (§7) y que la app se pueda usar: no se ha abierto ni una vez.

**Lo que queda, y es tuyo**, en orden:

1. **Crear la clave — hecho el 09-10-2026.** `crear-clave.sh`, en la terminal del usuario y con el bash de
   Git (`'C:\Program Files\Git\bin\bash.exe'`, o una ventana de Git Bash: en PowerShell, `bash` abre el
   lanzador de WSL y no el script, G575). La contraseña con que se creó hubo que cambiarla dos veces con
   `keytool -storepasswd`: la definitiva es **solo ASCII**, porque la que se escribe en el prompt propio
   de `keytool` no es la cadena que llega por `-storepass:env` (G573), y el certificado no cambió, así que
   la huella commiteada siguió valiendo. La clave quedó en
   `~/lectio-clave/lectio-release.jks` y su huella, commiteada en `3bfc60bc`. Copiar el `.jks` fuera del PC
   —un USB, tu nube— y guardar esa contraseña en tu gestor sigue siendo tuyo, y de que esté hecho **no hay
   comprobación**: sin las dos cosas, la app del móvil no se puede actualizar sin borrar sus datos.
2. **Mirar qué hay en el móvil — mirado el 09-10-2026.** No había **ninguna Lectio**, tampoco la de
   depuración de la fase 1, así que no hubo nada que rescatar ni nada que decidir y la instalación fue
   limpia. Por eso siguen **sin ejercitar en un móvil de verdad** la copia de datos con `run-as` y la parada
   por firma distinta (G564), probadas solo en el AVD `Pixel_7`. Si alguna vez aparece una instalada con otra
   firma, el camino y sus límites están en doc. 02 §7.6.
3. **Instalar — hecho el 09-10-2026.** La versión 2 en el Pixel 7, con la etiqueta `movil-v2` sobre
   `3bfc60bc` y el APK en `~/lectio-copias/apk/lectio-0.2-3bfc60bce.apk`. **Falta
   `git push origin HEAD movil-v2`**: el commit y la etiqueta están solo en local.
4. **Lo que queda de la primera vez**: la verificación de timing en el móvil con la de publicación (§7 y
   `docs/timing-verification.md`), con un bloque de prueba antes, el ahorro de batería general apagado y
   Lectio **sin restricciones** de batería —hoy no está en la lista blanca del sistema—, dejando su fila en
   la hoja de resultados; y la **hora del aviso** en Ajustes → Entrenamiento, porque el permiso del sistema
   ya está concedido. La app todavía no se ha abierto en el móvil.
5. **Al publicar en Google Play** (doc. 10 §163): subir **esta** clave a Play App Signing y no dejar que
   Google genere otra; si no, la versión de Play no actualizará la que instalaste a mano.

Con esto, lo que las fases anteriores dejaron como «probar en tu móvil» —un PDF tuyo (fase 2), los modos
y las sesiones de las fases 4 a 6, la sonda de 24 h y el resto del punto 11 de la auditoría, y el libro
contra tu PC (fase 9, punto 8)— **ya tiene la app en el móvil**, desde el 09-10-2026, y sigue sin estar
hecho: allí no se ha abierto ni una vez. Ninguno de esos puntos ha cambiado de veredicto, solo de causa.

### Fase 11 — Lector cómodo, EPUB y tableta (16 a 21-10-2026)

La pidió el usuario el 16-10-2026, con tres deseos: un diseño más al estilo de la app ReadEra, leer novelas con comodidad y usar Lectio en su Galaxy Tab S10 FE+. Se numera 11 porque la 10 es la del seguimiento ocular, que sigue sin empezar. El encargo, con las decisiones del usuario, está en `docs/encargos/fase-11-lector-comodo.md`. Se hizo en la rama `fase-11-lector-comodo`, que sale de `main` con `movil-instalacion` ya fusionada (PR #23, `253e987a`), y que el 21-10-2026 trajo también el PR #24.

**Qué es y qué no.** Lectio sigue siendo un instrumento de medida (doc. 00 §1). La fase le añade un **lector cómodo**: páginas con aspecto de libro para leer **los libros propios que se entrenan**, alternando con el RSVP de corrido en la misma palabra (doc. 07 §2.9). **No sustituye a ReadEra**: las novelas que solo se quieren leer siguen allí. Y **Lectio se muda a la tableta**: ahí se entrena y ahí se lee; el Pixel 7 se queda como está y no se entrena más en él. La pantalla de entrenamiento no cambia: sigue siendo «texto sobre fondo y nada más».

**Decidido por el usuario** (16 y 17-10-2026; cada una con su línea en doc. 10): el lector cómodo es solo para los libros que se entrenan; una lectura cómoda es **una sesión propia, fuera de la medida** (§172c); vuelve el **EPUB sin DRM**, junto al PDF (§66d); el formato rico —cursiva, negrita, escenas, citas y epígrafes, y la portada— se ve **solo** en el lector cómodo; el rediseño alcanza la biblioteca y el lector cómodo, y el inicio, el panel y Ajustes solo toman su lenguaje visual; el lector cómodo v1 trae temas, letra, tamaño, interlineado, márgenes, pasar página con toques o con el volumen, el índice, los marcadores, la búsqueda, los subrayados con notas, el diccionario y el justificado con guiones; «Entrenar desde aquí» con **un solo marcador**; la carpeta vigilada, «quedan aprox. N min» y el cuestionario del capítulo; **todo en la tableta**, solo en vertical, con la interfaz adaptada solo en la biblioteca y el lector cómodo (§10 b → c ahí); y Sepia por defecto en el cómodo. Sobre las maquetas: la biblioteca en lista en el móvil, Literata para el lector cómodo, todas las maquetas del lienzo, también las cuatro nuevas —fin de capítulo, fin del libro, marcadores y subrayados, y la pestaña «Medir»—, que una página cuenta como leída **solo con un tiempo mínimo** (1.000 palabras por minuto), que las sondas de retención releídas en páginas salen de la tarjeta, y que la tarjeta del inicio hace lo mismo que la ficha. Y antes de la capa E: **la paleta de las maquetas fuera de los lectores, sin Material You** (§113 → c, G638), **«Medir» sobre un trozo sin empezar** (G669) y **la sexta causa de exclusión** (G676).

**Una desviación consciente del encargo** (G591). Los tramos de estilo no van en la base, como pedía la capa A del encargo, sino junto al cuerpo (`texts/{id}.styles`), sobre offsets del cuerpo entero: el cuerpo no viaja en la nube por el tope de 25 MB (doc. 03 §5.1), unos estilos sin su cuerpo no sirven, y los miles de tramos de una novela no deben comerse ese tope. El formato rico **no entra en la huella**: `contentHash` no cambia, el tokenizador no lo ve y el reenlace de curados de la auditoría sigue valiendo.

**Lo hecho, por capas** (16 a 21-10-2026). Las decisiones que tomó el código, **G576–G676** en doc. 09 §19; las conjeturas 🟦, en doc. 01. Hasta la capa D, cada capa tuvo su revisión adversarial. **Desde el 17-10-2026, por petición del usuario**, no se sube nada que dispare el CI de GitHub, se prueba solo lo que cambia —compilando una vez por oleada— y no hay revisiones por capa ni pruebas de mutación: la capa E se apoyó en la crítica de su diseño antes del código, y el cierre, en una revisión ligera y en el CI entero corrido en local.

- **A — los datos, `lectio.db` v12.** `ReadingMode.COMFORT`, al final del enum (G576); la **quinta causa de exclusión** (G577) y una puerta con su test en el adaptativo, la transferencia, la línea base, las estadísticas, el panel, la ficha y los totales del perfil (G578); un curado no se abre en cómodo (G579). `bookmark` y `highlight`, anclados al texto —offsets del cuerpo y la cita— y no al trozo, con las cuatro cosas que la auditoría pidió a toda tabla nueva: el volcado, la restauración con su cascada por texto y el reenlace, el paquete de investigación (`bookmarks.csv`, `highlights.csv`, su diccionario y `schema.json`) y el respaldo (G594). El alcance del cuestionario del libro, libro o capítulo (G595); `text.series` y `seriesIndex` (G592); los cuatro campos nuevos de `SessionConfigSnapshot` —interlineado, justificado, guiones y animación— con su centinela para las filas antiguas (G588); los ajustes del cómodo y de la carpeta vigilada en el Proto (G589); la portada en `files/covers/`, dentro de Auto Backup (G593); las sondas releídas en páginas, deducidas sin guardar nada (G596); y Literata (G590). Todo en una sola `MIGRATION_11_12` con su caso en `MigrationTest` y el `12.json` en git (G597). Su revisión adversarial dejó sus hallazgos, A1–A28, arreglados por grupos.
- **B — el EPUB.** `:data:ingest-epub`, el **módulo 44**: EPUB 2 y 3 sin DRM, con ZIP, `XmlPullParser` y `Jsoup.parse` sobre una cadena, nunca una conexión —la guarda de la regla 7 aprendió a cazar las de Jsoup, también las que no llevan su nombre (G600)—. `container.xml` → OPF → spine; el índice, `nav.xhtml` o `toc.ncx`, da los capítulos; título, autor, idioma, serie y portada salen de los metadatos (G598). La cursiva, la negrita, las citas y los cambios de escena llegan al cuerpo compuesto como tramos, y si la revisión edita el cuerpo se recolocan por párrafos y la revisión dice cuánto formato se perdió (G599). Un EPUB con DRM tiene su frase. `application/epub+zip` en el selector y en «compartir con Lectio» (G601). Cuatro fixtures de dominio público (criterio 1). Su revisión trajo sus arreglos, entre ellos los topes de memoria y cómo escribe un EPUB de verdad un capítulo: títulos en `<p>`, notas sin `epub:type`, versos y portadillas. Los límites del lector de EPUB, en doc. 05 §2.2.
- **C — la página rica.** `:feature:bookreader`, el **módulo 45**, con una paginación propia y no la del modo 1, que no cambió —sus capturas pasan sin regrabar— porque es la condición de control (G602): párrafos medidos con sus estilos, justificado y guiones; páginas que fluyen por el capítulo entero; el dibujo, los subrayados y el toque sobre lo dibujado. Las capturas `rich_*`, en el móvil y en la tableta. CI entero en verde al cerrarla: **468 suites y 4.828 tests**, 0 fallos.
- **D — el lector cómodo.** En `:domain`, la máquina pura de la sesión cómoda (`ComfortTracker`: la regla de permanencia, la apertura perezosa y una sesión por trozo), el ritmo de «aprox. N min», la búsqueda en el libro, las sesiones cómodas, abrir el libro, las marcas y el cuestionario del capítulo. En `:feature:reader` y en la navegación, «Entrenar desde aquí» y el regreso a las páginas, con sus guardas; en `:feature:bookreader`, el ViewModel con su ejecutor, las barras, el panel «Aa», el índice, las páginas de fin, las herramientas y la pantalla. Su revisión adversarial dejó **19 hallazgos en pie y 4 refutados**, todos arreglados con su test probado por mutación.
- **E — la biblioteca, la ficha, el inicio y la tableta.** Primero, las maquetas en un lienzo, que el usuario eligió antes de escribir ninguna pantalla (encargo §0). Después: la paleta de las maquetas fuera de los lectores, con las capturas de todos los módulos regrabadas en un commit propio (G638); la portada, los iconos, el umbral de ancho y los tonos de las marcas, compartidos en `:core:ui` (G639); los estantes, el corpus, las reservas y el trozo que se puede medir, en `:domain`; la carpeta vigilada con el selector del sistema y sin permiso de almacenamiento; la sexta causa; la ficha nueva, con sus dos botones y sus cuatro pestañas; la tarjeta del inicio como la ficha; la biblioteca en el móvil; la portada en la cabecera del índice del lector; y la tableta, con la rejilla y la ficha al lado (doc. 07 §8.6).
- **F — la tableta.** Medida con `adb` el 17-10-2026: una Galaxy Tab S10 FE+ (SM-X620) con Android 16 (API 36), 1.800 × 2.880 px a 320 dpi, o sea **900 × 1.440 dp**. Las capturas de tableta de la biblioteca y del lector cómodo usan ese tamaño, con `LectioScreenshots.options`, y el umbral de 700 dp se queda. Un AVD del mismo tamaño, `Lectio_Tableta`, para el recorrido. `instalar.sh` dice «la tableta» cuando es lo que hay conectado y, en una primera instalación, recuerda quitar las restricciones de batería (doc. 02 §7). **Instalar en la tableta y verificar el timing allí es del usuario** (criterio 8); su tasa de refresco no está medida todavía.
- **G — el cierre.** El CI entero, una vez en local, dio **514 suites y 5.223 tests** con un fallo y el estilo de `:data:library`, arreglados en `c93b486f`. Después, el barrido de `honestidad` —doce cadenas y una docena de plurales de las estadísticas—; el `auditor-datos` —el diccionario del paquete, que tenía que contar las sesiones de entrenamiento sin las de páginas y decir `reread_in_pages` exacta y con el mismo criterio que la sexta causa—; y una revisión ligera, que encontró **un defecto grave**: la ficha de al lado, en la tableta, mandaba las acciones del libro anterior con el identificador del nuevo, y podía gastar un texto reservado. Todo, arreglado en `cd1dc210`. Después, el recorrido del criterio 6 en el emulador, con cuatro arreglos de lo que se vio (`5457fd76`). Y estos documentos, los últimos (G405).

**El criterio de aceptación, punto por punto** (propuesto en el encargo, §5; 21-10-2026):

| Punto | Veredicto |
|---|---|
| 1. **Los fixtures EPUB** contra su `.expected.txt` en el CI, con capítulos, cursivas, separadores y portada | **Cumplido.** Cuatro fixtures generados de textos de dominio público: `epub3-capitulos` (EPUB 3, `nav.xhtml`, tres capítulos con títulos y subtítulos, cursiva, negrita, un cambio de escena, un epígrafe, la serie y su portada), `epub2-ncx` (EPUB 2, `toc.ncx`, un `* * *` y la portada por `<meta name="cover">`), `epub-notas` (notas, figura y lo oculto, sin portada) y `epub-drm`, que se rechaza por su DRM. Cada uno de los legibles contra su `.expected.txt` y su `.expected-styles.txt`, que fija las cursivas, la negrita, las citas, los cambios de escena y los títulos con su nivel; la portada, byte a byte (`EpubFixturesTest`). Y dos guardas de los propios fixtures: que los `.expected.txt` dicen lo que trae la fuente y no lo que dejó el extractor (`FixturesMatchExpectedTest`), y que los `.epub` son byte a byte los del generador (`FixturesMatchSourceTest`). Corren en `testDebugUnitTest`, que es parte del CI —desde el 17-10-2026, corrido en local— |
| 2. **Cómodo → «Entrenar desde aquí» → RSVP de corrido → parar → la misma palabra**, y la ficha y el inicio dicen lo mismo. Con test, y visto en el emulador | **Cumplido, con un límite.** Con test, como una cadena: la fila de `TrainFromHere` de `ComfortTrackerTest`; las dos mitades en `BookReaderViewModelTest`; `ReaderBridgeTest` (la palabra pedida, la sesión de la entrada tras la muerte del proceso y dónde se paró); el viaje de vuelta por la entrada de la navegación de verdad en `LectioNavGraphTest`; y `ComfortRoundTripTest`, donde la página, la ficha y el inicio dicen la misma palabra. **Visto en el emulador** (21-10-2026), en el móvil y en la tableta, con un capítulo **sin leer**: las páginas aterrizan donde paró el RSVP, y la ficha y el inicio dicen lo mismo. **El límite**: con un capítulo **ya leído**, las páginas aterrizan bien, pero la ficha y el inicio siguen en el marcador, porque releer no lo mueve (G582, doc. 07 §2.9). Es la regla de «Seguir» de la fase 9, no un fallo del puente, y queda como límite del criterio |
| 3. **Una sesión cómoda no entra** en ninguna serie, ni en el adaptativo, ni en la transferencia, ni en el análisis: un test por puerta. Un curado no se abre en cómodo por ningún camino | **Cumplido por dentro.** Un test por puerta desde la capa A —el adaptativo, la transferencia, la línea base, las estadísticas, el panel, la ficha, los totales del perfil y la exclusión del análisis— y, encima, `ComfortSessionGatesTest`, que pasa por todas ellas las sesiones que escribe el lector de verdad, sobre Room y no sobre dobles. `BookReaderIsolationTest` prohíbe al lector cómodo nombrar lo que mide (`SuggestedStart`, `ApplySessionOutcome`, `RecordBlock`, `ScheduleRetention`, la puerta de la presentación…). Un curado da «no disponible» en `OpenComfortBookTest` y en `BookReaderViewModelTest`, con el repositorio de sesiones intacto; quien lo decide es el lector con el texto delante, y las guardas de navegación hacen que al lector cómodo solo se llegue por su función de entrada. La sexta causa, con sus tests en `:domain` y en el paquete. No se ha probado en el emulador abrir un curado en páginas: no hay botón que lo intente |
| 4. **Los marcadores, subrayados y notas sobreviven** a exportar → restaurar en una base vacía, y salen en el paquete con su diccionario | **Cumplido por dentro.** Llegan al volcado y al paquete contra el esquema real (`RoomDataExporterTest`). El viaje entero de `RoomDataImporterTest` lleva un volcado con todas las tablas, las marcas incluidas, a una base **vacía**, lo vuelve a exportar y compara lista por lista, y una segunda restauración no escribe nada. Otros casos: las marcas de un texto que ya está con otro identificador entran colgando del de aquí, también si no se puede enlazar porque se troceó de otra forma, y una marca sin su texto no entra, no tumba la restauración y se cuenta. El plan las reparte con su cascada (`RestorePlanTest`), y `bookmarks.csv` y `highlights.csv` salen con su cabecera, su sección del diccionario y su entrada en `schema.json` (`ResearchBundleTest`). Una restauración no es una fusión: una marca borrada después de la copia vuelve al restaurar. **Ningún fichero real se ha restaurado** en un dispositivo |
| 5. **La migración 11 → 12** con datos dentro y el `12.json` en git | **Cumplido por dentro.** `MIGRATION_11_12`, una sola para la fase, con su caso en `MigrationTest` sobre una base de la v11 con datos, y el `12.json` en git desde la capa A (`3f843d4e`). Un volcado de la v11 se restaura con la misma subida que la migración. **Sin ejecutar con datos de verdad**: la tableta empieza limpia, y en el móvil la app no se llegó a abrir |
| 6. **El recorrido entero en un emulador de móvil y en uno de tableta**, en vertical: importar un EPUB, leer, subrayar, buscar, entrenar desde la página, volver y abrir el cuestionario del capítulo | **Cumplido salvo un paso** (21-10-2026). En el `Pixel_7` y en `Lectio_Tableta` (900 × 1.440 dp): importar un EPUB con su revisión, la ficha, leer en páginas, subrayar con nota, buscar, «Aa», «Entrenar desde aquí» y volver, atrás y los gestos, **sin un solo cierre**. **El paso que falta**: abrir el cuestionario del capítulo **con preguntas**, porque Ollama no corría en el PC; la pestaña «Preguntas» de la ficha sí se vio, y dice bien por qué no hay. Los guiones en español (G604, G637): ningún corte mal en unas quince páginas, sin llegar a ver un hiato partido. El recorrido dejó cuatro arreglos (`5457fd76`) y los límites de abajo |
| 7. **El CI entero en verde**, con el recuento | **Cumplido** (21-10-2026, en local): `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`, **CI entero en verde: 514 suites y 5.230 tests**, 0 fallos (el último recuento antes de la fase, el del 07-10-2026, era de 400 y 4.193). Desde el 17-10-2026 el CI de GitHub no corre, por petición del usuario |
| 8. **Del usuario:** Lectio instalada en la tableta con `instalar.sh`, la verificación de timing hecha allí y un capítulo de una novela suya leído en cómodo y en RSVP | **Pendiente, y es tuyo.** `bash scripts/movil/instalar.sh -s <serie>` —será una primera instalación; con el móvil también conectado hay que nombrar la tableta—; Lectio **sin restricciones** de batería y fuera de «Apps en suspensión» de One UI; la verificación de timing (§7), con su refresco y su panel; y un capítulo de una novela tuya, en páginas y en RSVP |

De los ocho: **cinco cumplidos** —el 1, el 3, el 4, el 5 y el 7, tres de ellos por dentro—, **uno con su límite** (el 2), **uno salvo un paso** (el 6) y **uno tuyo** (el 8). Lo que ningún test ni el emulador sustituyen es el 8: un libro tuyo en la tableta de verdad, con su timing verificado.

**Lo que la fase no deja, dicho para que no se lea de más:**

- **Nada de la fase se ha visto en un dispositivo de verdad.** Todo lo de arriba es de tests, de capturas de Robolectric y de dos emuladores.
- **Releer no mueve el marcador** (G582): con un capítulo ya leído, la ficha y el inicio no siguen a las páginas (criterio 2). Y leer en páginas un trozo sin leer que va por detrás del marcador lo mueve hacia atrás: manda la lectura más reciente.
- **«Fin del capítulo» casi nunca saldrá en el momento** (G632): las preguntas del capítulo esperan al PC después de leerlo. Las ofrece el índice en cuanto están.
- **Lo importado** —también lo de la carpeta vigilada— se abría al momento en el RSVP de corrido y movía el marcador, y atrás desde la ficha de debajo iba al inicio, no a la biblioteca; era `readImportedText` para toda importación, y quedó para que lo decidieras. **Resuelto el 22-10-2026** (doc. 09 G902): importar y pegar llevan a la ficha del texto, que sustituye a la pantalla de importar y desde la que se elige páginas o RSVP, y atrás vuelve a donde se empezó, el inicio o la biblioteca.
- **Había dos «Entrenar» en el inicio**, el del programa y el de la tarjeta de seguir, que llevan a sitios distintos. **Resuelto el 22-10-2026** (G903): el botón de la tarjeta de seguir y el de la ficha se llaman «Entrenar en RSVP».
- **El diálogo de parar el RSVP de corrido** decía «como al abrirlo desde la lista», de cuando la ficha tenía la lista de trozos (doc. 07 §2.8). Su texto decía ya «como al medirlo desde su ficha» desde los arreglos del 21-10-2026, con los documentos sin ponerse al día; desde el 22-10-2026 nombra los dos botones de la ficha (G903).
- **Del recorrido en el emulador**: un subrayado con nota lleva desde el 22-10-2026 un punto donde acaba (G904); un título sin espacios ya no viene del nombre del fichero, y la portada encoge la letra para que quepa su palabra más larga (G905); los versos de un epígrafe van sin guiones (G906). Sigue como estaba lo de Android: uno de cada ocho renglones justificados, más o menos, encoge mucho los espacios, y se evita quitando el justificado.
- **Sin probar todavía**: la carpeta vigilada en el emulador; TalkBack en el lector cómodo, sobre todo en las páginas de fin; los presupuestos de tiempo del diseño —la primera página, pasar página, volver tras «Aa», buscar— en un dispositivo; la biblioteca con muchos libros empezados o con una carpeta de Calibre de 2.000 entradas; y los colores en Android 14 o posterior, que sin Material You tienen que ser los de las capturas.
- **Los toques dentro de un panel** no reiniciaban el plazo de la pantalla encendida (G620): con un panel abierto diez minutos, la pantalla se soltaba. **Resuelto el 22-10-2026** (G907): tocar una hoja, o hacer algo en ella, cuenta como tocar la página.
- **Un cambio de «Aa» que no repagina**, sin sesión abierta, no reiniciaba la visita, y el primer fragmento siguiente podía llevar tiempo de la presentación anterior. **Resuelto el 22-10-2026** (G908).
- **Todas las cifras nuevas son conjeturas** 🟦 (doc. 01): las 1.000 palabras por minuto de la permanencia, los 10 minutos de una visita y de la pantalla, las 600 palabras y el 50–1.000 del ritmo, los 700 dp, el 42 % y los 360 dp de la tableta, los 3 niveles, las 2.000 entradas y los 5 minutos de la carpeta, y los ocho colores de las portadas.
### Los distractores de los ejercicios y del cloze (23-10-2026)

El usuario, tras entrenar, encontró dos cosas que se aciertan sin haber visto ni leído: en los ejercicios —el campo visual de la sesión corta, entre otros—, las opciones A–D eran palabras que no se parecían en nada; y en el cloze de un libro, un adjetivo entre tres sustantivos que no cabían en el hueco. Las preguntas de después de leer le parecían bien, con la petición de que preguntaran por cosas más importantes. Rama `ejercicios-campayo`, encima de los flecos de la fase 11. Las decisiones, **G919–G923** en doc. 09 §24; las conjeturas 🟦, en doc. 01 §2.21.

- **Las falsas de los ejercicios se parecen a la correcta** (`SimilarWords`, doc. 04 §8.1): de su longitud, con su marco —primera y última letra—, su silueta de astas y colas, y las letras de dentro al azar, que es lo que la pregunta mide; por peldaños, las tres del mismo, y nunca la correcta sin tildes. En el campo visual, las columnas, el flash de grupo, la fila de la palabra objetivo y «¿cuál no salió?». Es otra tarea: `GENERATOR_VERSION` sube a 2 y los umbrales de la 1 de esos cinco no se comparan con los de ahora —la serie, la tendencia y la tarjeta del panel los dejan fuera y lo dicen (G923)—; los de los otros cinco ejercicios siguen en su serie.
- **El cloze elige distractores con la forma y la clase de la palabra oculta** (`GrammaticalShape`, `SlotContext`, doc. 06 §3.1): la terminación, y la clase que el trozo deja adivinar por lo que cada palabra tiene a su izquierda, con la concordancia del determinante; sin tres así, el hueco no se pregunta.
- **Y pregunta por lo que importa**: las frases más centrales primero —también en la frase alterada—, las palabras del tema y las raras antes que las de paso, nada de gramática ni de mayúsculas, y sin repetir la frase que otro ítem enseña entera. La versión del generador local es `LOCAL_2`; los conjuntos ya guardados no cambian.

**Probado lo tocado, en local**: los tests de `:engine:drills` (con el vector fijo de la versión 2), `:domain`, `:qgen:local`, `:feature:stats` y `:feature:drills`, detekt y ktlint de los cinco módulos, y la captura `card_drill` regrabada por el noveno recuento de la nota. Sobre la lista de frecuencias y los doce textos del corpus se midió cuánto dan los peldaños (doc. 01 §2.21), no cómo se contestan: **nada de esto se ha visto en la tableta**, y los cortes de subida de los cinco ejercicios con falsas parecidas quedan sin recalibrar hasta que haya umbrales del usuario con la tarea nueva.

**La segunda vuelta, con ejemplos delante** (23-10-2026, **G924–G931** en doc. 09 §24). Antes de dar la primera por buena, el usuario pidió ver preguntas de verdad: se generaron cuestionarios sobre los veintitrés textos del corpus y tres fragmentos de EPUB, y opciones de los ejercicios sobre la lista real. De ahí ocho pulidos, aprobados enteros: los numerales con letras como forma propia del cloze; «no», «ya», «nunca», «siempre» como pista de verbo, y los infinitivos y gerundios con pronombre como lo que son; en un hueco de nombre, fuera lo visto dos veces sin determinante; más palabras que no son hueco; el conjunto respeta el reparto pedido y reparte lo que la inferencia deja libre de uno en uno entre el orden, el detalle y lo literal —la idea principal, que no había entrado en ningún texto, entra siempre que se genera—; la frase alterada cambia también una palabra de contenido por otra de su forma y su clase, y pasa de salir en cinco textos a salir en todos; el generador local recibe por fin la lista de frecuencias, sin la cual la rareza nunca había contado; y el conjunto de palabras de los ejercicios deja fuera lo que no tiene pinta de español (`v2`). Con el corpus, cada conjunto trae dos frases alteradas, un orden, dos huecos y la idea principal, más la trampa. **Probado lo tocado**: los tests de `:qgen:local` y `:data:sessions`, detekt y ktlint, la cobertura, la compilación de `:app` por el cableado de Hilt, y los cuestionarios de muestra vueltos a generar. La trampa sigue como estaba y se nota (doc. 09 §24): queda apuntada.

### Fase 12 — Registro de fuerza con cámara (abierta el 16-10-2026)

**Qué es.** Lectio pasa a tener dos instrumentos (doc. 00 §1): la lectura y **un registro de fuerza** para el gimnasio de casa del usuario. La tableta, fija en un trípode y de frente, graba con su cámara frontal; el PC del usuario analiza el vídeo en directo por la red local, como Ollama; y la tableta cuenta las reps, cierra las series, lee la carga por el grosor de los discos (desde la capa C2a; el encargo la leía por su color), pregunta lo dudoso en el descanso y guarda el registro. **No es un entrenador**: no propone cargas, no juzga la técnica y no promete nada (doc. 00 §4). Lo que el usuario decidió al encargarla, en doc. 10 §200–216; el encargo entero, en `docs/encargos/fase-12-fuerza.md`.

**Va en paralelo con la 11** (doc. 09 G757), en su rama, `fase-12-fuerza`, que sale de `origin/main` en la carpeta hermana `l12`. Lo único que las une —la entrada «Fuerza» del inicio y su ruta— va en la última capa, la G, cuando `main` tenga la 11. Hasta entonces a la sección se llega solo en Lectio dev, por un enlace profundo y un acceso directo (G761), y la tableta recibe solo Lectio dev, con `adb install -r` (G762). La numeración de esta fase —módulos, secciones, decisiones y preguntas— es **provisional hasta la capa G** (G760).

**Las capas** (encargo §4), una por commit o por grupo de commits y con el CI entero en verde antes de abrir la siguiente:

- **A. Identidad y datos.** Doc. 00 reescrito y las frases prohibidas de la fuerza; `:engine:strength`; `strength.db` en su v1; `strength_settings.pb`; y la fuerza en el volcado, la restauración, el paquete, el respaldo y la copia diaria.
- **B. Captura y enlace.** La cámara y la grabación local; el enlace con el PC (`:data:strength-remote`, el segundo módulo con `INTERNET`); la guarda de `CAMERA`; la primera pantalla, empezar y parar; el camino provisional a la sección; y en `pc/fuerza/` un servicio que solo recibe y guarda. Con ella, **Lectio dev en la tableta y las primeras sesiones reales**, que son el material del detector.
- **C. El detector**, en el PC: pose, ejercicio, reps, carga por el grosor de los discos (la C2a quitó el color, doc. 09 G853), técnica y confianzas, el mismo código para el directo y el fichero. Partida en tres: la C1 sin calibrar, la C2a con la carga sin calibrar, y la C2, que calibra las dos con las primeras sesiones.
- **D. La sesión en vivo**: el recuento, los pitidos, la pantalla grande, el descanso, lo dudoso, parar y la sesión interrumpida.
- **E. Registro, clips y panel**, con el peso corporal y la configuración de los discos.
- **F. Cierre**: las diez sesiones del criterio, la revisión adversarial y los documentos.
- **G. Integración** con la 11: la entrada del inicio, la numeración definitiva, `CLAUDE.md` y la de publicación en la tableta (G764).

**Criterio de aceptación** (el del encargo, §5):

1. **Diez sesiones reales seguidas** en el gimnasio del usuario con, como mucho, **una rep de más o de menos por sesión** antes de su corrección y **ninguna carga mal leída** entre las que el detector dio por seguras, medido desde `strength_doubt` y los orígenes de la carga, no de memoria. Desde la C2a la cuenta de las cargas tiene nombre: `LoadAudit`, sobre las sesiones revisadas en «Las cargas de hoy» (doc. 04 §9.9), con la misma regla escrita sobre los CSV en el diccionario del paquete.
2. Una sesión con el PC apagado se graba, se sube al encenderlo y da el mismo registro que en directo (un test del detector con el mismo fichero por las dos entradas).
3. Lo dudoso se pregunta en el descanso y lo no confirmado no entra en ningún total ni gráfico; y una sesión de fuerza no toca nada de la lectura —adaptativo, niveles, transferencia, sondas—. Un test por puerta.
4. `INTERNET` solo desde `:qgen:remote` y `:data:strength-remote`; `CAMERA` solo desde `:data:strength`; ningún otro `src/main` abre conexiones. Las dos guardas, probadas en negativo.
5. `strength.db` en su v1 con el `1.json` en git y su test de creación, y cada cambio de esquema posterior con su migración y su test con datos dentro; las tablas nuevas sobreviven a exportar → restaurar en una base vacía y salen en el paquete con su diccionario; y un volcado de antes de la fase se sigue restaurando.
6. El vídeo entero no existe en la tableta ni en el PC cuando el registro es definitivo; los clips sí, en el PC, y la tableta los enseña con el PC encendido y dice «el PC no responde» sin él.
7. El recorrido entero en el emulador de tableta, en vertical, con un servicio del PC de pega que reproduce un fichero: empezar, pitidos, pantalla grande, una duda, parar, el registro y el panel.
8. El CI entero en verde, con el recuento de suites y tests, y los tests de `pc/fuerza/` en un trabajo propio del CI.
9. **Del usuario:** el diámetro y el grosor de cada disco, medidos una vez (desde la C2a; el encargo pedía papel de color en los discos y una tarjeta de referencia en el rack), el servicio del PC arrancando con el PC, el cortafuegos abierto solo para el perfil privado, Lectio emparejada, y las diez sesiones.

**Estado.** **Capa A hecha el 16-10-2026**, en local y módulo a módulo, porque la fase 11 compila en la misma máquina: un contrato escrito antes del código, una crítica que lo cruzó con 38 hallazgos, cuatro tareas que escribieron sin compilar y una integración que compiló, corrigió y documentó después (doc. 09 G405). Lo que deja:

- **Doc. 00 reescrito** con la identidad de la fuerza —un registro, no un entrenador—, sus principios y **sus seis frases prohibidas**, que `ForbiddenClaimsTest` vigila desde antes de la primera pantalla (G797).
- **`:engine:strength`**, el módulo **46**: las series por la pausa, el ejercicio por voto, lo dudoso de las reps y de la carga, la carga desde los discos sin ningún tope fijo, el tope de preguntas, la reconciliación, los totales sin número parcial, el peso corporal vigente y el 1RM estimado (doc. 04 §9). 115 tests y el 100 % de sus líneas.
- **`strength.db` v1** con sus cinco tablas y su congelado, el `1.json` en git y su propio test de creación (doc. 03 §7); **`strength_settings.pb`**, con su manejador de fichero roto.
- **`:data:strength`**, el módulo **47** y dueño único de esa base, que el encargo traía en la capa B (G775).
- **La fuerza en el volcado**, como sección propia con su versión; **en la restauración**, con su transacción envolviendo la de la lectura y todo lo de una sesión entrando con ella; **en el paquete**, con cinco ficheros y su diccionario; **en Auto Backup**, con su guarda; y **en la copia diaria**, para que un día solo de gimnasio tenga la suya.

Del criterio, la capa A cumple **por dentro el punto 5** —la v1 con su `1.json` y su test de creación, la guarda que exige una migración por salto, el viaje de exportar a restaurar en una base vacía sobre bases de verdad, el paquete con su diccionario y un volcado de antes de la fase que se sigue restaurando—; lo que le falta es lo de siempre: ningún fichero real se ha restaurado, porque no hay todavía ni una sesión. Y la parte del punto 3 que no necesita pantallas: lo no confirmado no entra en ningún total (doc. 04 §9.4). Lo demás espera a las capas siguientes.

**Capa B hecha el 17-10-2026**, compilada con Gradle módulo a módulo y con el CI de GitHub: la app **graba, transmite y sube**, y el PC **recibe y guarda**. Con el mismo método que la A —contrato, crítica (14 hallazgos), dos oleadas de agentes sin compilar e integración—. Lo que deja (doc. 02 §8, doc. 07 §11, G798–G811):

- **La grabación**, con la cámara frontal y un códec H.264 propio, en un formato de registros (`LFZ1`) que se lee aunque el proceso muera a mitad, en `noBackupFilesDir`, y **la cámara en el proceso**, no en una pantalla.
- **El enlace**: `:data:strength-remote` (el módulo **48**), el segundo con `INTERNET`, solo `http` y solo en casa; el directo por WebSocket con sus huecos contados uno por corte; y la subida reanudable cuando el PC no tiene una copia exacta.
- **El servicio del PC** (`pc/fuerza/`), en Python, que recibe, guarda y responde, con su protocolo escrito para los dos lados (`protocol.md`), 224 tests y un trabajo propio en el CI; se instala fuera del repositorio y arranca con el PC.
- **Las primeras pantallas** (`:feature:strength`, el **49**): Fuerza, grabando, la sesión terminada y El PC, con «sin analizar» en cada sesión y sin recuento, porque el PC todavía no detecta; solo en Lectio dev (G761).
- **Guardas nuevas**: `CAMERA` solo desde `:data:strength`; `INTERNET` y el texto en claro solo desde los dos módulos de red, con `okhttp-android` solo junto al suyo; la entrada solo con la app depurable; y ningún código del APK con métodos de flujos de la API 33.

Del criterio, la capa B cumple **por dentro el punto 4** —las dos guardas, probadas en negativo— y **la mitad del 8**: los tests de `pc/fuerza/` ya corren en un trabajo propio del CI. **El 2 está a medias**: una sesión sin PC se graba y se sube, pero el «mismo registro que en directo» pide el detector, que es la capa C. **Lo que falta para seguir es del usuario y de la tableta**: instalar el servicio en el PC, abrir el cortafuegos, emparejar, y grabar las primeras sesiones, que son el material del detector. El recorrido de la capa se ha visto **en el emulador** —grabar, transmitir con una copia idéntica en el PC, grabar sin PC y subir después—, y no en la tableta: la cámara, el códec, el Keystore y la Wi-Fi de verdad los prueban las primeras sesiones (doc. 09 §20).

**Capa D hecha el 17-10-2026, antes que la C** (doc. 09 G812): la C, el detector, se escribe sobre sesiones grabadas de verdad, que todavía no había. Con un contrato criticado (12 hallazgos), tres oleadas de agentes y una integración, y desde ese día **sin CI de GitHub y probando solo lo tocado**, por decisión del usuario. Las decisiones, G812–G821 en doc. 09 §20.

- **El protocolo crece sin cambiar de versión** (G813): el PC manda lo que cuenta —`analyzer`, `rep`, `load` y `progress`, que es una promesa— y la tableta decide.
- **Un PC de pega** (`serve --replay`, G814) que reproduce un guion, aislado de los datos de verdad y que nunca deja una sesión definitiva: con él se prueba la D sin detector.
- **El motor en vivo** (G815): las series según llegan las reps, el juicio de cada serie y las respuestas, con la misma regla en todas partes.
- **La sesión en vivo** (G816): un actor por sesión que escribe cada serie con sus dudas en una transacción, la parada que espera lo último del PC y el registro **definitivo** solo con el directo completo.
- **Las pantallas y los pitidos** (G817): el recuento enorme, el descanso con el resultado arriba, la duda con cuatro botones, «Sesión terminada» con lo que quedó por preguntar, y un pitido por rep y otro por serie.
- **El acceso del PC, a demanda y por el cable USB** (G820): el PC del usuario no deja entrar nada de su red, y el servicio escucha solo en el propio PC mientras su ventana está abierta, con un túnel de `adb` hasta la tableta.

Del criterio, la capa D cumple **por dentro el 3** en su parte de lo dudoso —se pregunta en el descanso, y lo que nadie contesta queda «sin confirmar»— y deja preparado el **7**, que pide además el registro y el panel de la E y el recorrido en el emulador, que se hará al cerrar la fase. **La tableta del usuario** tiene Lectio dev de la capa B, emparejada por el cable: lo que falta para la C son **sus primeras sesiones de verdad**. El punto 9 cambia de forma, no de fondo: el servicio ya no arranca con el PC ni abre el cortafuegos, sino que se abre a demanda y va por USB.

**Capa E hecha el 17-10-2026**, también antes que la C y con el mismo método: un contrato criticado (12 hallazgos), tres oleadas de agentes y una integración, en local, sin CI de GitHub y probando solo lo tocado. Es lo que queda de una sesión (G822–G832):

- **Los clips, en el PC** (G822): un MP4 por serie, cortado de su mejor copia de la grabación, que la tableta descarga para verlo y borra al cerrarlo.
- **El borrado de la grabación entera** (G824, G827): solo de una sesión definitiva y solo con el clip de cada serie ya en el PC, primero en el PC y después en la tableta. Si falta algún clip, no se borra nada y la sesión se vuelve a subir.
- **El panel, el registro y los colores** en el motor (G823), sin guardar nada: el panel deja fuera lo dudoso y el modo de prueba, y saca la mejor serie y el 1RM solo de sesiones definitivas.
- **Las pantallas** (G825): todas las sesiones, el registro con sus clips y su corrección, el panel, y los discos con sus colores y el peso corporal (los colores y la foto los quitó la C2a, que pide el diámetro y el grosor: G865).

Del criterio, la capa E cumple **por dentro el 6** —la grabación entera se borra del PC y de la tableta en cuanto el registro es definitivo y el PC tiene el clip de cada serie; la tableta enseña los clips con el PC encendido y dice «el PC no responde» sin él— y trae lo que el **7** pide de pantallas: el registro y el panel. **Ninguna de las dos cosas se ha visto sobre una sesión real**, y no por descuido: sin detector ninguna sesión es definitiva, así que ni se corta un clip ni se borra un fichero de verdad; lo probaron dobles y el PC de pega. Quedan tres cosas: el servicio del PC que tiene instalado el usuario es el de la capa B y **no trae PyAV**, así que habrá que volver a ejecutar `instalar-acceso.ps1` antes de que el PC corte su primer clip; la tarjeta de referencia dice que el detector no existe, y esa frase la tiene que cambiar la capa C (la C2a quitó la tarjeta: G865); y la exportación y la restauración, que el encargo quiere «probadas de punta a punta» en esta capa, siguen probadas solo por dentro (capa A): sobre un fichero de verdad se probarán al cerrar la fase, con las sesiones del usuario.

**Recorrido del criterio 7 y revisión, el 17 y el 21-10-2026**, antes de la C. **El recorrido entero del punto 7 se hizo en el emulador de tableta** (AVD `Fuerza_Tableta`, con el PC de pega en `10.0.2.2:11436`): empezar, el recuento en vivo con sus pitidos, una duda contestada en el descanso, parar, «Sesión terminada», el registro y el panel, más una sesión interrumpida matando la app, «Todas las sesiones», el peso corporal y la lectura del color de un disco. Sin un solo defecto: **el punto 7 queda cumplido**, salvo lo que no puede verse sin detector —los clips y el borrado, que piden sesiones definitivas—. Después, **una revisión de seis lentes** dejó 24 hallazgos distintos que ningún test veía —el peor, que una respuesta podía borrar el nombre del clip de su serie— y sus arreglos (G833–G845), en `6aa603f2` y `19515ce3`. El usuario reinstaló el servicio del PC con ellos el 21-10-2026, con PyAV: el PC ya puede cortar clips. Lo que sigue es la C, que espera a sus primeras sesiones reales.

**Capa C1 hecha el 21-10-2026**, sin esperar a las sesiones (G846–G852): el detector entero sin calibrar, con RTMPose en la gráfica, el mismo código para el directo y para el fichero, y la pasada del fichero en la tableta. Del criterio, cumple **por dentro el 2** —una sesión sin PC se graba, se sube y el PC la analiza con el mismo código que el directo, con un test que exige los mismos eventos de las dos entradas— salvo que, sin calibrar, ninguna queda definitiva. **Lo que falta es la C2**: calibrar las cifras y leer la carga sobre las primeras sesiones reales, que el usuario todavía no ha grabado. Para que su PC analice, tiene que volver a ejecutar `instalar-acceso.ps1`, que esta vez baja ~2 GB (las librerías de CUDA y los modelos).

**La C1, probada de punta a punta en el emulador de tableta el 21-10-2026**, contra el servicio de verdad analizando con la gráfica (en un puerto y una carpeta de prueba): un directo de 51 s —el PC analizó 771 fotogramas, no encontró a nadie delante de la cámara emulada y no contó ninguna serie, y la sesión quedó provisional por el detector sin calibrar—; y una sesión grabada **sin PC**, que al volver el PC se subió, el PC analizó entera en segundo plano y la tableta recogió y aplicó al volver a abrir Fuerza, también provisional. La del modo de prueba del 17 no se tocó, y las que el PC nuevo no tenía se volvieron a subir para analizarlas. Un defecto, arreglado (`dbc4425a`): el registro de la grabada sin PC decía «en vivo no se contó ninguna serie». **Lo que el emulador no puede probar es una rep**: su cámara no tiene a nadie delante, así que el recuento del detector solo lo cubren las posturas sintéticas de los tests del PC hasta las primeras sesiones de verdad.

**Capa C2a hecha el 21-10-2026**: la carga, **por el grosor de los discos y sin colores**, porque el usuario lo pidió así ese día —sus discos tienen todos el mismo diámetro y no quiere pegar papeles— (doc. 09 G853–G885). Un panel de tres diseños con tres jueces, una síntesis, un crítico (30 problemas, todos arreglados en el contrato), tres agentes sin compilar y una integración (`c3750dfe`, `e8d320a0`); después, una revisión de seis lentes con 21 hallazgos confirmados y sus arreglos (`fca9c8bd`, `cf07fa5b`). Probado lo tocado: pytest del PC (612) y, en la tableta, los tests de los módulos cambiados, Kover, las capturas, las guardas de cadenas, detekt, ktlint y `assembleDebug`. Lo que deja:

- **El lector de los discos en el PC** (`detector/discs/`, solo NumPy): con la barra quieta en los soportes mide el ancho del canto de cada pila con el diámetro común como regla, y manda la carga más probable con sus alternativas y, aparte, si son **los mismos discos** que en su lectura anterior (G853, G854). Solo lee una barra que ha visto en los ganchos —soltada o sacada hacia arriba— (G856), un toque nunca certifica nada (G857), y no guarda ni aprende nada (G864).
- **La tableta decide**: lee lo que puede (umbral 0,95, G855), **arrastra** lo que no cambió (`CARRIED`, sin preguntar) y pregunta lo demás con las alternativas del PC y «como en la serie N» entre los botones; una respuesta de la carga pasa a las arrastradas que la siguen, así que normalmente **se pregunta una vez por cambio de discos** (G860); una racha larga sin tocar los discos acaba preguntándose otra vez (G875).
- **«Las cargas de hoy»** al terminar, y la misma tarjeta en el registro: «Están bien» o «Corregir», y la cuenta de la sesión con `LoadAudit` (G861).
- **«Discos y peso corporal»**, sin foto, colores ni tarjeta: el diámetro —con «El mismo en todos»— y el grosor de cada peso, y qué cargas costará leer (G865).
- **Sin cambio de esquema**: `strength.db` sigue en la v1; el umbral va en un campo nuevo de `strength_settings.pb`.

Del criterio, la C2a hace **medible por dentro el 1** en su mitad de la carga: `LoadAudit` cuenta, por serie de barra, si el detector la dio por segura, si el usuario la revisó y si estaba mal; el registro de cada sesión lo enseña en una línea, y el diccionario del paquete escribe la misma cuenta sobre los CSV con **las sesiones que entran**: las de un analizador `+discos-grosor` que no es del modo de prueba, con su umbral congelado en 0,95 o más (una abierta antes de la C2a guarda 0,80 y no entra). **Cumplido no está**: no hay ni una sesión real, y todo el lector está probado sobre escenas sintéticas —300 al azar, ninguna segura con la suma mal—. Amplía el **2** a las cargas: el mismo fichero da los mismos `load` por el directo de una conexión sin huecos y por la pasada del fichero, con su test. El **8**, como desde el 17-10-2026, solo con lo tocado y sin el CI de GitHub. El **7** sigue cumplido, y **el recorrido de la carga en el emulador**, con `guion-grosor.jsonl` —leer la 1, arrastrar la 2 sin preguntar, preguntar la 3, corregir la 1 y ver en el registro que la 2 tomó la corrección—, se hizo el 21-10-2026 y salió entero. Y cambia el **9**: el papel de color y la tarjeta de referencia ya no hacen falta.

**Lo que le pide al usuario**, y es lo único nuevo:
- **Una vez, unos cinco minutos**: en «Discos y peso corporal», el diámetro de los discos —«El mismo en todos»— y el grosor de cada peso en el canto, en centímetros con un decimal, con una cinta o una regla. La pantalla dice en el acto qué cargas costará leer.
- **Poner al día el PC y la tableta**: volver a ejecutar `instalar-acceso.ps1`, que copia el lector de los discos, y la Lectio dev de esta rama en la tableta, con `adb install -r` (G762).
- **En cada sesión, nada nuevo**: que se vean los dos extremos de la barra, cargar dentro del encuadre y dejar la barra un segundo en los soportes antes de levantarla. Ayuda, sin pedirlo, soltar la barra en los ganchos tras agarrarla la primera vez y apartar las dos manos —más de unos 18 cm de la barra con discos de 450 mm, los ±0,4·H 🟦 de `touch_vertical_h`— durante medio segundo, con los discos quietos; reajustar el agarre no basta, porque las muñecas no se apartan tanto (G872). O sacarla subiéndola, que es como se saca. Así la primera serie de cada ejercicio tiene su lectura.
- **Contestar** en el descanso cuando cambie los discos y el PC no esté seguro —normalmente una vez por cambio—, y **en las diez primeras sesiones, revisar siempre «Las cargas de hoy»**, o la misma tarjeta en el registro si la sesión recibe sus series después: con eso se comprueba el detector.
- **Y saberlo**: sin calibrar, en las primeras sesiones casi toda carga nueva se preguntará, y con más de tres preguntas la sesión será «poco fiable»; las series que repiten carga, no. Lo arregla la C2, con lo que conteste.

**La C2, primera entrega, el 22-10-2026** (G909–G913), con las dos primeras sesiones reales del usuario: el detector ve colgado por las manos en la barra y no cuenta como sentadilla lo que se hace andando (doc. 04 §9.10); el PC vuelve a analizar al arrancar las grabaciones cuyo análisis es de otro analizador, y la versión del servicio sube a 0.2.0; y Fuerza vuelve a preguntar al PC y a pedir el análisis sola. Las cifras del antes y el después, en doc. 09 §20. **Sin tocar**: las confianzas y el umbral de 0,80, y la escala que cambia dentro de una rep con la cámara en el suelo (la cuarta dominada de la sesión de 34 s), que esperan a la tercera sesión, con la cámara a la altura de la cadera, como pidió el usuario.

**La C2, segunda entrega, el mismo día** (G914–G918): el detector rellena lo que el registro preveía desde la capa A —el recorrido y la velocidad de la subida de cada rep, con el disco de 20 kg en los soportes como escala, y si llegó arriba (y abajo, en las dominadas)— sin juzgar nada (doc. 04 §9.11), y el registro de la tableta despliega las reps de cada serie con lo medido y «sin medir» en lo demás (doc. 07 §11.12). El servicio pasa a 0.3.1 y reanalizó las dos grabaciones en el PC del usuario: las mismas reps en los mismos instantes, ni un centímetro —las cabeceras van sin el diámetro de los discos—, y las marcas: en las dominadas, las dos «arriba no» son las dos parciales que el usuario contó; en las sentadillas, «no» en la primera de cada serie, en la que el usuario abre los pies tras salir del rack. **Los centímetros no se dan por buenos** hasta la tercera sesión, con la cámara a la altura de la cadera y el diámetro de los discos escrito en «Discos y peso corporal»: la escala es la del plano de los soportes (G914).

**En `main` el 21-10-2026, sin cerrar** (G887–G890): la capa G trajo `main` —con la 11 y los tres ejercicios de Campayo— y la fase entró en él, con sus decisiones renumeradas a G757–G886. La entrada «Fuerza» del inicio llegó después, el mismo día (G891); de la G queda instalar la de publicación en la tableta. Y quedan la **C2** y la **F**, que piden sesiones reales: el criterio sigue como lo dejó la C2a.

### 8.1 Camino corto

Si hay que recortar, el mínimo que sigue siendo un entrenador honesto es **0 → 1 → 2 → 3 → 5**. Unas diez semanas a tiempo parcial. Con eso hay: lectura RSVP y ORP con timing verificado, importación de PDF, medida de comprensión con corpus curado, y adaptación de velocidad basada en comprensión. Todo lo demás es ampliación.

Lo que **no** se puede recortar sin que el proyecto deje de ser lo que dice ser: la fase 3 (sin medida de comprensión esto es un lector RSVP) y la verificación de timing de la fase 1 (sin ella, los números son decorativos).

---

## 9. Riesgos

| Riesgo | Probabilidad | Impacto | Mitigación |
|---|---|---|---|
| El corpus curado no se llega a escribir | **Alta** | **Muy alto** | Empezar en fase 2. Usar LLM para borradores + revisión humana. Reducir a 12 textos para el MVP |
| El corpus se escribe pero se agota: las medidas comparables consumen variantes nunca usadas más deprisa de lo que se escriben | Media (era alta) | **Muy alto** | Presupuesto explícito en doc. 06 §2.5, con dos experimentos (B y D), promoción a calidad A y reparto de variantes decidido (doc. 10 §176d y §177d) |
| El timing no es fiable en algún dispositivo | Media | Alto | Verificación obligatoria; marcar sesiones inválidas; avisar del ahorro de batería |
| Las preguntas heurísticas son demasiado ruidosas | **Alta** | Alto | No usarlas nunca en líneas base ni experimentos; ponderar por calidad; preferir "no medido" a medir mal |
| La conclusión experimental es "nada de esto me sirve" | Media | **Bajo** | Es un resultado válido y el proyecto está diseñado para poder darlo. La alternativa —no poder saberlo— es peor |
| Alcance excesivo, el proyecto se abandona | **Alta** | **Muy alto** | Cada fase entrega algo usable; camino corto definido; v1 propuesta en fase 5 |
| PdfBox-Android engorda o se estanca | Media | Medio | Aislado en su módulo; ComposePdf/pdfium como alternativa evaluada |
| Los ejercicios mejoran sin transferirse | **Alta** | Medio | Se mide y se dice. Es justamente lo que la app existe para detectar |

El riesgo más serio no es técnico. Es el alcance: hay aquí trabajo para muchos meses y el entusiasmo inicial rara vez llega hasta la fase 8. Por eso la fase 3 está colocada donde está — es el punto en el que la app deja de ser un juguete y empieza a decir algo cierto — y por eso el camino corto existe.
