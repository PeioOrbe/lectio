package app.lectio.feature.strength

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightOutcome
import app.lectio.domain.strength.ColorSampler
import app.lectio.domain.strength.DiscChange
import app.lectio.domain.strength.DiscUpdate
import app.lectio.domain.strength.RecordBodyWeight
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.UpdateDiscs
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Los discos, sus colores y el peso corporal (fase 12, capa E, G768; contrato de la capa E §5).
 *
 * - **Los discos** salen de los ajustes de la fuerza, al día, y se cambian con `UpdateDiscs`: el nombre y las medidas
 *   juntos, desde «Editar», y el color, desde «Fotografiar». Nada de esto toca ninguna sesión: cada una lleva su
 *   inventario congelado, y lo cambiado vale para las que empiecen desde ahora.
 * - **«Fotografiar»** abre el encuadre de la frontal **solo mientras está abierto**, con el permiso concedido y la
 *   pantalla en primer plano: es el de esta pantalla, que es su dueña ([ControllerViewfinder]) y lo cierra al salir.
 *   «Leer el color» pide el del recuadro (`ColorSampler`) y lo guarda como el del disco; si la cámara no da imagen, no
 *   se guarda nada y se dice.
 * - **El peso corporal**, al día (`BodyWeightLog`), y «Apuntar» con `RecordBodyWeight`, que nunca lo acota: fuera de
 *   rango no se apunta y se dice.
 *
 * Todo lo que escribe va de uno en uno: un segundo toque mientras se guarda el primero no hace nada.
 */
