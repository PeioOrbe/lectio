package app.lectio.feature.reader.conventional

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.feature.reader.R

/**
 * **Modo 1 — lectura convencional** (docs/07 §2.4).
 *
 * «Se le dedica el mismo cuidado tipográfico que a los demás modos», dice el documento, y aquí eso
 * son el interlineado de 1,55, los márgenes generosos y un ancho máximo de columna. No es
 * estética: una medida de línea larga obliga a saltos de renglón imprecisos, y entonces el modo de
 * control mediría la maquetación.
 *
 * **La medida de 60–70 caracteres de docs/07 §2.4 no se cumple en un móvil, y no por descuido.**
 * En 411 dp a 18 sp salen unos 45 caracteres por línea; llegar a 65 pediría bajar a 12 sp, que es
 * peor para leer que una columna corta. El tope de [MEASURE] es para tablets, donde la línea sí
 * se pasaría de largo. Al medirse siempre en el mismo dispositivo (N=1), la columna es la misma
 * en todas las sesiones y no contamina la comparación; comparar con otro teléfono sí lo haría.
 *
 * No hay ritmo impuesto, ni cuenta atrás, ni nada que se mueva. El único control es el botón de
 * terminar, que es lo que para el cronómetro.
 */
@Composable
fun ConventionalScreen(
    state: ConventionalUiState,
    onIntent: (ConventionalIntent) -> Unit,
) {
    Scaffold { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (state) {
                ConventionalUiState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                is ConventionalUiState.Failed ->
                    Text(state.reason, Modifier.align(Alignment.Center).padding(24.dp))

                is ConventionalUiState.Reading -> ReadingBody(state, onIntent)
            }
        }
    }
}

@Composable
private fun ReadingBody(
    state: ConventionalUiState.Reading,
    onIntent: (ConventionalIntent) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = SIDE_MARGIN, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                state.title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.widthIn(max = MEASURE),
            )
            Text(
                text = state.content,
                style = MaterialTheme.typography.bodyLarge.copy(
                    fontSize = 18.sp,
                    // 1,55 de interlineado, en em para que siga a la letra si el sistema la agranda.
                    lineHeight = 1.55.em,
                ),
                textAlign = TextAlign.Start,
                modifier = Modifier.widthIn(max = MEASURE),
            )
        }
        Button(
            onClick = { onIntent(ConventionalIntent.Finish) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = SIDE_MARGIN, vertical = 16.dp),
        ) {
            Text(stringResource(R.string.conventional_finish))
        }
    }
}

/**
 * Tope del ancho de la columna: unos 65 caracteres a 18 sp. Solo muerde en pantallas anchas; en
 * un móvil manda el ancho de la pantalla. Más allá de esto el ojo pierde el renglón al volver, y
 * eso se mediría como lectura lenta cuando es maquetación mala.
 */
private val MEASURE = 620.dp

private val SIDE_MARGIN = 24.dp
