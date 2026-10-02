package app.lectio.feature.drills.run

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.lectio.core.ui.text.drillTypeLabel
import app.lectio.feature.drills.DrillDensity
import app.lectio.feature.drills.R
import app.lectio.feature.drills.TOUCH_TARGET_DP

/**
 * Una pasada de un ejercicio, sin estado (docs/07 §4–§5). Fuera de la pasada —la introducción, el resumen,
 * una pasada abandonada— es una pantalla de la app, con su tema y la letra del sistema. Dentro —la palabra
 * objetivo, el ensayo y la respuesta— es el tema oscuro del lector y una letra que no escala (docs/07
 * §10): se presenta y se mide.
 *
 * [compiled] es el ensayo en curso medido y colocado; la ruta lo prepara fuera del fotograma, y mientras no
 * está no se presenta nada.
 *
 * Con [screenReaderActive] —un lector de pantalla que explora al tacto— la introducción lo dice antes de
 * «Empezar»: los estímulos duran una fracción de segundo y no los puede decir (docs/07 §10).
 */
@Composable
fun DrillRunScreen(
    state: DrillRunUiState,
    compiled: CompiledTrial?,
    screenReaderActive: Boolean = false,
    onIntent: (DrillRunIntent) -> Unit,
) {
    when (state) {
        is DrillRunUiState.InPass -> LectioReaderTheme {
            DrillDensity { PassContent(state, compiled, onIntent) }
        }
        DrillRunUiState.Loading -> Surface(Modifier.fillMaxSize()) {}
        DrillRunUiState.Saving -> Message(R.string.drills_saving, polite = true)
        is DrillRunUiState.Failed -> Failed(state, onIntent)
        is DrillRunUiState.Abandoned -> Abandoned(onIntent)
        is DrillRunUiState.Intro -> Framed(drillTypeLabel(state.type), onIntent) {
            IntroContent(state, onIntent, screenReaderActive)
        }
        is DrillRunUiState.Summary -> Framed(drillTypeLabel(state.type), onIntent) {
            SummaryContent(state, onIntent)
        }
    }
}

/** La pantalla de la app, con su barra, «Atrás» y un contenido que rueda. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Framed(
    title: Int,
    onIntent: (DrillRunIntent) -> Unit,
    content: @Composable () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    TextButton(onClick = { onIntent(DrillRunIntent.ConfirmExit) }) {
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
private fun PassContent(
    state: DrillRunUiState.InPass,
    compiled: CompiledTrial?,
    onIntent: (DrillRunIntent) -> Unit,
) {
    val colors = LocalReaderColors.current
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
        PassPhase(state, compiled, colors, onIntent)
        if (state.confirmingExit) ExitDialog(onIntent)
    }
}

@Composable
private fun PassPhase(
    state: DrillRunUiState.InPass,
    compiled: CompiledTrial?,
    colors: ReaderColors,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        when (state) {
            is DrillRunUiState.Target -> TargetContent(state, onIntent)
            is DrillRunUiState.Presenting -> {
                val ready = compiled?.takeIf { it.trial === state.trial }
                if (ready != null) {
                    TrialSurface(
                        run = state.run,
                        compiled = ready,
                        colors = colors,
                        presenting = !state.confirmingExit && !state.held,
                        onEnded = { onIntent(DrillRunIntent.TrialEnded(state.trial.index)) },
                        frozenItem = state.frozenItem,
                    )
                }
            }
            is DrillRunUiState.Responding -> Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TrialCounter(state.trialNumber)
                val rows = compiled?.takeIf { it.trial === state.trial }?.rowSizes.orEmpty()
                AnswerPanel(state, rows, onIntent)
            }
        }
    }
}

@Composable
private fun TrialCounter(number: Int) {
    Text(
        stringResource(R.string.drills_trial, number),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )
}

/** La palabra que hay que buscar, antes del ensayo y sin tiempo: el ensayo empieza con «Listo». */
@Composable
private fun TargetContent(
    state: DrillRunUiState.Target,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TrialCounter(state.trialNumber)
        Text(stringResource(R.string.drills_target_prompt), style = MaterialTheme.typography.titleMedium)
        Text(state.target, style = DrillStimulusStyle, color = LocalReaderColors.current.onBackground)
        Button(
            onClick = { onIntent(DrillRunIntent.TargetSeen) },
            modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_target_ready))
        }
    }
}

@Composable
private fun ExitDialog(onIntent: (DrillRunIntent) -> Unit) {
    AlertDialog(
        onDismissRequest = { onIntent(DrillRunIntent.CancelExit) },
        title = { Text(stringResource(R.string.drills_exit_title)) },
        text = { Text(stringResource(R.string.drills_exit_body)) },
        confirmButton = {
            TextButton(onClick = { onIntent(DrillRunIntent.ConfirmExit) }) {
                Text(stringResource(R.string.drills_exit_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(DrillRunIntent.CancelExit) }) {
                Text(stringResource(R.string.drills_exit_cancel))
            }
        },
    )
}

@Composable
private fun Message(
    text: Int,
    polite: Boolean = false,
) {
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                stringResource(text),
                style = MaterialTheme.typography.bodyLarge,
                modifier = if (polite) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
        }
    }
}

@Composable
private fun Failed(
    state: DrillRunUiState.Failed,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Surface(Modifier.fillMaxSize()) { FailedContent(state, onIntent) }
}

@Composable
private fun FailedContent(
    state: DrillRunUiState.Failed,
    onIntent: (DrillRunIntent) -> Unit,
) {
    Column(
        Modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(
                if (state.reason == FailureReason.SAVE) R.string.drills_save_failed else R.string.drills_load_failed,
            ),
            style = MaterialTheme.typography.bodyLarge,
        )
        Button(
            onClick = { onIntent(DrillRunIntent.Retry) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_retry))
        }
        if (state.reason == FailureReason.LOAD) {
            OutlinedButton(
                onClick = { onIntent(DrillRunIntent.ConfirmExit) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.drills_exit))
            }
        }
    }
}

@Composable
private fun Abandoned(onIntent: (DrillRunIntent) -> Unit) {
    Surface(Modifier.fillMaxSize()) { AbandonedContent(onIntent) }
}

@Composable
private fun AbandonedContent(onIntent: (DrillRunIntent) -> Unit) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.drills_abandoned_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.drills_abandoned_body), style = MaterialTheme.typography.bodyLarge)
        Button(
            onClick = { onIntent(DrillRunIntent.Again) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_again))
        }
        OutlinedButton(
            onClick = { onIntent(DrillRunIntent.ConfirmExit) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.drills_exit))
        }
    }
}
