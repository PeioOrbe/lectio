package app.lectio.feature.comprehension

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.domain.DrillProgress
import app.lectio.domain.ScoringAnswer
import app.lectio.domain.SessionOutcome
import app.lectio.domain.StepQuestionSplit
import app.lectio.domain.bucketIn
import app.lectio.domain.observingSteps
import app.lectio.domain.purposeOf
import app.lectio.engine.drills.levels.DrillLevels
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

/*
 * El resumen de una sesión con plan —completa, corta, línea base— (docs/07 §7.4, docs/fase-6-diseno.md
 * §3–§5): de sus pasos, sus ejercicios y sus respuestas a lo que la pantalla enseña. Como
 * `readyStateOf` para una lectura de un texto, está fuera del ViewModel para probarlo en la JVM: aquí
 * se decide qué se enseña y qué se calla, y la regla 2 de CLAUDE.md se cumple aquí o no se cumple.
 */

/**
 * Cuántas de las preguntas de una lectura se acertaron: las que puntúan, la trampa fuera (docs/06
 * §3.1). Una en blanco cuenta como fallo, como en el cuestionario.
 */
data class AnswerTally(
    val correct: Int,
    val total: Int,
) {
    companion object {
        fun of(answers: List<ScoringAnswer>): AnswerTally? =
            answers.takeIf { it.isNotEmpty() }?.let { list -> AnswerTally(list.count { it.isCorrect }, list.size) }
    }
}

/**
 * Cómo se enseña la comprensión de una lectura medida (docs/fase-6-diseno.md §3.4, docs/09 G51): un
 * porcentaje si sus ítems bastan para medir por sí solos, y si no, un recuento. Con tres ítems —los de
 * cada paso del par— un porcentaje finge una resolución que no hay: «2 de 3», no «67 %».
 */
sealed interface ComprehensionShown {
    /** La bruta guardada en el paso, 0..1. */
    data class Percent(val raw: Double) : ComprehensionShown

    data class Count(val tally: AnswerTally) : ComprehensionShown
}

/** Lo que dejó un paso de lectura, en lo que el resumen dice de él. */
sealed interface ReadingResult {
    /** Pendiente o saltado: no se leyó. */
    data object NotDone : ReadingResult

    /** Se cerró sin llegar al final: sus preguntas no se hicieron (`SOURCE_NOT_DONE`). */
    data object Incomplete : ReadingResult

    /** Se leyó entera y el plan no pregunta por ella (las fijaciones y los grupos de la completa). */
    data object NoQuestions : ReadingResult

    /**
     * El plan preguntaba por ella y no hubo medida, **con su motivo**: docs/07 §7.4 pide que se diga por
     * qué, como lo dicen «a medias» y «no se hizo». Era el único caso que callaba, y es justo el de la
     * línea base con el corpus sin revisar, donde el porqué es lo único que se puede arreglar.
     */
    data class Unmeasured(val why: UnmeasuredWhy) : ReadingResult

    /**
     * Medida: su WPM real **con** su comprensión (CLAUDE.md, regla 2). Es el único caso en que el WPM
     * sale: una lectura sin comprensión dice que no se midió, y su velocidad no es un resultado.
     */
    data class Measured(
        val wpm: Int,
        val comprehension: ComprehensionShown,
    ) : ReadingResult
}

/**
 * Por qué una lectura que el plan preguntaba quedó sin comprensión. Sale del estado y del `skipReason`
 * del paso de preguntas que la nombra (docs/fase-6-diseno.md §3.4), no de una deducción nueva: es el
 * motivo que se guardó cuando pasó.
 */
enum class UnmeasuredWhy {
    /** El paso de preguntas quedó pendiente: la sesión se cerró antes de llegar a él. */
    NOT_ANSWERED,

    /** Quien entrenaba lo saltó. */
    SKIPPED,

    /**
     * Una medida comparable —la línea base— sin variante curada de calidad A que usar (docs/06 §1).
     * Mientras A5 no firme el corpus, es el caso de las dos lecturas de toda línea base.
     */
    NO_QUALITY_A,

    /** No se pudieron preparar preguntas para el trozo (docs/06 §3.3). */
    NO_QUESTIONS,

    /** Se respondieron y no puntuó ninguna: el paso está hecho y no dejó comprensión. */
    NOTHING_SCORED,
}

/** Lo que dejó un paso de ejercicio. */
sealed interface ExerciseResult {
    /** Pendiente o saltado: no se hizo, y un ejercicio interrumpido no guarda nada (docs/fase-6-diseno.md §6). */
    data object NotDone : ExerciseResult

