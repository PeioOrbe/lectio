# 03 — Modelo de datos y almacenamiento local

> Principio rector: **el esquema tiene que permitir responder, dos años después, a "¿cómo estaba configurada exactamente aquella sesión?"**. Por eso cada sesión guarda una copia congelada de su configuración, no una referencia a los ajustes actuales.

---

## 1. Mapa de entidades

```
UserProfile 1─────* Session *─────1 TextSegment *─────1 Text
                      │
                      ├──* SessionBlock ──* BlockSegment         (un segmento por velocidad, G1)
                      │        │
                      │        ├──* InteractionEvent             (pausas, retrocesos, cambios de WPM)
                      │        └──* PresentationSample           (muestreo de timing, en timing.db)
                      │
                      ├──1 FatigueReport
                      ├──* Answer *───1 Question *───1 QuestionSet ───1 TextSegment
                      ├──* RetentionProbe
                      └──0..1 ExperimentRun ──* ExperimentArm

AdaptiveState   (una fila por bucket: modo × género × perfil)
DrillResult     (ejercicios de procesamiento y campo visual, independientes del texto)
LevelProgress   (una fila por nivel)
GazeSample      (fase 10, opcional, tabla aparte y volumen alto)
```

El esquema v1 (fase 1) tiene dos bases. `lectio.db` guarda `text`, `session`, `session_block`, `block_segment` e `interaction_event`; `timing.db`, solo `presentation_sample` (§2.4, §5.1). Las demás tablas llegan con su fase. Hasta la fase 5 no hay `user_profile`: `profileId` vale `"local"` (G7, fase 1).

---

## 2. Entidades

### 2.1 Texto y biblioteca

```kotlin
@Entity(
    tableName = "text",
    indices = [Index("contentHash", unique = true), Index("genre"), Index("difficultyScore")],
)
data class TextEntity(
    @PrimaryKey val id: String,             // UUID
    val title: String,
    val author: String?,
    val source: TextSource,                 // PASTED, TXT, MARKDOWN, PDF, EPUB, CURATED
    val originalUri: String?,               // solo referencia; el archivo no se copia salvo petición
    val contentPath: String,                // ruta relativa a filesDir del texto ya limpio: "texts/{id}.txt"
    val contentHash: String,                // SHA-256 del texto limpio → deduplicación y caché de preguntas
    val language: String,                   // "es", "en"
    val genre: TextGenre,                   // ver §2.2
    val genreAssignedBy: AssignedBy,        // USER, HEURISTIC, CURATED
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    val inflesz: Double?,                   // índice Szigriszt-Pazos, sin contar las cifras (G14, fase 1)
    val fernandezHuerta: Double?,
    val meanWordLength: Double,
    val meanSentenceLength: Double,
    val rareWordRatio: Double?,             // proporción fuera de las 5.000 más frecuentes; null sin léxico
    val lexiconId: String,                  // con qué lista se midió: "FREQUENCYWORDS_ES_2018@5000" o "NONE"
    val difficultyScore: Double,            // 0..1 compuesto — ver doc. 04 §5
    val ocrUsed: Boolean,                   // texto obtenido por OCR: calidad reducida — doc. 05 §2.1
    val extractionQuality: Double,          // 0..1, ver doc. 05 §7; 1 en un texto pegado
    val importedAt: Instant,
    val lastOpenedAt: Instant?,
    val isCurated: Boolean,                 // texto del corpus incluido: no se borra
)
```

**Por qué el texto va a un fichero y no a la base de datos.** Un capítulo de 60.000 palabras son ~350 KB. Meterlo en SQLite hace que cada consulta a la biblioteca arrastre BLOBs y que el `.db` crezca hasta hacer lentas las migraciones. Room guarda metadatos; `filesDir/texts/{id}.txt` guarda el contenido.

**Palabras raras y léxico (P7, fase 1).** `rareWordRatio` es la proporción de palabras que quedan fuera de las 5.000 formas más frecuentes de la lista en uso, calculada sobre las palabras sin cifras (G20). La lista es FrequencyWords 2018 (subtítulos de OpenSubtitles, CC BY-SA 4.0), recortada a 5.000 formas: `lexiconId = "FREQUENCYWORDS_ES_2018@5000"`. El umbral va en el id porque cambia qué palabras son raras tanto como la lista. Es lengua hablada: entre las 5.000 hay nombres propios del cine y faltan palabras corrientes por escrito. Sin lista, `lexiconId = "NONE"` y `rareWordRatio` es nulo: no se sabe, que no es lo mismo que 0. Entonces `difficultyScore` omite ese término y renormaliza los otros pesos (doc. 04 §5.3). Los textos anteriores a P7 guardan `"NONE"`. Como la dificultad depende del léxico, la sesión congela la del texto al empezar (§2.3).

**Texto pegado (G6, fase 1).** Es la única entrada de la fase 1. Se normaliza lo mínimo (NFC, ligaduras, espacios sin ruptura, caracteres de control y saltos de línea, doc. 05 §3.1), se mide con `:engine:difficulty` y se guarda con `source = PASTED`, `genreAssignedBy = USER` y el género que el usuario elige al pegar. `extractionQuality` vale 1 (no se extrajo de ningún formato), `ocrUsed` es falso y `originalUri` nulo. Sin título, se toman los 60 primeros caracteres de la primera línea. Pegar dos veces el mismo contenido no duplica el texto: se reconoce por `contentHash`.

**Borrado de textos: sin decidir.** La app todavía no borra textos: `TextDao` no tiene borrado. `session.textId` no es clave ajena, así que borrar la fila dejaría sesiones que apuntan a un texto que ya no existe. Recomendación: borrado lógico (el texto sale de la biblioteca y la fila se queda) si tiene sesiones; borrado de fila y fichero si no tiene ninguna. Los curados no se borran nunca (`isCurated`).

```kotlin
@Entity(
    tableName = "text_segment",
    foreignKeys = [ForeignKey(TextEntity::class, ["id"], ["textId"], onDelete = CASCADE)],
    indices = [Index("textId")]
)
data class TextSegmentEntity(
    @PrimaryKey val id: String,
    val textId: String,
    val label: String,                      // "Capítulo 3", "Páginas 12–18", "Selección"
    val orderIndex: Int,
    val charStart: Int,                     // offsets dentro del fichero de texto
    val charEnd: Int,
    val contentHash: String,                // SHA-256 del texto del segmento → caché de preguntas (doc. 06 §1)
    val wordCount: Int,
    val syllableCount: Int,
    val difficultyScore: Double,            // recalculado por segmento: un libro no es homogéneo
    val genreOverride: TextGenre?,          // un libro puede cambiar de registro entre capítulos
    val hasQuestionSet: Boolean,
)
```

