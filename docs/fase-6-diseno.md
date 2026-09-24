# Fase 6 — diseño de trabajo (contratos entre tareas)

> **Documento temporal.** Fija los contratos que comparten las tareas de la fase 6 para que se puedan
> hacer en paralelo. Al cerrar la fase se reparte en su sitio —doc. 02 (flujo y módulos), doc. 03
> (esquema v7), doc. 04 §8 (motor de ejercicios), doc. 07 §4–§7 (pantallas y sesiones), doc. 09 §13
> (las decisiones G141 en adelante)— y este fichero se borra. Si una tarea descubre que un contrato de
> aquí no se sostiene, **no lo cambia por su cuenta**: lo dice en su informe, con el motivo.
>
> Las decisiones de la apertura (23-09-2026) están en la cabecera de doc. 10; el criterio de
> aceptación, en doc. 08 §8.

## 1. Vocabulario

| Término | Qué es | Dónde vive |
|---|---|---|
| **Sesión** | Lo que el lector empieza y termina de una vez: una lectura libre, una sesión completa, una corta, la línea base. Tiene una fatiga y un resumen | `session` |
| **Paso** | Un bloque del plan de doc. 07 §7.1–7.2: el calentamiento, una lectura, un ejercicio, unas preguntas. Tiene su propio texto, trozo, configuración congelada, modo, WPM, papel, estado y resultado | `session_step` (nueva, v7) |
| **Fragmento** | Lo que hoy es una fila de `session_block`: el trozo de un paso entre dos puntos de guardado (G17). Un paso de lectura interrumpido deja varios | `session_block` + `stepIndex` |
| **Tramo** | Lo leído a un WPM dentro de un fragmento (G1) | `block_segment`, sin cambios |

Doc. 07 llama «bloque» a lo que aquí es un **paso**, y doc. 03 llama «bloque» a lo que aquí es un
**fragmento**; la confusión viene de G17 (fase 1). En el código: `SessionStep*` para el paso,
`*Block*` sigue siendo el fragmento.

## 2. Modelo de datos (`lectio.db` v7)

**Una sola forma para todas las sesiones: toda sesión tiene pasos.** La migración crea el paso 0 de
cada sesión existente copiando de su sesión (texto, trozo, configuración, resultados) y pone
`stepIndex = 0` en sus fragmentos y en sus respuestas. Eso no es un centinela sino un hecho: hasta la
v7 toda sesión leía un texto con una configuración (G12).

**Sesiones `READING`: el repositorio mantiene el paso 0 como espejo de la sesión.** `create(session)`
inserta también el paso 0; `update(session)` lo actualiza en la misma transacción; `close(session)`, el
cierre que suma la sesión al perfil, lo cierra con ella en la suya; `saveBlock` guarda el fragmento con
`stepIndex = 0`. Así el código que hoy escribe la sesión (lector libre, modo 1,
cuestionario) no cambia, y las consultas que pasan a leer pasos (progreso de la biblioteca,
estadísticas, niveles) ven también las sesiones nuevas de un solo texto. Las sesiones con plan
(`FULL`, `SHORT`, `BASELINE`) **no** tienen espejo: sus pasos los escribe el dominio.

### 2.1 Tablas y columnas nuevas

