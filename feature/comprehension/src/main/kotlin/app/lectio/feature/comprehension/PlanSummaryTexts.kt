package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.DrillThresholdLabel
import app.lectio.core.ui.text.PlanStepName
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.core.ui.text.planStepName
import kotlin.math.roundToInt

/*
 * Las palabras del resumen de una sesión con plan (docs/07 §7.4), como datos, igual que las de «Qué
 * cambia» en `AdjustmentTexts.kt`: qué cadena y con qué argumentos, para que lo que se dice de cada paso
 * se pruebe en la JVM. Un argumento que es un [UiLine] —el nombre de un modo— lo resuelve la pantalla.
 * Aquí, la cabecera y los pasos; el par, la retención y los buckets, en `PlanSummaryNotes.kt`.
 *
 * Aquí se cumple la regla 2 de CLAUDE.md: el WPM de una lectura solo sale junto a su comprensión, y una
 * lectura sin ella dice que no se midió, sin velocidad.
 */

private fun line(
    @StringRes res: Int,
    vararg args: Any,
) = UiLine(res, args.toList())

/** El nombre de la clase de sesión: «Sesión completa», «Sesión corta», «Línea base». */
fun planKindLine(kind: SessionPlanKind): UiLine = line(
    when (kind) {
        SessionPlanKind.FULL -> R.string.plan_kind_full
        SessionPlanKind.SHORT -> R.string.plan_kind_short
        SessionPlanKind.BASELINE -> R.string.plan_kind_baseline
        SessionPlanKind.READING -> R.string.plan_kind_reading
    },
)

/** La cabecera: «Sesión completa · Nivel 3», o la clase sola si la sesión no tiene nivel. */
fun planHeaderLine(
    kind: SessionPlanKind,
    levelId: Int?,
): UiLine = levelId?.let { line(R.string.plan_header_level, planKindLine(kind), it) } ?: planKindLine(kind)

/** El nombre de un modo de docs/07 §3, como argumento de otra frase. */
fun modeLine(mode: ReadingMode): UiLine = line(modeLabel(mode))

/**
 * El título de un paso en la lista, con el **mismo nombre** que el plan de «Entrenar» y el anfitrión
 * (`planStepName`, en :core:ui), y el nivel del ejercicio al lado. Aquí el nombre era el modo del paso,
 * así que el bloque 6 salía «RSVP» y en las otras dos pantallas «Grupos de 1 palabra» y «Lectura por
 * grupos»: tres nombres para un paso, dos de ellos falsos.
 */
fun stepTitleLine(step: StepSummary): UiLine = when (step) {
    is StepSummary.Warmup -> nameLine(planStepName(BlockKind.WARMUP))
    is StepSummary.Reading -> nameLine(
        planStepName(
            kind = step.kind,
            forLevel = step.forLevel,
            wordsPerFixation = step.wordsPerFixation,
        ),
    )
    is StepSummary.Exercise -> {
        val name = line(drillTypeLabel(step.type))
        val level = (step.result as? ExerciseResult.Done)?.levelName
        if (level == null) name else line(R.string.plan_step_exercise_level, name, level)
    }
}

private fun nameLine(name: PlanStepName): UiLine = UiLine(name.res, name.args)

/**
 * Lo que dejó un paso, por partes que la pantalla une con su separador. Una lectura medida da su WPM
 * **y** su comprensión —como porcentaje o como recuento—; una que no, por qué no se midió, y ningún WPM.
 */
fun stepDetailParts(step: StepSummary): List<UiLine> = when (step) {
    is StepSummary.Warmup -> listOf(line(if (step.done) R.string.plan_step_done else R.string.plan_step_skipped))
    is StepSummary.Reading -> readingParts(step.result) +
        listOfNotNull(line(R.string.plan_step_excluded).takeIf { step.excluded })
    is StepSummary.Exercise -> exerciseParts(step.result) +
        listOfNotNull(line(R.string.plan_step_excluded).takeIf { step.excluded })
}

private fun readingParts(result: ReadingResult): List<UiLine> = when (result) {
    ReadingResult.NotDone -> listOf(line(R.string.plan_step_not_done))
    ReadingResult.Incomplete -> listOf(line(R.string.plan_step_incomplete))
    ReadingResult.NoQuestions -> listOf(line(R.string.plan_step_no_questions))
    is ReadingResult.Unmeasured -> listOf(line(unmeasuredLabel(result.why)))
    is ReadingResult.Measured ->
        listOf(line(R.string.plan_step_wpm, result.wpm), comprehensionLine(result.comprehension))
}

/**
 * Por qué una lectura que el plan preguntaba quedó sin comprensión (docs/07 §7.4). Cada motivo lleva su
 * frase: el de la línea base con el corpus sin firmar es «sin preguntas de calidad A», y no un «sin
 * medir» a secas que no dice nada de lo que hay que arreglar.
 */
@StringRes
private fun unmeasuredLabel(why: UnmeasuredWhy): Int = when (why) {
    UnmeasuredWhy.NOT_ANSWERED -> R.string.plan_step_unmeasured_not_answered
    UnmeasuredWhy.SKIPPED -> R.string.plan_step_unmeasured_skipped
    UnmeasuredWhy.NO_QUALITY_A -> R.string.plan_step_unmeasured_no_quality_a
    UnmeasuredWhy.NO_QUESTIONS -> R.string.plan_step_unmeasured_no_questions
    UnmeasuredWhy.NOTHING_SCORED -> R.string.plan_step_unmeasured_nothing_scored
}

/** «83 %» o, con menos de cuatro ítems, «2 de 3» (docs/fase-6-diseno.md §3.4). */
fun comprehensionLine(shown: ComprehensionShown): UiLine = when (shown) {
    is ComprehensionShown.Percent -> line(R.string.plan_comprehension_percent, (shown.raw * PERCENT).roundToInt())
    is ComprehensionShown.Count -> line(R.string.plan_comprehension_count, shown.tally.correct, shown.tally.total)
}

private fun exerciseParts(result: ExerciseResult): List<UiLine> = when (result) {
    ExerciseResult.NotDone -> listOf(line(R.string.plan_step_not_done))
    is ExerciseResult.Done -> listOfNotNull(
        result.threshold?.let { line(R.string.plan_step_threshold, thresholdLine(it)) }
            ?: line(R.string.plan_step_threshold_missing),
        line(R.string.plan_step_not_counted).takeIf { !result.counts },
    )
}

/**
 * Un umbral en su unidad, como `drillThresholdText` de :core:ui pero como datos: «83 ms», «≥ 5,5°»,
 * «220 ms por salto» —nunca en WPM (regla 2)— o «sin umbral».
 */
fun thresholdLine(label: DrillThresholdLabel): UiLine {
    val value = label.value ?: return line(I18nR.string.drill_threshold_none)
    val shown: Any = if (label.kind.wholeNumber) value.roundToInt() else value
    val number = line(label.kind.format, shown)
    return when (label.bound) {
        DrillThresholdBound.NONE -> number
        DrillThresholdBound.AT_MOST -> line(I18nR.string.drill_threshold_at_most, number)
        DrillThresholdBound.AT_LEAST -> line(I18nR.string.drill_threshold_at_least, number)
    }
}

private const val PERCENT = 100
