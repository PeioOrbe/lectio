package app.lectio.feature.experiments

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.ExperimentCatalog
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.FixationLimits
import app.lectio.domain.DeviceContext
import app.lectio.domain.PreregisterExperiment
import app.lectio.domain.PreregisterResult
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * El preregistro (docs/08 §2, docs/10 §129a): rellena el formulario y lo escribe entero en «Empezar».
 *
 * **No hay borrador y no hay nada que bloquear después.** Lo que se escribe aquí nace bloqueado: ni la
 * hipótesis ni la predicción se pueden reescribir nunca, y no porque una bandera lo impida, sino porque
 * ninguna consulta del DAO las escribe. Por eso este ViewModel no guarda nada hasta «Empezar»: un
 * borrador sería el primer paso hacia poder cambiarlas.
 *
 * **Todo lo que decide si el experimento entra o no lo decide `PreregisterExperiment`**, incluidas las
 * cosas que la pantalla podría creer que sabe: si ese experimento se puede ejecutar, si hay otro en
 * curso, si hay trozos curados suficientes, si la predicción se puede comprobar y si el WPM cabe en el
 * presupuesto de la condición agrupada. Sus negativas viajan tal cual al estado, y la pantalla les pone
 * palabras. **Ninguna escribe nada**, así que el formulario sigue en pie y se puede arreglar.
 */
