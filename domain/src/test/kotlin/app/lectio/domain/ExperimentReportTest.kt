package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ChunkingDefaults
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.metrics.PredictionVerdict
import app.lectio.engine.metrics.ScoreFormula
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant

/**
 * El informe de un experimento (docs/08 §3.2).
 *
 * Lo que de verdad prueba cada caso: que el informe **no diga más de lo que mide** —las cinco filas
 * siempre, la que no compara sin números y con su motivo, las exclusiones contadas— y que el veredicto de
 * la predicción y el «estos datos no distinguen» sean **dos cosas separadas**, que es el punto de §3.2.
 */
class ExperimentReportTest : StringSpec({

    "las cinco filas están siempre, y la de retrocesos contra el modo 1 no compara nada" {
        val report = reportOf(
            first = listOf(Reading(effective = 400.0, comprehension = 0.90, achieved = 445.0, backtracks = 3)),
            second = listOf(Reading(effective = 380.0, comprehension = 0.95, achieved = 400.0, backtracks = 0)),
        )
        report.rows.map { it.metric } shouldContainExactly ExperimentMetric.entries
        val backtracks = report.rows.first { it.metric == ExperimentMetric.BACKTRACKS_PER_100_WORDS }
        withClue("el brazo del modo 1 no cuenta retrocesos: guarda marcas de relectura (docs/03 §2.4)") {
            backtracks.comparable.shouldBeFalse()
            backtracks.difference.shouldBeNull()
            backtracks.first.values.isEmpty().shouldBeTrue()
        }
        withClue("y la fila existe igual, para que nadie la busque y crea que se perdió") {
            report.rows.count { it.metric == ExperimentMetric.BACKTRACKS_PER_100_WORDS } shouldBe 1
        }
    }

    "la velocidad efectiva no viaja sin su comprensión: las dos filas salen de las mismas lecturas" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.90), Reading(420.0, 0.80)),
            second = listOf(Reading(380.0, 0.95), Reading(360.0, 0.85)),
        )
        val effective = report.rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }
        val comprehension = report.rows.first { it.metric == ExperimentMetric.COMPREHENSION_RAW }
        effective.first.values.size shouldBe comprehension.first.values.size
        effective.difference!! shouldBe (40.0 plusOrMinus 1e-9)
        comprehension.difference!! shouldBe (-0.05 plusOrMinus 1e-9)
    }

    // El caso que da sentido a §3.2: la predicción se cumple Y los datos no distinguen las condiciones.
    // Son dos frases y el informe tiene que poder decir las dos.
    "una predicción se puede cumplir aunque los datos no distingan las condiciones" {
        val report = reportOf(
            // dispersión grande dentro de cada brazo, diferencia pequeña entre ellos
            first = listOf(Reading(300.0, 0.9), Reading(500.0, 0.9)),
            second = listOf(Reading(295.0, 0.9), Reading(495.0, 0.9)),
            prediction = PredictedOutcome(
                metric = ExperimentMetric.EFFECTIVE_WPM,
                direction = PredictionDirection.NO_DIFFERENCE,
                favoredArm = null,
                minimumDifference = 20.0,
            ),
        )
        report.predicted.verdict shouldBe PredictionVerdict.Holds
        withClue("5 WPM de diferencia contra una dispersión de más de 100: no distinguen nada") {
            report.predicted.distinguishes!!.shouldBeFalse()
        }
    }

    "una lectura excluida del análisis no entra en las medias, y el informe dice cuántas dejó fuera" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9), Reading(1000.0, 0.9, excluded = true)),
            second = listOf(Reading(380.0, 0.9)),
        )
        report.rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }.first.values shouldContainExactly
            listOf(400.0)
        report.leftOut.excludedFromAnalysis shouldBe 1
    }

    "sin ninguna lectura medida el informe no finge una tabla: no tiene datos y el veredicto no se puede dar" {
        val report = reportOf(first = emptyList(), second = emptyList())
        report.hasData.shouldBeFalse()
        report.predicted.difference.shouldBeNull()
        report.predicted.dispersion.shouldBeNull()
        report.predicted.verdict!!.shouldBeInstanceOf<PredictionVerdict.CannotSay>()
        withClue("y las plazas dicen el avance: ninguna cumplida de las cuatro planificadas") {
            report.done shouldBe 0
            report.planned shouldBe 4
        }
    }

    "la divergencia de configuración se cuenta por brazo y no excluye nada" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9), Reading(410.0, 0.9, fontSizeSp = 30)),
            second = listOf(Reading(380.0, 0.9)),
        )
        report.configDivergence.divergentFirst shouldBe 1
        report.configDivergence.divergentSecond shouldBe 0
        report.configDivergence.any.shouldBeTrue()
        withClue("no excluye: las dos lecturas del primer brazo siguen en la media") {
            report.rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }.first.values.size shouldBe 2
        }
    }

    // G588: un experimento que atraviesa la v12 tiene lecturas que no registraron el interlineado, el
    // justificado, los guiones ni la animación, y otras que sí. Eso no es una configuración distinta.
    "una lectura anterior a la v12 no diverge por lo que no registró, y un ajuste movido después sí" {
        val report = reportOf(
            first = listOf(
                Reading(400.0, 0.9, beforeV12 = true),
                Reading(410.0, 0.9),
                Reading(405.0, 0.9, fontSizeSp = 30),
            ),
            second = listOf(Reading(380.0, 0.9, beforeV12 = true), Reading(390.0, 0.9)),
        )
        withClue("la primera del brazo es de la v11: la de hoy con los mismos ajustes no diverge, la de la letra sí") {
            report.configDivergence.divergentFirst shouldBe 1
        }
        report.configDivergence.divergentSecond shouldBe 0
    }

    "la semilla de la alternancia del ORP no es otra configuración: la regla es la del aviso" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9, orpAbSeed = 1L), Reading(410.0, 0.9, orpAbSeed = 2L)),
            second = listOf(Reading(380.0, 0.9)),
        )
        report.configDivergence.any.shouldBeFalse()
    }

    // docs/09 G63 y G93: el informe dice que no filtra por la precondición del modo agrupado, y solo
    // cuando algún brazo agrupa. Con B —modo 2 contra modo 1— la nota no existe.
    "la nota de la precondición del modo agrupado sale solo si algún brazo agrupa" {
        reportOf(first = emptyList(), second = emptyList()).chunkFit.shouldBeNull()
        val chunked = reportOf(
            first = emptyList(),
            second = emptyList(),
            arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
            targetWpm = 400,
        ).chunkFit.shouldNotBeNull()
        chunked.targetWpm shouldBe 400
        withClue("el tope es el de maxChunkedWpm con el coste fijo por defecto") {
            chunked.maxWpm shouldBe maxChunkedWpm(app.lectio.engine.rsvp.ChunkTiming.DEFAULT_FIXED_COST_MILLIS)
        }
    }

    // --- otro móvil (docs/10 §14a, docs/08 §8 decisión 8) ------------------------------------------------

    "una lectura de otro móvil no entra en la comparación y se cuenta aparte" {
        val report = reportOf(
            first = List(5) { Reading(400.0, 0.9) } +
                Reading(1_000.0, 0.9, device = OTHER_DEVICE, framePeriodNanos = HALF_PERIOD, refreshHz = 60f),
            second = List(5) { Reading(380.0, 0.9) } +
                Reading(1_000.0, 0.9, excluded = true, device = ANOTHER_DEVICE),
        )
        val effective = report.rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }
        withClue("las series son las diez del móvil del preregistro, y la diferencia es la suya") {
            effective.first.values.size + effective.second.values.size shouldBe 10
            effective.difference!! shouldBe (20.0 plusOrMinus 1e-9)
        }
        report.otherDevice.count shouldBe 2
        report.otherDevice.models shouldContainExactly listOf(ANOTHER_DEVICE, OTHER_DEVICE)
        withClue("no es una lectura que quedó fuera de las medias: midió en otra pantalla, y se cuenta solo aquí") {
            report.leftOut.isEmpty.shouldBeTrue()
        }
        withClue("y su periodo de fotograma tampoco cuenta: se aparta antes de calcular nada") {
            report.framePeriod.readings shouldBe 10
            report.framePeriod.measured shouldBe 0
            report.framePeriod.worstRelativeDeviation.shouldBeNull()
        }
    }

    "con todas las lecturas en el móvil del preregistro no hay nada de otro móvil que decir" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9), Reading(410.0, 0.9)),
            second = listOf(Reading(380.0, 0.9)),
        )
        report.otherDevice shouldBe OtherDeviceNote()
        report.otherDevice.any.shouldBeFalse()
        report.rows.first { it.metric == ExperimentMetric.EFFECTIVE_WPM }.first.values.size shouldBe 2
    }

    // --- la condición agrupada (docs/08 §3.1) ----------------------------------------------------------

    // «con Proportional no hay coste fijo y la condición no aplica», y la temporización no se congela en
    // la fila: lo que se presentó de verdad lo dice el snapshot de cada lectura.
    "las lecturas agrupadas con la temporización proporcional se cuentan: para ellas el tope no aplica" {
        val note = reportOf(
            first = List(3) { Reading(400.0, 0.9, chunkTimingId = ChunkingDefaults.TIMING_PROPORTIONAL) } +
                Reading(400.0, 0.9),
            second = listOf(Reading(380.0, 0.9)),
            arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
            targetWpm = 400,
        ).chunkFit.shouldNotBeNull()
        note.proportionalReadings shouldBe 3
        note.fixedCostReadings shouldBe 1
        note.overCeiling.shouldBeFalse()
    }

    // docs/08 §3.1: con el coste fijo de 80 ms el tope son 750 WPM, y un objetivo por encima «lo tiene que
    // ver el informe».
    "un objetivo por encima del tope del coste fijo lo dice el informe" {
        val note = reportOf(
            first = listOf(Reading(400.0, 0.9, chunkTimingId = ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR)),
            second = listOf(Reading(380.0, 0.9)),
            arms = listOf(ReadingMode.CHUNKED.name, ReadingMode.RSVP.name),
            targetWpm = 800,
        ).chunkFit.shouldNotBeNull()
        note.maxWpm shouldBe 750
        note.fixedCostMillis shouldBe 80
        note.overCeiling.shouldBeTrue()
        note.fixedCostReadings shouldBe 1
        note.proportionalReadings shouldBe 0
    }

    // --- el periodo de fotograma medido (docs/08 §3.2, docs/09 G172) -----------------------------------

    "el periodo de fotograma medido se cuenta por lectura y da la mayor desviación respecto del declarado" {
        val report = reportOf(
            first = listOf(
                Reading(400.0, 0.9, framePeriodNanos = HALF_PERIOD, refreshHz = 60f),
                Reading(410.0, 0.9, framePeriodNanos = HALF_PERIOD, refreshHz = 60f),
            ),
            // el modo 1 sin marcapasos no presenta nada, así que su fragmento no trae periodo
            second = listOf(Reading(380.0, 0.9, refreshHz = 60f)),
        )
        report.framePeriod.measured shouldBe 2
        report.framePeriod.readings shouldBe 3
        withClue("8,33 ms medidos contra los 16,67 ms de 60 Hz: media vuelta de desviación") {
            report.framePeriod.worstRelativeDeviation.shouldNotBeNull() shouldBe (0.5 plusOrMinus 1e-6)
        }
    }

    "sin fragmentos no se midió el periodo en ninguna lectura, y la desviación no es un cero" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9, refreshHz = 60f)),
            second = listOf(Reading(380.0, 0.9, refreshHz = 60f)),
            withFragments = false,
        )
        report.framePeriod.measured shouldBe 0
        report.framePeriod.readings shouldBe 2
        report.framePeriod.worstRelativeDeviation.shouldBeNull()
    }

    "un periodo medido sin refresco declarado cuenta como medido, y su desviación no se inventa" {
        val report = reportOf(
            first = listOf(Reading(400.0, 0.9, framePeriodNanos = HALF_PERIOD)),
            second = listOf(Reading(380.0, 0.9)),
        )
        report.framePeriod.measured shouldBe 1
        withClue("sin el declarado no hay contra qué medir: suponer 60 Hz sería inventarlo") {
            report.framePeriod.worstRelativeDeviation.shouldBeNull()
        }
    }
})