### 2.2 Enumeraciones de género y modo

```kotlin
enum class TextGenre {
    NARRATIVA_SENCILLA, DIVULGACION, ENSAYO, ACADEMICO,
    TECNICO, JURIDICO, FILOSOFIA, LITERATURA, NOTICIAS, CIENTIFICO
}

enum class ReadingMode {
    CONVENTIONAL,        // modo 1 — control experimental
    RSVP,                // modo 2
    RSVP_ORP,            // modo 3
    CHUNKED,             // modo 4
    GUIDED_FIXATIONS,    // modo 5
    PERIPHERAL_DRILL,    // modo 6
    SPEED_TEST,          // modo 7: lectura convencional cronometrada con 10 preguntas (doc. 07 §3)
    COMPREHENSION_TEST,  // modo 8
    ADAPTIVE,            // modo 9
    SKIMMING,            // modo 10: exploración declarada (doc. 01 §3)
}
```

### 2.3 Sesión

```kotlin
@Entity(
    tableName = "session",
    indices = [Index("startedAt"), Index("mode"), Index("textId"), Index("plannedBy")],
)
data class SessionEntity(
    @PrimaryKey val id: String,
    val profileId: String,                  // "local" hasta que exista el perfil, en la fase 5 (G7)
    val startedAt: Instant,
    val endedAt: Instant?,                  // null = abierta: es la que se puede retomar
    val mode: ReadingMode,
    val textId: String?,                    // null en drills puros; no es clave ajena
    val segmentId: String?,
    val levelId: Int?,
    val plannedBy: SessionOrigin,           // FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST, BASELINE
    val experimentRunId: String?,
    val experimentArm: String?,
    val textGenre: TextGenre,               // el género del texto al empezar: el de `text` puede corregirse
    val textDifficultyScore: Double,        // la dificultad del texto al empezar (doc. 04 §5.3)

    // --- resultados agregados (desnormalizados a propósito: el dashboard los lee mil veces) ---
    val wordsPresented: Int,                // palabras distintas que llegaron a verse (G1)
    val charsPresented: Int,
    val syllablesPresented: Int,            // métrica estable entre lenguas — doc. 04 §7.3
    val activeMillis: Long,                 // sin contar pausas
    val nominalWpm: Int,                    // el que se pidió: media ponderada por nominalMillis (G19)
    val nominalMillis: Long,                // tiempo nominal de todo lo mostrado, repeticiones incluidas
    val achievedWpm: Double,                // palabras / tiempo activo real
    val comprehension: Double?,             // 0..1 bruta; null = sin medir
    val comprehensionCorrected: Double?,    // corregida por azar — doc. 04 §7
    val effectiveWpm: Double?,
    val scoreFormulaId: String,             // qué fórmula se usó → permite recalcular el histórico;
                                            // "NONE" sin comprensión medida
    val retentionImmediate: Double?,
    val backtrackCount: Int,                // veces que se usó ← : proxy de regresión
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,                 // solo si se vio el texto entero (G18)
    val timingValid: Boolean,               // false si algún bloque superó el umbral de jitter
    val extractionQualityLow: Boolean,      // texto importado de calidad dudosa (< 0,8) — doc. 05 §7
    val powerSaveActive: Boolean,           // ahorro de batería activo al empezar o al retomar (G5)
    val excludedFromAnalysis: Boolean,      // derivado: timing inválido, extracción mala, ahorro de
                                            // batería, respuestas sospechosas o abandono
    val timingJitterP95Nanos: Long,         // el máximo de los de sus bloques
    val displayRefreshHz: Float,
    val deviceModel: String,                // los experimentos entre dispositivos no son comparables
    val appVersionCode: Int,

    // --- configuración congelada ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,
)

enum class SessionOrigin { FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST, BASELINE }
```

**Agregados (G1 y G19, fase 1).** Releer cuesta tiempo, no suma palabras: `wordsPresented` cuenta palabras distintas, y una palabra cuenta cuando se ve el ítem que la empieza, no una pausa ni el trozo que la sigue. `charsPresented` y `syllablesPresented` son los de esas mismas palabras. `nominalWpm` es la media de los WPM pedidos, ponderada por el tiempo nominal que se mostró con cada uno. Las repeticiones cuentan en el tiempo, no en las palabras, así que releer no rebaja el WPM y el valor no sale del rango pedido. `nominalMillis` es ese peso: al retomar, el WPM guardado entra con él en la media. Los recuentos guardados se reponen tal cual y solo se suma lo nuevo. `timingJitterP95Nanos` es el máximo de los p95 de sus bloques.

**Cierre y exclusión.** Una sesión nace abierta, con los recuentos a cero, `nominalWpm` al WPM inicial, `timingValid = true` y `excludedFromAnalysis = true`. Al cerrarse, `completed` es verdadero solo si se vio el texto entero (G18; en una sesión retomada, con la salvedad de §2.4 sobre las palabras saltadas), y `excludedFromAnalysis` se deriva de nuevo: queda excluida si no se completó, si el timing no es válido, si la extracción es de calidad dudosa o si el ahorro de batería estaba activo (G5). Una sesión sin cerrar se puede retomar si empezó hace menos de 30 minutos: el plazo cuenta desde `startedAt`, no desde la interrupción. Las más antiguas se cierran como incompletas al buscar cuál retomar (doc. 10 §103).

**Sesiones de la fase 1.** Son lectura libre RSVP de un texto: `plannedBy = FREE`, `levelId = null` y `segmentId = null` (doc. 10 §168); no cuentan para niveles ni series. `mode` es `RSVP` o `RSVP_ORP` según el ORP del snapshot. Sin preguntas, la comprensión es nula y `scoreFormulaId = "NONE"`.

