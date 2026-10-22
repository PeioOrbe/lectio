package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.engine.strength.BestSet
import app.lectio.engine.strength.DayBest
import app.lectio.engine.strength.ExercisePanel
import app.lectio.engine.strength.OneRepMaxEstimate
import app.lectio.engine.strength.SessionLog
import app.lectio.engine.strength.SessionRecords
import app.lectio.engine.strength.SessionTonnage
import app.lectio.engine.strength.StrengthPanel
import app.lectio.engine.strength.Tonnage
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/*
 * Lo que retratan las pantallas de la capa E (G825): el registro de la maqueta «Registro» —nueve series de sentadilla,
 * banca y dominadas, armado por el motor con `SessionLog.of`, como en la app—, un panel como el de la maqueta «Panel A»
 * y los discos de la maqueta «Discos». Los datos son los de los `<script>` de las maquetas.
 */

/** El martes 14 de octubre de la maqueta, a las 18:02 en UTC, la zona de las capturas. */
val LOG_START: Instant = Instant.parse("2026-10-14T18:02:00Z")

/** El peso corporal de la maqueta: 72,5 kg, apuntado el domingo 12 de octubre. */
val BODY_WEIGHT = BodyWeightRecord(id = "peso", recordedAt = Instant.parse("2026-10-12T08:00:00Z"), kg = 72.5)

/**
 * Una sesión cerrada a mano, definitiva y analizada en directo, de 41 min y medio, con **los discos de la maqueta
 * congelados**: el de 20 kg con su diámetro, que es la escala de la velocidad de la barra (`SessionLog`, L2-5). Con el
 * congelado de fábrica, sin ningún diámetro, el registro no da ninguna velocidad en cm/s —no hay con qué medirla—, y
 * las capturas de la maqueta la perderían.
 */
fun logSession(
    registry: StrengthRegistryState = StrengthRegistryState.DEFINITIVE,
    analyzerId: String? = ANALYZER.id,
): StrengthSessionRecord = closedSession("registro").copy(
    startedAt = LOG_START,
    endedAt = LOG_START.plusSeconds(LOG_SECONDS),
    recordedDurationMicros = LOG_SECONDS * SECOND,
    linkMode = StrengthLinkMode.LIVE,
    registryState = registry,
    definitiveAt = LOG_START.plusSeconds(LOG_SECONDS).takeIf { registry == StrengthRegistryState.DEFINITIVE },
    analyzerId = analyzerId,
    analyzerThresholdsHash = analyzerId?.let { ANALYZER.thresholdsHash },
    uploadState = StrengthUploadState.NOT_NEEDED,
    config = MEASURED_CONFIG,
)

/** Lo que dura la sesión de la maqueta: 41 min 30 s, que son «41 min». */
private const val LOG_SECONDS = 41L * 60 + 30

/**
 * Cómo es una serie del registro: su ejercicio, sus reps y su carga con su origen, el descanso que la sigue, el tempo
 * de cada rep, su velocidad y su recorrido, cuántas fueron completas en las dominadas —las dos marcas— y cuántas de
 * las últimas no llegaron arriba en banca y sentadilla, donde abajo es «sin medir»: la profundidad de la sentadilla y
 * la barra al pecho no se ven de frente.
 */
private data class Spec(
    val exercise: StrengthExercise?,
    val reps: Int,
    val loadKg: Double?,
    val loadOrigin: LoadOrigin,
    val restAfterSeconds: Long,
    val descentMillis: Long,
    val ascentMillis: Long,
    val velocity: Double? = null,
    val range: Double? = null,
    val complete: Int? = null,
    val topMissed: Int = 0,
    val exerciseOrigin: FieldOrigin = FieldOrigin.DETECTED,
    val repOrigin: FieldOrigin = FieldOrigin.DETECTED,
    val detectedReps: Int = reps,
    val discsRead: String? = null,
)

