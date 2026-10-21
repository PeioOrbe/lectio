package app.lectio.core.ui.text

import androidx.annotation.StringRes
import app.lectio.core.i18n.R
import app.lectio.core.model.DrillType
import app.lectio.core.model.TextGenre

/** El nombre de cada género (docs/03 §2.2), traducido. */
@StringRes
fun genreLabel(genre: TextGenre): Int = when (genre) {
    TextGenre.NARRATIVA_SENCILLA -> R.string.genre_narrativa_sencilla
    TextGenre.DIVULGACION -> R.string.genre_divulgacion
    TextGenre.ENSAYO -> R.string.genre_ensayo
    TextGenre.ACADEMICO -> R.string.genre_academico
    TextGenre.TECNICO -> R.string.genre_tecnico
    TextGenre.JURIDICO -> R.string.genre_juridico
    TextGenre.FILOSOFIA -> R.string.genre_filosofia
    TextGenre.LITERATURA -> R.string.genre_literatura
    TextGenre.NOTICIAS -> R.string.genre_noticias
    TextGenre.CIENTIFICO -> R.string.genre_cientifico
}

/**
 * El nombre de cada ejercicio independiente del texto (docs/07 §4–§5), traducido: lo enseñan la lista de
 * ejercicios, su pasada y su resumen, y lo enseñarán «Entrenar» y el resumen de la sesión.
 */
@StringRes
fun drillTypeLabel(type: DrillType): Int = when (type) {
    DrillType.ODD_ONE_OUT -> R.string.drill_type_odd_one_out
    DrillType.TARGET_DETECTION -> R.string.drill_type_target_detection
    DrillType.NUMBER_FLASH -> R.string.drill_type_number_flash
    DrillType.LETTER_FLASH -> R.string.drill_type_letter_flash
    DrillType.COUNTING -> R.string.drill_type_counting
    DrillType.WORD_GROUP_FLASH -> R.string.drill_type_word_group_flash
    DrillType.VISUAL_FIELD -> R.string.drill_type_visual_field
    DrillType.COLUMN_SWITCH -> R.string.drill_type_column_switch
    DrillType.AGREEMENT -> R.string.drill_type_agreement
    DrillType.SCATTERED_SERIES -> R.string.drill_type_scattered_series
}

/**
 * La dificultad compuesta (docs/04 §5.3) en tres tramos. Es una escala ordinal sin calibrar,
 * y la etiqueta lo dice tan poco como puede: fácil, media, difícil.
 */
@StringRes
fun difficultyLabel(score: Double): Int = when {
    score < EASY_BELOW -> R.string.difficulty_easy
    score < HARD_FROM -> R.string.difficulty_medium
    else -> R.string.difficulty_hard
}

private const val EASY_BELOW = 0.35
private const val HARD_FROM = 0.6