```kotlin
/** Copia inmutable de TODO lo que influye en la presentación. Si se añade un ajuste nuevo,
 *  se añade aquí y se migra con un centinela explícito para las filas antiguas (§4). */
data class SessionConfigSnapshot(
    // --- temporización (doc. 04 §2.2, todos los campos de NaturalParams) ---
    val timingMode: TimingModeId,           // CONSTANT | NATURAL
    val minWordMillis: Int,
    val maxWordFactor: Double,              // tope relativo: × duración base (doc. 04 §2.2)
    val lengthWeight: Double,
    val referenceChars: Double,
    val syllableWeight: Double,
    val commaExtraMillis: Int,
    val semicolonExtraMillis: Int,
    val periodExtraMillis: Int,
    val paragraphExtraMillis: Int,
    val rareWordExtraMillis: Int,
    val numberExtraMillis: Int,             // cifras: 50 ms por defecto, una conjetura (doc. 10 §46d, G4)
    val sentenceInitialFactor: Double,
    val lexiconId: String,                  // lista que decidió qué palabras eran raras; "NONE" sin lista (P7)

    // --- ORP ---
    val orpEnabled: Boolean,
    val orpStrategyId: String,              // GEOMETRIC | LEFT_OF_CENTER | PROPORTIONAL | CUSTOM | AB
    val orpProportion: Double?,
    val orpCustomOffset: Int?,              // CUSTOM: letras que se suman al índice proporcional (G4)
    val orpCustomMaxIndex: Int?,            // CUSTOM: índice máximo del ancla (G4)
    val orpAbStrategyA: String?,            // AB: las dos estrategias que alternan (G4)
    val orpAbStrategyB: String?,
    val orpAbSeed: Long?,                   // semilla de la alternancia en la estrategia AB (doc. 04 §3.1)

    // --- agrupación ---
    val wordsPerFixation: Int,
    val chunkingStrategyId: String,
    val chunkTimingId: String,              // PROPORTIONAL | FIXED_PLUS_LINEAR (doc. 04 §4.3)
    val chunkFixedCostMillis: Int,          // el `a` de msGrupo = a + b·caracteres
    val fixationsPerLine: Int,              // modo 5: 3 → 2 → 1 (doc. 07 §2.3)
    val guideLevel: Int,                    // 0 = sin guía … 3 = guía máxima

    // --- entrenamiento: umbrales del adaptativo y puntuación (doc. 03 §3, doc. 04 §6, doc. 06 §6) ---
    val comprehensionTarget: Double,
    val comprehensionIncreaseThreshold: Double,
    val comprehensionDecreaseThreshold: Double,
    val increasePercent: Double,
    val decreasePercent: Double,
    val sessionsBeforeIncrease: Int,
    val questionTypeWeights: Map<QuestionType, Double>,   // TypeConverter a JSON

    // --- apariencia ---
    val fontFamily: String,                 // ATKINSON_HYPERLEGIBLE_NEXT | ATKINSON_HYPERLEGIBLE_MONO | SYSTEM
    val fontSizeSp: Float,
    val letterSpacingEm: Float,
    val readerTheme: ReaderTheme,           // DARK | LIGHT | SEPIA | HIGH_CONTRAST (G4)
    val textColorArgb: Int,                 // los cuatro colores salen del tema al congelar
    val backgroundColorArgb: Int,
    val anchorColorArgb: Int,               // marcador ORP: cada tema tiene el suyo (doc. 07 §1.1)
    val guideColorArgb: Int,
    val horizontalMarginDp: Int,
    val centerGuideVisible: Boolean,
    val columnCount: Int,
    val pacerEnabled: Boolean,              // marcapasos en lectura convencional — doc. 07 §2.4
    val pacerWpm: Int?,
    val timingSampleRate: Int,              // 1 de cada N: afecta a qué se puede auditar después

    // --- controles y sesión (doc. 07 §9): condicionan lo que el lector pudo hacer ---
    val maxWpm: Int,
    val wpmStep: Int,
    val hapticsEnabled: Boolean,
    val sessionMinutes: Int,
    val confidenceRatingEnabled: Boolean,
)
```

**Qué añadió la fase 1 al snapshot.** Todo está desde la primera versión del esquema, sin migración. Del hueco G4: `numberExtraMillis`, `lexiconId`, la estrategia configurable (`orpCustomOffset`, `orpCustomMaxIndex`), el par A/B (`orpAbStrategyA`, `orpAbStrategyB`) y `readerTheme`. Del 18-09-2026: `anchorColorArgb` y `guideColorArgb`. De la auditoría del modelo de datos (19-09-2026): `maxWpm`, `wpmStep`, `hapticsEnabled`, `sessionMinutes` y `confidenceRatingEnabled`. Los parámetros de las estrategias que no están en uso se guardan igual: definen lo que la sesión *habría* hecho con ellas.

- **Colores.** `textColorArgb` y `backgroundColorArgb` ya no son ajustes: los cuatro colores se copian del tema del lector (`ReaderTheme`) al congelar. Cada tema tiene su ancla, ajustada a su fondo para pasar de 4,5:1; un color único no pasa de ~3,8:1 en el peor fondo.
- **A/B por frase (G4, G20).** Una frase entera se lee con la misma estrategia. Las frases van por pares, cada par tiene una de cada, y el orden dentro del par lo sortea `SplitMix64Random` con `orpAbSeed`. La estrategia de una frase depende de su índice de frase y de la semilla, no del orden de presentación, que un retroceso cambia; cada muestra guarda la suya (§2.4). El generador es del motor, porque la secuencia de `kotlin.random.Random` no está garantizada entre versiones de Kotlin. `orpAbSeed` solo tiene valor con el ORP activo y la estrategia `AB`; si no, es nulo.
- **Fuente.** Por defecto, Atkinson Hyperlegible Next, empaquetada con la app el 19-09-2026. La Mono es la condición de doc. 10 §110b. `SYSTEM` queda como opción y es la que guardaron las sesiones anteriores a esa fecha. Ajustes solo ofrece fuentes que están en el APK: una sin fichero congelaría en la sesión una fuente que no se dibujó.

**Una sesión, una configuración (G12 y G18, fase 1).** El lector presenta a partir del snapshot, nunca de los ajustes en vivo: lo que se guarda es, por construcción, lo que se presentó.

- **G12.** Cambiar un ajuste que el snapshot congela (ORP, temporización, fuente, tema, tope, paso, vibración…) cierra la sesión como incompleta y abre otra en la misma palabra y a la misma velocidad. Da igual que el cambio se haga desde el panel o en Ajustes: al volver al lector pasa por aquí. Cambiar el WPM no abre sesión, solo un segmento (§2.4). En vivo solo se aplican `minWpm` y las teclas de volumen, que no se congelan.
- **G18.** Una sesión retomada se presenta con **su** snapshot congelado, no con los ajustes de ahora, y arranca al WPM de su último segmento guardado. Si la tasa de refresco cambió, la sesión ya no describe el dispositivo: se cierra como incompleta y otra empieza en la misma palabra, a la misma velocidad y con el mismo snapshot. Si ahora está activo el ahorro de batería, se marca `powerSaveActive`.

