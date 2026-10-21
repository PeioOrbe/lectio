package app.lectio.feature.drills.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lectio.core.model.DrillType
import app.lectio.engine.drills.stimulus.AgreementAnswer
import app.lectio.engine.drills.stimulus.AnswerFormat
import app.lectio.engine.drills.stimulus.StimulusGenerator
import app.lectio.feature.drills.R
import app.lectio.feature.drills.TOUCH_TARGET_DP

/**
 * La respuesta de un ensayo (docs/07 §4 y §5): cuatro opciones de 48 dp, las posiciones de la fila en los
 * renglones en que se vieron, el teclado de cifras o de letras, o la elección de las palabras del flash de
 * grupo, que solo se puede dar con tantas marcadas como se vieron.
 */
@Composable
fun AnswerPanel(
    state: DrillRunUiState.Responding,
    rowSizes: List<Int>,
    onIntent: (DrillRunIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trial = state.trial
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            questionOf(trial).resolve(),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
        when (trial.answer.format) {
            AnswerFormat.CHOICE ->
                if (trial.drillType == DrillType.AGREEMENT) YesNo(onIntent) else Choices(trial.answer.options, onIntent)
            AnswerFormat.POSITION -> Positions(trial.answer.options, rowSizes, onIntent)
            AnswerFormat.TYPED -> Keypad(
                typed = state.typed,
                symbols = if (trial.drillType == DrillType.NUMBER_FLASH) DIGIT_KEYS else LETTER_KEYS,
                columns = if (trial.drillType == DrillType.NUMBER_FLASH) DIGIT_COLUMNS else LETTER_COLUMNS,
                onIntent = onIntent,
            )
            AnswerFormat.MULTI_CHOICE -> Selection(state, onIntent)
        }
    }
}

@Composable
private fun Choices(
    options: List<String>,
    onIntent: (DrillRunIntent) -> Unit,
) {
    options.forEach { option ->
        OutlinedButton(
            onClick = { onIntent(DrillRunIntent.Answer(option)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(option, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/**
 * La concordancia (docs/04 §8.2): «Sí» a la izquierda y «No» a la derecha, siempre en ese orden. Se
 * responde con lo que se guarda ([AgreementAnswer.YES], [AgreementAnswer.NO]), no con el texto.
 */
@Composable
private fun YesNo(onIntent: (DrillRunIntent) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            AgreementAnswer.YES to R.string.drills_answer_yes,
            AgreementAnswer.NO to R.string.drills_answer_no,
        ).forEach { (answer, label) ->
            OutlinedButton(
                onClick = { onIntent(DrillRunIntent.Answer(answer)) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}

/**
 * Las posiciones «1»…«n», en los mismos renglones en que se vio la fila. Cada botón mide 48 dp, con el
 * relleno justo para su número: con el de Material (58 dp de mínimo), seis palabras cortas que se vieron en
 * un renglón daban seis botones que no cabían en 360 dp, y el último salía aplastado. Si aun así un renglón
 * no cabe, sigue en el siguiente, en el mismo orden de lectura.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Positions(
    options: List<String>,
    rowSizes: List<Int>,
    onIntent: (DrillRunIntent) -> Unit,
) {
    val rows = if (rowSizes.sum() == options.size && rowSizes.isNotEmpty()) rowSizes else listOf(options.size)
    if (rows.size > 1) {
        Text(
            stringResource(R.string.drills_question_positions),
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
        )
    }
    var first = 0
    rows.forEach { size ->
        val row = options.subList(first, first + size)
        first += size
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            row.forEach { position ->
                OutlinedButton(
                    onClick = { onIntent(DrillRunIntent.Answer(position)) },
                    contentPadding = PaddingValues(horizontal = POSITION_PADDING_DP.dp),
                    modifier = Modifier
                        .heightIn(min = TOUCH_TARGET_DP.dp)
                        .widthIn(min = TOUCH_TARGET_DP.dp),
                ) {
                    Text(position, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** El teclado de cifras o de letras: lo tecleado arriba, en orden, y «Borrar» y «Responder» abajo. */
@Composable
private fun Keypad(
    typed: String,
    symbols: List<Char>,
    columns: Int,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Text(
        typed.ifEmpty { stringResource(R.string.drills_typed_empty) },
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite },
        textAlign = TextAlign.Center,
    )
    symbols.chunked(columns).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { symbol ->
                OutlinedButton(
                    onClick = { onIntent(DrillRunIntent.Type(symbol)) },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = TOUCH_TARGET_DP.dp),
                ) {
                    Text(symbol.toString(), style = MaterialTheme.typography.titleLarge)
                }
            }
            // la última fila, incompleta, conserva el ancho de las teclas
            repeat(columns - row.size) { Column(Modifier.weight(1f)) {} }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { onIntent(DrillRunIntent.DeleteTyped) },
            enabled = typed.isNotEmpty(),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_delete))
        }
        Button(
            onClick = { onIntent(DrillRunIntent.Answer(typed)) },
            enabled = typed.isNotEmpty(),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_answer))
        }
    }
}

/** El flash de grupo: se marcan las vistas entre el doble de opciones, y se responde con todas marcadas. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Selection(
    state: DrillRunUiState.Responding,
    onIntent: (DrillRunIntent) -> Unit,
) {
    val answer = state.trial.answer
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        answer.options.forEach { option ->
            FilterChip(
                selected = option in state.selected,
                onClick = { onIntent(DrillRunIntent.Toggle(option)) },
                label = { Text(option, style = MaterialTheme.typography.titleMedium) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            )
        }
    }
    Button(
        onClick = { onIntent(DrillRunIntent.Answer(answer.encodeSelection(state.selected))) },
        enabled = state.selected.size == selectionSize(state.trial),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.drills_answer))
    }
}

/** El relleno a cada lado del número de una posición: el botón se queda en los 48 dp del toque. */
private const val POSITION_PADDING_DP = 8

private val DIGIT_KEYS = "1234567890".toList()
private const val DIGIT_COLUMNS = 5
private val LETTER_KEYS = StimulusGenerator.LETTERS.toList()
private const val LETTER_COLUMNS = 6