- **`session.planKind`** (`SessionPlanKind`, TEXT NOT NULL; en la migración `'READING'`).
- **`session_step`** — PK `(sessionId, stepIndex)`; FK `sessionId` → `session` CASCADE; índices `textId`,
  `segmentId`, `(sessionId, status)`. Columnas:
  - identidad y plan: `kind: BlockKind`, `mode: ReadingMode`, `status: StepStatus`, `skipReason:
    StepSkipReason?` (por qué un `SKIPPED` no se hizo, §3.4; null en los demás), `plannedMillis: Long`
    (los minutos orientativos de doc. 07; 0 en los pasos migrados), `forLevel: Boolean` (su comprensión
    es la que cuenta para el nivel), `role: String` (nombre de `SessionRole`, o `"UNKNOWN"` como la sesión);
  - lectura: `textId: String?`, `segmentId: String?`, `textGenre: TextGenre?`, `textDifficultyScore: Double?`,
    `difficultyFormulaId: String?`, `targetWpm: Int?` (el WPM que fijó el plan; null en los pasos sin
    ritmo impuesto y en los migrados), `@Embedded(prefix = "cfg_") config: SessionConfigSnapshot` (no nulo:
    en los pasos que no leen, copia del de la sesión);
  - ejercicio: `drillType: DrillType?`;
  - preguntas: `aboutStepIndex: Int?` (el paso de lectura del que pregunta), `delayBucket: DelayBucket?`,
    `questionCount: Int?` (cuántas enseña), `questionSetId: String?` (el de la primera de `questionIds`,
    que es la referencia: la línea base junta dos variantes), `questionIds: List<String>` (JSON con el
    conversor existente; vacío hasta que se preparan);
  - resultado (se escribe al terminar; en los migrados, copia de la sesión): `startedAt: Instant?`,
    `completedAt: Instant?`, `completed: Boolean` (la lectura llegó al final; el ejercicio terminó),
    `wordsPresented`, `charsPresented`, `syllablesPresented`, `activeMillis`, `nominalMillis`, `nominalWpm`,
    `achievedWpm`, `backtrackCount`, `timingValid`, `timingJitterP95Nanos`, `extractionQualityLow`,
    `excludedFromAnalysis`, `comprehension: Double?`, `comprehensionCorrected: Double?`,
    `effectiveWpm: Double?`, `scoreFormulaId: String`, `accuracy: Double?` (ejercicios).
- **`session_block.stepIndex`** (INT NOT NULL; `0` en la migración) e índice `(sessionId, stepIndex)`.
- **`answer.stepIndex`** (INT, nulable; `0` en la migración) y **`answer.answeredAt`** (INTEGER, nulable;
  null en las filas anteriores: no se registró). **Las respuestas cuelgan del paso de lectura del que
  preguntan**, no del paso de preguntas: la inmediata y la de 10 minutos del bloque 4 llevan el
  `stepIndex` de la lectura del bloque 4, y las distingue `delayBucket`.
- **`drill_result`** — PK `id`; `sessionId: String?`, `stepIndex: Int?` (null en la práctica libre),
  `drillType`, `level: Int`, `seed: Long`, `wordPoolId: String`, `configJson: String` (el `DrillConfig`
  congelado), `frameNanos: Long`, `displayRefreshHz: Float`, `deviceModel: String`, `appVersionCode: Int`
  (la práctica libre no tiene sesión de la que sacarlos), `fixationFrames`, `maskFrames`,
  `trialCount` (**todos** los ensayos, marcados incluidos: las filas de `drill_trial`), `correctCount`
  (aciertos de los que cuentan), `staircaseTrialCount` y `staircaseCorrectCount` (los que cuentan **y**
  mueven la escalera —los que no fueron a la izquierda, `side != 'LEFT'`— y sus aciertos: su tasa es la que
  lee la regla de parada de niveles, §6, y van en recuentos y no en tasa para comprobarlos exactos contra
  las filas y para distinguir «no hay tasa» de un cero), `flaggedCount`, `meanResponseMillis: Double`,
  `thresholdEstimate: Double?` (en las unidades del parámetro), `thresholdUnit: String`,
  `thresholdMillis: Double?` (si el parámetro es una exposición), `thresholdCensoring: String` (`NONE`,
  `AT_FLOOR` o `AT_CEILING`: el umbral que toca un extremo se guarda como tal, §6), `censoredAtHardEnd: Boolean` (lo que lee la regla de niveles),
  `countedReversals: Int`, `stopReason: String`, `accuracy: Double` (`correctCount / (trialCount −
  flaggedCount)`: el acierto de la pasada, el que se enseña, **no** el que decide la parada),
  `timingValid: Boolean`, `eccentricityDeg: Double?` (**no** es un resultado: en el campo visual, el tope de
  la escalera; en las columnas, su separación, en grados), `eyeDistanceMethod: EyeDistanceMethod?`,
  `eyeDistanceCm: Double?`, `startedAt`, `completedAt`. Índices `completedAt`,
  `drillType`, `sessionId`. (Las columnas de la censura, la parada, el dispositivo y la versión, y
  `session_step.skipReason`, las añadió la revisión de la tarea B: §3.4 y §6 las prometían y la lista no
  las tenía.)
