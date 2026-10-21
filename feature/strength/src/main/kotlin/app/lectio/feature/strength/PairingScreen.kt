package app.lectio.feature.strength

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.StrengthDefinitions

/**
 * «El PC», sin estado (fase 12, G807; contrato de la capa B §4.5 y §6.1): la dirección —con el puerto; si falta,
 * [StrengthDefinitions.PC_PORT]—, el token, «Probar conexión» con su resultado, «Guardar», y dos líneas sobre dónde se
 * ven la IP y el token en el PC.
 *
 * **El token, oculto de fábrica y con «Mostrar»** (capa D): abrir «El PC» rellena el guardado, y en claro quedaría a
 * la vista de cualquiera que mire la tableta; pero se copia a mano de la consola del PC —32 caracteres sin sentido—,
 * y escribirlo a ciegas multiplica los errores, así que se enseña con un toque. Lo que no hace la app es sacarlo de
 * la tableta: no va a ningún registro ni a ningún mensaje (`PcPairing.toString`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairingScreen(
    state: PairingUiState,
    onIntent: (PairingIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.strength_pairing_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(PairingIntent.Back) }) {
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(R.string.strength_pairing_intro), style = MaterialTheme.typography.bodyMedium)
            Fields(state, onIntent)
            Actions(state, onIntent)
            state.result?.let { result ->
                Text(
                    stringResource(resultText(result)),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (result in ANSWERED_BY_LECTIO) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                )
            }
            HorizontalDivider()
            Text(stringResource(R.string.strength_pairing_where_title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.strength_pairing_where_ip), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.strength_pairing_where_token), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Fields(
    state: PairingUiState,
    onIntent: (PairingIntent) -> Unit,
) {
    OutlinedTextField(
        value = state.address,
        onValueChange = { onIntent(PairingIntent.ChangeAddress(it)) },
        label = { Text(stringResource(R.string.strength_pairing_address)) },
        supportingText = {
            Text(stringResource(R.string.strength_pairing_address_hint, StrengthDefinitions.PC_PORT))
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Uri,
            imeAction = ImeAction.Next,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.token,
        onValueChange = { onIntent(PairingIntent.ChangeToken(it)) },
        label = { Text(stringResource(R.string.strength_pairing_token)) },
        singleLine = true,
        visualTransformation = if (state.tokenVisible) VisualTransformation.None else PasswordVisualTransformation(),
        trailingIcon = {
            val toggle = if (state.tokenVisible) {
                R.string.strength_pairing_token_hide
            } else {
                R.string.strength_pairing_token_show
            }
            TextButton(onClick = { onIntent(PairingIntent.ToggleTokenVisible) }) {
                Text(stringResource(toggle))
            }
        },
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = if (state.tokenVisible) KeyboardType.Ascii else KeyboardType.Password,
            imeAction = ImeAction.Done,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Actions(
    state: PairingUiState,
    onIntent: (PairingIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { onIntent(PairingIntent.Test) },
            enabled = !state.testing && !state.saving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(
                stringResource(
                    if (state.testing) R.string.strength_pairing_testing else R.string.strength_pairing_test,
                ),
            )
        }
        Button(
            onClick = { onIntent(PairingIntent.Save) },
            enabled = !state.saving,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.strength_pairing_save))
        }
    }
}

/**
 * El texto de cada resultado: empieza por la frase de §4.5 y dice qué mirar. El del modo de prueba dice que responde y
 * lo que no se hace con él (L4-2); el de la red que el PC no admite, que se arregla en el PC (L4-3).
 */
private fun resultText(result: PairingResult): Int = when (result) {
    PairingResult.RESPONDS -> R.string.strength_test_responds
    PairingResult.RESPONDS_WITHOUT_TOKEN -> R.string.strength_test_responds_without_token
    PairingResult.REPLAY -> R.string.strength_test_replay
    PairingResult.REPLAY_WITHOUT_TOKEN -> R.string.strength_test_replay_without_token
    PairingResult.WRONG_TOKEN -> R.string.strength_test_wrong_token
    PairingResult.NOT_LECTIO -> R.string.strength_test_not_lectio
    PairingResult.OTHER_PROTOCOL -> R.string.strength_test_other_protocol
    PairingResult.UNREACHABLE -> R.string.strength_test_unreachable
    PairingResult.NOT_LOCAL -> R.string.strength_test_not_local
    PairingResult.NETWORK_REJECTED -> R.string.strength_test_network_rejected
    PairingResult.INVALID_ADDRESS -> R.string.strength_test_invalid_address
    PairingResult.MISSING_TOKEN -> R.string.strength_test_missing_token
    PairingResult.SAVE_FAILED -> R.string.strength_test_save_failed
}

/**
 * Los resultados en que contestó el servicio de Lectio y se puede usar: se dicen con el color del texto, y los demás
 * con el del error. El modo de prueba también, que responde: lo que no se hace con él lo dice su frase.
 */
private val ANSWERED_BY_LECTIO = setOf(
    PairingResult.RESPONDS,
    PairingResult.RESPONDS_WITHOUT_TOKEN,
    PairingResult.REPLAY,
    PairingResult.REPLAY_WITHOUT_TOKEN,
)