### 2.4 Bloques y timing

Una sesión completa de 27 minutos son once bloques distintos (doc. 07 §7). Cada uno con su propio modo y resultado. El bloque es la unidad del plan; cambiar el WPM no abre otro bloque, sino un segmento dentro de él (G1, fase 1).

En la fase 1 una sesión es la lectura RSVP de un texto. Un bloque se cierra al terminar el texto, al salir, al cambiar de sesión por G12 y al pasar a segundo plano (también al abrir Ajustes desde el lector); si no llegó a mostrar nada, no se guarda. Pasar a segundo plano es un punto de guardado (G17): cierra el bloque con la sesión abierta y otro sigue en el mismo ítem al volver, así que la sesión se puede retomar aunque el sistema mate la app. Un bloque nunca se guarda dos veces.

**Pendiente para la fase 5.** Doc. 07 §7.1 quiere bloques con distinta configuración y distinto texto dentro de una sesión, y hoy el snapshot y el texto cuelgan de la sesión. Mientras valga G12, cada sesión tiene una sola configuración y un solo texto. Cuando el bloque tenga los suyos, las filas anteriores se rellenan copiando los de su sesión.

```kotlin
@Entity(
    tableName = "session_block",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = CASCADE)],
    indices = [Index("sessionId")],
)
data class SessionBlockEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,                    // WARMUP, FIXATION, VISUAL_FIELD, RSVP, RSVP_ORP,
                                            // CHUNKED, REAL_TEXT, COLUMNS, DRILL, TEST
    val mode: ReadingMode,
    val startedAt: Instant,                 // reloj de pared: cuándo empezó y cuándo se cerró
    val endedAt: Instant,
    val nominalWpm: Int,                    // media ponderada de sus segmentos (G19)
    val achievedWpm: Double,
    val wordsPresented: Int,                // palabras distintas del bloque
    val charsPresented: Int,                // de esas mismas palabras (doc. 04 §7.3)
    val syllablesPresented: Int,
    val itemsPresented: Int,                // ítems distintos que se vieron: palabras en RSVP, grupos en
                                            // modo agrupado; también pausas y trozos de palabra (G2, G3)
    val activeMillis: Long,
    val nominalMillis: Long,                // tiempo nominal de todo lo mostrado, repeticiones incluidas
    val backtrackCount: Int,
    val timingErrorMeanNanos: Long,         // media de |real − nominal|, sobre instantes absolutos (doc. 02 §2.3)
    val timingJitterP95Nanos: Long,         // p95 de |instante real − instante nominal|, sobre todos los segmentos
    val timingValid: Boolean,               // el p95 no pasó de 1,5 fotogramas (doc. 02 §2.3)
    val timingErrorSignedNanos: Long,       // media de real − nominal, con signo: un sesgo que el absoluto esconde
    val timingEventCount: Int,              // apariciones medidas: todas menos la primera de cada tramo
    val comprehension: Double?,             // bloques de lectura con preguntas propias: 0..1 bruta
    val comprehensionCorrected: Double?,    // corregida por azar; alimenta la escalera (doc. 04 §6.1)
    val accuracy: Double?,                  // solo en bloques de tipo drill/test
    val startWordIndex: Int,                // primera palabra del texto que cubrió el bloque (G13); -1 si ninguna
    val endWordIndex: Int,                  // última a la que llegó; -1 si ninguna
)
```

**Por qué la comprensión también va por bloque.** Una sesión completa tiene dos bloques RSVP idénticos salvo por el ORP (doc. 07 §7.1) y el resumen muestra la comprensión de cada uno. Con la comprensión solo a nivel de sesión, ese par no se podía guardar, y la escalera de la capa micro (doc. 04 §6.1) no tenía de dónde leer.

**Agregados del bloque (G13 y G19, fase 1).** `nominalWpm` es el WPM de cada segmento ponderado por el tiempo nominal que se mostró con él (`nominalMillis`), como en la sesión. `startWordIndex` y `endWordIndex` son la menor y la mayor de las palabras cuyo ítem inicial se vio: dicen qué pasaje se leyó y por dónde seguir al retomar, en la palabra siguiente a la mayor `endWordIndex` de la sesión (doc. 10 §103d). Un bloque que no empezó ninguna palabra (por ejemplo, porque solo mostró una pausa) guarda `-1` en los dos. El primer ítem de cada tramo del planificador define su origen y tiene error 0 por construcción: no entra en las estadísticas de timing, porque con muchos retrocesos diluiría el jitter. Un tramo empieza con el bloque, con cada salto y con cada cambio de velocidad: un segmento puede tener varios tramos, uno por salto. Al retomar, cada bloque guardado marca como vistas todas las palabras entre su `startWordIndex` y su `endWordIndex`, también las que se saltaron con →: solo se guardan los extremos.

```kotlin
/** Un segmento del bloque: lo leído a una velocidad (G1, fase 1). Cada cambio de WPM abre uno desde
 *  el ítem en curso. Los instantes de sus muestras y eventos son relativos a su comienzo. */
@Entity(
    tableName = "block_segment",
    primaryKeys = ["blockId", "segmentIndex"],
    foreignKeys = [ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = CASCADE)],
    indices = [Index("blockId")],
)
data class BlockSegmentEntity(
    val blockId: String,
    val segmentIndex: Int,                  // 0, 1, 2… en orden
    val nominalWpm: Int,                    // el WPM pedido en este segmento
    val startItem: Int,                     // ítem del texto con el que empezó
    val wordsPresented: Int,                // palabras distintas cuyo ítem inicial se vio en el segmento
    val activeMillis: Long,                 // hasta que empieza el siguiente; el último, hasta el cierre
    val nominalMillis: Long,                // tiempo nominal de lo mostrado: el peso de nominalWpm
    val timingErrorMeanNanos: Long,
    val timingJitterP95Nanos: Long,
)
```

`speedAdjustCount` y los eventos `SPEED_UP`/`SPEED_DOWN` siguen contando los cambios de velocidad; el segmento dice además cuánto tiempo se leyó a cada una. Su comienzo en tiempo de bloque no se guarda: es la suma de los `activeMillis` de los anteriores, con precisión de milisegundo, y es lo que hace falta para situar en el bloque los instantes de sus muestras y eventos. No confundir con `TextSegment` (§2.1), un trozo del texto, que es a lo que apunta `session.segmentId`.

