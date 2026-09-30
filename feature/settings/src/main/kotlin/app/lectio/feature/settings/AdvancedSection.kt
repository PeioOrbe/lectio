package app.lectio.feature.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.RemoteModelDefaults
import app.lectio.domain.RemoteModelAccess
import app.lectio.qgen.api.ConnectionProbe

/**
 * «Avanzado / experimental» (docs/07 §9, sección 8; fase 9): el modelo que corre en el PC del lector con
 * Ollama y escribe las preguntas del libro (docs/10 §145–§148).
 *
 * En este orden: qué hace y qué **no** es —no es una medida y no mueve nada del entrenamiento—, el
 * interruptor con lo que se envía, los dos campos con «Guardar», el estado del envío con lo guardado,
 * y «Probar conexión» con su resultado.
 *
 * **Lo que dice cada línea es lo que pasa, ni más ni menos** (docs/00 P1):
 *  - la descripción del interruptor dice también que de un libro que se sigue leyendo se envían los trozos
 *    que ya estaban leídos (el relleno de la cola), porque callarlo haría creer que solo sale lo que se lea
 *    a partir de ahora;
 *  - el estado habla de los ajustes **guardados** y no de los campos: encendida y sin confirmar, sin una
 *    dirección que se entienda o con una `http` fuera de la red local, **no se envía nada**, y se dice;
 *  - «no responde» lleva la pista de `OLLAMA_HOST=0.0.0.0`: Ollama escucha de fábrica solo en el propio
 *    PC, y sin la pista el primer intento desde el móvil falla sin explicación.
 *
 * Ningún ajuste de aquí lleva el aviso de comparabilidad, y no por descuido: no van a
 * `SessionConfigSnapshot` (regla 6), porque no cambian cómo se presenta ninguna sesión, solo quién
 * escribe las preguntas del libro.
 */
@Composable
internal fun AdvancedSection(
    state: AdvancedUiState,
    onIntent: (SettingsIntent) -> Unit,
) {
    Text(
        stringResource(R.string.settings_remote_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    SwitchRow(REMOTE_ENABLED, state.enabled) { v -> onIntent(SettingsIntent.SetRemoteEnabled(v)) }
    AddressField(state, onIntent)
    ModelField(state.modelDraft, onIntent)
    OutlinedButton(
        onClick = { onIntent(SettingsIntent.SaveRemote) },
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.settings_remote_save)) }
    AccessNote(state, onIntent)
    Text(
        stringResource(R.string.settings_remote_probe_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
    OutlinedButton(
        onClick = { onIntent(SettingsIntent.ProbeRemote) },
        enabled = state.probe != ProbeUiState.Running,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.settings_remote_probe)) }
    ProbeNote(state.probe, state.urlDraft)
}

/**
 * El aviso de docs/10 §147b: nombra el servidor (`host:puerto`) y dice qué se le envía, **relleno
 * incluido**. Se pide al encender y cada vez que cambia la dirección; «No enviar», o tocar fuera, no
 * escribe nada.
 *
 * Con `http` dice además que el texto viaja sin cifrar por la red local: es cierto, y es una de las cosas
 * que se consienten.
 *
 * El texto rueda: con la letra al 200 % el aviso no cabe en la ventana de un diálogo, y cortarlo sería
 * pedir que se confirme algo que no se ha podido leer entero.
 */
@Composable
internal fun RemoteHostDialog(
    confirmation: RemoteConfirmation,
    onIntent: (SettingsIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(SettingsIntent.DismissRemoteDialog) },
        title = { Text(stringResource(R.string.settings_remote_dialog_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(R.string.settings_remote_dialog_body, confirmation.host))
                if (confirmation.cleartext) Text(stringResource(R.string.settings_remote_dialog_cleartext))
            }
        },
        confirmButton = {
            TextButton(onClick = { onIntent(SettingsIntent.ConfirmRemoteHost) }) {
                Text(stringResource(R.string.settings_remote_dialog_confirm, confirmation.host))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(SettingsIntent.DismissRemoteDialog) }) {
                Text(stringResource(R.string.settings_remote_dialog_cancel))
            }
        },
    )
}

/**
 * La dirección, con su explicación encima y, debajo, por qué no sirvió la última vez que se intentó
 * encender o guardar ([AdvancedUiState.addressProblem]). La tecla de terminar guarda, como «Guardar».
 */
@Composable
private fun AddressField(
    state: AdvancedUiState,
    onIntent: (SettingsIntent) -> Unit,
) {
    FieldDescription(stringResource(R.string.settings_remote_server_desc))
    val problem = state.addressProblem
    OutlinedTextField(
        value = state.urlDraft,
        onValueChange = { onIntent(SettingsIntent.EditRemoteUrl(it)) },
        label = { Text(stringResource(R.string.settings_remote_server)) },
        singleLine = true,
        isError = problem != null,
        supportingText = if (problem != null) {
            { Text(stringResource(problemText(problem))) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onIntent(SettingsIntent.SaveRemote) }),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(REMOTE_URL_FIELD_TAG),
    )
}

