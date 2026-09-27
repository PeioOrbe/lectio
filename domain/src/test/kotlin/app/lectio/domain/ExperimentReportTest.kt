package app.lectio.domain

import app.lectio.core.model.BlockKind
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
})

/** Una lectura de una plaza, con lo poco que cada caso cambia. */
private data class Reading(
    val effective: Double,
    val comprehension: Double,
    val achieved: Double = 400.0,
    val backtracks: Int = 0,
    val excluded: Boolean = false,
    val fontSizeSp: Int = 20,
)

private const val FIRST_ARM = "RSVP"
private const val SECOND_ARM = "CONVENTIONAL"

/**
 * Un informe sobre dos brazos con las lecturas dadas. Cada lectura es una sesión de una plaza con un solo
 * paso, que es la forma de una sesión de experimento.
 */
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
): ExperimentReport {
    val readings = first.mapIndexed { i, r -> Triple("f$i", arms[0], r) } +
        second.mapIndexed { i, r -> Triple("s$i", arms[1], r) }
    val slots = (0 until 2).flatMap { i ->
        arms.mapIndexed { armIndex, arm ->
            ExperimentSlotRecord(
                id = "p$i-$armIndex",
                runId = "e1",
                sessionIndex = i * arms.size + armIndex,
                arm = arm,
                textId = "t$i-$armIndex",
                segmentId = "s$i-$armIndex",
                sessionId = readings.firstOrNull { it.second == arm && it.first.endsWith("$i") }?.first,
            )
        }
    }
    val sessions = readings.map { (id, _, _) -> sessionOf(id) }
    val steps = readings.map { (id, arm, reading) -> stepOf(id, arm, reading) }
    return experimentReportOf(runOf(prediction, arms, targetWpm), slots, sessions, steps)
}

private fun runOf(
    prediction: PredictedOutcome,
    arms: List<String>,
    targetWpm: Int,
): ExperimentRunRecord = ExperimentRunRecord(
    id = "e1",
    templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
    name = "¿Me sirve el RSVP?",
    hypothesis = "Leeré igual de bien en las dos",
    prediction = prediction,
    design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
    arms = arms,
    plannedSessionsPerArm = 2,
    textAssignmentSeed = 42L,
    genre = TextGenre.DIVULGACION,
    targetWpm = targetWpm,
    chunkWordsPerFixation = if (arms.contains(ReadingMode.CHUNKED.name)) 2 else null,
    deviceModel = "test",
    appVersionCode = 1,
    startedAt = Instant.EPOCH,
    endedAt = null,
    conclusion = null,
)

private fun sessionOf(id: String): SessionRecord = TestRecords
    .session(id = id, textId = "t-$id", segmentId = "s-$id", startedAtMillis = 1_000L, completed = true)

private fun stepOf(
    id: String,
    arm: String,
    reading: Reading,
): SessionStepRecord = SessionStepRecord(
    sessionId = id,
    stepIndex = 0,
    kind = BlockKind.REAL_TEXT,
    mode = if (arm == SECOND_ARM) ReadingMode.CONVENTIONAL else ReadingMode.valueOf(arm),
    status = StepStatus.DONE,
    textId = "t-$id",
    segmentId = "s-$id",
    textGenre = TextGenre.DIVULGACION,
    textDifficultyScore = 0.5,
    config = SessionConfigSnapshot.of(
        UserPreferences(fontSizeSp = reading.fontSizeSp.toFloat()),
        "NONE",
        orpAbSeed = null,
    ),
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