/**
 * Una lectura de una plaza, con lo poco que cada caso cambia.
 *
 * @property framePeriodNanos el periodo medido en el fragmento de la lectura; null es un fragmento que no
 *   lo midió.
 * @property refreshHz el refresco que declaró el paso; null es un paso que no lo anotó.
 * @property beforeV12 una lectura guardada antes de la v12, con los cuatro campos de G588 sin registrar.
 * @property orpAbSeed la semilla de la alternancia del ORP que congeló el paso.
 */
private data class Reading(
    val effective: Double,
    val comprehension: Double,
    val achieved: Double = 400.0,
    val backtracks: Int = 0,
    val excluded: Boolean = false,
    val fontSizeSp: Int = 20,
    val device: String = RUN_DEVICE,
    val chunkTimingId: String = ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR,
    val framePeriodNanos: Long? = null,
    val refreshHz: Float? = null,
    val beforeV12: Boolean = false,
    val orpAbSeed: Long? = null,
)

private const val FIRST_ARM = "RSVP"
private const val SECOND_ARM = "CONVENTIONAL"

/**
 * El móvil del preregistro. Es el mismo que el de `TestRecords.session`, y tiene que serlo: si no, todas
 * las lecturas de este fichero serían de otro móvil y los casos de arriba se quedarían sin datos.
 */