/** Las nueve series de la maqueta «Registro», con sus descansos de 2:10 a 3:00. */
private val MOCKUP = listOf(
    Spec(StrengthExercise.SQUAT, 5, 60.0, LoadOrigin.DETECTED, 130, 1_800, 900, velocity = 46.4, range = 54.0),
    Spec(
        StrengthExercise.SQUAT,
        5,
        80.0,
        LoadOrigin.DETECTED,
        155,
        1_900,
        1_000,
        velocity = 41.2,
        range = 52.0,
        topMissed = 1,
    ),
    Spec(
        StrengthExercise.SQUAT,
        5,
        100.0,
        LoadOrigin.DETECTED,
        185,
        2_000,
        1_300,
        velocity = 33.9,
        range = 47.0,
        repOrigin = FieldOrigin.CORRECTED,
        detectedReps = 6,
    ),
    Spec(StrengthExercise.BENCH_PRESS, 8, 60.0, LoadOrigin.DETECTED, 140, 1_600, 800, velocity = 38.0, range = 39.0),
    Spec(StrengthExercise.BENCH_PRESS, 7, null, LoadOrigin.UNMEASURED, 165, 1_700, 900, discsRead = "20|?"),
    Spec(
        StrengthExercise.BENCH_PRESS,
        6,
        70.0,
        LoadOrigin.DETECTED,
        180,
        1_700,
        1_000,
        velocity = 31.0,
        range = 37.0,
        repOrigin = FieldOrigin.UNCONFIRMED,
    ),
    Spec(StrengthExercise.PULL_UP, 8, null, LoadOrigin.BODY_WEIGHT, 150, 1_200, 1_400, complete = 6),
    Spec(StrengthExercise.PULL_UP, 7, null, LoadOrigin.BODY_WEIGHT, 160, 1_200, 1_500, complete = 5),
    Spec(StrengthExercise.PULL_UP, 6, null, LoadOrigin.BODY_WEIGHT, 0, 1_300, 1_600, complete = 6),
)

/**
 * El registro de la maqueta, armado por el motor: con su peso corporal, una corrección de las reps en el descanso
 * (6 → 5), una carga sin medir con un lado sin leer, unas reps «sin confirmar» y todos los clips si [clips].
 */
fun mockupLog(
    session: StrengthSessionRecord = logSession(),
    clips: Boolean = true,
): SessionLog {
    val (sets, reps) = build(session.id, MOCKUP, clips)
    val doubts = listOf(
        logDoubt(sets[2], DoubtKind.REPS, detected = "6", answer = "5", outcome = DoubtOutcome.CORRECTED),
        logDoubt(sets[5], DoubtKind.REPS, detected = "6", answer = null, outcome = DoubtOutcome.UNANSWERED),
    )
    return SessionLog.of(SessionRecords(session, sets, reps), doubts, listOf(BODY_WEIGHT))
}

/**
 * Un registro provisional y poco fiable, sin clips, con lo que la maqueta no enseñaba: una serie de ejercicio sin
 * reconocer, una que el usuario dijo en el registro que no lo era, una carga confirmada al terminar y una respuesta de
 * una serie que ya no está.
 */
fun provisionalLog(): SessionLog {
    val session = logSession(registry = StrengthRegistryState.PROVISIONAL).copy(unreliable = true)
    val specs = listOf(
        Spec(StrengthExercise.SQUAT, 5, 90.0, LoadOrigin.CONFIRMED, 150, 1_900, 1_100, velocity = 36.0, range = 50.0),
        Spec(null, 4, 90.0, LoadOrigin.DETECTED, 140, 1_900, 1_100, velocity = 35.0, range = 49.0),
        Spec(null, 3, 90.0, LoadOrigin.DETECTED, 0, 1_500, 900, exerciseOrigin = FieldOrigin.CORRECTED),
    )
    val (sets, reps) = build(session.id, specs, clips = false)
    val doubts = listOf(
        logDoubt(sets[0], DoubtKind.LOAD, detected = "90", answer = "90", outcome = DoubtOutcome.CONFIRMED)
            .copy(moment = DoubtMoment.END),
        logDoubt(sets[2], DoubtKind.EXERCISE, detected = "SQUAT", answer = "NONE", outcome = DoubtOutcome.CORRECTED)
            .copy(raisedBy = DoubtRaisedBy.USER, moment = DoubtMoment.END, confidence = null),
        logDoubt(sets[0], DoubtKind.REPS, detected = "6", answer = "5", outcome = DoubtOutcome.CORRECTED)
            .copy(id = "huérfana", setId = "una-que-ya-no-esta"),
        // dos más del detector, sin contestar y de series que ya no están: con ellas pasa del tope de 3, «poco fiable»
        logDoubt(sets[0], DoubtKind.LOAD, detected = null, answer = null, outcome = DoubtOutcome.UNANSWERED)
            .copy(id = "sin-contestar-1", setId = null),
        logDoubt(sets[0], DoubtKind.REPS, detected = "4", answer = null, outcome = DoubtOutcome.UNANSWERED)
            .copy(id = "sin-contestar-2", setId = null, moment = DoubtMoment.END),
    )
    return SessionLog.of(SessionRecords(session, sets, reps), doubts, emptyList())
}

