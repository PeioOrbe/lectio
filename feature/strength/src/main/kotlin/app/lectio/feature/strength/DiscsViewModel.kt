package app.lectio.feature.strength

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightOutcome
import app.lectio.domain.strength.DiscChange
import app.lectio.domain.strength.RecordBodyWeight
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.UpdateDiscs
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Los discos y el peso corporal (fase 12, capa E, G825, y capa C2a).
 *
 * - **Los discos** salen de los ajustes de la fuerza, al día, y se cambian con `UpdateDiscs`: el diámetro y el grosor
 *   juntos, desde «Editar»; y el diámetro de todos de una vez, con «El mismo en todos» —un `UpdateDiscs` por disco—,
 *   porque el PC lee la carga solo con discos del mismo diámetro (capa C2a). Nada de esto toca ninguna sesión: cada una
 *   lleva su inventario congelado, y lo cambiado vale para las que empiecen desde ahora.
 * - **Lo que el ancho no separa** sale de `DiscWidths.check` sobre esas medidas y la barra, al día: una cuenta, no una
 *   garantía.
 * - **El peso corporal**, al día (`BodyWeightLog`), y «Apuntar» con `RecordBodyWeight`, que nunca lo acota: fuera de
 *   rango no se apunta y se dice.
 *
 * Desde la capa C2a ya no hay foto ni cámara: el color de un disco no lo usa nadie.
 *
 * Todo lo que escribe va de uno en uno: un segundo toque mientras se guarda el primero no hace nada.
 */
