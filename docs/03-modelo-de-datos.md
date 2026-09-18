# 03 — Modelo de datos y almacenamiento local

> Principio rector: **el esquema tiene que permitir responder, dos años después, a "¿cómo estaba configurada exactamente aquella sesión?"**. Por eso cada sesión guarda una copia congelada de su configuración, no una referencia a los ajustes actuales.

---

## 1. Mapa de entidades

```
UserProfile 1─────* Session *─────1 TextSegment *─────1 Text
                      │
                      ├──* SessionBlock ──* PresentationSample   (muestreo de timing)
                      │        │
                      │        └──* InteractionEvent             (pausas, retrocesos, cambios de WPM)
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

---

## 2. Entidades

### 2.1 Texto y biblioteca

```kotlin
@Entity(tableName = "text", indices = [Index("contentHash", unique = true)])
data class TextEntity(
    @PrimaryKey val id: String,             // UUID
    val title: String,
    val author: String?,
    val source: TextSource,                 // PASTED, TXT, MARKDOWN, PDF, EPUB, CURATED
    val originalUri: String?,               // solo referencia; el archivo no se copia salvo petición
    val contentPath: String,                // ruta en filesDir del texto ya limpio
    val contentHash: String,                // SHA-256 del texto limpio → deduplicación y caché de preguntas
    val language: String,                   // "es", "en"
    val genre: TextGenre,                   // ver §2.2
    val genreAssignedBy: AssignedBy,        // USER, HEURISTIC, CURATED
    val wordCount: Int,
    val charCount: Int,
    val syllableCount: Int,
    val sentenceCount: Int,
    val paragraphCount: Int,
    val inflesz: Double?,                   // índice Szigriszt-Pazos
    val fernandezHuerta: Double?,
    val meanWordLength: Double,
    val meanSentenceLength: Double,
    val rareWordRatio: Double,              // proporción fuera de las 5.000 más frecuentes
    val difficultyScore: Double,            // 0..1 compuesto — ver doc. 04 §5
    val ocrUsed: Boolean,                   // texto obtenido por OCR: calidad reducida — doc. 05 §2.1
    val extractionQuality: Double,          // 0..1, ver doc. 05 §7
    val importedAt: Instant,
    val lastOpenedAt: Instant?,
    val isCurated: Boolean,                 // texto del corpus incluido: no se borra
)
```

**Por qué el texto va a un fichero y no a la base de datos.** Un capítulo de 60.000 palabras son ~350 KB. Meterlo en SQLite hace que cada consulta a la biblioteca arrastre BLOBs y que el `.db` crezca hasta hacer lentas las migraciones. Room guarda metadatos; `filesDir/texts/{id}.txt` guarda el contenido.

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
    SPEED_TEST,          // modo 7
    COMPREHENSION_TEST,  // modo 8
    ADAPTIVE,            // modo 9
    SKIMMING,            // modo 10: exploración declarada (doc. 01 §3)
}
```

### 2.3 Sesión

```kotlin
@Entity(tableName = "session", indices = [Index("startedAt"), Index("mode"), Index("textId")])
data class SessionEntity(
    @PrimaryKey val id: String,
    val profileId: String,
    val startedAt: Instant,
    val endedAt: Instant?,
    val mode: ReadingMode,
    val textId: String?,                    // null en drills puros
    val segmentId: String?,
    val levelId: Int?,
    val plannedBy: SessionOrigin,           // FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST
    val experimentRunId: String?,
    val experimentArm: String?,

    // --- resultados agregados (desnormalizados a propósito: el dashboard los lee mil veces) ---
    val wordsPresented: Int,
    val charsPresented: Int,
    val syllablesPresented: Int,            // métrica estable entre lenguas — doc. 04 §7.3
    val activeMillis: Long,                 // sin contar pausas
    val nominalWpm: Int,                    // el que se pidió
    val achievedWpm: Double,                // palabras / tiempo activo real
    val comprehension: Double?,             // 0..1 bruta
    val comprehensionCorrected: Double?,    // corregida por azar — doc. 04 §7
    val effectiveWpm: Double?,
    val scoreFormulaId: String,             // qué fórmula se usó → permite recalcular el histórico
    val retentionImmediate: Double?,
    val backtrackCount: Int,                // veces que se usó ← : proxy de regresión
    val pauseCount: Int,
    val speedAdjustCount: Int,
    val completed: Boolean,
    val timingValid: Boolean,               // false si el jitter superó el umbral
    val extractionQualityLow: Boolean,      // texto importado de calidad dudosa — doc. 05 §7
    val excludedFromAnalysis: Boolean,      // derivado: timing inválido, extracción mala,
                                            // respuestas sospechosas o abandono
    val timingJitterP95Nanos: Long,
    val displayRefreshHz: Float,
    val deviceModel: String,                // los experimentos entre dispositivos no son comparables
    val appVersionCode: Int,

    // --- configuración congelada ---
    @Embedded(prefix = "cfg_") val config: SessionConfigSnapshot,
)

enum class SessionOrigin { FREE, LEVEL_PROGRAM, EXPERIMENT, TRANSFER_TEST, BASELINE }
```

