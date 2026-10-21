package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.domain.StepQuestionSplit
import app.lectio.domain.TextReading
import kotlin.math.roundToInt

/*
 * Una sola manera de decir la comprensión de una lectura, para la ficha y para el corpus de la biblioteca: la misma
 * lectura no se dice de dos maneras en dos pantallas (G647).
 */

/**
 * La comprensión de una lectura: sin medir, en porcentaje si sus ítems son una medida, o en recuento —«2 de 3»—
 * con menos de los que hacen una medida por sí sola (G51). Si sus respuestas no se encuentran —no debería pasar: la
 * comprensión sale de ellas—, el porcentaje, que es lo que se guardó; «0 de 0» no diría nada.
 */
internal fun TextReading.score(): ReadingScore {
    val raw = step.comprehension ?: return ReadingScore.NotMeasured
    return if (scoredItems == 0 || StepQuestionSplit.measuresAlone(scoredItems)) {
        ReadingScore.Percent((raw * PERCENT).roundToInt())
    } else {
        ReadingScore.Count(correct = correctItems, of = scoredItems)
    }
}

/** «83 %», «2 de 3» o «sin medir»: la cifra sola, para ponerla detrás de lo que diga cada pantalla. */
@Composable
internal fun scoreText(score: ReadingScore): String = when (score) {
    ReadingScore.NotMeasured -> stringResource(R.string.library_score_not_measured)
    is ReadingScore.Percent -> stringResource(R.string.library_score_percent, score.value)
    is ReadingScore.Count -> stringResource(R.string.library_score_count, score.correct, score.of)
}

private const val PERCENT = 100