@HiltViewModel
class DiscsViewModel @Inject constructor(
    private val settings: StrengthSettingsRepository,
    private val updateDiscs: UpdateDiscs,
    private val bodyWeights: BodyWeightLog,
    private val recordBodyWeight: RecordBodyWeight,
    private val clock: Clock,
) : ViewModel() {
    private val local = MutableStateFlow(Local())

    // La zona se lee aquí, como en Fuerza: las capturas pasan días ya convertidos.
    private val zone = ZoneId.systemDefault()

    val uiState: StateFlow<DiscsUiState> =
        combine(settings.preferences, bodyWeights.observe(), local) { preferences, weights, now ->
            DiscsUiState(
                discs = preferences.discs,
                barKg = preferences.barWeightKg,
                widths = DiscsMapping.widths(preferences.barWeightKg, preferences.discs),
                bodyWeight = DiscsMapping.bodyWeight(weights, preferences, clock.instant(), zone),
                weightInput = now.weightInput,
                savingWeight = now.savingWeight,
                weightProblem = now.weightProblem,
                editing = now.editing,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DiscsUiState())

    fun onIntent(intent: DiscsIntent) {
        when (intent) {
            is DiscsIntent.Edit -> edit(intent.weightKg)
            is DiscsIntent.EditDiameter -> editing { it.copy(diameter = intent.text, problem = null) }
            is DiscsIntent.EditThickness -> editing { it.copy(thickness = intent.text, problem = null) }
            DiscsIntent.SameDiameterForAll -> sameDiameterForAll()
            DiscsIntent.SaveEdit -> saveEdit()
            DiscsIntent.CancelEdit -> local.update { it.copy(editing = null) }
            is DiscsIntent.WeightInput -> local.update { it.copy(weightInput = intent.text, weightProblem = null) }
            DiscsIntent.RecordWeight -> recordWeight()
            // la navegación la resuelve la ruta
            DiscsIntent.Back -> Unit
        }
    }

    /** «Editar»: el disco con lo que tiene ahora, en centímetros; vacío lo que está sin medir. */
    private fun edit(weightKg: Double) {
        val disc = uiState.value.discs.firstOrNull { it.weightKg == weightKg } ?: return
        val locale = Locale.getDefault()
        local.update {
            it.copy(
                editing = DiscEditor(
                    weightKg = weightKg,
                    diameter = disc.diameterMm?.let { mm -> centimetresAmount(mm, locale) }.orEmpty(),
                    thickness = disc.thicknessMm?.let { mm -> centimetresAmount(mm, locale) }.orEmpty(),
                ),
            )
        }
    }

    private fun editing(change: (DiscEditor) -> DiscEditor) {
        local.update { now -> now.copy(editing = now.editing?.takeUnless { it.saving }?.let(change) ?: now.editing) }
    }

    /** «Guardar» el editor: las dos medidas juntas o nada (`UpdateDiscs`); lo que no se entiende ni se pregunta. */
    private fun saveEdit() {
        val editor = local.value.editing?.takeUnless { it.saving } ?: return
        val edit = DiscsMapping.changes(editor)
        if (edit == null) {
            editing { it.copy(problem = EditProblem.NotCentimetres) }
            return
        }
        local.update { it.copy(editing = editor.copy(saving = true, problem = null)) }
        viewModelScope.launch {
            val update = quietly { updateDiscs(editor.weightKg, edit.diameter, edit.thickness) }
            val problem = if (update == null) EditProblem.Failed else DiscsMapping.problemOf(update)
            local.update { now ->
                now.copy(editing = if (problem == null) null else now.editing?.copy(saving = false, problem = problem))
            }
        }
    }

    /**
     * «El mismo en todos»: el diámetro escrito en el editor, en cada disco del inventario, uno a uno. Vacío no hace
     * nada —borrar todos los diámetros no es lo que pide el botón—, y lo que no se entiende ni se pregunta. Fuera de
     * rango, el primero ya se rechaza y no se escribe ninguno, porque el rango es el mismo para todos. El editor se
     * queda abierto: el grosor de su disco sigue por guardar.
     */
    private fun sameDiameterForAll() {
        val editor = local.value.editing?.takeUnless { it.saving || it.diameter.isBlank() } ?: return
        val mm = DiscsMapping.millimetresOf(editor.diameter)
        if (mm == null) {
            editing { it.copy(problem = EditProblem.NotCentimetres) }
            return
        }
        val weights = uiState.value.discs.map { it.weightKg }
        local.update { it.copy(editing = editor.copy(saving = true, problem = null)) }
        viewModelScope.launch {
            var problem: EditProblem? = null
            for (weight in weights) {
                val update = quietly { updateDiscs(weight, DiscChange.Diameter(mm)) }
                problem = if (update == null) EditProblem.Failed else DiscsMapping.problemOf(update)
                if (problem != null) break
            }
            local.update { now -> now.copy(editing = now.editing?.copy(saving = false, problem = problem)) }
        }
    }

    /** «Apuntar» el peso escrito: lo que no es un número ni se pregunta; lo demás lo decide `RecordBodyWeight`. */
    private fun recordWeight() {
        val now = local.value
        if (now.savingWeight) return
        val kg = DiscsMapping.kilosOf(now.weightInput)
        if (kg == null) {
            local.update { it.copy(weightProblem = WeightProblem.NotANumber) }
            return
        }
        local.update { it.copy(savingWeight = true, weightProblem = null) }
        viewModelScope.launch {
            val outcome = quietly { recordBodyWeight(kg) }
            local.update {
                when (outcome) {
                    is BodyWeightOutcome.Recorded -> it.copy(savingWeight = false, weightInput = "")
                    is BodyWeightOutcome.OutOfRange ->
                        it.copy(savingWeight = false, weightProblem = WeightProblem.OutOfRange(outcome.allowedKg))
                    null -> it.copy(savingWeight = false, weightProblem = WeightProblem.Failed)
                }
            }
        }
    }

    /** Lo que se recuerda entre lecturas: lo escrito y lo abierto. */
    private data class Local(
        val weightInput: String = "",
        val savingWeight: Boolean = false,
        val weightProblem: WeightProblem? = null,
        val editing: DiscEditor? = null,
    )
}
