package app.lectio.feature.reader.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.feature.reader.BlockSummary
import app.lectio.feature.reader.R
import app.lectio.feature.reader.ReaderIntent
import kotlin.math.roundToInt

/**
 * Fin del texto. Enseña el WPM real y el nominal y, a su lado, la comprensión: **sin medir**
 * hasta la fase 3 (CLAUDE.md, regla 2). Un WPM sin comprensión es un número decorativo, y la
 * pantalla lo dice en lugar de callárselo.
 */
@Composable
fun BlockSummaryScreen(
    summary: BlockSummary,
    onIntent: (ReaderIntent) -> Unit,
) {
    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val title = when {
                summary.calibration -> I18nR.string.reader_calibration_title
                !summary.completed -> I18nR.string.reader_summary_title_partial
                // lo que se terminó es el trozo, no el texto: decir «texto» sería decir de más
                summary.chunkRead -> R.string.reader_summary_title_chunk
                else -> I18nR.string.reader_summary_title
            }
            Text(stringResource(title), style = MaterialTheme.typography.headlineMedium)
            SummaryRow(I18nR.string.reader_summary_wpm_real, summary.achievedWpm.roundToInt().toString())
            // Sigue diciendo «sin medir», y ahora es literal: la medida la hace la pantalla de
            // comprensión, y hasta que se responda no hay nada que enseñar (CLAUDE.md, regla 2).
            SummaryRow(
                I18nR.string.reader_summary_comprehension,
                stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            SummaryRow(I18nR.string.reader_summary_wpm_nominal, summary.nominalWpm.toString())
            SummaryRow(I18nR.string.reader_summary_words, summary.wordsPresented.toString())
            SummaryRow(I18nR.string.reader_summary_time, formatMinutes(summary.activeMillis))
            SummaryRow(I18nR.string.reader_summary_backtracks, summary.backtrackCount.toString())
            val timing = when {
                summary.timingValid -> I18nR.string.reader_summary_timing_valid
                // la calibración no deja sesión: decir que «cuenta como entrenamiento» sería falso (P1)
                summary.calibration -> I18nR.string.reader_calibration_timing_invalid
                else -> I18nR.string.reader_summary_timing_invalid
            }
            Text(stringResource(timing, summary.timingJitterFrames), style = MaterialTheme.typography.bodySmall)
            if (summary.calibration) {
                Text(
                    stringResource(I18nR.string.reader_calibration_mean_error, summary.timingErrorMeanFrames),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(stringResource(I18nR.string.reader_calibration_logcat), style = MaterialTheme.typography.bodySmall)
            }
            if (summary.canMeasure) {
                Button(onClick = { onIntent(ReaderIntent.Measure) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.reader_summary_measure))
                }
            }
            if (summary.chunkRead) ChunkActions(summary, onIntent) else WholeTextActions(onIntent)
        }
    }
}

/**
 * Se leyó un trozo: seguir con el siguiente o repetir este (docs/10 §70d, «releer lo de ayer es una
 * prueba de retención gratis»). Cada acción abre una sesión nueva sobre su trozo, no continúa esta.
 *
 * Cuál es el siguiente trozo se sabe después de pintar el resumen (`ReaderViewModel.offerNextChunk`),
 * así que su hueco se reserva desde el principio: un botón que aparece encima empujaría a los otros
 * hacia abajo justo cuando el dedo ya va hacia ellos, y el toque caería en otra acción.
 */
@Composable
private fun ChunkActions(
    summary: BlockSummary,
    onIntent: (ReaderIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = { onIntent(ReaderIntent.NextChunk) },
            enabled = summary.hasNextChunk,
            // sin trozo siguiente el hueco se queda vacío: ni se ve, ni se toca, ni lo lee TalkBack
            modifier = Modifier
                .fillMaxWidth()
                .then(if (summary.hasNextChunk) Modifier else Modifier.alpha(0f).clearAndSetSemantics {}),
        ) {
            Text(stringResource(R.string.reader_summary_next_chunk))
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.RepeatChunk) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.reader_summary_repeat_chunk))
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.Leave) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(I18nR.string.reader_summary_finish))
        }
    }
}

/** El texto entero, como en la fase 1, y el bloque de calibración: leerlo otra vez o salir. */
@Composable
private fun WholeTextActions(onIntent: (ReaderIntent) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = { onIntent(ReaderIntent.ReadAgain) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(I18nR.string.reader_summary_read_again))
        }
        Button(onClick = { onIntent(ReaderIntent.Leave) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(I18nR.string.reader_summary_finish))
        }
    }
}

@Composable
private fun SummaryRow(
    label: Int,
    value: String,
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private fun formatMinutes(millis: Long): String {
    val totalSeconds = millis / MILLIS_PER_SECOND
    return "%d:%02d".format(totalSeconds / SECONDS_PER_MINUTE, totalSeconds % SECONDS_PER_MINUTE)
}

private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
