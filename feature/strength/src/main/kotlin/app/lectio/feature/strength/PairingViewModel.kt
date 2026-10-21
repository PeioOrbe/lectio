package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.strength.PairPc
import app.lectio.domain.strength.PairingSave
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * «El PC» (fase 12, G807; contrato de la capa B §4.5): lo que hay escrito, probarlo y guardarlo, con `PairPc`.
 *
 * - **Se rellena con lo guardado** al abrirse, si lo hay y no se ha empezado a escribir: la dirección en su forma única
 *   (`RemoteEndpoint.authority`, con el puerto) y el token.
 * - **Editar borra el resultado y corta la prueba en marcha**: lo que dijera ya no hablaría de lo que hay escrito.
 * - **Guardar no exige haber probado** (`PairPc`): el token se lee en la consola del PC y se puede emparejar con el PC
 *   apagado. Guardado, [saved] dice que hay que volver a Fuerza, que pregunta al PC y lo dice en su tarjeta.
 */
@HiltViewModel
class PairingViewModel @Inject constructor(private val pair: PairPc) : ViewModel() {
    private val mutableState = MutableStateFlow(PairingUiState())
    val uiState: StateFlow<PairingUiState> = mutableState.asStateFlow()

    private val mutableSaved = MutableStateFlow(false)

    /** Se guardó: la navegación vuelve a Fuerza ([onSavedHandled]). */
    val saved: StateFlow<Boolean> = mutableSaved.asStateFlow()

    private var edited = false
    private var testing: Job? = null

    init {
        viewModelScope.launch {
            val current = quietly { pair.current() } ?: return@launch
            if (!edited) mutableState.update { it.copy(address = current.endpoint.authority, token = current.token) }
        }
    }

    fun onIntent(intent: PairingIntent) {
        when (intent) {
            is PairingIntent.ChangeAddress -> edit { it.copy(address = intent.text) }
            is PairingIntent.ChangeToken -> edit { it.copy(token = intent.text) }
            PairingIntent.ToggleTokenVisible -> mutableState.update { it.copy(tokenVisible = !it.tokenVisible) }
            PairingIntent.Test -> test()
            PairingIntent.Save -> save()
            // la navegación la resuelve la ruta
            PairingIntent.Back -> Unit
        }
    }

    fun onSavedHandled() {
        mutableSaved.value = false
    }

    private fun edit(change: (PairingUiState) -> PairingUiState) {
        edited = true
        testing?.cancel()
        mutableState.update { change(it).copy(testing = false, result = null) }
    }

    /** «Probar conexión» con lo que hay escrito ahora. Un fallo inesperado es «el PC no responde»: no se supo nada. */
    private fun test() {
        val now = mutableState.value
        if (now.testing) return
        mutableState.update { it.copy(testing = true, result = null) }
        testing = viewModelScope.launch {
            val answer = quietly { pair.test(now.address, now.token) }
            val result = answer?.let { PairingMapping.tested(it, tokenWritten = now.token.isNotBlank()) }
                ?: PairingResult.UNREACHABLE
            mutableState.update { it.copy(testing = false, result = result) }
        }
    }

    /** «Guardar» lo que hay escrito; si el almacén falla, se dice. */
    private fun save() {
        val now = mutableState.value
        if (now.saving) return
        mutableState.update { it.copy(saving = true, result = null) }
        viewModelScope.launch {
            val answer = quietly { pair.save(now.address, now.token) }
            val result = if (answer == null) PairingResult.SAVE_FAILED else PairingMapping.saved(answer)
            mutableState.update { it.copy(saving = false, result = result) }
            if (answer is PairingSave.Saved) mutableSaved.value = true
        }
    }
}