- **`drill_trial`** — PK `(drillResultId, trialIndex)`; FK → `drill_result` CASCADE. `parameterValue: Double`,
  `stimulus: String` (descripción legible y reproducible), `expected: String`, `given: String?`,
  `isCorrect: Boolean`, `responseMillis: Long` (medido con `nanoTime`), `plannedStimulusFrames: Int`,
  `shownStimulusFrames: Int`, `stimulusNanos: Long`, `maskNanos: Long`, `flagged: Boolean`,
  `flagReason: String?`, `eccentricityDeg: Double?`, `side: String?` (`LEFT`/`RIGHT`/`CENTER`),
  `drivesStaircase: Boolean` (movió la escalera, o la habría movido de no estar marcado: lo que decidió el
  motor, y lo que cuenta `staircaseTrialCount`; **no** se deduce del lado, que hoy dice lo mismo pero es otra
  cosa).

`drill_result` y `drill_trial` van en `lectio.db` (son la medida, no una auditoría del timing). Las
consultas del dashboard y el paquete de investigación leen los pasos (doc. 03 §5 y §6: `steps.csv` y
`drill_trials.csv`, la curva y la comparación entre modos desde `session_step`).

### 2.2 Reglas de la migración 6 → 7

- Sin `UPDATE … FROM` (SQLite 3.33; la API 26 trae 3.18): subconsultas correlacionadas o
  `INSERT … SELECT`. Sin recrear tablas con claves ajenas colgando.
- El paso 0 de cada sesión: `kind` = el del primer fragmento de la sesión si lo hay, o el que corresponde
  a su modo; `status` = `DONE` si la sesión está cerrada, `PENDING` si está abierta; `completedAt` =
  `endedAt`; `forLevel` = `plannedBy = 'LEVEL_PROGRAM'`; `targetWpm` NULL; resultados copiados de la
  sesión.
- Test de migración con fixtures de fragmento, tramo, evento y respuesta (hoy no existe ninguno de
  `session_block`): nada se borra en cascada, cada paso 0 cuadra con su sesión campo a campo.

## 3. Los planes

Una sesión con plan nace con **todos** sus pasos escritos (`PENDING`), en una transacción, y el plan no
cambia después. Los minutos son orientativos (decidido al abrir la fase).

### 3.1 `FULL` — sesión completa (doc. 07 §7.1)

| Paso | Bloque de §7.1 | `kind` | `mode` | Qué |
|---|---|---|---|---|
| 0 | 1 | `WARMUP` | `PERIPHERAL_DRILL` | 2 min, saltable (§120 b+d) |
| 1 | 2 | `FIXATION` | `GUIDED_FIXATIONS` | un trozo, guía 3, sin preguntas |
| 2 | 3 | `VISUAL_FIELD` | `PERIPHERAL_DRILL` | ejercicio de campo visual con escalera |
| 3 | 4 ó 5 | `RSVP` o `RSVP_ORP` | `RSVP` / `RSVP_ORP` | primero del par |
| 4 | — | `TEST` | `COMPREHENSION_TEST` | 3 inmediatas sobre el paso 3 |
| 5 | 5 ó 4 | el otro | el otro | segundo del par: mismo WPM, trozo siguiente del mismo texto |
| 6 | — | `TEST` | `COMPREHENSION_TEST` | 3 inmediatas sobre el paso 5 |
| 7 | 6 | `CHUNKED` | `CHUNKED` | un trozo, palabras por fijación del nivel, sin preguntas (cierra G133) |
| 8 | 7 | `REAL_TEXT` | `GUIDED_FIXATIONS` | el texto del nivel, guía del nivel; `forLevel = true` |
| 9 | 8 | `TEST` | `COMPREHENSION_TEST` | `questionsPerBlock` inmediatas sobre el paso 8 |
| 10 | 9 | `TEST` | `COMPREHENSION_TEST` | retención: las 3 guardadas del paso 3, `MIN_10` |

Después, fuera del plan: fatiga (cuatro escalas y la subvocalización, porque hay palabra a palabra y
grupos) y resumen.

- **Orden del par**: con un contador (sesiones `FULL` empezadas antes), par → RSVP primero, impar →
  RSVP+ORP primero. Sin sorteo. La retención es siempre del **primero** del par (el retraso mayor), así
  que alterna sola entre las dos condiciones.
- **Mismo WPM**: los dos pasos del par llevan el mismo `targetWpm` (el del bucket palabra a palabra ×
  género del texto) y el lector **no deja cambiar la velocidad** en ellos: el par es la condición de
  doc. 07 §7.1. En el resto de pasos de lectura, sí.
