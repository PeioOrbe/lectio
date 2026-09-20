package app.lectio.feature.comprehension.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.lectio.core.model.QuestionRecord
import app.lectio.feature.comprehension.R

/**
 * Una pregunta con sus opciones. El enunciado puede traer saltos de línea —el de orden de
 * acontecimientos lista los cuatro hechos (docs/06 §3.1)—, así que se pinta tal cual y no en una
 * sola línea.
 *
 * Las opciones van en un `selectableGroup` con `Role.RadioButton`: TalkBack tiene que decir «2 de
 * 4» y no leer cuatro botones sueltos, y el toque tiene que caer en toda la fila, no solo en el
 * círculo.
 */
@Composable
fun QuestionCard(
    question: QuestionRecord,
    selected: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(question.stem, style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            question.options.forEachIndexed { index, option ->
                Card(
                    Modifier
                        .fillMaxWidth()
                        .selectable(
                            selected = selected == index,
                            role = Role.RadioButton,
                            onClick = { onSelect(index) },
                        ),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // El `selectable` de la tarjeta ya lleva el rol y el estado; el círculo es
                        // solo la marca visual, y por eso no vuelve a ser accionable.
                        RadioButton(selected = selected == index, onClick = null)
                        Text(option, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
    }
}

/**
 * La confianza de 1 a 4 (docs/10 §79b). No puntúa: sirve para separar un acierto seguro de uno
 * que probablemente fue azar, que es lo que contamina el rango de interés con cuatro opciones.
 */
@Composable
fun ConfidenceRow(
    value: Int?,
    onRate: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(
        R.string.comprehension_confidence_1,
        R.string.comprehension_confidence_2,
        R.string.comprehension_confidence_3,
        R.string.comprehension_confidence_4,
    )
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.comprehension_confidence_label), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            labels.forEachIndexed { index, label ->
                val level = index + 1
                FilterChip(
                    selected = value == level,
                    onClick = { onRate(level) },
                    label = { Text(stringResource(label)) },
                )
            }
        }
    }
}