    /**
     * Hecho: su umbral en su unidad, o un límite si tocó un extremo de la rejilla, o «sin umbral»
     * ([threshold] con valor null); null si la pasada no se encuentra o su unidad no es de esta versión.
     *
     * @property levelName el nivel del ejercicio en esa pasada: A–G en el campo visual, el número en los
     *   demás. Los umbrales de niveles distintos no se comparan (docs/04 §8.1).
     * @property counts la pasada cuenta para la regla de niveles del ejercicio: su timing vale y no se
     *   paró por ensayos marcados (`PassOutcome.counts`). Si no, su umbral no midió lo pedido, y se dice.
     */
    data class Done(
        val levelName: String?,
        val threshold: DrillThresholdLabel?,
        val counts: Boolean,
    ) : ExerciseResult
}

/**
 * Un paso del plan en la lista del resumen. Las preguntas no salen como paso: su resultado es la
 * comprensión de la lectura por la que preguntan (docs/fase-6-diseno.md §3.4), y la retención va aparte
 * ([RetentionSummary]).
 */
sealed interface StepSummary {
    val index: Int

    data class Warmup(
        override val index: Int,
        val done: Boolean,
    ) : StepSummary

    /**
     * @property kind el tipo de paso del plan, que es lo que lo nombra (`planStepName`): el mismo nombre
     *   que enseñan «Entrenar» y el anfitrión. El modo era el nombre aquí, y el bloque 6 salía «RSVP»
     *   mientras las otras dos pantallas lo llamaban de otras dos formas.
     * @property forLevel es el texto del nivel: el que cuenta para el nivel (docs/fase-6-diseno.md §5).
     * @property wordsPerFixation las congeladas en el paso, para nombrar el de grupos; null en los demás.
     * @property excluded medida pero fuera del análisis (timing, extracción, ahorro de batería): se enseña y
     *   se dice que no entra en el adaptativo ni en las medias.
     */
    data class Reading(
        override val index: Int,
        val kind: BlockKind,
        val mode: ReadingMode,
        val forLevel: Boolean,
        val result: ReadingResult,
        val excluded: Boolean,
        val wordsPerFixation: Int? = null,
    ) : StepSummary

    /**
     * @property excluded hecho, con una pasada que cuenta, pero el paso quedó fuera del análisis: con el
     *   ahorro de batería activo (`RecordDrillRun`, docs/10 §106d), como una lectura. Se dice igual que en
     *   ellas. Una pasada que no cuenta ya lo dice ([ExerciseResult.Done.counts]) y no lo repite.
     */
    data class Exercise(
        override val index: Int,
        val type: DrillType,
        val result: ExerciseResult,
        val excluded: Boolean,
    ) : StepSummary
}

/** Lo que dejó un lado del par, en la línea del par: lo mismo que dice de él la lista de pasos. */
sealed interface PairSide {
    /** No llegó a leerse —pendiente o saltado—: «no se hizo», como en la lista de pasos. */
    data object NotDone : PairSide

    /** Se leyó, entero o a medias, y no hay recuento: sus preguntas no se hicieron o no puntuó ninguna. */
    data object Unmeasured : PairSide

    /** Los aciertos de sus inmediatas, en recuento. */
    data class Counted(val tally: AnswerTally) : PairSide
}

/**
 * El par de la completa (docs/07 §7.1, bloques 4 y 5): los aciertos de cada uno **como recuentos**
 * —«RSVP sin ORP 2 de 3 · con ORP 3 de 3»— y no porcentajes (docs/fase-6-diseno.md §3.4), porque con tres
 * ítems un porcentaje finge una resolución que no hay. Cada lado dice si no se hizo o no se midió.
 *
 * @property wpm el WPM del plan, el mismo en los dos por construcción: la condición del par. Es una
 *   consigna y va junto a los dos recuentos, **solo si los dos se leyeron enteros**: de un bloque que no
 *   se leyó no se dice a qué velocidad se leyó.
 * @property ownTexts alguno de los dos textos es propio (`source != CURATED`): sus preguntas son de
 *   generación automática, y el par no cuenta para el experimento C (docs/07 §7.1, docs/06 §1).
 */
data class PairSummary(
    val withoutOrp: PairSide,
    val withOrp: PairSide,
    val wpm: Int?,
    val ownTexts: Boolean,
)

/**
 * La retención a los diez minutos (docs/07 §7.1, bloque 9; docs/06 §7), sobre la lectura [aboutMode]: un
 * recuento, como el par, y el retraso real, no el nominal (docs/06 §7: «se guarda siempre»).
 */