- **Textos**: los pasos 1, 3, 5 y 7 leen trozos sin leer **seguidos** del mismo texto, propio si lo hay
  (`source != CURATED`), empezando por el de «Seguir leyendo»; el par necesita dos trozos seguidos del
  mismo texto. El paso 8 lee lo que pide el nivel (`PlanProgramSession` de la fase 5): en los niveles
  1–5, el trozo siguiente de ese mismo texto; en los 6–9, un texto completo. Sin texto propio se usan
  curados no reservados; sin nada, «Entrenar» dice qué falta.
- **WPM y papel de cada paso**: `SuggestedStart(género del texto del paso, modo del paso)`, una vez, al
  planificar. El sondeo solo puede caer en un paso que tenga preguntas; los pasos sin preguntas van
  siempre `STANDARD` al objetivo del bucket.

### 3.2 `SHORT` — sesión corta (doc. 07 §7.2)

| Paso | `kind` | Qué |
|---|---|---|
| 0 | `WARMUP` | 1 min, saltable |
| 1 | rotatorio | por contador: `VISUAL_FIELD` → `DRILL` (el siguiente de los seis de procesamiento, otro contador) → `FIXATION` (un trozo, guía 3) |
| 2 | `REAL_TEXT` | el texto del nivel en el modo 5 con su guía; `forLevel = true` |
| 3 | `TEST` | 4 inmediatas sobre el paso 2 (con un conjunto curado, las 6 de la variante: medio conjunto se perdería) |

Fatiga con dos escalas (visual y mental) y resumen.

### 3.3 `BASELINE` — línea base (doc. 10 §84d y §85b)

| Paso | `kind` | `mode` | Qué |
|---|---|---|---|
| 0 | `REAL_TEXT` | `CONVENTIONAL` | texto 1 de la ronda, 5 min |
| 1 | `TEST` | `COMPREHENSION_TEST` | 10 inmediatas sobre el paso 0 |
| 2 | `REAL_TEXT` | `CONVENTIONAL` | texto 2 de la ronda, 5 min |
| 3 | `TEST` | `COMPREHENSION_TEST` | 10 inmediatas sobre el paso 2 |
| 4 | `VISUAL_FIELD` | `PERIPHERAL_DRILL` | campo visual con escalera |
| 5 | `DRILL` | `PERIPHERAL_DRILL` | elemento distinto (`ODD_ONE_OUT`) |

Unos 20 minutos, los de §84d. Lo planifica `PlanBaselineSession`, lo escribe `StartTrainingSession` y lo
lleva el mismo anfitrión que la completa y la corta (§4).

- **Ningún paso es `forLevel`** y la sesión nace **sin nivel**, con `plannedBy = BASELINE`: se mide antes
  de entrenar (§83b), así que no cuenta para ningún nivel ni alimenta la curva (`countsForLevelIn`,
  `feedsCurve`). Lo «principal» de su fila —género y dificultad del texto, configuración congelada, WPM de
  partida y papel— sale de su **primera lectura**, que es lo que `TrainingPlan.Ready.principal` devuelve
  cuando no hay paso del nivel.
- **Los dos textos leen en el modo 1, en una columna y sin marcapasos**, con la misma configuración
  congelada (`conventionalPage`) y **sin `targetWpm`**: es la condición de control (doc. 07 §2.4), y el
  ritmo lo pone quien lee, que es lo que se mide. La fila de la sesión lleva WPM pedido 0, como una
  lectura libre del modo 1.
- **Los textos son los reservados de la ronda**: los del corpus con `reservedFor = BASELINE` (doc. 06
  §2.2) que **no se han leído**, dos de géneros distintos (§84b), en orden estable por género e
  identificador. Cuál toca a cada ronda sale de lo que queda sin leer y no de una lista de identificadores:
  leer uno lo gasta, y a la segunda ronda le quedan los otros dos. Con el corpus del MVP eso es `div-002` y
  `nar-004` la primera ronda y `div-004` y `nar-005` la segunda; la tabla de
  `docs/corpus/borradores/validacion-a4.md` anotaba la pareja al revés y **el corpus no lleva ese dato**,
  así que el reparto lo decide lo que queda (nota en ese documento). **Empezar a leerlo ya lo gasta**: la
  lectura del modo 1 marca su paso al abrirse (`markStepStarted`), porque media lectura contamina la
  medida inicial igual que una entera y sin esa marca el modo 1 no dejaba ningún rastro hasta «he
  terminado». Sin dos así, el plan dice cuántos hay de
  los que pide (`TrainingPlan.Missing.baseline`).
