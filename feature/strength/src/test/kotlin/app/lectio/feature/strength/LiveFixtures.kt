package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.domain.strength.LiveDoubt
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveSet
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.PcEvent
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.RepObservation

/*
 * Lo que hace falta para probar y retratar la sesión en vivo desde las pantallas (contrato de la capa D, §6): las
 * filas de una serie, sus reps y sus dudas tal como las escribe el dominio, la vista de la sesión en vivo, y el PC que
 * analiza en pequeño —sus reps, sus lecturas y su `progress`— para llevar una sesión de verdad por los ViewModels.
 */

/** El congelado de fábrica: pausa de 15 s, tope de 3 dudas, barra de 20 kg y dos discos de 5, 10, 15 y 20. */
val CONFIG: StrengthConfigSnapshot =
    StrengthPreferences().snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS))

/** Lo que dice «Sesión terminada» de una sesión sin análisis en vivo. */
val NOT_ANALYZED = LiveSummary(
    analyzed = false,
    sets = 0,
    allSets = 0,
    exercises = emptyList(),
    definitive = false,
    replay = false,
    detectorChanged = false,
    unreliable = false,
    maxRestDoubts = CONFIG.maxRestDoubts,
    pending = 0,
)

/** El analizador de un PC que analiza de verdad, el del ejemplo `analyzer.json` (`protocol.md` §3.4). */
val ANALYZER = PcEvent.Analyzer(id = "fuerza-0.2+pose-x", thresholdsHash = "h-umbrales-1")

/** Un segundo del vídeo, en micros. */
const val SECOND = 1_000_000L

/** La pausa que cierra una serie con los ajustes de fábrica, en micros: 15 s. */
const val PAUSE = 15 * SECOND

/** Lo que dura una rep de [rep], del inicio al fin. */
const val REP_LENGTH = 2_400_000L

/** Una rep de [exercise] que empieza en [start], con el giro a la mitad. */
fun rep(
    start: Long,
    exercise: StrengthExercise? = StrengthExercise.SQUAT,
    confidence: Double = 0.95,
    bottomReached: Boolean? = null,
    topReached: Boolean? = true,
): PcEvent.Rep = PcEvent.Rep(
    RepObservation(
        startMicros = start,
        turnMicros = start + REP_LENGTH / 2,
        endMicros = start + REP_LENGTH,
        exercise = exercise,
        exerciseConfidence = 0.97,
        confidence = confidence,
        bottomReached = bottomReached,
        topReached = topReached,
        meanConcentricVelocityCmPerS = 41.5,
        rangeOfMotionCm = null,
    ),
)

/**
 * Una lectura de los discos en [at]; de fábrica, 80 kg con la barra de 20, los dos lados iguales y la tarjeta, y
 * **segura** con el umbral de fábrica, que desde la capa C2a es 0,95: por eso 0,97 y no el 0,93 de antes, que ahora se
 * preguntaría (contrato C2a §9.2).
 */
fun load(
    at: Long,
    left: List<Double>? = listOf(20.0, 10.0),
    right: List<Double>? = left,
    confidence: Double = 0.97,
    cardVisible: Boolean = true,
): PcEvent.Load = PcEvent.Load(LoadReading(at, left, right, confidence, cardVisible))

/** Una serie escrita, de fábrica la tercera de la sesión: cinco sentadillas con 100 kg leídos en los discos. */
@Suppress("LongParameterList") // cada campo de la fila con su nombre; cada test pone solo los suyos
fun setRecord(
    id: String = "serie",
    orderIndex: Int = 2,
    exercise: StrengthExercise? = StrengthExercise.SQUAT,
    exerciseOrigin: FieldOrigin = FieldOrigin.DETECTED,
    reps: Int = 5,
    repOrigin: FieldOrigin = FieldOrigin.DETECTED,
    loadKg: Double? = 100.0,
    loadOrigin: LoadOrigin = LoadOrigin.DETECTED,
    detectedLoadKg: Double? = loadKg,
): StrengthSetRecord = StrengthSetRecord(
    id = id,
    sessionId = "sesion",
    orderIndex = orderIndex,
    exercise = exercise,
    exerciseOrigin = exerciseOrigin,
    exerciseConfidence = 0.97,
    startMicros = 4 * SECOND,
    endMicros = 16 * SECOND,
    detectedRepCount = reps,
    repCount = reps,
    repCountOrigin = repOrigin,
    repCountConfidence = 0.95,
    loadKg = loadKg,
    loadOrigin = loadOrigin,
    detectedLoadKg = detectedLoadKg,
    loadConfidence = 0.93,
    discsRead = null,
    clipName = null,
    clipSha256 = null,
)

/** Las [count] reps de [setId]: completas las [fullUntil] primeras, y las demás sin llegar arriba. */
fun repRecords(
    setId: String,
    count: Int,
    bottomReached: Boolean? = true,
    fullUntil: Int = count,
): List<StrengthRepRecord> = List(count) { index ->
    StrengthRepRecord(
        setId = setId,
        repIndex = index,
        startMicros = (4 + 3 * index) * SECOND,
        turnMicros = (5 + 3 * index) * SECOND,
        endMicros = (6 + 3 * index) * SECOND,
        confidence = 0.94,
        bottomReached = bottomReached,
        topReached = index < fullUntil,
        meanConcentricVelocityCmPerS = null,
        rangeOfMotionCm = null,
    )
}

/** Una duda pendiente del detector sobre [setId]. */
fun doubtRecord(
    kind: DoubtKind,
    detected: String?,
    id: String = "duda-${kind.name.lowercase()}",
    setId: String = "serie",
    moment: DoubtMoment = DoubtMoment.REST,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = "sesion",
    setId = setId,
    setStartMicros = 4 * SECOND,
    kind = kind,
    raisedBy = DoubtRaisedBy.DETECTOR,
    moment = moment,
    confidence = 0.55,
    detected = detected,
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)

/**
 * Una duda como la enseña la sesión en vivo: con sus razones si es de la carga y su puesto en el tope; y, de la carga,
 * las pistas del PC y las series arrastradas que cuelgan de la suya (capa C2a).
 */
fun liveDoubt(
    doubt: StrengthDoubtRecord,
    reasons: Set<LoadDoubt> = emptySet(),
    ordinal: Int? = 1,
    hints: LoadHints? = null,
    alsoFor: List<Int> = emptyList(),
): LiveDoubt = LiveDoubt(doubt, reasons, ordinal, loadHints = hints, alsoForSetNumbers = alsoFor)

/** La vista de la sesión en vivo en [phase], con el congelado de fábrica. */
fun liveView(
    phase: LivePhase,
    unreliable: Boolean = false,
    bodyWeightKg: Double? = null,
    linkDown: Boolean = false,
    detectorChanged: Boolean = false,
): LiveView = LiveView(
    phase = phase,
    config = CONFIG,
    unreliable = unreliable,
    bodyWeight = bodyWeightKg?.let { BodyWeightRecord("peso", T0, it) },
    linkDown = linkDown,
    detectorChanged = detectorChanged,
)

/** Un descanso tras [set], que empezó en el fin de su última rep, con [doubt] por contestar. */
fun rest(
    set: StrengthSetRecord,
    reps: List<StrengthRepRecord> = repRecords(set.id, set.repCount),
    doubt: LiveDoubt? = null,
): LivePhase.Rest = LivePhase.Rest(LiveSet(set, reps), restStartMicros = set.endMicros, doubt = doubt)