```kotlin
/** Muestreo del timing real. NO se guarda una fila por palabra: a 500 WPM y 30 min serían
 *  15.000 filas por sesión. Se guardan los ítems cuyo índice en el texto es múltiplo de N
 *  (`timingSampleRate`, por defecto 20), en cada aparición, más el 100 % de las apariciones
 *  cuyo instante real se desvió del nominal más de un fotograma.
 *  Vive en timing.db: blockId no es clave ajena, porque el bloque está en la otra base. */
@Entity(tableName = "presentation_sample", indices = [Index("blockId")])
data class PresentationSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,                    // session_block.id de lectio.db; borrar el bloque no la borra
    val recordedAt: Instant,                // el endedAt del bloque: la fecha por la que se poda
    val segmentIndex: Int,                  // segmento (velocidad) al que pertenece (G1)
    val itemIndex: Int,                     // índice del ítem en el texto entero
    val wordIndex: Int,                     // palabra a la que pertenece; -1 en un signo anterior a la primera
    val itemChars: Int,
    val itemWords: Int,                     // 1 si el ítem empieza una palabra; 0 en pausas, signos y trozos
                                            // que siguen al primero
    val nominalDurationNanos: Long,
    val actualDurationNanos: Long?,         // null si no se midió: la cortó un salto o seguía en pantalla
    val nominalOnsetNanos: Long,            // instante nominal sin cuantizar, desde el inicio del segmento
    val onsetOffsetNanos: Long,             // instante real, desde el inicio del segmento y sin pausas
    val orpIndex: Int?,                     // qué letra se ancló, para auditar el algoritmo; null si se centró
    val orpStrategyId: String?,             // con qué estrategia; con A/B, la de su frase; null si se centró
    val anchorRelaxed: Boolean,             // el ancla se desplazó porque la palabra no cabía — doc. 04 §3.2
)
```

```kotlin
@Entity(
    tableName = "interaction_event",
    foreignKeys = [ForeignKey(SessionBlockEntity::class, ["id"], ["blockId"], onDelete = CASCADE)],
    indices = [Index("blockId")],
)
data class InteractionEventEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val segmentIndex: Int,                  // el segmento en curso; un cambio de WPM va en el que termina
    val atOffsetNanos: Long,                // desde el inicio del segmento
    val type: InteractionType,              // PAUSE, RESUME, BACK, FORWARD, SPEED_UP, SPEED_DOWN, RESTART
    val wordIndex: Int,                     // la palabra en curso al ocurrir
    val valueAfter: Int?,                   // SPEED_UP/DOWN: el WPM resultante; BACK, FORWARD y RESTART:
                                            // la palabra de destino (G19); null en PAUSE y RESUME
)
```

`valueAfter` tiene dos sentidos según el tipo. En un cambio de velocidad es un WPM; en un salto, un índice de palabra. Las pausas que cuentan son las del usuario y las de pasar a segundo plano; el panel y los diálogos paran el reloj, pero no son interacciones (G16, fase 1).

**Dos bases, escritura no atómica (fase 1).** `presentation_sample` vive en su propia base, `timing.db`, y no en `lectio.db` (§5.1). `RoomSessionRepository.saveBlock` escribe primero, en una transacción de `lectio.db`, la sesión al día, el bloque, sus segmentos y sus eventos. Después escribe las muestras en `timing.db`. Dos bases no comparten transacción: si la app muere entre las dos escrituras, el bloque queda sin muestras, nunca al revés. Perder las muestras no pierde el timing del bloque: el error medio, el jitter y su validez van en `session_block`.

**Poda** (doc. 10 §29b): las filas de `presentation_sample` se borran a los 6 meses, por `recordedAt`, sin cruzar bases (`TimingDao.pruneRecordedBefore`). Son el 90 % del volumen y solo sirven para validar la sesión; los agregados de `session_block`, las respuestas y la fatiga se conservan siempre. **Sin hacer en la fase 1:** ninguna tarea programada llama todavía a la poda.

**Los retrocesos son el dato caro de este proyecto.** Schotter et al. (2014) (doc. 01 §2.4) indican que las regresiones sostienen la comprensión. Sin eye tracking no podemos medir regresiones oculares, pero **sí** podemos medir cuántas veces el usuario pulsa ← porque no ha entendido algo. Es un indicador tosco y voluntario, pero es el único que tenemos y por eso se registra con el índice de palabra exacto: `wordIndex` dice desde dónde y `valueAfter` hasta dónde. Permite saber *qué* pasaje se releyó.

### 2.5 Preguntas y respuestas

```kotlin
@Entity(tableName = "question_set", indices = [Index("segmentId"), Index("segmentHash")])
data class QuestionSetEntity(
    @PrimaryKey val id: String,
    val segmentId: String?,
    val segmentHash: String,                // TextSegment.contentHash: reutiliza preguntas si el texto se
                                            // reimporta. Con el hash del texto entero, la caché devolvería
                                            // preguntas de otro capítulo del mismo libro
    val generatorId: String,                // CURATED | LOCAL_HEURISTIC | REMOTE_LLM | ONDEVICE_LLM
    val generatorVersion: String,
    val qualityTier: QualityTier,           // A (revisado por una persona: corpus o conjunto promovido)
                                            // B (LLM remoto) | C (heurístico local) | D (LLM en dispositivo)
    val variant: String?,                   // "A" | "B" | "C" en el corpus curado; null en el resto
    val createdAt: Instant,
    val language: String,
)

@Entity(tableName = "question", indices = [Index("questionSetId")])
data class QuestionEntity(
    @PrimaryKey val id: String,
    val questionSetId: String,
    val orderIndex: Int,
    val type: QuestionType,                 // LITERAL, MAIN_IDEA, INFERENCE, CAUSAL, DETAIL, RETENTION
    val stem: String,
    val options: List<String>,              // TypeConverter a JSON. Las de ordenar acontecimientos
                                            // guardan cuatro órdenes candidatos (doc. 06 §3.1)
    val correctIndex: Int,
    val optionCount: Int,                   // para la corrección por azar: 1/k
    val sourceCharStart: Int?,              // dónde está la respuesta en el texto
    val sourceCharEnd: Int?,
    val isTrap: Boolean,                    // pregunta cuya respuesta NO está en el texto
    val discriminationHint: Double?,        // proporción de acierto histórica → calidad del ítem
)

@Entity(tableName = "answer", indices = [Index("sessionId"), Index("blockId"), Index("questionId")])
data class AnswerEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val sessionId: String,
    val blockId: String?,                   // bloque de lectura al que se refiere la pregunta;
                                            // null en pruebas diferidas (van por RetentionProbe)
    val questionId: String,
    val selectedIndex: Int?,                // null = sin responder
    val isCorrect: Boolean,
    val responseMillis: Long,               // responder muy rápido es señal de adivinar
    val confidence: Int?,                   // 1..4, opcional: distingue saber de acertar
    val delayBucket: DelayBucket,           // IMMEDIATE, MIN_10, HOURS_24, DAYS_7
)
```