/** El modelo, con el de fábrica en su explicación: sale de `RemoteModelDefaults`, no de la cadena. */
@Composable
private fun ModelField(
    draft: String,
    onIntent: (SettingsIntent) -> Unit,
) {
    FieldDescription(stringResource(R.string.settings_remote_model_desc, RemoteModelDefaults.MODEL))
    OutlinedTextField(
        value = draft,
        onValueChange = { onIntent(SettingsIntent.EditRemoteModel(it)) },
        label = { Text(stringResource(R.string.settings_remote_model)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { onIntent(SettingsIntent.SaveRemote) }),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(REMOTE_MODEL_FIELD_TAG),
    )
}

@Composable
private fun FieldDescription(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/**
 * Lo que los ajustes **guardados** hacen con el envío ([RemoteModelAccess]). Apagada no se dice nada: el
 * interruptor ya lo dice. Encendida se dice siempre, y en los tres estados que no envían se dice **que no
 * se envía nada**, que es lo que el lector necesita saber: el interruptor encendido solo no lo cuenta.
 *
 * Sin confirmar se ofrece «Confirmar», que vuelve a abrir el aviso para la dirección guardada: lo que se
 * consiente es lo que el aviso dice, no una línea de estado.
 */
@Composable
private fun AccessNote(
    state: AdvancedUiState,
    onIntent: (SettingsIntent) -> Unit,
) {
    val host = state.savedHost.orEmpty()
    val error = MaterialTheme.colorScheme.error
    when (state.access) {
        RemoteModelAccess.OFF -> Unit
        RemoteModelAccess.NO_SERVER -> StatusLine(stringResource(R.string.settings_remote_no_server), error)
        RemoteModelAccess.CLEARTEXT_REFUSED ->
            StatusLine(stringResource(R.string.settings_remote_cleartext_refused), error)
        RemoteModelAccess.NOT_CONFIRMED -> {
            StatusLine(stringResource(R.string.settings_remote_not_confirmed, host), error)
            OutlinedButton(
                onClick = { onIntent(SettingsIntent.ReviewRemoteHost) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.settings_remote_confirm)) }
        }
        RemoteModelAccess.READY -> StatusLine(
            stringResource(R.string.settings_remote_ready, host),
            MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusLine(
    text: String,
    color: Color,
) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color, modifier = Modifier.padding(top = 8.dp))
}

/**
 * Lo que dijo «Probar conexión», como región activa cortés (docs/07 §10): llega sin que nadie toque nada, y
 * una prueba que tarda unos segundos no dice nada a quien no ve la pantalla.
 *
 * Cada resultado con su frase, porque cada uno se arregla en un sitio distinto: en el PC (`ollama pull`, o
 * que Ollama escuche en la red), en la dirección o en otro servidor. [urlDraft] distingue «no hay nada
 * escrito» de «lo escrito no se entiende», que el resultado no distingue.
 */
@Composable
private fun ProbeNote(
    probe: ProbeUiState,
    urlDraft: String,
) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        when (probe) {
            ProbeUiState.Idle -> Unit
            ProbeUiState.Running -> Text(
                stringResource(R.string.settings_remote_probe_running),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
            is ProbeUiState.Done -> ProbeResult(probe.result, urlDraft)
        }
    }
}

/** Un resultado de [ConnectionProbe], con su detalle cuando el servidor o el sistema dijeron algo. */
@Composable
private fun ProbeResult(
    result: ConnectionProbe,
    urlDraft: String,
) {
    val error = MaterialTheme.colorScheme.error
    when (result) {
        is ConnectionProbe.Ready -> StatusLine(
            stringResource(R.string.settings_remote_probe_ready, result.serverVersion, result.model),
            MaterialTheme.colorScheme.primary,
        )
        is ConnectionProbe.ModelMissing -> {
            StatusLine(stringResource(R.string.settings_remote_probe_model_missing, result.model), error)
            if (result.available.isNotEmpty()) {
                Detail(stringResource(R.string.settings_remote_probe_available, result.available.joinToString(", ")))
            }
        }
        is ConnectionProbe.Unreachable -> {
            StatusLine(stringResource(R.string.settings_remote_probe_unreachable), error)
            if (result.reason.isNotBlank()) Detail(stringResource(R.string.settings_remote_probe_detail, result.reason))
        }
        is ConnectionProbe.NotAllowed -> StatusLine(stringResource(problemText(AddressProblem.CLEARTEXT)), error)
        ConnectionProbe.InvalidAddress -> StatusLine(
            stringResource(problemText(if (urlDraft.isBlank()) AddressProblem.EMPTY else AddressProblem.MALFORMED)),
            error,
        )
        is ConnectionProbe.NotOllama -> {
            StatusLine(stringResource(R.string.settings_remote_probe_not_ollama), error)
            if (result.detail.isNotBlank()) Detail(stringResource(R.string.settings_remote_probe_detail, result.detail))
        }
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun problemText(problem: AddressProblem): Int = when (problem) {
    AddressProblem.EMPTY -> R.string.settings_remote_server_empty
    AddressProblem.MALFORMED -> R.string.settings_remote_server_invalid
    AddressProblem.CLEARTEXT -> R.string.settings_remote_server_cleartext
}

/** Para encontrar los dos campos en los tests sin depender de su etiqueta, que también está en otros nodos. */
internal const val REMOTE_URL_FIELD_TAG = "settings_remote_url"
internal const val REMOTE_MODEL_FIELD_TAG = "settings_remote_model"

// --- el modelo del PC (fase 9): no va al snapshot, así que no lleva aviso de comparabilidad ---
private val REMOTE_ENABLED = Setting(R.string.settings_remote_enabled, R.string.settings_remote_enabled_desc)

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun AdvancedSectionPreview() {
    LectioTheme(dynamicColor = false) {
        Column(Modifier.padding(16.dp)) {
            AdvancedSection(
                AdvancedUiState(
                    urlDraft = "http://192.168.1.20:11434",
                    modelDraft = RemoteModelDefaults.MODEL,
                    access = RemoteModelAccess.NOT_CONFIRMED,
                    savedHost = "192.168.1.20:11434",
                    probe = ProbeUiState.Done(ConnectionProbe.Unreachable("connect timed out")),
                ),
                onIntent = {},
            )
        }
    }
}
