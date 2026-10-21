package app.lectio.feature.drills.run

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.feature.drills.Bound
import app.lectio.feature.drills.DrillFamily
import app.lectio.feature.drills.R
import app.lectio.feature.drills.TOUCH_TARGET_DP
import app.lectio.feature.drills.ThresholdView
import app.lectio.feature.drills.thresholdText
import kotlin.math.roundToInt

/**
 * El resumen de una pasada (docs/07 §4–§5): el umbral en su unidad y qué es, los aciertos y lo que no contó,
 * la serie de umbrales del mismo nivel, el nivel, los mismos avisos de P2 que la introducción y cómo seguir.
 *
 * Los aciertos van en dos cifras cuando no son la misma (el campo visual): el de la pasada entera, de los dos
 * lados, y el de los ensayos que mueven la escalera, que es el que decide si la progresión se detiene
 * (docs/04 §8). Los de la izquierda, aparte: no mueven ni la escalera ni el nivel.
 */
@Composable
internal fun SummaryContent(
    state: DrillRunUiState.Summary,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Text(
        stringResource(R.string.drills_summary_title, stringResource(drillTypeLabel(state.type)), state.levelName),
        style = MaterialTheme.typography.titleMedium,
    )
    ThresholdCard(state.threshold)
    Text(
        stringResource(R.string.drills_accuracy, state.correct, state.counted, percent(state.correct, state.counted)),
        style = MaterialTheme.typography.bodyLarge,
    )
    if (state.staircaseDiffers) {
        // la cifra que decide la parada de la progresión: el acierto de la pasada mezcla dos condiciones
        Text(
            stringResource(
                R.string.drills_accuracy_staircase,
                state.staircaseCorrect,
                state.staircaseCounted,
                percent(state.staircaseCorrect, state.staircaseCounted),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    state.agreement?.let { split ->
        Text(
            stringResource(
                R.string.drills_accuracy_agreement,
                split.agreeingCorrect,
                split.agreeingCounted,
                split.disagreeingCorrect,
                split.disagreeingCounted,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (state.leftCounted > 0) {
        Text(
            stringResource(R.string.drills_accuracy_left, state.leftCorrect, state.leftCounted),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Repeated(state)
    state.meanResponseMillis?.let {
        Text(stringResource(R.string.drills_response_time, it), style = MaterialTheme.typography.bodyMedium)
    }
    if (state.stoppedByTime) Warning(R.string.drills_stop_time)
    if (state.stoppedByFlags) {
        Warning(if (state.stoppedByPauses) R.string.drills_stop_paused else R.string.drills_stop_flagged)
    }
    if (!state.timingValid) Warning(R.string.drills_timing_invalid)
    if (state.family == DrillFamily.VISUAL_FIELD) {
        state.eyeDistanceCm?.let {
            Text(stringResource(R.string.drills_measured_at, it), style = MaterialTheme.typography.bodyMedium)
        }
    }
    Series(state.series)
    // la parada se explica con la cifra que se ve: la de la escalera solo se enseña cuando hay dos
    Text(levelText(state.level, state.staircaseDiffers), style = MaterialTheme.typography.bodyLarge)
    FamilyNotes(state.family)
    TypeNotes(state.type)
    if (state.inSession) {
        Button(
            onClick = { onIntent(DrillRunIntent.Done) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_continue))
        }
    } else {
        Button(
            onClick = { onIntent(DrillRunIntent.Again) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_another))
        }
        OutlinedButton(
            onClick = { onIntent(DrillRunIntent.Done) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_done))
        }
    }
}

/** El umbral destacado, y debajo qué es: un número, un límite o «sin umbral» con el porqué. */
@Composable
private fun ThresholdCard(threshold: ThresholdView) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.drills_threshold), style = MaterialTheme.typography.labelLarge)
            Text(thresholdText(threshold), style = MaterialTheme.typography.headlineMedium)
            when {
                threshold.value == null -> Text(
                    stringResource(R.string.drills_threshold_none_why, threshold.countedReversals),
                    style = MaterialTheme.typography.bodyMedium,
                )
                threshold.bound != Bound.NONE -> Text(
                    stringResource(
                        if (threshold.censoredAtHardEnd) {
                            R.string.drills_threshold_censored_hard
                        } else {
                            R.string.drills_threshold_censored_easy
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(
                stringResource(R.string.drills_threshold_meaning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Los ensayos repetidos, cada uno por lo que fue (P3): los que la pantalla no presentó el tiempo pedido y
 * los que se detuvieron a mitad, que no dicen nada de ella.
 */
@Composable
private fun Repeated(state: DrillRunUiState.Summary) {
    val style = MaterialTheme.typography.bodyMedium
    if (state.flaggedByTiming == 0 && state.flaggedByPause == 0) {
        Text(stringResource(R.string.drills_flagged_none), style = style)
    }
    if (state.flaggedByTiming > 0) {
        Text(
            pluralStringResource(R.plurals.drills_flagged, state.flaggedByTiming, state.flaggedByTiming),
            style = style,
        )
    }
    if (state.flaggedByPause > 0) {
        Text(
            pluralStringResource(R.plurals.drills_flagged_paused, state.flaggedByPause, state.flaggedByPause),
            style = style,
        )
    }
}

@Composable
private fun Warning(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/**
 * Los umbrales comparables, del más antiguo al de ahora: los puntos, a la escala de [seriesHeights], y los
 * números debajo. Con menos de [MIN_TREND_POINTS] umbrales de este nivel no se dibuja tendencia y se
 * dice cuántos hacen falta y cuántos hay (docs/07 §8.3). Un límite censurado va
 * hueco: no es un número como los demás.
 */
@Composable
private fun Series(series: List<ThresholdView>) {
    if (series.isEmpty()) return
    Text(stringResource(R.string.drills_series_title), style = MaterialTheme.typography.titleSmall)
    val shown = series.takeLast(MAX_POINTS)
    val labels = shown.map { thresholdText(it) }
    val heights = seriesHeights(shown)
    val color = MaterialTheme.colorScheme.primary
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(SERIES_HEIGHT_DP.dp)
            .clearAndSetSemantics {},
    ) {
        val radius = POINT_RADIUS_DP.dp.toPx()
        val stepX = if (shown.size > 1) (size.width - 2 * radius) / (shown.size - 1) else 0f
        shown.forEachIndexed { i, point ->
            val height = heights[i] ?: return@forEachIndexed
            val x = radius + i * stepX + if (shown.size == 1) size.width / 2 - radius else 0f
            val y = size.height - radius - height * (size.height - 2 * radius)
            if (point.bound == Bound.NONE) {
                drawCircle(color, radius, Offset(x, y))
            } else {
                drawCircle(color, radius, Offset(x, y), style = Stroke(width = radius / 2))
            }
        }
    }
    Text(labels.joinToString("  ·  "), style = MaterialTheme.typography.bodySmall)
    if (series.size < MIN_TREND_POINTS) {
        // Lo que cuenta son los umbrales **de este nivel** que midieron lo pedido, no las pasadas: una
        // pasada parada, de otro nivel o sin umbral nunca entra, y decir «hacen falta 5 pasadas» con seis
        // hechas era falso. La misma frase que las estadísticas (revisión de honestidad de la fase 6).
        Text(
            stringResource(R.string.drills_series_few, MIN_TREND_POINTS, series.size),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * La altura de cada punto de la serie, de 0 (abajo) a 1 (arriba); null si no tiene valor. **En proporción a
 * su valor desde cero**, no estirada entre el menor y el mayor: sin eje ni escala a la vista, 84 ms y 83 ms
 * se dibujaban uno arriba del todo y otro abajo del todo, y un milisegundo parecía un salto. Y **lo mejor,
 * siempre arriba**: en las exposiciones y el ritmo mejorar es bajar, y se dibujan al revés, con 0 ms arriba.
 */
internal fun seriesHeights(series: List<ThresholdView>): List<Float?> {
    val top = series.maxOfOrNull { it.value ?: 0.0 }?.takeIf { it > 0.0 } ?: return series.map { null }
    return series.map { point ->
        point.value?.let { value ->
            val fraction = (value / top).toFloat().coerceIn(0f, 1f)
            if (point.kind.lowerIsBetter) 1f - fraction else fraction
        }
    }
}

/**
 * Lo que se dice del nivel. La parada nombra «los ensayos que mueven la escalera» solo si esa cifra está
 * en la pantalla ([staircaseShown]); en los demás ejercicios es la única que hay y se habla de la pasada.
 */
@Composable
private fun levelText(
    level: LevelNews,
    staircaseShown: Boolean,
): String = when (level) {
    is LevelNews.Up -> stringResource(R.string.drills_level_up, level.levelName)
    is LevelNews.Stay -> stringResource(R.string.drills_level_stay, level.levelName, thresholdText(level.cut))
    LevelNews.Stalled -> stringResource(
        if (staircaseShown) R.string.drills_level_stalled_staircase else R.string.drills_level_stalled,
    )
    LevelNews.Last -> stringResource(R.string.drills_level_last)
}

private fun percent(
    part: Int,
    whole: Int,
): Int = if (whole == 0) 0 else (part * PERCENT.toDouble() / whole).roundToInt()

/** docs/07 §8.3: sin tendencia con menos de 5 puntos. */
private const val MIN_TREND_POINTS = 5
private const val MAX_POINTS = 10
private const val SERIES_HEIGHT_DP = 72
private const val POINT_RADIUS_DP = 5
private const val PERCENT = 100