**Sobre `confidence`.** Es opcional y desactivable, pero cambia lo que se puede medir: un acierto con confianza baja es probablemente azar. Con cuatro opciones, el 25 % de aciertos por azar contamina las comparaciones entre condiciones justo en el rango donde interesa mirar (comprensión del 60–80 %). Registrar la confianza y el tiempo de respuesta permite filtrarlo.

```kotlin
@Entity(tableName = "retention_probe", indices = [Index("originSessionId")])
data class RetentionProbeEntity(
    @PrimaryKey val id: String,
    val originSessionId: String,
    val scheduledFor: Instant,
    val completedAt: Instant?,
    val delayBucket: DelayBucket,
    val score: Double?,
    val questionSetId: String,
    val notifiedAt: Instant?,               // WorkManager
)
```

### 2.6 Fatiga

```kotlin
@Entity(tableName = "fatigue_report")
data class FatigueReportEntity(
    @PrimaryKey val sessionId: String,
    val visualFatigue: Int,                 // 0..10
    val mentalFatigue: Int,
    val perceivedDifficulty: Int,
    val concentration: Int,
    val subvocalization: Int?,              // 0..10, solo en sesiones RSVP — doc. 01 §2.8
    val note: String?,
    val recordedAt: Instant,
    val secondsSinceSessionEnd: Long,       // si se rellena 3 h después, el dato vale menos
)
```

### 2.7 Estado adaptativo

```kotlin
/** Un bucket por combinación modo × género. El estado es el que sobrevive entre sesiones. */
@Entity(tableName = "adaptive_state", primaryKeys = ["profileId", "mode", "genre"])
data class AdaptiveStateEntity(
    val profileId: String,
    val mode: ReadingMode,
    val genre: TextGenre,

    // curva psicométrica ajustada: comprensión ≈ f(wpm) — doc. 04 §6
    val w50: Double,                        // WPM con comprensión = punto medio
    val slope: Double,
    val asymptote: Double,                  // comprensión máxima alcanzable por este usuario/género
    val fitConfidence: Double,              // 0..1, sube con el número de observaciones
    val observationCount: Int,

    val currentTargetWpm: Int,
    val sustainableWpm: Int,                // máx. WPM con comprensión predicha ≥ objetivo
    val plateauDetected: Boolean,
    val plateauWpm: Int?,
    val lastComprehension: Double?,         // corregida, de la última sesión válida; la lee fallbackAdjust (doc. 04 §6.3)
    val consecutiveHighComprehension: Int,
    val consecutiveLowComprehension: Int,
    val lastProbeAt: Instant?,              // última sesión de sondeo por encima del techo
    val fatigueCap: Int?,                   // tope impuesto por fatiga alta reiterada
    val updatedAt: Instant,
)
```

### 2.8 Ejercicios, niveles, perfil

```kotlin
@Entity(tableName = "drill_result", indices = [Index("completedAt"), Index("drillType")])
data class DrillResultEntity(
    @PrimaryKey val id: String,
    val sessionId: String?,
    val drillType: DrillType,               // ODD_ONE_OUT, TARGET_DETECTION, FLASH_RECALL,
                                            // NUMBER_FLASH, LETTER_FLASH, WORD_GROUP_FLASH,
                                            // VISUAL_FIELD, COLUMN_SWITCH
    val level: Int,
    val exposureMillis: Int,
    val itemCount: Int,
    val correctCount: Int,
    val meanResponseMillis: Double,
    val eccentricityDeg: Double?,           // ejercicios de campo visual
    val eyeDistanceMethod: String?,         // USER_ENTERED | FRONT_CAMERA: no se comparan entre sí (doc. 04 §8)
    val thresholdEstimate: Double?,         // umbral convergido por escalera adaptativa
    val completedAt: Instant,
)

@Entity(tableName = "level_progress")
data class LevelProgressEntity(
    @PrimaryKey val levelId: Int,           // 1..9
    val unlockedAt: Instant?,
    val completedAt: Instant?,
    val sessionsCompleted: Int,
    val bestComprehension: Double?,
    val bestSustainableWpm: Int?,
)

@Entity(tableName = "user_profile")
data class UserProfileEntity(
    @PrimaryKey val id: String,
    val createdAt: Instant,
    val displayName: String?,
    val baselineWpm: Int?,                  // medido en lectura convencional, sesión de línea base
    val baselineComprehension: Double?,
    val baselineMeasuredAt: Instant?,
    val currentLevel: Int,
    val maxWpmEverRecorded: Int,
    val bestComprehension: Double?,
    val totalSessions: Int,
    val totalActiveMillis: Long,
    val totalWordsProcessed: Long,
    val preferredWordsPerFixation: Int,
)
```

### 2.9 Experimentos

```kotlin
@Entity(tableName = "experiment_run")
data class ExperimentRunEntity(
    @PrimaryKey val id: String,
    val name: String,
    val hypothesis: String,                 // ★ se escribe ANTES de empezar. Ver doc. 08 §2
    val predictedOutcome: String,
    val design: ExperimentDesign,           // WITHIN_SUBJECT_COUNTERBALANCED, AB_ALTERNATING, ...
    val arms: List<String>,
    val plannedSessionsPerArm: Int,
    val textAssignmentSeed: Long,           // reproducibilidad del contrapeso
    val startedAt: Instant,
    val endedAt: Instant?,
    val conclusion: String?,                // lo escribe el usuario, no la app
)
```

**Detalle que importa.** El campo `hypothesis` y `predictedOutcome` se rellenan obligatoriamente **antes** de la primera sesión del experimento, y quedan bloqueados. Es un preregistro casero. Evita el "ya lo sabía" retrospectivo, que es la forma más fácil de que un experimento N=1 no sirva para nada.