sealed interface RetentionSummary {
    val aboutMode: ReadingMode?

    /** @property minutes del final de la lectura a la última respuesta; null si falta alguno de los dos. */
    data class Measured(
        override val aboutMode: ReadingMode?,
        val tally: AnswerTally,
        val minutes: Long?,
    ) : RetentionSummary

    /** No se hizo, con el motivo guardado (`skipReason`), o null si no hay motivo que decir. */
    data class NotMeasured(
        override val aboutMode: ReadingMode?,
        val reason: StepSkipReason?,
    ) : RetentionSummary
}

/** «Qué cambia» en un bucket de la sesión: su familia de modo × familia de género y su ajuste explicado. */
data class BucketChange(
    val modeFamily: ModeFamily,
    val genreFamily: GenreFamily,
    val change: TargetChange,
)

/**
 * La lectura «principal» de la sesión, la del texto del nivel, con los tres números de docs/10 §123: la
 * fila de la sesión lleva los suyos (`closedWithSteps`). Solo cuando está medida y con ítems bastantes
 * para un porcentaje: sin comprensión, su velocidad no es un resultado.
 */
data class PrincipalReading(
    val title: String,
    val mode: ReadingMode,
    val genre: TextGenre,
    val figures: ResultFigures,
)

/** Todo lo que el resumen de una sesión con plan lee, tal como lo dejaron el cierre y los pasos. */
data class PlanSources(
    val session: SessionRecord,
    val steps: List<SessionStepRecord>,
    /** Las pasadas de la sesión (`DrillRepository.ofSession`). */
    val drills: List<DrillResultRecord>,
    /** Las respuestas inmediatas que puntúan de cada lectura, por su `stepIndex` (`scoringAnswersOf`). */
    val immediate: Map<Int, List<ScoringAnswer>>,
    /** Las de la retención, la trampa fuera, con su `answeredAt`. */
    val retentionAnswers: List<AnswerRecord>,
    /** Los textos que leen los pasos, por id. */
    val texts: Map<String, TextRecord>,
    val outcome: SessionOutcome,
    /** El «llevas n» de cada bucket, de la fila de su ajuste (`AdaptiveUpdateRecord.observationCount`). */
    val observationCounts: Map<AdaptiveBucket, Int>,
    val fatigue: FatigueReportRecord?,
) {
    /**
     * La sesión es una **medida comparable** (la línea base): sus preguntas solo pueden salir del corpus
     * curado de calidad A (docs/06 §1). Cambia lo que el resumen dice de una lectura sin comprensión: no
     * hubo generador al que recurrir, así que lo que faltó fue una variante curada.
     */
    val requiresCurated: Boolean get() = purposeOf(session.plannedBy).requiresCurated
}

/** El estado listo del resumen de una sesión con plan. */
fun planReadyStateOf(sources: PlanSources): AdjustmentUiState.PlanReady {
    val session = sources.session
    require(session.planKind != SessionPlanKind.READING) { "la sesión ${session.id} no tiene plan" }
    val steps = sources.steps.sortedBy { it.stepIndex }
    return AdjustmentUiState.PlanReady(
        kind = session.planKind,
        completed = session.completed,
        levelId = session.levelId,
        principal = principalOf(sources, steps),
        steps = steps.mapNotNull { stepSummaryOf(it, steps, sources) },
        pair = pairOf(steps, sources),
        retention = retentionOf(steps, sources.retentionAnswers),
        fatigue = sources.fatigue?.let { declaredFatigueOf(it) },
        changes = changesOf(session, steps, sources),
        level = sources.outcome.level?.let { levelStatusOf(it) },
    )
}

private fun stepSummaryOf(
    step: SessionStepRecord,
    steps: List<SessionStepRecord>,
    sources: PlanSources,
): StepSummary? {
    val drill = step.drillType
    return when {
        step.kind == BlockKind.WARMUP -> StepSummary.Warmup(step.stepIndex, done = step.status == StepStatus.DONE)
        step.kind == BlockKind.TEST -> null
        drill != null -> {
            val result = exerciseOf(step, sources.drills)
            StepSummary.Exercise(
                index = step.stepIndex,
                type = drill,
                result = result,
                excluded = result is ExerciseResult.Done && result.counts && step.excludedFromAnalysis,
            )
        }
        step.textId != null -> {
            val result = readingResultOf(
                step,
                steps,
                sources.immediate[step.stepIndex].orEmpty(),
                sources.requiresCurated,
            )
            StepSummary.Reading(
                index = step.stepIndex,
                kind = step.kind,
                mode = step.mode,
                forLevel = step.forLevel,
                result = result,
                excluded = result is ReadingResult.Measured && step.excludedFromAnalysis,
                wordsPerFixation = step.config.wordsPerFixation.takeIf { step.kind == BlockKind.CHUNKED },
            )
        }
        else -> null
    }
}