private const val RUN_DEVICE = "test"

/** Dos móviles que no son el del preregistro, con el formato de `DeviceModel.of`: fabricante y modelo. */
private const val OTHER_DEVICE = "Google Pixel 9"
private const val ANOTHER_DEVICE = "Google Pixel 6"

/** Medio periodo de 60 Hz: lo que mide un display que va a 120 Hz cuando el paso declaró 60. */
private const val HALF_PERIOD = 8_333_333L

/** Las plazas por condición de un experimento con pocas lecturas: las del preregistro mínimo del test. */
private const val MIN_SLOTS_PER_ARM = 2

/**
 * Un informe sobre dos brazos con las lecturas dadas. Cada lectura es una sesión de una plaza con un solo
 * paso, que es la forma de una sesión de experimento, y con [withFragments] un fragmento de ese paso.
 */
@Suppress("LongParameterList") // las lecturas de cada brazo y lo que congela el preregistro
private fun reportOf(
    first: List<Reading>,
    second: List<Reading>,
    prediction: PredictedOutcome = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = 20.0,
    ),
    arms: List<String> = listOf(FIRST_ARM, SECOND_ARM),
    targetWpm: Int = 350,
    withFragments: Boolean = true,
): ExperimentReport {
    val idsByArm = listOf(first.indices.map { "f$it" }, second.indices.map { "s$it" })
    val readings = first.mapIndexed { i, r -> Triple("f$i", arms[0], r) } +
        second.mapIndexed { i, r -> Triple("s$i", arms[1], r) }
    val perArm = maxOf(MIN_SLOTS_PER_ARM, first.size, second.size)
    val slots = (0 until perArm).flatMap { i ->
        arms.mapIndexed { armIndex, arm ->
            ExperimentSlotRecord(
                id = "p$i-$armIndex",
                runId = "e1",
                sessionIndex = i * arms.size + armIndex,
                arm = arm,
                textId = "t$i-$armIndex",
                segmentId = "s$i-$armIndex",
                sessionId = idsByArm[armIndex].getOrNull(i),
            )
        }
    }
    val sessions = readings.map { (id, _, reading) -> sessionOf(id, reading.device) }
    val steps = readings.map { (id, arm, reading) -> stepOf(id, arm, reading) }
    val blocks = if (withFragments) {
        readings.map { (id, arm, reading) -> fragmentOf(id, arm, reading) }
    } else {
        emptyList<BlockRecord>()
    }
    return experimentReportOf(
        run = runOf(prediction, arms, targetWpm, perArm),
        slots = slots,
        sessions = sessions,
        steps = steps,
        blocks = blocks,
    )
}

