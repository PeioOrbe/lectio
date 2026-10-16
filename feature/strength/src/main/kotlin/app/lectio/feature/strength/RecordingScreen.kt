package app.lectio.feature.strength

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import kotlinx.coroutines.launch

/**
 * La pantalla de grabación, sin estado (fase 12, G750; maqueta «Grabando sin PC»), **en oscuro** con el tema del
 * lector: se mira desde el rack, a un par de metros, y una pantalla clara deslumbra y gasta más.
 *
 * Arriba, que se graba y cómo va el enlace con el PC; en medio, el tiempo grabado en grande; abajo, «Mantén pulsado
 * para parar». **Sin recuento en vivo** —en esta capa el PC solo guarda la grabación— y la pantalla lo dice con la
 * frase del contrato, en vez de dejar un hueco donde la maqueta ponía el recuento.
 *
 * Parar pide **mantener pulsado** [HOLD_TO_STOP_MILLIS] 🟦: un toque suelto no para una sesión de 45 minutos. El botón
 * se llena mientras se mantiene, y soltar antes lo vacía. Con TalkBack, la acción de mantener pulsado del lector de
 * pantalla lo para igual (`onLongClick` en la semántica).
 */
@Composable
fun RecordingScreen(
    state: RecordingUiState,
    onIntent: (RecordingIntent) -> Unit,
) {
    LectioReaderTheme {
        Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                // Repartido a lo alto cuando cabe y con desplazamiento cuando no, que con la letra grande puede pasar.
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = maxHeight)
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Header(state)
                    Middle(state)
                    Bottom(state, onIntent)
                }
            }
        }
    }
}

/** «Grabando» con su punto, o «Parando», y cómo va el enlace. */
@Composable
private fun Header(state: RecordingUiState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!state.stopping) {
                Box(
                    Modifier
                        .size(RECORDING_DOT_DP.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                )
                Spacer(Modifier.width(12.dp))
            }
            Text(
                stringResource(if (state.stopping) R.string.strength_stopping else R.string.strength_recording),
                style = MaterialTheme.typography.titleLarge,
            )
        }
        Text(
            stringResource(linkText(state.link)),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = SECONDARY_ALPHA),
        )
    }
}

/** El tiempo grabado, tan grande como quepa a lo ancho, y lo que esta capa no hace en vivo. */
@Composable
private fun Middle(state: RecordingUiState) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val clockColor = MaterialTheme.colorScheme.onBackground
        BasicText(
            text = elapsedClock(state.elapsedMicros),
            style = MaterialTheme.typography.displayLarge.copy(
                fontFeatureSettings = "tnum",
                textAlign = TextAlign.Center,
            ),
            color = { clockColor },
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(minFontSize = CLOCK_MIN_SP.sp, maxFontSize = CLOCK_MAX_SP.sp),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.strength_no_live_count),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (state.liveGapCount > 0) {
            Text(
                pluralStringResource(R.plurals.strength_link_gaps, state.liveGapCount, state.liveGapCount),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onBackground.copy(alpha = SECONDARY_ALPHA),
            )
        }
        state.failure?.let {
            Text(
                stringResource(failureText(it)),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** Lo que dice atrás, si se tocó, y el botón de parar. */
@Composable
private fun Bottom(
    state: RecordingUiState,
    onIntent: (RecordingIntent) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.backHint && !state.stopping) {
            Text(
                stringResource(R.string.strength_back_hint),
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
        }
        HoldToStopButton(enabled = !state.stopping, onStop = { onIntent(RecordingIntent.Stop) })
    }
}

/**
 * «Mantén pulsado para parar»: se llena en [HOLD_TO_STOP_MILLIS] y, lleno, para. La espera corre en el reloj de
 * fotogramas de Compose (`Animatable`), no en un temporizador propio. Soltar antes lo vacía y no hace nada.
 */
@Composable
private fun HoldToStopButton(
    enabled: Boolean,
    onStop: () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val stop by rememberUpdatedState(onStop)
    val label = stringResource(R.string.strength_hold_to_stop)
    val action = stringResource(R.string.strength_stop_action)
    val outline = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) OUTLINE_ALPHA else DISABLED_ALPHA)
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = FILL_ALPHA)
    val shape = RoundedCornerShape(percent = 50)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = HOLD_HEIGHT_DP.dp)
            .clip(shape)
            .drawBehind { drawRect(fill, size = size.copy(width = size.width * progress.value)) }
            .border(2.dp, outline, shape)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                if (enabled) {
                    onLongClick(label = action) {
                        stop()
                        true
                    }
                } else {
                    disabled()
                }
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        val holding = scope.launch {
                            progress.animateTo(1f, tween(HOLD_TO_STOP_MILLIS, easing = LinearEasing))
                            stop()
                        }
                        tryAwaitRelease()
                        if (holding.isActive) {
                            holding.cancel()
                            scope.launch { progress.animateTo(0f, tween(RELEASE_MILLIS)) }
                        }
                    },
                )
            }
            .padding(horizontal = 24.dp, vertical = 12.dp),
    ) {
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
    }
}

private fun linkText(link: LiveLinkState): Int = when (link) {
    LiveLinkState.OFFLINE -> R.string.strength_link_offline
    LiveLinkState.SENDING -> R.string.strength_link_sending
    LiveLinkState.DROPPING -> R.string.strength_link_dropping
    LiveLinkState.PC_STORAGE_FULL -> R.string.strength_link_storage_full
}

private fun failureText(failure: CaptureFailure): Int = when (failure) {
    CaptureFailure.Camera -> R.string.strength_failure_camera
    CaptureFailure.Storage -> R.string.strength_failure_storage
}

/** Lo que hay que mantener pulsado para parar 🟦 (contrato §6.1): un segundo. */
internal const val HOLD_TO_STOP_MILLIS = 1_000

/** Lo que tarda en vaciarse al soltar antes de tiempo: lo bastante para que se vea que no paró. */
private const val RELEASE_MILLIS = 150

private const val HOLD_HEIGHT_DP = 72
private const val RECORDING_DOT_DP = 16

/** El reloj, tan grande como quepa a lo ancho entre estos dos tamaños. */
private const val CLOCK_MIN_SP = 48
private const val CLOCK_MAX_SP = 200

private const val SECONDARY_ALPHA = 0.8f
private const val OUTLINE_ALPHA = 0.6f
private const val DISABLED_ALPHA = 0.3f
private const val FILL_ALPHA = 0.35f
