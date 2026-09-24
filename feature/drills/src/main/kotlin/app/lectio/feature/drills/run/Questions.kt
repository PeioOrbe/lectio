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
        // las veces que salió la correcta, que es lo que se pregunta: las del nivel, contadas en la serie
        val times = (trial.stimulus as WordSeriesStimulus).words.count { it == trial.answer.expected }
        UiText.Res(R.string.drills_question_counting, listOf(times))
    }
    DrillType.WORD_GROUP_FLASH ->
        UiText.Plural(R.plurals.drills_question_group, (trial.stimulus as WordGroupStimulus).words.size)
    DrillType.VISUAL_FIELD -> UiText.Res(
        if (trial.side == Side.LEFT) R.string.drills_question_field_left else R.string.drills_question_field_right,
    )
    DrillType.COLUMN_SWITCH -> UiText.Res(R.string.drills_question_columns)
}

/** Cuántas hay que marcar en el flash de grupo: las que se vieron. */
internal fun selectionSize(trial: DrillTrial): Int = (trial.stimulus as? WordGroupStimulus)?.words?.size ?: 0
