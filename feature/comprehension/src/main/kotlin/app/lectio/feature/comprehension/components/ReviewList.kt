package app.lectio.feature.comprehension.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.model.QuestionType
import app.lectio.feature.comprehension.R
import app.lectio.feature.comprehension.ReviewedItem

/**
 * Qué se acertó y **dónde estaba la respuesta** (docs/06 §2.2, docs/07 §5).
 *
 * La evidencia no es un adorno: sin ella, corregir es enseñar una nota, y con ella es volver al
 * texto. En la idea principal y en la trampa no hay evidencia que enseñar, y entonces no se
 * inventa un trozo de texto que las respalde. Tampoco en las preguntas del libro sobre un capítulo
 * o sobre el libro entero, que se escribieron con resúmenes: esas dicen en la etiqueta sobre qué
 * preguntan ([ReviewedItem.scopeNote]).
 */
@Composable
fun ReviewList(
    items: List<ReviewedItem>,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEach { item -> ReviewCard(item) }
    }
}

@Composable
private fun ReviewCard(item: ReviewedItem) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val verdict = when {
                item.selectedIndex == null -> R.string.comprehension_review_blank
                item.isCorrect -> R.string.comprehension_review_correct
                else -> R.string.comprehension_review_wrong
            }
            val kind = if (item.question.isTrap) R.string.comprehension_review_trap else item.question.type.labelRes()
            // sobre qué pregunta, cuando no es un pasaje (el cuestionario del libro): va en la etiqueta y no
            // como evidencia, porque no la hay
            val scope = item.scopeNote?.let { " · ${stringResource(it)}" }.orEmpty()
            Text(
                text = "${stringResource(kind)} · ${stringResource(verdict)}$scope",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(item.question.stem, style = MaterialTheme.typography.bodyLarge)
            item.selectedIndex?.let {
                Text(
                    stringResource(R.string.comprehension_review_your_answer, item.question.options[it]),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (!item.isCorrect) {
                Text(
                    stringResource(
                        R.string.comprehension_review_right_answer,
                        item.question.options[item.question.correctIndex],
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            item.evidence?.let {
                Text(
                    stringResource(R.string.comprehension_review_evidence, it),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** El nombre de cada tipo, para la corrección y para el aviso de los que faltan. */
fun QuestionType.labelRes(): Int = when (this) {
    QuestionType.LITERAL -> R.string.comprehension_type_literal
    QuestionType.MAIN_IDEA -> R.string.comprehension_type_main_idea
    QuestionType.INFERENCE -> R.string.comprehension_type_inference
    QuestionType.CAUSAL -> R.string.comprehension_type_causal
    QuestionType.DETAIL -> R.string.comprehension_type_detail
    QuestionType.RETENTION -> R.string.comprehension_type_retention
}