```kotlin
/** Copia inmutable de TODO lo que influye en la presentación. Si se añade un ajuste nuevo,
 *  se añade aquí y se migra con valor por defecto explícito. */
data class SessionConfigSnapshot(
    // --- temporización (doc. 04 §2.2, todos los campos de NaturalParams) ---
    val timingMode: TimingMode,             // CONSTANT | NATURAL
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
    val sentenceInitialFactor: Double,

    // --- ORP ---
    val orpEnabled: Boolean,
    val orpStrategyId: String,              // GEOMETRIC | LEFT_OF_CENTER | PROPORTIONAL | CUSTOM | AB
    val orpProportion: Double?,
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
    val fontFamily: String,
    val fontSizeSp: Float,
    val letterSpacingEm: Float,
    val textColorArgb: Int,
    val backgroundColorArgb: Int,
    val anchorColorArgb: Int,               // marcador ORP: cada tema tiene el suyo (doc. 07 §1.1)
    val guideColorArgb: Int,
    val horizontalMarginDp: Int,
    val centerGuideVisible: Boolean,
    val columnCount: Int,
    val pacerEnabled: Boolean,              // marcapasos en lectura convencional — doc. 07 §2.4
    val pacerWpm: Int?,
    val timingSampleRate: Int,              // 1 de cada N: afecta a qué se puede auditar después
)
```

### 2.4 Bloques y timing

Una sesión completa de 27 minutos son once bloques distintos (doc. 07 §7). Cada uno con su propia velocidad, modo y resultado.

```kotlin
@Entity(tableName = "session_block", foreignKeys = [/* session */], indices = [Index("sessionId")])
data class SessionBlockEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val orderIndex: Int,
    val kind: BlockKind,                    // WARMUP, FIXATION, VISUAL_FIELD, RSVP, RSVP_ORP,
                                            // CHUNKED, REAL_TEXT, COLUMNS, DRILL, TEST
    val mode: ReadingMode,
    val nominalWpm: Int,
    val achievedWpm: Double,
    val wordsPresented: Int,
    val itemsPresented: Int,                // ítems = palabras en RSVP, grupos en modo agrupado
    val activeMillis: Long,
    val backtrackCount: Int,
    val timingErrorMeanNanos: Long,         // sobre instantes absolutos, no duraciones (doc. 02 §2.3)
    val timingJitterP95Nanos: Long,         // p95 de |instante real − instante nominal|
    val comprehension: Double?,             // bloques de lectura con preguntas propias: 0..1 bruta
    val comprehensionCorrected: Double?,    // corregida por azar; alimenta la escalera (doc. 04 §6.1)
    val accuracy: Double?,                  // solo en bloques de tipo drill/test
)
```

**Por qué la comprensión también va por bloque.** Una sesión completa tiene dos bloques RSVP idénticos salvo por el ORP (doc. 07 §7.1) y el resumen muestra la comprensión de cada uno. Con la comprensión solo a nivel de sesión, ese par no se podía guardar, y la escalera de la capa micro (doc. 04 §6.1) no tenía de dónde leer.