- **Las preguntas son las dos variantes del texto a la vez, sin reparto** (doc. 06 §2.4 y §7): una medida
  comparable son 10–12 ítems, y partir un conjunto perdería la mitad para siempre. `PrepareStepQuestions`
  las pide todas (`CuratedSource.findAllUnused`), las enseña variante a variante —cada una en su orden,
  porque el `orderIndex` se repite entre conjuntos— y deja **una sola trampa**, la de la primera: dos
  medirían lo mismo dos veces (G61). El `questionSetId` del paso es el de la primera, que es la referencia
  (§2.1), y `questionCount` queda con los ítems que puntúan de verdad. Ningún paso de línea base tiene
  retención.
- **Las rondas** (§85b): la que toca es la número de líneas base **medidas** más una, hasta dos. La segunda
  se ofrece a los siete días de la primera y no se impone. **La contaminación no se guarda en ninguna
  columna**: «se entrenó entre las dos rondas» es un hecho de las sesiones que hay en medio —cada una con
  su `startedAt` y su `plannedBy`—, y se deduce de ellas (`BaselineRounds.contaminatedBetween`, entre la primera ronda y la segunda o, sin ella, ahora); una columna
  que lo repitiera podría acabar diciendo lo contrario que ellas, y el paquete de investigación (doc. 03
  §5) exporta las sesiones, así que allí se ve igual.
- **Lo que deja en el perfil** (`RecordBaseline`, desde `ApplySessionOutcome`): `baselineWpm`,
  `baselineComprehension` y `baselineMeasuredAt`, **solo** si las dos lecturas están medidas y dentro del
  análisis (`isMeasuredIn`), y solo la primera vez —la primera ronda es la referencia—. El WPM es la media
  de las dos lecturas 🟦 y la comprensión, la media de sus brutas. Hasta A5 la regla de oro no admite las
  preguntas del corpus, las dos lecturas quedan sin comprensión y **el perfil no escribe nada**: la sesión
  se guarda igual, y la pantalla lo dice antes de empezar y al terminar (doc. 07 §6).

### 3.4 Preguntas de los pasos `TEST`

- Se preparan **al llegar al paso** (no al planificar), con `PrepareQuestions` sobre el trozo del paso de
  lectura del que preguntan, y se guardan en el paso (`questionSetId`, `questionIds`) en la misma escritura
  que las marca preparadas, para que retomar enseñe las mismas.
- **Reparto 3 + 3 del par**: se piden 6 al generador. Las inmediatas son las de posición par del conjunto
  ordenado (0, 2, 4) y las guardadas las impares (1, 3, 5): el generador ordena por tipo, y tomar las tres
  primeras daría a la inmediata los literales y a la retención las de idea principal. Con 5 ítems, 3 + 2;
  con 4, 3 + 1 y **sin retención** (un ítem no mide nada): el paso de retención queda `SKIPPED` con su
  motivo. La trampa va con las inmediatas. Al preparar el paso 4 se escriben a la vez los `questionIds`
  del paso de retención.
- **Tres ítems por paso**: la comprensión de cada paso del par se guarda (es el dato), pero el resumen la
  enseña como recuento —«2 de 3»—, no como porcentaje, porque con tres ítems un porcentaje finge una
  resolución que no hay. Para el adaptativo, el par es **una** observación (§5). En las estadísticas, las
  lecturas del par **no entran en las medias por modo**, que son porcentajes: van aparte, en recuento por
  modo (doc. 07 §8, revisión de la tarea G1).
- La comprensión del paso se escribe en el paso de **lectura** (`comprehension`, `comprehensionCorrected`,
  `effectiveWpm` con el `achievedWpm` de ese paso). Las respuestas y el paso, en una transacción. Solo la
  escriben las **inmediatas**: la retención (paso 10) se completa sin paso de lectura y no la toca, porque
  el adaptativo, el nivel y los máximos leen en ella cómo se leyó (`SessionWriteRules` lo exige).
- **Se guardan con `completeQuestionStep`**, que exige el paso de preguntas ya `DONE` y respuestas con el
  `stepIndex` de la lectura por la que pregunta, su `delayBucket` y una de sus `questionIds`
  (`SessionWriteRules`, en Room y en los dobles). `ScoreAnswers` guarda por su cuenta (`saveAnswers`) y
  sin `stepIndex`, que vale 0: quien lo reutilice para un paso no puede dejar que guarde, o quedarían
  las respuestas dos veces y colgadas del paso 0 (revisión de la tarea B).