@HiltViewModel
// los casos de uso de la pantalla, su reloj y su encuadre, cada uno con su nombre; y una función por gesto de una
// pantalla que tiene un solo estado: repartirlas lo separaría
@Suppress("LongParameterList", "TooManyFunctions")
class DiscsViewModel internal constructor(
    private val settings: StrengthSettingsRepository,
    private val updateDiscs: UpdateDiscs,
    private val bodyWeights: BodyWeightLog,
    private val recordBodyWeight: RecordBodyWeight,
    private val sampler: ColorSampler,
    private val clock: Clock,
    private val viewfinder: StrengthViewfinder,
) : ViewModel() {
    /** El que usa Hilt, con su propio encuadre de la cámara de verdad (como `StrengthViewModel`). */
    @Inject
    internal constructor(
        settings: StrengthSettingsRepository,
        updateDiscs: UpdateDiscs,
        bodyWeights: BodyWeightLog,
        recordBodyWeight: RecordBodyWeight,
        sampler: ColorSampler,
        clock: Clock,
        viewfinder: ControllerViewfinder,
    ) : this(settings, updateDiscs, bodyWeights, recordBodyWeight, sampler, clock, viewfinder as StrengthViewfinder)

    private val local = MutableStateFlow(Local())
    private var resumed = false

    // La zona se lee aquí, como en Fuerza: las capturas pasan días ya convertidos.
    private val zone = ZoneId.systemDefault()

    /** Lo que pinta el encuadre de «Fotografiar»; null cerrado, abriéndose o si lo pinta otra pantalla. */
    val viewfinderRequest: StateFlow<SurfaceRequest?> = viewfinder.request

    /** Si el encuadre se ve y si falló al abrirse. */
    private val camera = combine(
        viewfinder.request.map { it != null }.distinctUntilChanged(),
        viewfinder.failed,
        ::Pair,
    )

    val uiState: StateFlow<DiscsUiState> =
        combine(settings.preferences, bodyWeights.observe(), local, camera) { preferences, weights, now, view ->
            val (showing, failed) = view
            DiscsUiState(
                discs = DiscsMapping.rows(preferences.discs),
                barKg = preferences.barWeightKg,
                bodyWeight = DiscsMapping.bodyWeight(weights, preferences, clock.instant(), zone),
                weightInput = now.weightInput,
                savingWeight = now.savingWeight,
                weightProblem = now.weightProblem,
                editing = now.editing,
                photo = now.photo?.let {
                    PhotoPane(
                        weightKg = it.weightKg,
                        viewfinder = StrengthMapping.viewfinder(now.access, showing, failed),
                        reading = it.reading,
                        problem = it.problem,
                    )
                },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DiscsUiState())

    /** Lo que la ruta sabe del permiso de la cámara, cada vez que cambia o se vuelve a mirar. */
    fun onCameraAccess(access: CameraAccess) {
        local.update { it.copy(access = access) }
        syncViewfinder()
    }

    fun onResume() {
        resumed = true
        syncViewfinder()
    }

    /** Fuera de primer plano el encuadre no se quiere, aunque «Fotografiar» siga abierto: vuelve al volver. */
    fun onPause() {
        resumed = false
        syncViewfinder()
    }

    override fun onCleared() {
        viewfinder.close()
    }

    @Suppress("CyclomaticComplexMethod") // un gesto por rama, cada uno a lo suyo
    fun onIntent(intent: DiscsIntent) {
        when (intent) {
            is DiscsIntent.Edit -> edit(intent.weightKg)
            is DiscsIntent.EditName -> editing { it.copy(name = intent.text, problem = null) }
            is DiscsIntent.EditDiameter -> editing { it.copy(diameter = intent.text, problem = null) }
            is DiscsIntent.EditThickness -> editing { it.copy(thickness = intent.text, problem = null) }
            DiscsIntent.SaveEdit -> saveEdit()
            DiscsIntent.CancelEdit -> local.update { it.copy(editing = null) }
            is DiscsIntent.TakePhoto -> photograph(intent.weightKg)
            DiscsIntent.ReadColor -> readColor()
            DiscsIntent.CancelPhoto -> closePhoto()
            DiscsIntent.RetryViewfinder -> syncViewfinder()
            is DiscsIntent.WeightInput -> local.update { it.copy(weightInput = intent.text, weightProblem = null) }
            DiscsIntent.RecordWeight -> recordWeight()
            // la navegación, el permiso y los ajustes del sistema los resuelve la ruta
            DiscsIntent.Back, DiscsIntent.AllowCamera, DiscsIntent.OpenAppSettings -> Unit
        }
    }

    /** «Editar»: el disco con lo que tiene ahora, en centímetros; vacío lo que está sin medir. */
    private fun edit(weightKg: Double) {
        val disc = uiState.value.discs.firstOrNull { it.disc.weightKg == weightKg }?.disc ?: return
        val locale = Locale.getDefault()
        local.update {
            it.copy(
                editing = DiscEditor(
                    weightKg = weightKg,
                    name = disc.colorName,
                    diameter = disc.diameterMm?.let { mm -> centimetresAmount(mm, locale) }.orEmpty(),
                    thickness = disc.thicknessMm?.let { mm -> centimetresAmount(mm, locale) }.orEmpty(),
                ),
            )
        }
    }

    private fun editing(change: (DiscEditor) -> DiscEditor) {
        local.update { now -> now.copy(editing = now.editing?.takeUnless { it.saving }?.let(change) ?: now.editing) }
    }

    /** «Guardar» el editor: todo junto o nada (`UpdateDiscs`); lo que no se entiende ni se pregunta. */
    private fun saveEdit() {
        val editor = local.value.editing?.takeUnless { it.saving } ?: return
        val edit = DiscsMapping.changes(editor)
        if (edit == null) {
            editing { it.copy(problem = EditProblem.NotCentimetres) }
            return
        }
        local.update { it.copy(editing = editor.copy(saving = true, problem = null)) }
        viewModelScope.launch {
            val update = quietly { updateDiscs(editor.weightKg, edit.name, edit.diameter, edit.thickness) }
            val problem = if (update == null) EditProblem.Failed else DiscsMapping.problemOf(update)
            local.update { now ->
                now.copy(editing = if (problem == null) null else now.editing?.copy(saving = false, problem = problem))
            }
        }
    }

    /** «Fotografiar» el disco de [weightKg]: el encuadre se abre si hay permiso; si no, lo pide la ruta. */
    private fun photograph(weightKg: Double) {
        local.update { it.copy(photo = Photo(weightKg), editing = null) }
        syncViewfinder()
    }

    private fun closePhoto() {
        local.update { it.copy(photo = null) }
        syncViewfinder()
    }

    /**
     * «Leer el color» del recuadro y guardarlo como el del disco. Sin imagen no se guarda nada y se dice; guardado, se
     * cierra el encuadre.
     */
    @Suppress("TooGenericExceptionCaught") // cualquier fallo al leer o guardar es «no se pudo», y se dice
    private fun readColor() {
        val photo = local.value.photo?.takeUnless { it.reading } ?: return
        local.update { it.copy(photo = photo.copy(reading = true, problem = null)) }
        viewModelScope.launch {
            val problem = try {
                val argb = sampler.sample()
                if (argb == null) {
                    PhotoProblem.NO_IMAGE
                } else {
                    when (updateDiscs(photo.weightKg, DiscChange.Color(argb))) {
                        is DiscUpdate.Updated -> null
                        DiscUpdate.NoSuchDisc -> PhotoProblem.NO_SUCH_DISC
                        is DiscUpdate.OutOfRange -> PhotoProblem.FAILED
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ignored: Exception) {
                PhotoProblem.FAILED
            }
            local.update { now ->
                now.copy(photo = if (problem == null) null else now.photo?.copy(reading = false, problem = problem))
            }
            syncViewfinder()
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

    /**
     * El encuadre se quiere con «Fotografiar» abierto, en primer plano y con el permiso concedido; si no, se suelta.
     * Sin permiso, el controlador lo enlazaría igual y no llegaría imagen (`StrengthCameraController`).
     */
    private fun syncViewfinder() {
        val now = local.value
        if (resumed &&
            now.photo != null &&
            now.access == CameraAccess.GRANTED
        ) {
            viewfinder.open()
        } else {
            viewfinder.close()
        }
    }

    /** Lo que se recuerda entre lecturas: el permiso, lo escrito y lo abierto. */
    private data class Local(
        val access: CameraAccess = CameraAccess.UNKNOWN,
        val weightInput: String = "",
        val savingWeight: Boolean = false,
        val weightProblem: WeightProblem? = null,
        val editing: DiscEditor? = null,
        val photo: Photo? = null,
    )

    /** «Fotografiar» abierto, sin el encuadre, que sale de la cámara. */
    private data class Photo(
        val weightKg: Double,
        val reading: Boolean = false,
        val problem: PhotoProblem? = null,
    )
}
