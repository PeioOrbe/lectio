package app.lectio.feature.profile

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ChunkPosition
import app.lectio.domain.LibraryEntry
import app.lectio.domain.PlannedStep
import app.lectio.domain.TrainingPlan
import app.lectio.domain.preferredSessionKind
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.FatigueCap
import app.lectio.engine.adaptive.LevelLever

/**
 * Del plan del dominio a lo que pinta «Entrenar». Son funciones puras: se prueban sin dominio ni
 * Compose, y el ViewModel solo les pasa lo que ya sabe.
 */
internal object TrainMapping {
    /**
     * La elección: la sesión que se enseña es la que se eligió a mano ([chosen]) o, si no, la que el
     * dominio propone primero ([preferredSessionKind]: la de Ajustes, o la corta con la racha de fatiga).
     */
    fun choice(
        prefs: UserPreferences,
        fatigueStreak: Int,
        chosen: SessionPlanKind?,
        config: AdaptiveConfig = AdaptiveConfig(),
    ): SessionChoice {
        val preferred = preferredSessionKind(prefs, fatigueStreak, config)
        return SessionChoice(
            selected = chosen ?: preferred,
            preferred = preferred,
            fatigueAdvice = FatigueCap.advice(fatigueStreak, config),
            fatigueStreak = fatigueStreak,
            fatigueAbove = config.fatigueStreakAbove,
        )
    }

    /** El menú del libro: los textos con que se puede entrenar, y el elegido si sigue entre ellos. */
    fun books(
        entries: List<LibraryEntry>,
        chosenId: String?,
    ): BookChoice = BookChoice(
        options = entries.map { BookOption(it.text.id, it.text.title, it.chunkCount - it.chunksRead, it.chunkCount) },
        selectedId = chosenId?.takeIf { id -> entries.any { it.text.id == id } },
    )

    /** El plan en valores de presentación; [bookId], el libro elegido, para contar los pasos que leen otro. */
    fun content(
        plan: TrainingPlan,
        bookId: String? = null,
    ): TrainContent = when (plan) {
        is TrainingPlan.Ready -> TrainContent.Ready(
            level = plan.level,
            steps = plan.steps.map(::step),
            // los grupos del nivel solo actúan en el paso de grupos, que la corta no tiene (G133)
            leverOutsidePlan = plan.level.lever == LevelLever.WORDS_PER_FIXATION &&
                plan.steps.none { it.kind == BlockKind.CHUNKED },
            stepsOutsideBook = if (bookId == null) {
                0
            } else {
                plan.steps.count { step -> step.reading?.let { it.text.id != bookId } == true }
            },
        )
        is TrainingPlan.Missing ->
            TrainContent.Missing(plan.level, plan.levelText, plan.reading, plan.levelTextAfterOthers)
    }

    /** Un paso del plan en valores de presentación: su nombre sale de su tipo, y cada tipo trae lo suyo. */
    fun step(step: PlannedStep): TrainStep {
        val kind = kindOf(step)
        return TrainStep(
            number = step.index + 1,
            kind = kind,
            plannedSeconds = step.plannedMillis / MILLIS_PER_SECOND,
            text = step.reading?.let { StepText(it.text.title, chunkLabel(it.chunkPosition), it.segment.wordCount) },
            pace = step.targetWpm?.let { wpm ->
                StepPace(
                    wpm = wpm,
                    fromAdaptive = step.wpmFromAdaptive,
                    probe = step.role == SessionRole.PROBE,
                    fixedInPair = kind == TrainStepKind.RSVP || kind == TrainStepKind.RSVP_ORP,
                )
            },
            guideLevel = step.config.guideLevel.takeIf { kind in GUIDED },
            wordsPerFixation = step.config.wordsPerFixation.takeIf { kind == TrainStepKind.CHUNKED },
            drillType = step.drillType,
            questionCount = step.questionCount,
            aboutNumber = step.aboutStepIndex?.let { it + 1 },
            forLevel = step.forLevel,
        )
    }

    private fun kindOf(step: PlannedStep): TrainStepKind = when (step.kind) {
        BlockKind.WARMUP -> TrainStepKind.WARMUP
        BlockKind.FIXATION -> TrainStepKind.FIXATION
        BlockKind.VISUAL_FIELD -> TrainStepKind.VISUAL_FIELD
        BlockKind.DRILL -> TrainStepKind.DRILL
        BlockKind.RSVP -> TrainStepKind.RSVP
        BlockKind.RSVP_ORP -> TrainStepKind.RSVP_ORP
        BlockKind.CHUNKED -> TrainStepKind.CHUNKED
        BlockKind.COLUMNS -> TrainStepKind.COLUMNS
        BlockKind.REAL_TEXT -> TrainStepKind.LEVEL_TEXT
        BlockKind.TEST ->
            if (step.delayBucket == null || step.delayBucket == DelayBucket.IMMEDIATE) {
                TrainStepKind.QUESTIONS
            } else {
                TrainStepKind.RETENTION
            }
    }

    /**
     * La posición del trozo en valores de presentación: null en el texto entero y también si el
     * trozo no aparece entre los del texto, porque «trozo 0 de 5» no dice nada (como en el lector).
     */
    fun chunkLabel(position: ChunkPosition?): ChunkLabel? = position
        ?.takeIf { it.index >= 0 && it.total > 0 }
        ?.let { ChunkLabel(chapter = it.label, number = it.index + 1, of = it.total) }

    private const val MILLIS_PER_SECOND = 1_000L

    /** Los pasos cuyo nombre dice la guía: las fijaciones y el texto del nivel, en el modo 5. */
    private val GUIDED = setOf(TrainStepKind.FIXATION, TrainStepKind.LEVEL_TEXT)
}