### 2.10 Mirada (fase 10)

```kotlin
@Entity(tableName = "gaze_sample", indices = [Index("blockId")])
data class GazeSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val tNanos: Long,
    val xPx: Float,
    val yPx: Float,
    val confidence: Float,
    val source: GazeSource,                 // WEBCAM_EXPERIMENTAL, EXTERNAL_HARDWARE
    val calibrationId: String,
)
```

Tabla en **una base de datos Room aparte** (`gaze.db`): volumen muy distinto (30–60 Hz), se puede borrar entera sin tocar el histórico, y su ausencia no rompe nada. Las muestras de timing siguen el mismo camino desde la fase 1: `timing.db` (§2.4). Las dos quedan fuera del respaldo en la nube (§5.1).

---

## 3. Ajustes (Proto DataStore)

Todos los campos son `optional` salvo el mapa de pesos, que en proto3 no puede serlo (una clave ausente toma su peso por defecto): así «no está» se distingue de «vale 0». Un campo ausente toma el valor por defecto de `UserPreferences` (`:core:model`), que es la única fuente de valores por defecto; los de los comentarios son esos. Un ajuste nuevo no exige migrar el Proto. Los números de campo no se reutilizan: uno retirado se reserva.

```protobuf
message UserSettings {
  // velocidad
  optional int32 min_wpm = 1;              // 100
  optional int32 max_wpm = 2;              // 900
  optional int32 wpm_step = 3;             // 25
  optional int32 default_wpm = 4;          // 250, provisional: la especificación no lo fija

  // temporización
  optional TimingMode timing_mode = 10;    // CONSTANT | NATURAL; NATURAL por defecto
  optional int32 min_word_millis = 11;     // 60
  optional double max_word_factor = 12;    // 3.0 → tope = 3 × duración base (doc. 04 §2.2)
  optional NaturalTiming natural = 13;     // parámetros del modo natural

  // ORP
  optional bool orp_enabled = 20;          // false: desactivado al instalar
  optional string orp_strategy_id = 21;    // PROPORTIONAL
  optional double orp_proportion = 22;     // 0.35
  optional bool center_guide_visible = 23; // true
  optional int32 orp_custom_offset = 24;   // 0 — estrategia configurable (G4)
  optional int32 orp_custom_max_index = 25; // 5
  optional string orp_ab_strategy_a = 26;  // PROPORTIONAL — par A/B (G4)
  optional string orp_ab_strategy_b = 27;  // GEOMETRIC

  // agrupación (fase 4; ya se congelan)
  optional int32 words_per_fixation = 30;  // 1
  optional string chunking_strategy_id = 31; // NONE
  optional int32 fixations_per_line = 32;  // 3 → 2 → 1
  optional int32 guide_level = 33;         // 3
  optional string chunk_timing_id = 34;    // PROPORTIONAL | FIXED_PLUS_LINEAR; NONE hasta la fase 4
  optional int32 chunk_fixed_cost_millis = 35; // 80

  // apariencia
  optional string font_family = 40;        // ATKINSON_HYPERLEGIBLE_NEXT
  optional float font_size_sp = 41;        // 34, sin reducción automática
  optional float letter_spacing_em = 42;   // 0
  reserved 43, 44;                         // text_color y background_color: los colores salen del tema
  optional int32 horizontal_margin_dp = 45; // 24
  optional ThemeMode theme_mode = 46;      // SYSTEM | LIGHT | DARK | HIGH_CONTRAST; SYSTEM. La app fuera del lector
  optional ReaderThemeProto reader_theme = 47; // READER_DARK | _LIGHT | _SEPIA | _HIGH_CONTRAST; DARK (G4)
  optional int32 column_count = 48;        // 1
  optional bool pacer_enabled = 49;        // false

  // entrenamiento
  optional int32 session_minutes = 50;     // 27
  optional double comprehension_target = 51;   // 0.85
  optional double comprehension_increase_threshold = 52; // 0.90
  optional double comprehension_decrease_threshold = 53; // 0.80
  optional double increase_percent = 54;   // 0.05
  optional double decrease_percent = 55;   // 0.075
  optional int32 sessions_before_increase = 56; // 3
  optional string score_formula_id = 57;   // NONE: sin decidir (doc. 10 §122)
  map<string, double> question_type_weights = 58; // LITERAL 1.0, MAIN_IDEA 1.5… (doc. 06 §6)

  // privacidad / avanzado
  optional bool remote_llm_enabled = 60;
  optional bool ondevice_llm_enabled = 61;
  optional bool gaze_tracking_enabled = 62;
  optional int32 timing_sample_rate = 63;  // 20: 1 de cada N
  optional bool confidence_rating_enabled = 64; // false

  // controles
  optional bool volume_keys_adjust_wpm = 70; // false: las teclas de volumen cambian el WPM (doc. 10 §100b)
  optional bool haptics_enabled = 71;      // true: vibración (doc. 10 §101b)
  optional int32 pacer_wpm = 72;           // sin valor por defecto
}

message NaturalTiming {
  optional double length_weight = 1;         // 0.35 — peso adimensional del término de longitud
  optional double reference_chars = 2;       // 5.0 — longitud media de palabra en español
  optional double syllable_weight = 3;       // 0.15
  optional int32 comma_extra_millis = 4;     // 30
  optional int32 semicolon_extra_millis = 5; // 60
  optional int32 period_extra_millis = 6;    // 100
  optional int32 paragraph_extra_millis = 7; // 200
  optional int32 rare_word_extra_millis = 8; // 25
  optional double sentence_initial_factor = 9; // 1.05
  optional int32 number_extra_millis = 10;   // 50, una conjetura (doc. 10 §46d, G4)
}
```

**Todos los umbrales del punto 10 y 26 del encargo son ajustables desde aquí**, y todos viajan congelados dentro de `SessionConfigSnapshot`: temporización completa, agrupación, umbrales del adaptativo y pesos de las preguntas. Cambiar un umbral hoy no reescribe la historia. No se congelan `min_wpm`, `default_wpm`, `theme_mode`, las teclas de volumen, `score_formula_id` (que va en la sesión) ni los tres de privacidad (`remote_llm_enabled`, `ondevice_llm_enabled`, `gaze_tracking_enabled`). De estos, el lector aplica en vivo `min_wpm` y las teclas de volumen (§2.3, G12). Los otros dos del grupo «privacidad / avanzado», `timing_sample_rate` y `confidence_rating_enabled`, sí se congelan.