## 4. Flujo, pantallas y navegación

- **Anfitrión**: un destino `TrainingSession(sessionId)` con su ViewModel, que pregunta al dominio
  `NextStep(sessionId)` y navega al paso, o cierra la sesión y lleva a la fatiga. Enseña una pantalla de
  paso («3 de 11 · Campo visual · unos 3 min», Empezar; en el calentamiento, Saltar). Vive en
  `:feature:profile`, junto a «Entrenar». Los pasos vuelven al anfitrión con
  `popUpTo<TrainingSession> { inclusive = true }`.
- **Rutas de paso** (`app/.../Destinations.kt`): `Reader(..., sessionId, stepIndex: Int? = null)`,
  `Conventional(..., sessionId: String? = null, stepIndex: Int? = null)`,
  `Comprehension(sessionId, blockId, purpose, stepIndex: Int? = null)`, `DrillRun(drillType, sessionId: String? = null, stepIndex: Int? = null)`,
  `Warmup(sessionId, stepIndex)`. Con `stepIndex`, la pantalla trabaja sobre ese paso de esa sesión y al
  terminar **no cierra la sesión**: marca el paso y emite «paso hecho».
- **Salir a mitad** de una sesión con plan: confirma, cierra la sesión como incompleta y vuelve al inicio;
  lo ya hecho se conserva y los pasos medidos cuentan (§5). El ajuste lo hace después el barrido.
- **Retomar** una sesión con plan lleva al anfitrión, que sigue por el primer paso `PENDING`: una lectura
  sigue en su palabra (con los fragmentos **de ese paso**), un ejercicio o un calentamiento empiezan de
  nuevo (sus datos solo se guardan al terminar), unas preguntas enseñan las mismas.

## 5. Adaptativo y niveles por pasos

- **La observación es el paso de lectura con preguntas inmediatas**, medido y dentro del análisis:
  `excludedFromAnalysis` del **paso** = `!completed || !timingValid || extractionQualityLow ||
  powerSaveActive` (el de la sesión). Una sesión abandonada a mitad conserva las observaciones de los
  pasos ya medidos.
- **Bucket del paso**: familia del modo del paso × familia del género del texto del paso. Una
  actualización por sesión y bucket (el índice único de `adaptive_update` se queda como está), con **todas**
  las observaciones de ese bucket en esa sesión (G113). **El par es una sola observación**: mismo WPM por
  construcción, así que se juntan sus respuestas (peso = total de ítems que puntúan); es exacto, no una
  aproximación.
- **Todas las actualizaciones de una sesión en una transacción**, o ninguna: el barrido (`closedWithoutOutcome`)
  mira si hay alguna fila de la sesión. La racha de fatiga avanza **una vez por sesión**, no por bucket.
- `history()` y `ReconstructAdaptiveState` derivan las observaciones de los pasos, los dos igual.
- **Niveles**: cuenta el paso `forLevel` de las sesiones del programa (su comprensión y el género de su
  texto). Las sesiones `READING` antiguas tienen su paso 0 con `forLevel` = `plannedBy = LEVEL_PROGRAM`.
- **Máximos del perfil** (`withMaxima`): de los pasos medidos.

## 6. Ejercicios

- **Motor** (`:engine:drills`, Kotlin puro): el ensayo en fotogramas (fijación 500 ms, estímulo, máscara
  100 ms, redondeados a fotogramas enteros y como mínimo uno), la comprobación **exacta** de la exposición
  (un ensayo cuyo estímulo no duró exactamente los fotogramas pedidos, o cuya máscara duró menos, o con una
  pausa, queda **marcado**; no mueve la escalera y se repite con otro estímulo), la escalera al 80 %, el
  umbral (media de reversiones, descartadas las dos primeras; «sin umbral» si no hay bastantes), la regla
  de niveles (no se avanza mientras las dos últimas pasadas que cuentan **y dejaron tasa** estén por debajo
  del 70 % **en la tasa de sus ensayos que mueven la escalera**, que es contra lo que está calibrado ese
  corte: el acierto de la pasada mezcla los dos lados del campo visual y ronda el 0,69 🟦 en una pasada
  normal, doc. 04 §8; una pasada sin ningún ensayo que la mueva no detiene ni borra la parada de las
  anteriores), los
  generadores con semilla, la geometría del campo visual y el guion del calentamiento. Semillas con `SplitMix64Random`.