@HiltViewModel
class SetupViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val preregister: PreregisterExperiment,
    private val settings: SettingsRepository,
) : ViewModel() {
    /** La plantilla: la clave es la propiedad de la ruta `ExperimentSetup`, y viaja por su nombre. */
    val templateId: ExperimentId = ExperimentId.valueOf(checkNotNull(savedState["templateId"]))

    private val _uiState = MutableStateFlow(SetupUiState())
    val uiState: StateFlow<SetupUiState> = _uiState.asStateFlow()

    private val _preregistered = MutableStateFlow<String?>(null)

    /**
     * El experimento recién escrito, hasta que la navegación lo recoge ([onPreregisteredHandled]). Va
     * aparte del estado por lo mismo que en «Entrenar»: perderlo dejaría escrito un experimento al que
     * nadie va, y un experimento en curso impide preregistrar el siguiente.
     */
    val preregistered: StateFlow<String?> = _preregistered.asStateFlow()

    /** El nombre lo ha escrito quien preregistra: el del catálogo ya no lo sobrescribe. */
    private var nameTouched = false

    /**
     * El nombre del catálogo, que lo resuelve la pantalla porque es una cadena traducida y lo pide
     * **antes** de que los ajustes lleguen y el formulario exista. Se **recuerda** en vez de aplicarse y
     * perderse: la primera versión lo aplicaba sobre `state.form`, que en ese instante casi siempre es
     * null, y el nombre se quedaba vacío para siempre —la fila nace bloqueada y no se puede renombrar—.
     * Lo encontró la revisión de la capa D.
     */
    private var pendingName: String? = null

    init {
        viewModelScope.launch {
            val prefs = settings.preferences.first()
            val form = SetupMapping.form(ExperimentCatalog.templateOf(templateId), prefs)
            _uiState.update { it.copy(form = form.copy(name = pendingName ?: form.name)) }
        }
    }

    /**
     * Prellena el nombre con el del catálogo. Solo mientras no se haya escrito nada: al volver de girar
     * el móvil, el nombre que manda es el escrito. Si el formulario todavía no está, se guarda y lo
     * aplica el `init` al publicarlo.
     */
    fun prefillName(default: String) {
        if (nameTouched) return
        pendingName = default
        _uiState.update { state -> state.copy(form = state.form?.copy(name = default)) }
    }

    fun onIntent(intent: SetupIntent) {
        when (intent) {
            is SetupIntent.ChangeName -> {
                nameTouched = true
                edit { it.copy(name = intent.value) }
            }
            is SetupIntent.ChangeHypothesis -> edit { it.copy(hypothesis = intent.value) }
            is SetupIntent.ChangeMetric ->
                edit { it.copy(prediction = SetupMapping.withMetric(it.prediction, intent.value)) }
            is SetupIntent.ChangeDirection ->
                edit { it.copy(prediction = SetupMapping.withDirection(it.prediction, intent.value, it.arms)) }
            is SetupIntent.ChangeFavoredArm ->
                edit { it.copy(prediction = it.prediction.copy(favoredArm = intent.value)) }
            is SetupIntent.ChangeDifference -> edit { it.copy(prediction = difference(it, intent.by)) }
            is SetupIntent.ChangeSessions -> edit { it.copy(sessionsPerArm = sessions(it, intent.by)) }
            is SetupIntent.ChangeGenre -> edit { it.copy(genre = intent.value) }
            is SetupIntent.ChangeTargetWpm -> edit { it.copy(targetWpm = targetWpm(it, intent.by)) }
            is SetupIntent.ChangeChunkWords -> edit { it.copy(chunkWordsPerFixation = chunkWords(it, intent.by)) }
            // los resuelve la ruta: «Empezar» necesita el dispositivo, y atrás es navegación
            SetupIntent.Start, SetupIntent.Back -> Unit
        }
    }

    /**
     * Escribe el experimento con todas sus plazas, o deja la negativa en el estado. No hace nada sin
     * formulario o si ya está escribiendo: dos llamadas escribirían dos experimentos, y solo puede haber
     * uno en curso.
     */
    fun start(device: DeviceContext) {
        val form = _uiState.value.form ?: return
        if (_uiState.value.submitting) return
        _uiState.update { it.copy(submitting = true, rejection = null, failed = false) }
        viewModelScope.launch {
            runCatching { preregister(SetupMapping.newExperiment(form), device) }
                .onSuccess { result -> applied(result) }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, "no se pudo preregistrar el experimento", failure)
                    _uiState.update { it.copy(submitting = false, failed = true) }
                }
        }
    }

    /** La navegación ya fue al experimento escrito: no hay que volver a ir. */
    fun onPreregisteredHandled() {
        _preregistered.value = null
    }

    private fun applied(result: PreregisterResult) {
        when (result) {
            is PreregisterResult.Preregistered -> {
                _preregistered.value = result.run.id
                _uiState.update { it.copy(submitting = false) }
            }
            is PreregisterResult.Rejected -> _uiState.update { it.copy(submitting = false, rejection = result) }
        }
    }

    /**
     * Cambia el formulario y **retira la negativa anterior**: describía lo que había antes de este
     * cambio, y dejarla puesta diría que sigue faltando algo que a lo mejor ya está.
     */
    private fun edit(transform: (SetupForm) -> SetupForm) {
        _uiState.update { state ->
            state.copy(form = state.form?.let(transform), rejection = null, failed = false)
        }
    }

    private fun difference(
        form: SetupForm,
        by: Int,
    ) = form.prediction.copy(
        differenceSteps = (form.prediction.differenceSteps + by)
            .coerceIn(SetupMapping.MIN_DIFFERENCE_STEPS, SetupMapping.MAX_DIFFERENCE_STEPS),
    )

    private fun sessions(
        form: SetupForm,
        by: Int,
    ) = (form.sessionsPerArm + by * SetupMapping.SESSIONS_STEP)
        .coerceIn(SetupMapping.MIN_SESSIONS_PER_ARM, SetupMapping.MAX_SESSIONS_PER_ARM)

    private fun targetWpm(
        form: SetupForm,
        by: Int,
    ) = (form.targetWpm + by * form.wpm.step).coerceIn(form.wpm.min, form.wpm.max)

    /**
     * Las palabras por fijación, cuando alguna condición agrupa. El suelo es **dos**: con una sola no
     * hay grupo, y el experimento compararía una condición contra sí misma (`MissingChunkSize`).
     */
    private fun chunkWords(
        form: SetupForm,
        by: Int,
    ) = form.chunkWordsPerFixation?.let { words ->
        (words + by).coerceIn(
            FixationLimits.MIN_WORDS_PER_FIXATION + 1,
            FixationLimits.MAX_WORDS_PER_FIXATION,
        )
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