**Coherencia (G22, fase 1).** `UserPreferences.coherent()` impone `minWpm < maxWpm`, el WPM inicial entre los dos, paso y suelo positivos, y `minWordMillis < 60 000 / maxWpm`. Esa última es la condición para que la renormalización de doc. 04 §2.2 tenga solución; si no se cumple, baja `maxWpm`. Ajustes la aplica al guardar y el lector al leer, así que también se corrige un ajuste que dejó de ser coherente al cambiar otro. Los ajustes decimales avanzan por pasos y se cuantizan a dos decimales.

---

## 4. Migraciones

- Esquemas exportados a `core/database/schemas/`, versionados en git. Hay dos bases, cada una con su esquema, su versión y su lista de migraciones: `LectioDatabase` (`lectio.db`) y `TimingDatabase` (`timing.db`).
- La v1 cambió durante la fase 1 sin subir de versión ni migrar: no se había publicado y no había datos que conservar. A partir de la primera publicación, cada cambio sube la versión.
- Una clase `Migration` explícita por salto; **prohibido** `fallbackToDestructiveMigration()` en release. Los datos de este usuario son irreemplazables: son meses de entrenamiento.
- `MigrationTest` crea la base real de cada versión anterior desde su esquema exportado (`core/database/schemas/` entra en los assets de las pruebas), la llena, migra y comprueba que las sesiones antiguas siguen leyéndose, con centinela en las columnas nuevas. Cada base lleva su propio `MigrationTestHelper`; los dos van con `AndroidSQLiteDriver`, porque el de `SupportSQLiteDriver` falla en Windows. En la v1 comprueba que cada base se crea desde su esquema y Room la abre sin migrar, y que cada salto de versión de las dos tiene su `Migration`.
- Al añadir un ajuste a `SessionConfigSnapshot`, la migración rellena las filas antiguas con un **centinela explícito** (`-1`, `"UNKNOWN"`), nunca con el valor por defecto actual: hay que poder distinguir "estaba a 0,35" de "no lo sabemos".

---

## 5. Exportación

Tres formatos, desde Ajustes → Datos:

| Formato | Contenido | Para qué |
|---|---|---|
| `lectio-sessions.csv` | Una fila por sesión, columnas planas | Abrir en una hoja de cálculo |
| `lectio-full.json` | Volcado completo, todas las tablas, con la versión de esquema de cada base (`lectio.db` y `timing.db`) | Copia de seguridad y restauración |
| `lectio-research-bundle.zip` | `sessions.csv`, `blocks.csv`, `segments.csv` (los instantes de `timing.csv` y `events.csv` son relativos a su segmento), `events.csv`, `answers.csv`, `questions.csv`, `timing.csv`, `drills.csv`, `fatigue.csv`, `experiments.csv`, `README.md` con el diccionario de variables y `schema.json` | Análisis en R/Python |

El `README.md` del paquete se genera automáticamente e incluye el diccionario de cada columna, las unidades y una advertencia sobre `timingValid`. Sin diccionario, un CSV de 40 columnas es inútil dentro de seis meses.

Importación: restaurar desde `lectio-full.json` con detección de conflictos por `contentHash` y `sessionId`.

### 5.1 Copias de seguridad (doc. 10 §23b+d)

Dos mecanismos, porque el riesgo que cubren es distinto:

1. **Android Auto Backup**, activado en el manifiesto: cubre el cambio de móvil sin que el usuario haga nada. Tiene un límite de 25 MB y, si se pasa, no respalda nada, histórico incluido. Por eso `gaze.db` y `timing.db` (las muestras de timing) quedan fuera del respaldo en la nube: son el volumen y no son irreemplazables, porque los agregados de timing de cada bloque están en `lectio.db`. Auto Backup excluye ficheros, no tablas; por eso las muestras viven en su propia base desde la fase 1. Se excluyen el fichero y sus auxiliares de SQLite (`-wal`, `-shm`, `-journal`), además de `cache/`. La transferencia directa entre dispositivos no tiene ese límite y sí se lleva `timing.db`, salvo en Android 8–11: allí manda `backup_rules.xml`, donde una exclusión vale igual para la nube que para la transferencia. Desde Android 12 manda `data_extraction_rules.xml`, que las separa.
2. **Exportación automática de `lectio-full.json`** a una carpeta del dispositivo, **diaria si hubo actividad** (§24c). Es el fichero que el usuario puede copiar a mano a donde quiera. Llega con `:data:export`: en la fase 1 todavía no existe.

Al restaurar en un dispositivo distinto (§25d) se marca una **discontinuidad** en las series temporales —una línea vertical en los gráficos, porque el timing y la pantalla ya no son los mismos— y la app **propone** volver a medir la línea base. Propone; no obliga ni descarta el histórico.

---

## 6. Consultas que el dashboard necesita (y los índices que las sostienen)

| Pregunta del usuario | Consulta | Índice |
|---|---|---|
| ¿Cómo evoluciona mi velocidad sostenible? | `AdaptiveState` por bucket, serie temporal desde `Session` | `session(startedAt)` |
| ¿Dónde está mi curva WPM×comprensión? | `SELECT nominalWpm, comprehensionCorrected FROM session WHERE mode=? AND timingValid=1 AND comprehension IS NOT NULL` | `session(mode)` |
| ¿RSVP me funciona mejor que leer normal? | Agregado por `mode` con textos equiparados por `difficultyScore` | `session(mode)`, `text(difficultyScore)` |
| ¿Se me transfiere la mejora? | Sesiones con `plannedBy = TRANSFER_TEST`, serie temporal | `session(plannedBy)` |
| ¿La fatiga me limita? | `JOIN fatigue_report` sobre `nominalWpm` | clave primaria |
| ¿Qué tal por género? | Agregado por `text.genre` | `text(genre)` |

Desde la fase 1 la sesión congela el género y la dificultad de su texto (`textGenre`, `textDifficultyScore`, §2.3). Para analizar sesiones mandan esos: los de `text` pueden haberse corregido o recalculado después. Las filas de género y de dificultad de la tabla deberían leerlos de `session`, que en la v1 no tiene índice sobre ellos: los de la v1 son `text(genre)` y `text(difficultyScore)`.

Todas devuelven `Flow<...>` desde el DAO y se combinan en el ViewModel. Los agregados pesados (curva psicométrica ajustada) se calculan en `:engine:metrics`, no en SQL: son ajustes iterativos, no sumas.