private fun runOf(
    prediction: PredictedOutcome,
    arms: List<String>,
    targetWpm: Int,
    perArm: Int,
): ExperimentRunRecord = ExperimentRunRecord(
    id = "e1",
    templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
    name = "¿Me sirve el RSVP?",
    hypothesis = "Leeré igual de bien en las dos",
    prediction = prediction,
    design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
    arms = arms,
    plannedSessionsPerArm = perArm,
    textAssignmentSeed = 42L,
    genre = TextGenre.DIVULGACION,
    targetWpm = targetWpm,
    chunkWordsPerFixation = if (arms.contains(ReadingMode.CHUNKED.name)) 2 else null,
    deviceModel = RUN_DEVICE,
    appVersionCode = 1,
    startedAt = Instant.EPOCH,
    endedAt = null,
    conclusion = null,
)

private fun sessionOf(
    id: String,
    device: String,
): SessionRecord = TestRecords
    .session(id = id, textId = "t-$id", segmentId = "s-$id", startedAtMillis = 1_000L, completed = true)
    .copy(deviceModel = device)

/** El único fragmento del paso de la lectura, con su periodo medido o sin él. */
private fun fragmentOf(
    id: String,
    arm: String,
    reading: Reading,
): BlockRecord = BlockRecord(
    id = "b-$id", sessionId = id, orderIndex = 0, kind = BlockKind.REAL_TEXT, mode = modeOf(arm),
    startedAt = Instant.ofEpochMilli(1_000L), endedAt = Instant.ofEpochMilli(61_000L),
    nominalWpm = 350, achievedWpm = reading.achieved, wordsPresented = 500, charsPresented = 0,
    syllablesPresented = 0, itemsPresented = 500, activeMillis = 60_000L, nominalMillis = 60_000L,
    backtrackCount = reading.backtracks, timingErrorMeanNanos = 0, timingJitterP95Nanos = 0, timingValid = true,
    timingErrorSignedNanos = 0, timingEventCount = 0, framePeriodNanos = reading.framePeriodNanos,
    comprehension = null, comprehensionCorrected = null, accuracy = null, startWordIndex = 0, endWordIndex = 499,
    stepIndex = 0,
)

