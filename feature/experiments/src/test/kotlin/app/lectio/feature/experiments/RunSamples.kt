package app.lectio.feature.experiments

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChunkFitNote
import app.lectio.domain.ConfigDivergence
import app.lectio.domain.ExperimentPlan
import app.lectio.domain.ExperimentReport
import app.lectio.domain.ExperimentRow
import app.lectio.domain.FramePeriodNote
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.OtherDeviceNote
import app.lectio.domain.PlannedStep
import app.lectio.domain.PlannedText
import app.lectio.engine.metrics.ArmSeries
import app.lectio.engine.metrics.CannotSayReason
import app.lectio.engine.metrics.PredictionVerdict
import app.lectio.engine.metrics.differenceOf
import app.lectio.engine.metrics.distinguishes
import app.lectio.engine.metrics.pooledWithinArmSd

/**
 * Informes de mentira con forma de verdad, para el mapeo y para las capturas del informe.
 *
 * **La aritmética no se escribe a mano**: la diferencia, la dispersión y el «distinguen» de cada fila
 * salen de `:engine:metrics`, que es de donde salen en la app. Un valor esperado escrito a mano aquí
 * probaría que el dibujo cuadra con el dibujo, no con la medida.
 */
internal object RunSamples {
    /** Los dos brazos de B: RSVP palabra a palabra contra lectura convencional. */
    val ARMS = listOf(ReadingMode.RSVP.name, ReadingMode.CONVENTIONAL.name)

    /**
     * Las cinco filas, en el orden de `ExperimentMetric`, que es el de docs/08 §3.2.
     *
     * @param values los valores de cada condición, por medida; una medida que no esté no tiene ninguno,
     *   que es lo que pasa en un experimento recién preregistrado.
     * @param notComparable las medidas que no comparan nada entre estas dos condiciones: vienen **sin
     *   valores y sin números**, como las arma el informe.
     */
    fun rows(
        values: Map<ExperimentMetric, Pair<List<Double>, List<Double>>> = emptyMap(),
        notComparable: Set<ExperimentMetric> = emptySet(),
        arms: List<String> = ARMS,
    ): List<ExperimentRow> = ExperimentMetric.entries.map { metric ->
        val comparable = metric !in notComparable
        val pair = values[metric].takeIf { comparable } ?: (emptyList<Double>() to emptyList<Double>())
        val first = ArmSeries(arms[0], pair.first)
        val second = ArmSeries(arms[1], pair.second)
        val difference = differenceOf(first, second)
        val dispersion = pooledWithinArmSd(first, second)
        ExperimentRow(
            metric = metric,
            first = first,
            second = second,
            difference = difference,
            dispersion = dispersion,
            distinguishes = distinguishes(difference, dispersion),
            comparable = comparable,
        )
    }

    /** Las cinco filas de un experimento con [sessions] sesiones medidas en cada condición. */
    fun measuredRows(sessions: Int = 3): List<ExperimentRow> = rows(
        values = mapOf(
            ExperimentMetric.EFFECTIVE_WPM to series(sessions, 371.0, 377.0),
            ExperimentMetric.ACHIEVED_WPM to series(sessions, 441.0, 438.0),
            ExperimentMetric.COMPREHENSION_RAW to series(sessions, 0.84, 0.86),
            ExperimentMetric.BACKTRACKS_PER_100_WORDS to series(sessions, 1.2, 1.0),
            ExperimentMetric.VISUAL_FATIGUE to series(sessions, 4.1, 3.8),
        ),
    )