/** Las series y las reps de [specs], seguidas en el vídeo con sus descansos, desde el minuto 1. */
private fun build(
    sessionId: String,
    specs: List<Spec>,
    clips: Boolean,
): Pair<List<StrengthSetRecord>, List<StrengthRepRecord>> {
    var cursor = 60 * SECOND
    val sets = ArrayList<StrengthSetRecord>()
    val reps = ArrayList<StrengthRepRecord>()
    specs.forEachIndexed { index, spec ->
        val id = "$sessionId-$index"
        val pullUp = spec.exercise == StrengthExercise.PULL_UP
        val repMicros = (spec.descentMillis + spec.ascentMillis) * MILLI
        val first = cursor
        repeat(spec.reps) { rep ->
            val start = first + rep * (repMicros + GAP_BETWEEN_REPS)
            // En banca y sentadilla el giro es abajo: se baja y luego se sube; en dominadas, al revés.
            val toTurn = (if (pullUp) spec.ascentMillis else spec.descentMillis) * MILLI
            reps += StrengthRepRecord(
                setId = id,
                repIndex = rep,
                startMicros = start,
                turnMicros = start + toTurn,
                endMicros = start + repMicros,
                confidence = 0.94,
                // De frente, abajo se mide solo en las dominadas (los brazos extendidos); arriba, en los tres, salvo en
                // una serie de ejercicio sin reconocer, de la que el PC no mide ninguna marca.
                bottomReached = if (pullUp) spec.complete?.let { true } else null,
                topReached = when {
                    pullUp -> spec.complete?.let { rep < it }
                    spec.exercise == null -> null
                    else -> rep < spec.reps - spec.topMissed
                },
                meanConcentricVelocityCmPerS = spec.velocity,
                rangeOfMotionCm = spec.range,
            )
        }
        val end = first + spec.reps * repMicros + (spec.reps - 1) * GAP_BETWEEN_REPS
        sets += StrengthSetRecord(
            id = id,
            sessionId = sessionId,
            orderIndex = index,
            exercise = spec.exercise,
            exerciseOrigin = spec.exerciseOrigin,
            exerciseConfidence = 0.97,
            startMicros = first,
            endMicros = end,
            detectedRepCount = spec.detectedReps,
            repCount = spec.reps,
            repCountOrigin = spec.repOrigin,
            repCountConfidence = 0.95,
            loadKg = spec.loadKg,
            loadOrigin = spec.loadOrigin,
            detectedLoadKg = spec.loadKg,
            loadConfidence = 0.93,
            discsRead = spec.discsRead,
            clipName = if (clips) "20261014_180200-serie-${(index + 1).toString().padStart(2, '0')}.mp4" else null,
            clipSha256 = if (clips) "sha-$id" else null,
        )
        cursor = end + spec.restAfterSeconds * SECOND
    }
    return sets to reps
}

/** Una duda de [set], ya cerrada como [outcome], del detector y en el descanso. */
private fun logDoubt(
    set: StrengthSetRecord,
    kind: DoubtKind,
    detected: String?,
    answer: String?,
    outcome: DoubtOutcome,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = "duda-${set.id}-${kind.name.lowercase()}",
    sessionId = set.sessionId,
    setId = set.id,
    setStartMicros = set.startMicros,
    kind = kind,
    raisedBy = DoubtRaisedBy.DETECTOR,
    moment = DoubtMoment.REST,
    confidence = 0.55,
    detected = detected,
    answer = answer,
    outcome = outcome,
    askedAt = LOG_START.plusSeconds(300),
    answeredAt = answer?.let { LOG_START.plusSeconds(310) },
    reaskOf = null,
)

/** El registro de [log] como lo pinta la pantalla, en la zona de las capturas. */
fun logView(log: SessionLog): LogView = SessionLogMapping.view(log, ZoneOffset.UTC)

/** La serie [index] del registro de la maqueta, para «Corregir esta serie». */
fun mockupSet(index: Int): StrengthSetRecord = mockupLog().groups.flatMap { it.sets }[index].set

