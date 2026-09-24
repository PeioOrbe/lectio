package app.lectio.feature.comprehension.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.lectio.feature.comprehension.FATIGUE_SCALE_RANGE
import app.lectio.feature.comprehension.R

/**
 * Una escala de 0 a 10 **sin posición inicial** (docs/07 §7.3, docs/10 §136b): once opciones
 * seleccionables en fila, ninguna marcada hasta que se toca una.
 *
 * Once opciones y no un deslizador, a propósito. Un `Slider` de Material tiene siempre un marcador
 * en alguna parte: esconderlo hasta el primer toque es una apariencia, y para TalkBack sigue siendo
 * un control con valor —lee «0 %» de una escala que nadie ha respondido—, que es justo el registro
 * que §136b quiere evitar. Con once opciones el estado «sin responder» existe de verdad, cada valor
 * es un toque deliberado sobre ese número y no una parada del dedo, y el grupo se lee como los
 * botones de opción del cuestionario: «3 de 10» o «sin responder». El precio es la anchura: once
 * celdas en un móvil estrecho son unos 33 dp cada una, así que la altura sube a 48 dp para que el
 * blanco del toque no sea pequeño en las dos dimensiones.
 */
@Composable
fun ScaleRow(
    label: String,
    value: Int?,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = value?.let { stringResource(R.string.fatigue_rated, it) } ?: stringResource(R.string.fatigue_unrated)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(
                state,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .selectableGroup()
                .semantics { stateDescription = state },
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FATIGUE_SCALE_RANGE.forEach { option ->
                val selected = value == option
                val colors = MaterialTheme.colorScheme
                Box(
                    Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(if (selected) colors.primary else colors.surfaceVariant)
                        .selectable(selected = selected, role = Role.RadioButton, onClick = { onSelect(option) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        option.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