    /**
     * Un informe. El veredicto va a la fila que la predicción nombra, como lo pone `experimentReportOf`:
     * es la única que el preregistro eligió.
     */
    @Suppress("LongParameterList") // los orígenes del informe, cada uno con su valor de partida
    fun report(
        run: ExperimentRunRecord = ExperimentSamples.run(),
        done: Int = 0,
        planned: Int = ExperimentSamples.TOTAL_SLOTS,
        rows: List<ExperimentRow> = rows(),
        verdict: PredictionVerdict = PredictionVerdict.CannotSay(CannotSayReason.ARM_WITHOUT_DATA),
        leftOut: LeftOutReadings = LeftOutReadings(),
        scoreFormulaId: String? = null,
        otherScoreFormula: Int = 0,
        unknownScoreFormula: Int = 0,
        divergence: ConfigDivergence = ConfigDivergence(),
        framePeriod: FramePeriodNote = FramePeriodNote(),
        chunkFit: ChunkFitNote? = null,
        otherDevice: OtherDeviceNote = OtherDeviceNote(),
    ): ExperimentReport {
        val judged = rows.map { if (it.metric == run.prediction.metric) it.copy(verdict = verdict) else it }
        return ExperimentReport(
            run = run,
            done = done,
            planned = planned,
            rows = judged,
            predicted = judged.first { it.metric == run.prediction.metric },
            leftOut = leftOut,
            scoreFormulaId = scoreFormulaId,
            otherScoreFormula = otherScoreFormula,
            unknownScoreFormula = unknownScoreFormula,
            configDivergence = divergence,
            framePeriod = framePeriod,
            chunkFit = chunkFit,
            otherDevice = otherDevice,
        )
    }

    /**
     * El plan de la plaza [sessionIndex], con los dos pasos que `PlanExperimentSession` arma: la lectura
     * del trozo que la plaza reserva y sus preguntas inmediatas.
     */
    fun readyPlan(
        run: ExperimentRunRecord = ExperimentSamples.run(),
        sessionIndex: Int = 4,
    ): ExperimentPlan.Ready {
        val slot = slot(run.id, sessionIndex)
        val text = PlannedText(text = text(), segment = segment(), chunkPosition = null)
        return ExperimentPlan.Ready(
            run = run,
            slot = slot,
            arm = ReadingMode.RSVP,
            text = text,
            steps = listOf(
                PlannedStep(
                    index = 0,
                    kind = BlockKind.REAL_TEXT,
                    mode = ReadingMode.RSVP,
                    plannedMillis = READING_MILLIS,
                    config = CONFIG,
                    reading = text,
                    targetWpm = run.targetWpm,
                ),
                PlannedStep(
                    index = 1,
                    kind = BlockKind.TEST,
                    mode = ReadingMode.COMPREHENSION_TEST,
                    plannedMillis = QUESTIONS_MILLIS,
                    config = CONFIG,
                    aboutStepIndex = 0,
                    delayBucket = DelayBucket.IMMEDIATE,
                    questionCount = QUESTIONS,
                ),
            ),
            drift = null,
        )
    }

    private fun slot(
        runId: String,
        sessionIndex: Int,
    ) = ExperimentSlotRecord(
        id = "slot-$sessionIndex",
        runId = runId,
        sessionIndex = sessionIndex,
        arm = ReadingMode.RSVP.name,
        textId = TEXT_ID,
        segmentId = SEGMENT_ID,
        sessionId = null,
    )

    /** Los mismos valores repetidos: lo que se prueba del mapeo es la media y el recuento, no la serie. */
    private fun series(
        sessions: Int,
        first: Double,
        second: Double,
    ): Pair<List<Double>, List<Double>> = List(sessions) { first } to List(sessions) { second }

    private fun segment(): TextSegmentRecord = TextSegmentRecord(
        id = SEGMENT_ID,
        textId = TEXT_ID,
        kind = SegmentKind.CHUNK,
        label = "",
        orderIndex = 0,
        charStart = 0,
        charEnd = 2_600,
        contentHash = "hash-trozo",
        wordCount = 500,
        syllableCount = 1_100,
        difficultyScore = 0.4,
        genreOverride = null,
        hasQuestionSet = true,
        charCount = 2_500,
    )

    private fun text(): TextRecord = TextRecord(
        id = TEXT_ID,
        title = "Texto curado",
        author = null,
        source = TextSource.CURATED,
        originalUri = null,
        contentPath = "corpus/texto.txt",
        contentHash = "hash-texto",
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
        importedAt = ExperimentSamples.AT,
        lastOpenedAt = null,
        isCurated = true,
    )

    private val CONFIG = SessionConfigSnapshot.of(UserPreferences(), lexiconId = "NONE", orpAbSeed = null)

    private const val TEXT_ID = "texto-experimento"
    private const val SEGMENT_ID = "trozo-experimento"
    private const val READING_MILLIS = 300_000L
    private const val QUESTIONS_MILLIS = 180_000L
    private const val QUESTIONS = 12
}