```kotlin
/** Muestreo del timing real. NO se guarda una fila por palabra: a 500 WPM y 30 min serían
 *  15.000 filas por sesión. Se guarda 1 de cada N (configurable, por defecto 20) más
 *  el 100 % de los ítems cuyo instante real se desvió del nominal más de un fotograma. */
@Entity(tableName = "presentation_sample", indices = [Index("blockId")])
data class PresentationSampleEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val itemIndex: Int,
    val wordIndex: Int,
    val itemChars: Int,
    val itemWords: Int,
    val nominalDurationNanos: Long,
    val actualDurationNanos: Long,
    val nominalOnsetNanos: Long,            // instante nominal sin cuantizar, desde el inicio del bloque
    val onsetOffsetNanos: Long,             // instante real, desde el inicio del bloque y sin pausas
    val orpIndex: Int?,                     // qué letra se ancló, para auditar el algoritmo
    val anchorRelaxed: Boolean,             // el ancla se desplazó porque la palabra no cabía — doc. 04 §3.2
)
```

```kotlin
@Entity(tableName = "interaction_event", indices = [Index("blockId")])
data class InteractionEventEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    val blockId: String,
    val atOffsetNanos: Long,
    val type: InteractionType,              // PAUSE, RESUME, BACK, FORWARD, SPEED_UP, SPEED_DOWN, RESTART
    val wordIndex: Int,
    val valueAfter: Int?,                   // p. ej. el WPM resultante
)
```

**Poda** (doc. 10 §29b): las filas de `presentation_sample` se borran a los 6 meses. Son el 90 % del volumen y solo sirven para validar la sesión; los agregados de `session_block`, las respuestas y la fatiga se conservan siempre.

**Los retrocesos son el dato caro de este proyecto.** Schotter et al. (2014) (doc. 01 §2.4) indican que las regresiones sostienen la comprensión. Sin eye tracking no podemos medir regresiones oculares, pero **sí** podemos medir cuántas veces el usuario pulsa ← porque no ha entendido algo. Es un indicador tosco y voluntario, pero es el único que tenemos y por eso se registra con el índice de palabra exacto: permite saber *qué* pasaje se releyó.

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

Tabla en **una base de datos Room aparte** (`gaze.db`): volumen muy distinto (30–60 Hz), se puede borrar entera sin tocar el histórico, y su ausencia no rompe nada.

---

## 3. Ajustes (Proto DataStore)

```protobuf
message UserSettings {
  // velocidad
  int32 min_wpm = 1;              // por defecto 100
  int32 max_wpm = 2;              // por defecto 900
  int32 wpm_step = 3;             // por defecto 25
  int32 default_wpm = 4;

  // temporización
  TimingMode timing_mode = 10;    // CONSTANT | NATURAL
  int32 min_word_millis = 11;     // por defecto 60
  double max_word_factor = 12;    // por defecto 3.0 → tope = 3 × duración base (doc. 04 §2.2)
  NaturalTiming natural = 13;     // parámetros del modo natural

  // ORP
  bool orp_enabled = 20;
  string orp_strategy_id = 21;
  double orp_proportion = 22;     // 0.35 por defecto
  bool center_guide_visible = 23;

  // agrupación
  int32 words_per_fixation = 30;
  string chunking_strategy_id = 31;
  int32 fixations_per_line = 32;  // 3 → 2 → 1
  int32 guide_level = 33;
  string chunk_timing_id = 34;    // PROPORTIONAL | FIXED_PLUS_LINEAR
  int32 chunk_fixed_cost_millis = 35; // 80

  // apariencia
  string font_family = 40;
  float font_size_sp = 41;
  float letter_spacing_em = 42;
  int32 text_color = 43;
  int32 background_color = 44;
  int32 horizontal_margin_dp = 45;
  ThemeMode theme_mode = 46;      // SYSTEM | LIGHT | DARK | HIGH_CONTRAST

  // entrenamiento
  int32 session_minutes = 50;
  double comprehension_target = 51;   // 0.85
  double comprehension_increase_threshold = 52; // 0.90
  double comprehension_decrease_threshold = 53; // 0.80
  double increase_percent = 54;   // 0.05
  double decrease_percent = 55;   // 0.075
  int32 sessions_before_increase = 56; // 3
  string score_formula_id = 57;
  map<string, double> question_type_weights = 58; // LITERAL 1.0, MAIN_IDEA 1.5… (doc. 06 §6)

  // privacidad / avanzado
  bool remote_llm_enabled = 60;
  bool ondevice_llm_enabled = 61;
  bool gaze_tracking_enabled = 62;
  int32 timing_sample_rate = 63;  // 1 de cada N
  bool confidence_rating_enabled = 64;
}

message NaturalTiming {
  double length_weight = 1;         // 0.35 — peso adimensional del término de longitud
  double reference_chars = 2;       // 5.0 — longitud media de palabra en español
  double syllable_weight = 3;       // 0.15
  int32 comma_extra_millis = 4;     // 30
  int32 semicolon_extra_millis = 5; // 60
  int32 period_extra_millis = 6;    // 100
  int32 paragraph_extra_millis = 7; // 200
  int32 rare_word_extra_millis = 8; // 25
  double sentence_initial_factor = 9; // 1.05
}
```