private const val MILLI = 1_000L
private const val GAP_BETWEEN_REPS = 300_000L

// ---------------------------------------------------------------------------------------------------------------
// El panel (maqueta «Panel A»)
// ---------------------------------------------------------------------------------------------------------------

/** El último día del panel de las capturas, el martes de la maqueta. */
val PANEL_UNTIL: Instant = Instant.parse("2026-10-14T20:00:00Z")

/** Una mejor serie de [kg] × [reps] el día [date]. */
fun best(
    kg: Double,
    reps: Int,
    date: LocalDate,
    exercise: StrengthExercise = StrengthExercise.SQUAT,
): BestSet = BestSet(setRecord(exercise = exercise, reps = reps, loadKg = kg), loadKg = kg, date = date)

/** El tonelaje de la sesión del día [date]. */
fun tonnage(
    date: LocalDate,
    value: Tonnage,
    definitive: Boolean = value is Tonnage.Complete,
): SessionTonnage = SessionTonnage(
    sessionId = "s-$date",
    startedAt = date.atTime(18, 0).toInstant(ZoneOffset.UTC),
    date = date,
    definitive = definitive,
    tonnage = value,
)

/** Los ocho martes y viernes de la maqueta, del 26 de agosto al 14 de octubre. */
val PANEL_DAYS: List<LocalDate> = listOf(
    LocalDate.of(2026, 8, 26),
    LocalDate.of(2026, 9, 2),
    LocalDate.of(2026, 9, 9),
    LocalDate.of(2026, 9, 16),
    LocalDate.of(2026, 9, 23),
    LocalDate.of(2026, 9, 30),
    LocalDate.of(2026, 10, 7),
    LocalDate.of(2026, 10, 14),
)

/**
 * La sentadilla de la maqueta: de 80 × 5 a 100 × 5 en ocho semanas, una sesión con el tonelaje incompleto, un descanso
 * medio de 2:35, una duración media de 39 min y el 1RM estimado con Epley desde 100 × 5.
 */
fun squatPanel(): ExercisePanel {
    val loads = listOf(80.0, 80.0, 85.0, 85.0, 90.0, 95.0, 95.0, 100.0)
    val days = PANEL_DAYS.zip(loads) { day, kg -> DayBest(day, best(kg, 5, day)) }
    val tonnages = PANEL_DAYS.mapIndexed { index, day ->
        val value = if (index == 3) Tonnage.Incomplete(missingSets = 1) else Tonnage.Complete(2_400.0 + 160 * index)
        tonnage(day, value)
    }
    val top = checkNotNull(days.last().best)
    return ExercisePanel(
        exercise = StrengthExercise.SQUAT,
        bestByDay = days,
        tonnageBySession = tonnages,
        meanRestMicros = 155 * SECOND,
        meanDurationMicros = 39 * 60 * SECOND,
        oneRepMax = OneRepMaxEstimate(from = top, formulaId = StrengthDefinitions.EPLEY_V1, kg = EPLEY_100_X_5),
    )
}

/** Lo que da Epley con 100 kg × 5: 100 · (1 + 5/30), unos 116,7 kg. */
private const val EPLEY_100_X_5 = 100.0 * (1 + 5 / 30.0)

/**
 * Las dominadas: un día entrenado sin peso corporal vigente —sin carga, sin punto— y una mejor serie de 15 reps, con
 * la que Epley no estima.
 */
fun pullUpPanel(): ExercisePanel {
    val days = listOf(
        DayBest(PANEL_DAYS[4], best(72.5, 8, PANEL_DAYS[4], StrengthExercise.PULL_UP)),
        DayBest(PANEL_DAYS[5], null),
        DayBest(PANEL_DAYS[6], best(73.0, 15, PANEL_DAYS[6], StrengthExercise.PULL_UP)),
    )
    return ExercisePanel(
        exercise = StrengthExercise.PULL_UP,
        bestByDay = days,
        tonnageBySession = listOf(
            tonnage(PANEL_DAYS[4], Tonnage.Complete(1_450.0)),
            tonnage(PANEL_DAYS[5], Tonnage.Incomplete(missingSets = 3)),
            tonnage(PANEL_DAYS[6], Tonnage.Complete(1_960.0)),
        ),
        meanRestMicros = 150 * SECOND,
        meanDurationMicros = 38 * 60 * SECOND,
        oneRepMax = OneRepMaxEstimate(
            from = checkNotNull(days[2].best),
            formulaId = StrengthDefinitions.EPLEY_V1,
            kg = null,
        ),
    )
}