/**
 * Lo que dejó una lectura. Medida solo si llegó al final, el plan preguntaba por ella y su comprensión se
 * guardó: entonces su WPM real y su comprensión, como porcentaje si sus ítems miden por sí solos
 * ([StepQuestionSplit.measuresAlone]) y como recuento si no.
 */
internal fun readingResultOf(
    step: SessionStepRecord,
    steps: List<SessionStepRecord>,
    answers: List<ScoringAnswer>,
    requiresCurated: Boolean = false,
): ReadingResult {
    val asked = steps.firstOrNull {
        it.kind == BlockKind.TEST && it.aboutStepIndex == step.stepIndex && it.delayBucket == DelayBucket.IMMEDIATE
    }
    val raw = step.comprehension
    return when {
        step.status != StepStatus.DONE -> ReadingResult.NotDone
        !step.completed -> ReadingResult.Incomplete
        asked == null -> ReadingResult.NoQuestions
        raw == null -> ReadingResult.Unmeasured(whyOf(asked, requiresCurated))
        else -> ReadingResult.Measured(step.achievedWpm.roundToInt(), shownOf(raw, AnswerTally.of(answers)))
    }
}

/**
 * Por qué [test], el paso de preguntas inmediatas de una lectura, no dejó comprensión: su estado y el
 * `skipReason` con que se guardó. `NO_QUESTIONS` en una medida comparable ([requiresCurated]) es otra
 * cosa que en una de entrenamiento: allí no hay generador que pueda suplirlo, y lo que falta es una
 * variante curada de calidad A (docs/06 §1).
 */
private fun whyOf(
    test: SessionStepRecord,
    requiresCurated: Boolean,
): UnmeasuredWhy = when {
    test.status == StepStatus.PENDING -> UnmeasuredWhy.NOT_ANSWERED
    test.skipReason == StepSkipReason.SKIPPED_BY_READER -> UnmeasuredWhy.SKIPPED
    test.status != StepStatus.SKIPPED -> UnmeasuredWhy.NOTHING_SCORED
    requiresCurated -> UnmeasuredWhy.NO_QUALITY_A
    else -> UnmeasuredWhy.NO_QUESTIONS
}

/** Un porcentaje si los ítems miden por sí solos (G51); si no, el recuento. Sin respuestas, la guardada. */
private fun shownOf(
    raw: Double,
    tally: AnswerTally?,
): ComprehensionShown = if (tally == null || StepQuestionSplit.measuresAlone(tally.total)) {
    ComprehensionShown.Percent(raw)
} else {
    ComprehensionShown.Count(tally)
}

private fun exerciseOf(
    step: SessionStepRecord,
    drills: List<DrillResultRecord>,
): ExerciseResult {
    val record = drills.lastOrNull { it.stepIndex == step.stepIndex }
    return when {
        step.status != StepStatus.DONE -> ExerciseResult.NotDone
        record == null -> ExerciseResult.Done(levelName = null, threshold = null, counts = true)
        else -> ExerciseResult.Done(
            levelName = DrillLevels.name(
                record.drillType,
                record.level.coerceIn(1, DrillLevels.count(record.drillType)),
            ),
            threshold = DrillThresholdLabel.of(record),
            counts = DrillProgress.outcomeOf(record).counts,
        )
    }
}

/**
 * El par, si el plan lo tiene y se leyó alguno de los dos: un paso de lectura `RSVP` y otro `RSVP_ORP`
 * (docs/fase-6-diseno.md §3.1). Cada lado, el recuento de sus inmediatas si el paso está medido
 * ([readingResultOf]), y si no, por qué no. Si no se leyó ninguno, no hay línea del par: la lista de pasos
 * ya dice que no se hicieron.
 */
