package app.lectio.feature.comprehension

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.feature.comprehension.components.ScaleRow

/**
 * La pantalla de fatiga (docs/07 §7.3). Sin estado: recibe el [FatigueUiState] y devuelve
 * intenciones, así que se puede capturar sin inyección. [onExit] es salir sin guardar, ya
 * confirmado en el diálogo.
 */
@Composable
fun FatigueScreen(
    state: FatigueUiState,
    onIntent: (FatigueIntent) -> Unit,
    onExit: () -> Unit,
) {
    Scaffold { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = contentSideMargin(24.dp), vertical = 16.dp),
        ) {
            when (state) {
                FatigueUiState.Loading, FatigueUiState.Saved ->
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                is FatigueUiState.Form -> FormBody(state, onIntent, onExit)
                FatigueUiState.Failed -> FailedBody(onExit)
            }
        }
    }
}

@Composable
private fun FailedBody(onExit: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.fatigue_title), style = MaterialTheme.typography.headlineMedium)
        Text(stringResource(R.string.fatigue_load_failed), style = MaterialTheme.typography.bodyLarge)
        Box(Modifier.weight(1f))
        Button(onClick = onExit, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.fatigue_exit_confirm))
        }
    }
}

@Composable
private fun FormBody(
    form: FatigueUiState.Form,
    onIntent: (FatigueIntent) -> Unit,
    onExit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxSize()) {
        Text(stringResource(R.string.fatigue_title), style = MaterialTheme.typography.headlineMedium)
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                stringResource(R.string.fatigue_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            form.scales.forEach { scale ->
                ScaleRow(
                    label = stringResource(scale.labelRes()),
                    value = form.rated(scale),
                    onSelect = { onIntent(FatigueIntent.Rate(scale, it)) },
                )
            }
            OutlinedTextField(
                value = form.note,
                onValueChange = { onIntent(FatigueIntent.EditNote(it)) },
                label = { Text(stringResource(R.string.fatigue_note)) },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
            )
        }
        if (form.saveFailed) {
            Text(
                stringResource(R.string.fatigue_save_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        // Activo solo con todas las escalas tocadas: un registro a medias no es un registro.
        Button(
            onClick = { onIntent(FatigueIntent.Save) },
            enabled = form.canSave,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.fatigue_save))
        }
    }
    if (form.confirmingExit) ExitDialog(onIntent, onExit)
}

/**
 * Salir sin guardar, en una frase honesta y corta: la sesión ya está cerrada, y su ajuste lo hará
 * más tarde el barrido de pendientes, sin la fatiga. «Cerrada» y no «cerrada y medida»: a esta
 * pantalla también se llega con la comprensión sin medir, y decir lo contrario sería P1 al revés.
 */
@Composable
private fun ExitDialog(
    onIntent: (FatigueIntent) -> Unit,
    onExit: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(FatigueIntent.CancelExit) },
        title = { Text(stringResource(R.string.fatigue_exit_title)) },
        text = { Text(stringResource(R.string.fatigue_exit_body)) },
        confirmButton = {
            TextButton(onClick = onExit) { Text(stringResource(R.string.fatigue_exit_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(FatigueIntent.CancelExit) }) {
                Text(stringResource(R.string.fatigue_exit_cancel))
            }
        },
    )
}

/** El nombre de cada escala (docs/03 §2.6). */
private fun FatigueScale.labelRes(): Int = when (this) {
    FatigueScale.VISUAL -> R.string.fatigue_visual
    FatigueScale.MENTAL -> R.string.fatigue_mental
    FatigueScale.PERCEIVED_DIFFICULTY -> R.string.fatigue_difficulty
    FatigueScale.CONCENTRATION -> R.string.fatigue_concentration
    FatigueScale.SUBVOCALIZATION -> R.string.fatigue_subvocalization
}