/** Un ejercicio sin nada en el periodo. */
fun emptyPanel(exercise: StrengthExercise): ExercisePanel = ExercisePanel(
    exercise = exercise,
    bestByDay = emptyList(),
    tonnageBySession = emptyList(),
    meanRestMicros = null,
    meanDurationMicros = null,
    oneRepMax = null,
)

/** El panel de las ocho semanas hasta [PANEL_UNTIL], con [definitive] sesiones definitivas y estos ejercicios. */
fun panel(
    definitive: Int,
    bench: ExercisePanel = emptyPanel(StrengthExercise.BENCH_PRESS),
    squat: ExercisePanel = emptyPanel(StrengthExercise.SQUAT),
    pullUps: ExercisePanel = emptyPanel(StrengthExercise.PULL_UP),
): StrengthPanel = StrengthPanel(
    from = PANEL_UNTIL.minusSeconds(StrengthPanel.DEFAULT_WEEKS * 7L * 86_400),
    until = PANEL_UNTIL,
    definitiveSessions = definitive,
    exercises = listOf(bench, squat, pullUps),
)

/** Lo que hay hoy: ninguna sesión definitiva, y tres provisionales de sentadilla, que solo dan «incompleto». */
fun provisionalOnlyPanel(): StrengthPanel = panel(
    definitive = 0,
    squat = emptyPanel(StrengthExercise.SQUAT).copy(
        tonnageBySession = PANEL_DAYS.takeLast(3).map {
            tonnage(it, Tonnage.Incomplete(missingSets = 0), definitive = false)
        },
    ),
)

// ---------------------------------------------------------------------------------------------------------------
// Los discos (maqueta «Discos»)
// ---------------------------------------------------------------------------------------------------------------

/**
 * Los cuatro discos de la maqueta, medidos como pide la lectura por el grosor (capa C2a): el mismo diámetro, 45 cm, y
 * los grosores del ejemplo del contrato, 2,5/3,7/4,9/6,1 cm, con los que el ancho no separa 50 de 60 kg ni 80 de 90
 * (§5.3). Los nombres y los colores de la capa E se quedan como estaban: ninguna pantalla los enseña ya.
 */
val MOCKUP_DISCS: List<DiscSpec> = listOf(
    DiscSpec(20.0, 2, "Azul oscuro", 0xFF2B4C9B.toInt(), diameterMm = 450, thicknessMm = 61),
    DiscSpec(15.0, 2, "Amarillo", 0xFFF2C230.toInt(), diameterMm = 450, thicknessMm = 49),
    DiscSpec(10.0, 2, "Verde medio", 0xFF2E8B57.toInt(), diameterMm = 450, thicknessMm = 37),
    DiscSpec(5.0, 2, "", null, diameterMm = 450, thicknessMm = 25),
)

/**
 * El congelado de fábrica con los discos de la maqueta, que tienen sus diámetros: el de 20 kg da la escala de la
 * velocidad (`SessionLog`, L2-5). Va **detrás** de [MOCKUP_DISCS]: las propiedades de un fichero se inicializan en su
 * orden, y delante lo leería todavía sin valor.
 */
val MEASURED_CONFIG: StrengthConfigSnapshot = StrengthPreferences(discs = MOCKUP_DISCS)
    .snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS))

/**
 * La pantalla de los discos de la maqueta, con el peso corporal de la maqueta vigente: apuntado el domingo 12 a las
 * 8:00, vale para las sesiones que empiecen entre el 5 y el 19 a las 8:00 (en UTC, la zona de las capturas).
 */
fun mockupDiscs(): DiscsUiState = DiscsUiState(
    discs = MOCKUP_DISCS,
    barKg = 20.0,
    widths = DiscsMapping.widths(20.0, MOCKUP_DISCS),
    bodyWeight = BodyWeightView.Current(
        kg = 72.5,
        recordedAt = LocalDateTime.of(2026, 10, 12, 8, 0),
        validFrom = LocalDateTime.of(2026, 10, 5, 8, 0),
        validUntil = LocalDateTime.of(2026, 10, 19, 8, 0),
    ),
)