**Todos los umbrales del punto 10 y 26 del encargo son ajustables desde aquí**, y todos viajan congelados dentro de `SessionConfigSnapshot`: temporización completa, agrupación, umbrales del adaptativo y pesos de las preguntas. Cambiar un umbral hoy no reescribe la historia.

---

## 4. Migraciones

- Esquemas exportados a `core/database/schemas/`, versionados en git.
- Una clase `Migration` explícita por salto; **prohibido** `fallbackToDestructiveMigration()` en release. Los datos de este usuario son irreemplazables: son meses de entrenamiento.
- `MigrationTest` con la base real de la versión anterior (fixtures en `assets/`), comprobando que las sesiones antiguas siguen leyéndose.
- Al añadir un ajuste a `SessionConfigSnapshot`, la migración rellena las filas antiguas con un **centinela explícito** (`-1`, `"UNKNOWN"`), nunca con el valor por defecto actual: hay que poder distinguir "estaba a 0,35" de "no lo sabemos".

---

## 5. Exportación

Tres formatos, desde Ajustes → Datos:

| Formato | Contenido | Para qué |
|---|---|---|
| `lectio-sessions.csv` | Una fila por sesión, columnas planas | Abrir en una hoja de cálculo |
| `lectio-full.json` | Volcado completo, todas las tablas, con `schemaVersion` | Copia de seguridad y restauración |
| `lectio-research-bundle.zip` | `sessions.csv`, `blocks.csv`, `answers.csv`, `questions.csv`, `timing.csv`, `drills.csv`, `fatigue.csv`, `experiments.csv`, `README.md` con el diccionario de variables y `schema.json` | Análisis en R/Python |

El `README.md` del paquete se genera automáticamente e incluye el diccionario de cada columna, las unidades y una advertencia sobre `timingValid`. Sin diccionario, un CSV de 40 columnas es inútil dentro de seis meses.

Importación: restaurar desde `lectio-full.json` con detección de conflictos por `contentHash` y `sessionId`.

### 5.1 Copias de seguridad (doc. 10 §23b+d)

Dos mecanismos, porque el riesgo que cubren es distinto:

1. **Android Auto Backup**, activado en el manifiesto: cubre el cambio de móvil sin que el usuario haga nada. Límite de 25 MB, así que se excluyen del respaldo `gaze.db` y las muestras de timing, que son el volumen y no son irreemplazables.
2. **Exportación automática de `lectio-full.json`** a una carpeta del dispositivo, **diaria si hubo actividad** (§24c). Es el fichero que el usuario puede copiar a mano a donde quiera.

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

Todas devuelven `Flow<...>` desde el DAO y se combinan en el ViewModel. Los agregados pesados (curva psicométrica ajustada) se calculan en `:engine:metrics`, no en SQL: son ajustes iterativos, no sumas.
