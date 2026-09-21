package app.lectio.core.ui.text

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.i18n.R
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelLever

/*
 * Los nueve niveles (docs/07 §6) con nombre: «Nivel 3 · Guía 2». Lo enseñan el inicio (la tarjeta de
 * entrenar) y el perfil (la lista de niveles), así que vive aquí y no en ninguno de los dos (docs/02 §6).
 */

/** «Nivel 3 · Guía 2»: el número del nivel y su única palanca. */
@Composable
fun levelLabel(level: LevelDefinition): String = stringResource(R.string.level_with_lever, level.id, leverLabel(level))

/**
 * La palanca que cambia el nivel respecto al anterior, con su valor: «Grupos de 3», «Guía 1»,
 * «Textos completos (600–900 palabras)». El WPM no aparece nunca: no es una palanca de ningún nivel.
 */
@Composable
fun leverLabel(level: LevelDefinition): String {
    val p = level.presentation
    return when (level.lever) {
        LevelLever.START -> stringResource(R.string.level_lever_start)
        LevelLever.WORDS_PER_FIXATION -> stringResource(R.string.level_lever_words, p.wordsPerFixation)
        LevelLever.GUIDE_LEVEL -> stringResource(R.string.level_lever_guide, p.guideLevel)
        LevelLever.TEXT_LENGTH ->
            p.chunkWordsMax
                ?.let { stringResource(R.string.level_lever_full_texts, p.chunkWordsMin, it) }
                ?: stringResource(R.string.level_lever_long_texts, p.chunkWordsMin)
        LevelLever.TEXT_DIFFICULTY -> stringResource(R.string.level_lever_complex_texts, p.minDifficulty ?: 0.0)
    }
}