private fun pairOf(
    steps: List<SessionStepRecord>,
    sources: PlanSources,
): PairSummary? {
    val without = steps.firstOrNull { it.kind == BlockKind.RSVP && it.textId != null }
    val with = steps.firstOrNull { it.kind == BlockKind.RSVP_ORP && it.textId != null }
    val noneRead = without?.status != StepStatus.DONE && with?.status != StepStatus.DONE
    if (without == null || with == null || noneRead) return null
    fun side(step: SessionStepRecord): PairSide {
        val answers = sources.immediate[step.stepIndex].orEmpty()
        val tally = AnswerTally.of(answers)
        return when {
            step.status != StepStatus.DONE -> PairSide.NotDone
            tally != null && readingResultOf(step, steps, answers, sources.requiresCurated) is ReadingResult.Measured ->
                PairSide.Counted(tally)
            else -> PairSide.Unmeasured
        }
    }
    val bothRead = listOf(without, with).all { it.status == StepStatus.DONE && it.completed }
    return PairSummary(
        withoutOrp = side(without),
        withOrp = side(with),
        wpm = (without.targetWpm ?: with.targetWpm).takeIf { bothRead },
        ownTexts = listOf(without, with).any { sources.texts[it.textId]?.source != TextSource.CURATED },
    )
}

/**
 * La retención, si el plan la tiene: el paso de preguntas con retraso (`MIN_10`, docs/fase-6-diseno.md
 * §3.4). Hecha, el recuento de sus respuestas y los minutos reales; saltada, su motivo.
 */
private fun retentionOf(
    steps: List<SessionStepRecord>,
    answers: List<AnswerRecord>,
): RetentionSummary? {
    val retention = steps.firstOrNull {
        it.kind == BlockKind.TEST && it.delayBucket != null && it.delayBucket != DelayBucket.IMMEDIATE
    } ?: return null
    val reading = steps.firstOrNull { it.stepIndex == retention.aboutStepIndex }
    val aboutMode = reading?.mode
    val tally = AnswerTally(answers.count { it.isCorrect }, answers.size)
    return if (retention.status != StepStatus.DONE || answers.isEmpty()) {
        RetentionSummary.NotMeasured(aboutMode, retention.skipReason)
    } else {
        RetentionSummary.Measured(aboutMode, tally, minutesBetween(reading?.completedAt, answers))
    }
}

/**
 * El retraso real de una retención, en minutos redondeados: del final de la lectura a la última
 * respuesta (docs/06 §7). null si falta alguno de los dos: las respuestas anteriores a la v7 no
 * registraron cuándo se dieron.
 */
private fun minutesBetween(
    readAt: Instant?,
    answers: List<AnswerRecord>,
): Long? {
    val answeredAt = answers.mapNotNull { it.answeredAt }.maxOrNull()
    return if (readAt != null && answeredAt != null) {
        (Duration.between(readAt, answeredAt).seconds.coerceAtLeast(0) + HALF_MINUTE) / SECONDS_PER_MINUTE
    } else {
        null
    }
}

/**
 * «Qué cambia», un apartado por bucket que tocó la sesión, en el orden de [SessionOutcome.adjustments]:
 * cada uno con los umbrales de la configuración congelada con que se leyó en él —la de su primer paso que
 * observa, la misma que usó el controlador (`BucketObservations.snapshot`)— y su «llevas n».
 */
private fun changesOf(
    session: SessionRecord,
    steps: List<SessionStepRecord>,
    sources: PlanSources,
): List<BucketChange> {
    val observing = observingSteps(session, steps)
    return sources.outcome.adjustments.map { (bucket, adjustment) ->
        val snapshot = observing.firstOrNull { it.bucketIn(session) == bucket }?.config ?: session.config
        BucketChange(
            modeFamily = bucket.modeFamily,
            genreFamily = bucket.genreFamily,
            change = targetChangeOf(
                adjustment,
                snapshot,
                sources.observationCounts[bucket] ?: 0,
                notInCurve = notInCurveOf(session),
            ),
        )
    }
}

/** El texto del nivel con sus tres números, si se midió con ítems bastantes para un porcentaje. */
private fun principalOf(
    sources: PlanSources,
    steps: List<SessionStepRecord>,
): PrincipalReading? {
    val level = steps.firstOrNull { it.forLevel && it.textId != null }
    val result = level?.let {
        readingResultOf(it, steps, sources.immediate[it.stepIndex].orEmpty(), sources.requiresCurated)
    }
    val percent = (result as? ReadingResult.Measured)?.comprehension is ComprehensionShown.Percent
    return level?.takeIf { percent }?.let {
        PrincipalReading(
            title = sources.texts[it.textId]?.title.orEmpty(),
            mode = it.mode,
            genre = it.textGenre ?: sources.session.textGenre,
            figures = ResultFigures(it.achievedWpm, it.comprehension, it.effectiveWpm),
        )
    }
}

private const val HALF_MINUTE = 30L
private const val SECONDS_PER_MINUTE = 60L