- **Grabación**: todo el ejercicio de una vez al terminar —`drill_result`, sus ensayos, el fragmento del paso
  si lo hay y el paso `DONE`— en una transacción. Un ejercicio interrumpido no deja nada y se repite entero.
- **Validez**: los ensayos marcados no cuentan y se repiten, así que ningún ensayo que cuenta tiene una
  exposición distinta de la pedida. `drill_result.timingValid` dice además que el periodo de fotograma medido
  durante las fijaciones coincide con el declarado (si no, el refresco real no es el que se cree y todos los
  milisegundos están mal); `flaggedCount` dice cuántos ensayos se repitieron.
- **Palabras**: de la lista de frecuencias (P7), a través de la capa de datos, con un identificador
  (`wordPoolId`) que se guarda junto a la semilla.
- **Campo visual**: grados → milímetros con la distancia (`d · tan θ`) → píxeles con la densidad **física**
  (`xdpi`), no con los dp. Punto de fijación a la izquierda del centro (§117b); tres de cada cuatro ensayos a
  la derecha 🟦. La pantalla dice hasta cuántos grados caben y el umbral que toca el tope se guarda como tal.
  Los de la izquierda no mueven la escalera ni el nivel, pero sus aciertos cuentan en el acierto de la pasada:
  el resumen enseña las dos cifras y dice cuál decide la parada (doc. 07 §4).
- **Regla 2**: el umbral de las columnas es un ritmo; se enseña en milisegundos por salto, no en WPM.

## 7. Retomar (§103, precisado)

La ventana de 30 minutos cuenta desde la **última actividad guardada**: el mayor de `session.startedAt`, el
`endedAt` de sus fragmentos y el `completedAt` de sus pasos. Una subconsulta en `latestOpenSince` y
`openBefore`, sin columna nueva. `canResume` admite las sesiones con plan.

## 8. Ajustes

`UserPreferences` y el proto (grupo 90): `eyeDistanceCm: Int` (0 = sin introducir; 20–80), `defaultSessionKind:
SessionPlanKind` (`FULL` por defecto; solo `FULL` o `SHORT`). Ninguno va a `SessionConfigSnapshot`: no cambian
cómo se presenta un texto, y la distancia se guarda en cada resultado.

## 9. Reparto

| Oleada | Tarea | Propietaria de | Documento que pone al día |
|---|---|---|---|
| 1 | A · `:engine:drills` | `engine/drills/**`, `SplitMix64Random` | doc. 04 §8 |
| 1 | B · v7 y repositorios | `core/database/**`, `core/model/*Records*`, `data/sessions/**`, `core/datastore/**`, puertos de `:domain` (solo añadir), dobles de `domain/src/test` | doc. 03 |
| 1 | C · arnés del lector | `feature/reader/**`, el bucle de fotograma a `:core:ui`, `frameNanosOf` a `:engine:scheduling`, guardas de la regla 4 | doc. 02 §2.2 y §3.1 |
| 2 | D1 · planes y pasos | `:domain` (planes, `StartTrainingSession`, `NextStep`, cierre, retomar) | doc. 07 §7 |
| 2 | D2 · adaptativo por pasos | `:domain` adaptativo y niveles | doc. 04 §6 |
| 2 | F · `:feature:drills` | módulo 40, `RecordDrillRun` en `:domain` | doc. 07 §4–§5 |
| 3 | E · lector, modo 1 y cuestionario en pasos; anfitrión y navegación | `feature/reader`, `feature/comprehension` (cuestionario), `app/navigation`, anfitrión en `feature/profile` | doc. 02 §2.2 y §4 |
| 3 | G1 · resumen, fatiga y estadísticas por pasos | `feature/comprehension` (fatiga, resumen), `feature/stats` | doc. 07 §7.3–7.4 |
| 3 | G2 · «Entrenar», Ajustes, inicio | `feature/profile` (Entrenar), `feature/settings`, `feature/home` | doc. 07 §6, §8, §9 |
| 4 | H · línea base; I · cierre | | doc. 09 §13, doc. 08 §8 |

Las decisiones que cada tarea tome sobre la marcha van en su informe (qué, por qué, dónde), no en doc. 09:
las numera y las escribe quien integra.
