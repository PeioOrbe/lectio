package app.lectio.feature.drills.warmup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LocalReaderColors
import app.lectio.core.designsystem.theme.ReaderColors
import app.lectio.core.i18n.R as I18nR
import app.lectio.engine.drills.warmup.WarmupCue
import app.lectio.engine.drills.warmup.WarmupPart
import app.lectio.engine.drills.warmup.WarmupScript
import app.lectio.feature.drills.R
import app.lectio.feature.drills.TOUCH_TARGET_DP

/**
 * El calentamiento visual, sin estado (docs/07 §7.1 bloque 1, docs/10 §121d). Antes, lo que es —higiene
 * visual, que no mide nada ni promete nada— con «Empezar» y «Saltar»; en marcha, el punto que se mueve, las
 * consignas de foco y parpadeo y «Saltar»; al terminar, dicho.
 */
@Composable
fun WarmupScreen(
    state: WarmupUiState,
    onIntent: (WarmupIntent) -> Unit,
) {
    when (state) {
        is WarmupUiState.Running -> LectioReaderTheme { RunningContent(state, onIntent) }
        is WarmupUiState.Ready -> Framed(onIntent) { ReadyContent(state, onIntent) }
        is WarmupUiState.Finished -> Framed(onIntent) {
            Text(stringResource(R.string.drills_warmup_done), style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = { onIntent(WarmupIntent.Done) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.drills_done))
            }
        }
        is WarmupUiState.SaveFailed -> Framed(onIntent) {
            Text(stringResource(R.string.drills_warmup_save_failed), style = MaterialTheme.typography.bodyLarge)
            Button(
                onClick = { onIntent(WarmupIntent.Retry) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.drills_retry))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Framed(
    onIntent: (WarmupIntent) -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.drills_warmup_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(WarmupIntent.Done) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun ReadyContent(
    state: WarmupUiState.Ready,
    onIntent: (WarmupIntent) -> Unit,
) {
    // Sin etiqueta 🟦: el calentamiento **no mide nada**, así que no hay dato del lector que vaya a
    // comprobar ninguna hipótesis, y decir las dos cosas juntas era una contradicción. Se describe lo
    // que se hace y se dice que no se promete nada, como la tarjeta de la lista (docs/04 §8.2).
    Text(
        stringResource(R.string.drills_warmup_what),
        style = MaterialTheme.typography.bodyLarge,
    )
    Text(
        pluralStringResource(R.plurals.drills_warmup_duration, state.minutes, state.minutes),
        style = MaterialTheme.typography.bodyMedium,
    )
    Button(
        onClick = { onIntent(WarmupIntent.Start) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.drills_start))
    }
    if (state.inSession) {
        OutlinedButton(
            onClick = { onIntent(WarmupIntent.Skip) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_warmup_skip))
        }
    }
}

/**
 * El guion en marcha, fotograma a fotograma con `withFrameNanos` (sin `tween`, sin `animate*`, sin
 * esperas): el tiempo transcurrido va en un estado que solo lee el lienzo, así que el punto se redibuja en
 * cada fotograma sin recomponer, y la consigna, que cambia cada pocos segundos, se escribe solo cuando
 * cambia. En pausa no avanza; al volver sigue donde estaba.
 */
@Composable
private fun RunningContent(
    state: WarmupUiState.Running,
    onIntent: (WarmupIntent) -> Unit,
) {
    val script = state.script
    val elapsed = remember(script) { mutableLongStateOf(state.frozenAtNanos ?: 0L) }
    var cue by remember(script) { mutableStateOf(script.cueAt(elapsed.longValue) ?: WarmupCue.FOLLOW_DOT) }
    LaunchedEffect(script, state.paused, state.frozenAtNanos) {
        if (state.paused || state.frozenAtNanos != null) return@LaunchedEffect
        val base = elapsed.longValue
        var origin = NOT_STARTED
        while (true) {
            val finished = withFrameNanos { frameTime ->
                if (origin == NOT_STARTED) origin = frameTime
                val now = base + (frameTime - origin)
                elapsed.longValue = now
                script.cueAt(now)?.let { if (it != cue) cue = it }
                script.isFinished(now)
            }
            if (finished) {
                // el transcurrido que midió este bucle, no los minutos del guion (el paso lo guarda)
                onIntent(WarmupIntent.Completed(elapsed.longValue))
                break
            }
        }
    }
    val colors = LocalReaderColors.current
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
        // la consigna arriba, el punto en medio —sin pisar la consigna ni el botón— y «Saltar» abajo
        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                stringResource(cueText(cue)),
                style = MaterialTheme.typography.titleLarge,
                color = colors.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(DOT_MARGIN_DP.dp),
            ) {
                drawWarmup(script, elapsed.longValue, colors)
            }
            OutlinedButton(
                onClick = { onIntent(WarmupIntent.Skip) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.drills_warmup_skip))
            }
        }
    }
}

/**
 * El guion en [now]: la barra de lo que lleva, el punto que se sigue y, al mirar cerca, un punto quieto en
 * el centro al que volver. En el parpadeo no hay nada que mirar.
 */
private fun DrawScope.drawWarmup(
    script: WarmupScript,
    now: Long,
    colors: ReaderColors,
) {
    val progress = (now.toFloat() / script.totalNanos).coerceIn(0f, 1f)
    val bottom = size.height + DOT_MARGIN_DP.dp.toPx() / 2
    drawLine(colors.guide, Offset(0f, bottom), Offset(size.width * progress, bottom), PROGRESS_DP.dp.toPx())
    val radius = DOT_RADIUS_DP.dp.toPx()
    when (script.partAt(now)) {
        WarmupPart.SMOOTH_PURSUIT -> drawCircle(
            colors.onBackground,
            radius,
            Offset((script.dotX(now) * size.width).toFloat(), (script.dotY(now) * size.height).toFloat()),
        )
        WarmupPart.FOCUS_SHIFT -> if (script.cueAt(now) == WarmupCue.LOOK_NEAR) {
            drawCircle(colors.onBackground, radius, center)
        }
        WarmupPart.BLINKING, null -> Unit
    }
}

/** La consigna de cada momento del guion. */
internal fun cueText(cue: WarmupCue): Int = when (cue) {
    WarmupCue.FOLLOW_DOT -> R.string.drills_warmup_cue_follow
    WarmupCue.LOOK_FAR -> R.string.drills_warmup_cue_far
    WarmupCue.LOOK_NEAR -> R.string.drills_warmup_cue_near
    WarmupCue.CLOSE_EYES -> R.string.drills_warmup_cue_close
    WarmupCue.OPEN_EYES -> R.string.drills_warmup_cue_open
}

/** El guion se dibuja dentro de este margen: el punto no toca los bordes ni la consigna. */
private const val DOT_MARGIN_DP = 24
private const val DOT_RADIUS_DP = 10
private const val PROGRESS_DP = 3
private const val NOT_STARTED = Long.MIN_VALUE
