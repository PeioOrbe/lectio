package app.lectio.feature.experiments

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.PlannedStep
import app.lectio.domain.PlannedText
import app.lectio.domain.PlannedTransferTest
import app.lectio.domain.TransferMatch
import app.lectio.domain.TransferPlan
import app.lectio.domain.TransferProbe
import app.lectio.domain.TransferRequirement
import app.lectio.domain.TransferRound
import java.time.Instant

/**
 * Las filas y los planes con los que se prueban el mapeo y las capturas. Son datos de mentira con
 * forma de verdad: un experimento preregistrado con sus plazas y una ronda de transferencia con sus
 * pasos, que es lo que el dominio devuelve.
 */
internal object ExperimentSamples {
    val AT: Instant = Instant.parse("2026-09-29T09:00:00Z")

    /** La predicción sugerida de B: sin diferencia, sobre la velocidad efectiva, 20 WPM efectivos. */
    val NO_DIFFERENCE = PredictedOutcome(
        metric = ExperimentMetric.EFFECTIVE_WPM,
        direction = PredictionDirection.NO_DIFFERENCE,
        favoredArm = null,
        minimumDifference = ExperimentCatalog.CONJECTURED_EFFECTIVE_WPM_DIFFERENCE,
    )

    /** Un experimento preregistrado de B; con [endedAt], ya cerrado. */
    fun run(
        id: String = "exp-1",
        name: String = "¿Me sirve el RSVP?",
        endedAt: Instant? = null,
        conclusion: String? = null,
    ): ExperimentRunRecord = ExperimentRunRecord(
        id = id,
        templateId = ExperimentId.B_RSVP_VS_CONVENTIONAL,
        name = name,
        hypothesis = "Leyendo con RSVP entenderé lo mismo que leyendo normal.",
        prediction = NO_DIFFERENCE,
        design = ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED,
        arms = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name),
        plannedSessionsPerArm = ExperimentCatalog.DEFAULT_SESSIONS_PER_ARM,
        textAssignmentSeed = 7L,
        genre = TextGenre.DIVULGACION,
        targetWpm = 350,
        chunkWordsPerFixation = null,
        deviceModel = "Lectio Testing",
        appVersionCode = 1,
        startedAt = AT,
        endedAt = endedAt,
        conclusion = conclusion,
    )

    /**
     * Las plazas de [run]: [done] cumplidas de [total]. El orden es el del contrapeso, y las primeras
     * son las que ya se leyeron, como en la base.
     */
    fun slots(
        runId: String = "exp-1",
        done: Int = 0,
        total: Int = TOTAL_SLOTS,
    ): List<ExperimentSlotRecord> = List(total) { index ->
        ExperimentSlotRecord(
            id = "slot-$index",
            runId = runId,
            sessionIndex = index,
            arm = if (index % 2 == 0) ReadingMode.RSVP.name else ReadingMode.CONVENTIONAL.name,
            textId = "texto-$index",
            segmentId = "trozo-$index",
            sessionId = "sesion-$index".takeIf { index < done },
        )
    }

    /** Una ronda con [readings] lecturas que se pueden hacer y las que [missing] dice que no. */
    fun transferReady(
        readings: Int = 2,
        missing: List<TransferRequirement> = emptyList(),
    ): TransferPlan.Ready {
        val probes = TransferProbe.entries.take(readings)
        return TransferPlan.Ready(
            round = TransferRound(trainingSessions = 20, probes = probes),
            tests = probes.mapIndexed { index, probe ->
                PlannedTransferTest(
                    probe = probe,
                    text = plannedText(index),
                    match = TransferMatch.of(segment(index), reference = null),
                    readingStepIndex = index * STEPS_PER_TEST,
                    questionsStepIndex = index * STEPS_PER_TEST + 1,
                )
            },
            steps = List(readings * STEPS_PER_TEST) { step(it) },
            missing = missing,
            sameTimeOfDayAs = null,
            orderSeed = 11L,
        )
    }

    /** Una ronda de la que no se puede hacer ninguna lectura. */
    fun transferMissing(missing: List<TransferRequirement>): TransferPlan.Missing = TransferPlan.Missing(
        round = TransferRound(trainingSessions = 20, probes = missing.map { it.probe }),
        missing = missing,
    )

    /** A esta prueba le falta la firma del corpus: hay [unread] textos sin leer y ninguno de calidad A. */
    fun unsigned(
        probe: TransferProbe,
        unread: Int = 3,
    ): TransferRequirement = TransferRequirement(probe, unread)

    /** A esta prueba no le sirve ningún texto de los que hay. */
    fun withoutText(probe: TransferProbe): TransferRequirement = TransferRequirement(probe, unread = 0)

    private fun plannedText(index: Int): PlannedText =
        PlannedText(text = text(index), segment = segment(index), chunkPosition = null)

    private fun step(index: Int): PlannedStep = PlannedStep(
        index = index,
        kind = if (index % STEPS_PER_TEST == 0) BlockKind.REAL_TEXT else BlockKind.TEST,
        mode = ReadingMode.CONVENTIONAL,
        plannedMillis = 120_000L,
        config = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null),
    )

    /**
     * El trozo que la plaza [index] reserva, con el identificador que [slots] le pone. Lo necesita
     * también el arnés de [RunStartRig]: el plan de una plaza se cae a `TEXT_GONE` si su trozo no está.
     */
    fun segment(index: Int): TextSegmentRecord = TextSegmentRecord(
        id = "trozo-$index",
        textId = "texto-$index",
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        charEnd = 2_600,
        contentHash = "hash-$index",
        wordCount = 500,
        syllableCount = 1_100,
        difficultyScore = 0.4,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = 2_500,
    )

    /** El texto de la plaza [index], como [segment]: los dos los pide el arnés de [RunStartRig]. */
    fun text(index: Int): TextRecord = TextRecord(
        id = "texto-$index",
        title = "Texto curado $index",
        author = null,
        source = TextSource.CURATED,
        originalUri = null,
        contentPath = "corpus/texto-$index.txt",
        contentHash = "hash-texto-$index",
        language = "es",
        genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.CURATED,
        wordCount = 500,
        charCount = 2_500,
        syllableCount = 1_100,
        sentenceCount = 25,
        paragraphCount = 6,
        inflesz = 60.0,
        fernandezHuerta = 65.0,
        meanWordLength = 5.0,
        meanSentenceLength = 20.0,
        rareWordRatio = 0.1,
        lexiconId = "es-50k",
        difficultyScore = 0.4,
        ocrUsed = false,
        extractionQuality = 1.0,
        importedAt = AT,
        lastOpenedAt = null,
        isCurated = true,
    )

    /** Las plazas de un experimento de 12 por condición: dos condiciones. */
    const val TOTAL_SLOTS = 24

    /** Cada prueba de la ronda son dos pasos: su lectura y sus preguntas. */
    private const val STEPS_PER_TEST = 2
}
