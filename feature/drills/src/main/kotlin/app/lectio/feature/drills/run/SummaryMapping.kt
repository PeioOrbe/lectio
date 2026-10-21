package app.lectio.feature.drills.run

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.domain.DrillProgress
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPassResult
import app.lectio.engine.drills.DrillTrialRecord
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.stimulus.AgreementAnswer
import app.lectio.engine.drills.trial.TrialFlag
import app.lectio.feature.drills.ThresholdView
import kotlin.math.roundToInt

/** Del resultado guardado y el historial al resumen, sin estado: lo prueba `SummaryMappingTest`. */
internal object SummaryMapping {
    /**
     * El resumen de [pass], guardada como [saved], con [history] ya al día (la incluye). El nivel es el
     * veredicto de la regla sobre el historial entero, el mismo que da la lista.
     */
    fun summary(
        pass: DrillPassResult,
        saved: DrillResultRecord,
        history: List<DrillResultRecord>,
        inSession: Boolean,
    ): DrillRunUiState.Summary {
        val type = pass.drillType
        val counted = pass.trials.filter { !it.flagged }
        // los que mueven la escalera son los que no fueron a la izquierda: su tasa es la que decide la parada
        val driving = counted.filter { it.drivesStaircase }
        val left = counted.filter { it.side == Side.LEFT.name }
        val flagged = pass.trials.filter { it.flagged }
        val comparable = DrillProgress.series(history, type, pass.level, saved.eyeDistanceMethod)
        return DrillRunUiState.Summary(
            type = type,
            levelName = DrillLevels.name(type, pass.level),
            threshold = ThresholdView.of(type, pass.threshold),
            correct = counted.count { it.isCorrect },
            counted = counted.size,
            staircaseCorrect = driving.count { it.isCorrect },
            staircaseCounted = driving.size,
            leftCorrect = left.count { it.isCorrect },
            leftCounted = left.size,
            flaggedByTiming = flagged.count { !stoppedHalfway(it) },
            flaggedByPause = flagged.count(::stoppedHalfway),
            meanResponseMillis = pass.meanResponseMillis.takeIf { it > 0.0 }?.roundToInt(),
            stoppedByTime = pass.stopReason == StopReason.STOPPED_EARLY,
            stoppedByFlags = pass.stopReason == StopReason.TOO_MANY_FLAGGED,
            timingValid = pass.timingValid,
            eyeDistanceCm = pass.eyeDistanceCm?.roundToInt(),
            series = comparable.mapNotNull { record ->
                DrillProgress.thresholdOf(record)?.let { ThresholdView.of(type, it) }?.takeIf { it.value != null }
            },
            level = levelNews(pass, history),
            inSession = inSession,
            agreement = if (type == DrillType.AGREEMENT) agreementSplit(counted) else null,
        )
    }

    /** Los aciertos de [counted] en las frases que concuerdan y en las que no (docs/04 §8.2). */
    fun agreementSplit(counted: List<DrillTrialRecord>): AgreementSplit {
        val (agreeing, disagreeing) = counted.partition { it.expected == AgreementAnswer.YES }
        return AgreementSplit(
            agreeingCorrect = agreeing.count { it.isCorrect },
            agreeingCounted = agreeing.size,
            disagreeingCorrect = disagreeing.count { it.isCorrect },
            disagreeingCounted = disagreeing.size,
        )
    }

    /**
     * El ensayo se marcó porque se detuvo a mitad (docs/04 §8.1: `PAUSED`, `INTERRUPTED`), no porque la
     * pantalla no presentara lo pedido: detenido, lo que midió no dice nada de la exposición.
     */
    fun stoppedHalfway(trial: DrillTrialRecord): Boolean =
        trial.flagged && trial.flagReason.orEmpty().split(',').any { it in HALFWAY }

    private val HALFWAY = setOf(TrialFlag.PAUSED.name, TrialFlag.INTERRUPTED.name)

    /** El nivel después de esta pasada: sube, sigue con su corte, se detiene o ya es el último. */
    fun levelNews(
        pass: DrillPassResult,
        history: List<DrillResultRecord>,
    ): LevelNews {
        val type = pass.drillType
        val verdict = DrillProgress.verdict(type, history)
        return when {
            verdict.advanced -> LevelNews.Up(DrillLevels.name(type, verdict.level))
            verdict.stalled -> LevelNews.Stalled
            verdict.level == DrillLevels.count(type) -> LevelNews.Last
            else -> LevelNews.Stay(
                levelName = DrillLevels.name(type, verdict.level),
                // el corte congelado en la pasada; si no se pudiera leer, el de esta versión
                cut = runCatching { DrillConfig.fromJson(pass.configJson) }.getOrNull()?.let(ThresholdView::cutOf)
                    ?: checkNotNull(ThresholdView.cutOf(DrillConfig.defaultFor(type, verdict.level))),
            )
        }
    }
}
