package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.ui.text.PlanStepName

/*
 * Por qué una lectura de una sesión con plan quedo sin comprensión, y cómo se dice (docs/07 §7.4). Era
 * el único caso del resumen que no daba su motivo, y es justo el de la línea base con el corpus sin
 * revisar, donde el porqué es lo único que se puede arreglar.
 */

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

/**
 * Por qué [test], el paso de preguntas inmediatas de una lectura, no dejó comprensión: su estado y el
 * `skipReason` con que se guardó. `NO_QUESTIONS` en una medida comparable ([requiresCurated]) es otra
 * cosa que en una de entrenamiento: allí no hay generador que pueda suplirlo, y lo que falta es una
 * variante curada de calidad A (docs/06 §1).
 */
internal fun whyOf(
    test: SessionStepRecord,
    requiresCurated: Boolean,
): UnmeasuredWhy = when {
    test.status == StepStatus.PENDING -> UnmeasuredWhy.NOT_ANSWERED
    test.skipReason == StepSkipReason.SKIPPED_BY_READER -> UnmeasuredWhy.SKIPPED
    test.status != StepStatus.SKIPPED -> UnmeasuredWhy.NOTHING_SCORED
    requiresCurated -> UnmeasuredWhy.NO_QUALITY_A
    else -> UnmeasuredWhy.NO_QUESTIONS
}

/**
 * Por qué una lectura que el plan preguntaba quedó sin comprensión (docs/07 §7.4). Cada motivo lleva su
 * frase: el de la línea base con el corpus sin firmar es «sin preguntas de calidad A», y no un «sin
 * medir» a secas que no dice nada de lo que hay que arreglar.
 */
@StringRes
internal fun unmeasuredLabel(why: UnmeasuredWhy): Int = when (why) {
    UnmeasuredWhy.NOT_ANSWERED -> R.string.plan_step_unmeasured_not_answered
    UnmeasuredWhy.SKIPPED -> R.string.plan_step_unmeasured_skipped
    UnmeasuredWhy.NO_QUALITY_A -> R.string.plan_step_unmeasured_no_quality_a
    UnmeasuredWhy.NO_QUESTIONS -> R.string.plan_step_unmeasured_no_questions
    UnmeasuredWhy.NOTHING_SCORED -> R.string.plan_step_unmeasured_nothing_scored
}

/** El nombre de un paso, ya como línea del resumen. */
internal fun PlanStepName.asLine(): UiLine = UiLine(res, args)
