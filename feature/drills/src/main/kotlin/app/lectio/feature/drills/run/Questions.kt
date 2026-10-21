package app.lectio.feature.drills.run

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.stimulus.WordGroupStimulus
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.engine.drills.stimulus.WordSeriesStimulus
import app.lectio.feature.drills.R

/**
 * La pregunta de un ensayo (docs/07 §4 y §5): la posición de la distinta o de la objetivo, teclear en
 * orden, cuál salió tantas veces, qué palabras se vieron, qué palabra apareció a un lado o en las columnas.
 */
internal fun questionOf(trial: DrillTrial): UiText = when (trial.drillType) {
    DrillType.ODD_ONE_OUT -> UiText.Res(R.string.drills_question_odd)
    DrillType.TARGET_DETECTION ->
        UiText.Res(R.string.drills_question_target, listOf((trial.stimulus as WordRowStimulus).target.orEmpty()))
    DrillType.NUMBER_FLASH -> UiText.Res(R.string.drills_question_digits)
    DrillType.LETTER_FLASH -> UiText.Res(R.string.drills_question_letters)
    DrillType.COUNTING -> {
        val series = trial.stimulus as WordSeriesStimulus
        if (series.asksAbsent) {
            UiText.Res(R.string.drills_question_absent)
        } else {
            // las veces que salió la correcta, que es lo que se pregunta: las del nivel, contadas en la serie
            UiText.Res(R.string.drills_question_counting, listOf(series.words.count { it == trial.answer.expected }))
        }
    }
    DrillType.WORD_GROUP_FLASH ->
        UiText.Plural(R.plurals.drills_question_group, (trial.stimulus as WordGroupStimulus).words.size)
    DrillType.VISUAL_FIELD -> UiText.Res(
        if (trial.side == Side.LEFT) R.string.drills_question_field_left else R.string.drills_question_field_right,
    )
    DrillType.COLUMN_SWITCH -> UiText.Res(R.string.drills_question_columns)
    DrillType.AGREEMENT -> UiText.Res(R.string.drills_question_agreement)
    // el repetido sale dos veces (docs/04 §8.3): la misma pregunta que el recuento
    DrillType.SCATTERED_SERIES -> UiText.Res(R.string.drills_question_counting, listOf(SCATTERED_REPEATS))
}

/** Las veces que sale el repetido de la serie dispersa. */
private const val SCATTERED_REPEATS = 2

/** Cuántas hay que marcar en el flash de grupo: las que se vieron. */
internal fun selectionSize(trial: DrillTrial): Int = (trial.stimulus as? WordGroupStimulus)?.words?.size ?: 0
