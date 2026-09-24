package app.lectio.core.ui.text

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.i18n.R
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType

/**
 * El nombre de un paso de una sesión con plan, con su argumento si lo lleva (los grupos, su número de
 * palabras). Se resuelve con `stringResource(res, *args)`: no hay plurales, porque el único número que
 * sale es dos o más y «Grupos de 2 palabras» ya está en plural.
 */
data class PlanStepName(
    @StringRes val res: Int,
    val args: List<Int> = emptyList(),
)

/**
 * Cómo se llama un paso del plan (docs/07 §7.1–7.2), **en un solo sitio** para las tres pantallas que lo
 * enseñan: el plan de «Entrenar», el anfitrión de la sesión y el resumen.
 *
 * Estaba en tres, y decían tres cosas del mismo paso: el bloque 6 de la completa era «Grupos de 1
 * palabra» en el plan, «Lectura por grupos» en el anfitrión y «RSVP» en el resumen. Las dos primeras
 * además eran falsas en el nivel 1: **con una palabra por fijación se presenta palabra a palabra**, que
 * es lo que el paso guarda como modo y lo que el lector hace (`PlanSteps.chunked`). Aquí se dice eso.
 *
 * Lo que cada pantalla añade —la guía, cuántas preguntas, sobre qué paso, a qué WPM— va aparte, en sus
 * propias líneas: es detalle del paso, no otro nombre.
 *
 * @param wordsPerFixation las palabras por fijación congeladas en el paso de grupos; null si no se sabe
 *   (una fila migrada), y entonces se dice «Grupos de palabras» sin número.
 */
fun planStepName(
    kind: BlockKind,
    drillType: DrillType? = null,
    forLevel: Boolean = false,
    retention: Boolean = false,
    wordsPerFixation: Int? = null,
): PlanStepName {
    drillType?.let { return PlanStepName(drillTypeLabel(it)) }
    return when (kind) {
        BlockKind.WARMUP -> PlanStepName(R.string.plan_step_name_warmup)
        BlockKind.FIXATION -> PlanStepName(R.string.plan_step_name_fixation)
        BlockKind.RSVP -> PlanStepName(R.string.plan_step_name_rsvp)
        BlockKind.RSVP_ORP -> PlanStepName(R.string.plan_step_name_rsvp_orp)
        BlockKind.CHUNKED -> chunkedName(wordsPerFixation)
        BlockKind.COLUMNS -> PlanStepName(R.string.plan_step_name_columns)
        BlockKind.REAL_TEXT -> PlanStepName(
            if (forLevel) R.string.plan_step_name_level_text else R.string.plan_step_name_reading,
        )
        BlockKind.TEST -> PlanStepName(
            if (retention) R.string.plan_step_name_retention else R.string.plan_step_name_questions,
        )
        // un ejercicio sin su DrillType: el tipo lo escribe el plan, así que no debería pasar
        BlockKind.VISUAL_FIELD, BlockKind.DRILL -> PlanStepName(R.string.plan_step_name_drill)
    }
}

/**
 * Los grupos: «Grupos de 3 palabras», o «Palabra a palabra» con una sola por fijación, que es lo que
 * entonces se presenta (`SessionConfigSnapshot.readerMode`). Sin ORP en el nombre: el paso de grupos lo
 * lleva o no según los ajustes, y los dos del par ya se llaman por él.
 */
private fun chunkedName(wordsPerFixation: Int?): PlanStepName = when {
    wordsPerFixation == null -> PlanStepName(R.string.plan_step_name_chunked_unknown)
    wordsPerFixation <= 1 -> PlanStepName(R.string.plan_step_name_word_by_word)
    else -> PlanStepName(R.string.plan_step_name_chunked, listOf(wordsPerFixation))
}

/**
 * El nombre ya resuelto, para una pantalla. Sin `vararg`: el único argumento que un nombre lleva es el
 * número de palabras del paso de grupos, y desplegar un array por cada paso no hace falta.
 */
@Composable
fun planStepText(name: PlanStepName): String = when (val arg = name.args.firstOrNull()) {
    null -> stringResource(name.res)
    else -> stringResource(name.res, arg)
}