/** El modo del paso de una lectura de [arm]: el segundo brazo de B es la lectura convencional. */
private fun modeOf(arm: String): ReadingMode =
    if (arm == SECOND_ARM) ReadingMode.CONVENTIONAL else ReadingMode.valueOf(arm)

/** La configuración que congeló el paso de [reading], con su forma de antes de la v12 si lo es. */
private fun configOf(reading: Reading): SessionConfigSnapshot {
    val today = SessionConfigSnapshot.of(
        UserPreferences(fontSizeSp = reading.fontSizeSp.toFloat(), chunkTimingId = reading.chunkTimingId),
        "NONE",
        orpAbSeed = reading.orpAbSeed,
    )
    return if (reading.beforeV12) TestRecords.recordedBeforeV12(today) else today
}

private fun stepOf(
    id: String,
    arm: String,
    reading: Reading,
): SessionStepRecord = SessionStepRecord(
    sessionId = id,
    stepIndex = 0,
    kind = BlockKind.REAL_TEXT,
    mode = modeOf(arm),
    status = StepStatus.DONE,
    textId = "t-$id",
    segmentId = "s-$id",
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.5,
    config = configOf(reading),
    displayRefreshHz = reading.refreshHz,
    startedAt = Instant.ofEpochMilli(1_000L),
    completedAt = Instant.ofEpochMilli(61_000L),
    completed = true,
    wordsPresented = 500,
    activeMillis = 60_000L,
    achievedWpm = reading.achieved,
    backtrackCount = reading.backtracks,
    excludedFromAnalysis = reading.excluded,
    comprehension = reading.comprehension,
    comprehensionCorrected = reading.comprehension,
    effectiveWpm = reading.effective,
    // sin esto la lectura no tiene fórmula conocida y `SameScoreFormula` la deja fuera de las medias
    scoreFormulaId = ScoreFormula.CHANCE_CORRECTED,
    questionCount = 12,
)
