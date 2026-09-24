package app.lectio.feature.profile

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.BaselineProgress
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.DeviceContext
import app.lectio.domain.LevelOverview
import app.lectio.domain.ObserveLevelStatus
import app.lectio.domain.PlanBaselineSession
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.TrainingPlan
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * El perfil y los niveles (docs/07 §6): los nueve al día, con el veredicto de cada uno calculado por
 * el dominio con el mismo filtro que el cierre de una sesión. La lógica está en [ProfileMapping],
 * que es lo que se prueba; aquí solo se juntan los flujos.
 *
 * **La línea base** (docs/10 §83b y §85b) no es un flujo: se pide al pasar la pantalla a primer plano
 * ([refresh]), como «Entrenar» pide su plan, porque leerla mira la biblioteca y las sesiones cerradas. Su
 * botón escribe la sesión con todos sus pasos ([StartTrainingSession]) y avisa con su id
 * ([startedSession]) para que la navegación vaya a su anfitrión, igual que «Entrenar»: el flujo de una
 * sesión con plan es el mismo, y aquí no se hace uno aparte. Planificarla **no** barre las sesiones
 * pendientes (no pasa por `SuggestedStart`), así que no hay que esperar a `RESUMED` por eso; se hace ahí
 * igualmente para que al volver de la sesión la tarjeta esté al día.
 *
 * Cambiar de nivel puede fallar —un nivel cerrado, una base sin sembrar— y se dice en un aviso
 * cerrable, sin dejar ningún control desactivado (docs/07 §8). Si el perfil entero no se puede
 * leer, la pantalla lo dice en lugar de quedarse cargando. En los dos casos, con la cadena
 * traducida: la excepción va al registro, porque los mensajes del dominio están escritos para quien
 * depura, en español y con referencias a la documentación.
 */
@HiltViewModel
class ProfileViewModel @Inject constructor(
    observeLevelStatus: ObserveLevelStatus,
    private val changeLevel: ChangeCurrentLevel,
    private val planBaseline: PlanBaselineSession,
    private val startSession: StartTrainingSession,
) : ViewModel() {
    /** El nivel al que no se pudo pasar, mientras el aviso siga abierto. */
    private val notice = MutableStateFlow<Int?>(null)

    /** Lo que el dominio sabe de la línea base; null mientras no se ha leído. */
    private val baseline = MutableStateFlow<BaselineProgress?>(null)

    /** «Hacer la línea base» en curso, y si falló. */
    private val starting = MutableStateFlow(false)
    private val startFailed = MutableStateFlow(false)

    private val _startedSession = MutableStateFlow<String?>(null)

    /**
     * La sesión de línea base que se acaba de escribir, hasta que la navegación la recoge
     * ([onStartHandled]). Va aparte del estado, como en «Entrenar»: un [refresh] a mitad no puede
     * perderla, o quedaría abierta sin que nadie fuera a ella.
     */
    val startedSession: StateFlow<String?> = _startedSession.asStateFlow()

    val uiState: StateFlow<ProfileUiState> = combine(
        observeLevelStatus()
            .map { overview -> overview?.let(::Loaded) ?: Loaded(null, failed = false) }
            .catch {
                Log.w(TAG, "no se pudo leer el perfil", it)
                emit(Loaded(null, failed = true))
            },
        notice,
        baseline,
        starting,
        startFailed,
    ) { loaded, notice, progress, starting, failed ->
        val state = loaded.overview
            ?.let { ProfileMapping.state(it, progress) }
            ?: ProfileUiState(loading = !loaded.failed, failed = loaded.failed)
        state.copy(
            levelChangeFailed = notice,
            baseline = state.baseline.copy(starting = starting, startFailed = failed),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), ProfileUiState())

    /** Lo que llega del dominio: el perfil, o que no se pudo leer (docs/07 §8: se dice, no se deja cargando). */
    private class Loaded(
        val overview: LevelOverview?,
        val failed: Boolean = false,
    )

    /**
     * Vuelve a leer la línea base. Un fallo no rompe el perfil —los niveles y los totales se siguen
     * viendo— y deja la tarjeta como estaba: va al registro, y la cancelación sigue su camino.
     */
    fun refresh() {
        viewModelScope.launch {
            runCatching { planBaseline.progress() }
                .onSuccess { baseline.value = it }
                .onFailure {
                    if (it is CancellationException) throw it
                    Log.w(TAG, "no se pudo leer la línea base", it)
                }
        }
    }

    fun onIntent(intent: ProfileIntent) {
        when (intent) {
            is ProfileIntent.ChangeLevel -> viewModelScope.launch {
                // el dominio se niega a saltar (docs/10 §90b): el aviso dice a qué nivel, y el registro por qué
                runCatching { changeLevel(intent.levelId) }
                    .onFailure {
                        if (it is CancellationException) throw it
                        Log.w(TAG, "no se pudo pasar al nivel ${intent.levelId}", it)
                        notice.value = intent.levelId
                    }
            }
            ProfileIntent.DismissNotice -> notice.value = null
            // lo resuelve la ruta, que es la que lee el dispositivo (start)
            ProfileIntent.StartBaseline -> Unit
        }
    }

    /** Empieza la línea base en [device]; no hace nada si ya está empezando o si no hay plan. */
    fun start(device: DeviceContext) {
        if (starting.value) return
        starting.value = true
        startFailed.value = false
        viewModelScope.launch {
            runCatching {
                val plan = planBaseline()
                check(plan is TrainingPlan.Ready) { "no hay plan de línea base que empezar: $plan" }
                startSession(plan, device)
            }
                .onSuccess { _startedSession.value = it }
                .onFailure {
                    if (it is CancellationException) throw it
                    Log.w(TAG, "no se pudo empezar la línea base", it)
                    startFailed.value = true
                }
            starting.value = false
        }
    }

    /** La navegación ya fue a la sesión empezada: no hay que volver a ir. */
    fun onStartHandled() {
        _startedSession.value = null
    }

    private companion object {
        const val TAG = "Lectio"
        const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
