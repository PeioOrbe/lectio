package app.lectio.feature.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TextRecord
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.BookProgress
import app.lectio.domain.CoverLookup
import app.lectio.domain.LibraryEntry
import app.lectio.domain.NextStep
import app.lectio.domain.NextStepResult
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.engine.adaptive.LevelTable
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * El inicio (docs/07 §8): la sesión que se puede retomar, el trozo con el que seguir, los textos
 * más recientes y, desde la fase 5, el nivel vigente del perfil para la entrada «Entrenar». La
 * lógica está en [HomeMapping], que es lo que se prueba; aquí solo se juntan los flujos. La ficha de
 * cada texto y la biblioteca entera son de `:feature:library`; el plan del programa, de `:feature:profile`.
 *
 * El texto con el que se sigue llega con su marcador y su lugar en el libro ([ObserveBookProgress], fase
 * 9): la ficha, el lector de corrido y esta tarjeta lo sacan del mismo sitio para decir lo mismo.
 *
 * **Cada vez que el inicio pasa a primer plano, barre las sesiones que el adaptativo no ha leído**
 * ([ApplyPendingOutcomes], con [onResumed]). Vive aquí y no en el arranque de la app porque es uno de
 * los pocos momentos en que ningún cierre puede estar en curso: el lector cierra la sesión antes del
 * cuestionario, el cuestionario y la fatiga se restauran tras una muerte del proceso, y un barrido en
 * `Application.onCreate` aplicaba esa sesión sin la comprensión o sin la fatiga que se guardaban un
 * momento después, para siempre (el resumen recibe la fila ya guardada, y la curva no vuelve a ver
 * la sesión). El cuestionario, la fatiga y el resumen se apilan encima del inicio, y restaurados no lo
 * dejan pasar a primer plano hasta que se sale de ellos; lo que el barrido encuentra entonces es lo
 * que de verdad quedó atrás: la fatiga que se dejó sin guardar, el cuestionario abandonado, las
 * sesiones de antes de la v6.
 *
 * Se lanza desde la ruta al pasar a `RESUMED` y no al crear el ViewModel, por dos motivos. El gesto
 * de atrás predictivo compone el destino de debajo antes de soltar el dedo: si el cuestionario se
 * restauró encima del inicio y el gesto se cancela, un barrido lanzado al crearse ya habría aplicado
 * esa sesión; la vista previa solo llega a `STARTED`. Y el ViewModel del inicio sobrevive mientras se
 * lee, así que al volver de una fatiga abandonada no se crea otro: al crearse, el barrido solo habría
 * corrido una vez por arranque.
 *
 * [onResumed] mira primero si hay sesión que retomar y después barre, en ese orden y en la misma
 * corrutina: mirar cierra las sesiones abiertas caducadas —y con ellas suma los totales del perfil—,
 * y el barrido también escribe el perfil; a la vez, uno podía pisar al otro. Si la que se puede retomar
 * es una sesión con plan, se mira además por qué paso va ([NextStep]), que es lo que dice su tarjeta.
 *
 * El barrido corre **sin cancelación** y fuera del hilo principal ([sweepDispatcher]): la primera
 * vez que corre en la v6 ajusta la curva de cada sesión anterior, y salir del inicio a mitad no debe
 * dejarlo a medias. Si falla, se registra con la sesión que lo detuvo y el inicio sigue: lo vuelve a
 * intentar el barrido siguiente (docs/07 §8: un fallo en un hijo de `viewModelScope` se llevaría el
 * proceso).
 *
 * **Ninguna otra lectura del inicio se lleva el proceso**, porque es el destino de arranque: si muere
 * aquí, la app no abre y no se llega a Ajustes → Datos para sacar una copia. Mirar si hay sesión que
 * retomar escribe —cierra las caducadas—, y si falla se registra, la tarjeta de retomar se queda vacía
 * y el barrido corre igual. Cada flujo que el inicio junta lleva su `catch` **antes** de compartirse: la
 * biblioteca no emite nada —el inicio se queda en lo último bueno o cargando, que es mejor que decir
 * «todavía no hay textos» cuando sí los hay—, y la ficha del texto con el que se sigue y el perfil emiten
 * null —sin «Seguir leyendo» y «Entrenar» sin subtítulo—. Solo se registran: el inicio no tiene frase
 * para un fallo de la base, igual que no la tiene para el barrido.
 *
 * **Las portadas reales** (G666) se piden a [CoverLookup] para el texto de «Seguir leyendo» y los recientes
 * ([HomeMapping.coverTexts]) al emitir la biblioteca, **una vez por `contentHash` en la vida del ViewModel**, la
 * haya o no: la biblioteca emite con cada sesión guardada, y preguntar en cada emisión sería mirar el disco por
 * cada bloque leído. La búsqueda va fuera del hilo principal (la hace `AssetCoverLookup` en `Dispatchers.IO`),
 * y una que falla se registra y deja la generada, como una que no hay.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
@Suppress("LongParameterList") // las dependencias del inicio, el barrido y dónde corre, cada una con su nombre
class HomeViewModel internal constructor(
    observeLibrary: ObserveLibrary,
    private val observeBookProgress: ObserveBookProgress,
    profiles: ProfileRepository,
    levelTable: LevelTable,
    private val lifecycle: SessionLifecycle,
    private val nextStep: NextStep,
    private val applyPending: ApplyPendingOutcomes,
    /** Dónde está la portada real de cada texto (G666). */
    private val covers: CoverLookup,
    /** Donde corre el barrido: [Dispatchers.Default] en la app; el del test en las pruebas. */
    private val sweepDispatcher: CoroutineDispatcher,
) : ViewModel() {
    @Inject internal constructor(
        observeLibrary: ObserveLibrary,
        observeBookProgress: ObserveBookProgress,
        profiles: ProfileRepository,
        levelTable: LevelTable,
        lifecycle: SessionLifecycle,
        nextStep: NextStep,
        applyPending: ApplyPendingOutcomes,
        covers: CoverLookup,
    ) : this(
        observeLibrary = observeLibrary,
        observeBookProgress = observeBookProgress,
        profiles = profiles,
        levelTable = levelTable,
        lifecycle = lifecycle,
        nextStep = nextStep,
        applyPending = applyPending,
        covers = covers,
        sweepDispatcher = Dispatchers.Default,
    )

    private val resumable = MutableStateFlow<OpenSession?>(null)

    /** Las portadas reales encontradas, por `contentHash`: las que el inicio pinta en lugar de la generada. */
    private val coverPaths = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Los `contentHash` por los que ya se ha preguntado, con portada o sin ella (G666). Solo lo toca
     * [lookUpCovers], que corre en el colector de [uiState], uno solo y en el hilo principal.
     */
    private val askedCovers = mutableSetOf<String>()

    /**
     * La biblioteca se colecta una sola vez y se reparte: es un flujo frío sobre tres consultas de
     * Room (los textos, los trozos y los resúmenes de lectura) y aquí lo miran dos ramas, la lista y
     * la ficha del texto con el que se sigue. Se comparte y no se convierte en estado con valor
     * inicial: una lista vacía de salida haría parpadear el mensaje de biblioteca vacía.
     */
    private val library: Flow<List<LibraryEntry>> = observeLibrary()
        .catch { failure -> Log.w(TAG, "no se pudo leer la biblioteca; el inicio se queda como estaba", failure) }
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), replay = 1)

    /**
     * La ficha del texto con el que se sigue leyendo, con su marcador y su lugar en el libro. Se vuelve
     * a pedir solo cuando cambia de texto: la biblioteca emite con cada sesión guardada, y volver a
     * observar la misma ficha en cada emisión costaría una consulta por bloque. El marcador no se queda
     * atrás por eso: la ficha emite sola con cada fragmento guardado, y cada emisión vuelve a mirar la
     * última palabra leída.
     */
    private val continueProgress: Flow<BookProgress?> = library
        .map { HomeMapping.continueCandidate(it)?.text?.id }
        .distinctUntilChanged()
        .flatMapLatest { textId -> if (textId == null) flowOf(null) else bookProgressOf(textId) }

    /** El nivel vigente del perfil (docs/07 §6), para el subtítulo de «Entrenar»; null sin fila. */
    private val currentLevel: Flow<LevelDefinition?> = profiles.observe(SessionLifecycle.LOCAL_PROFILE)
        .catch { failure ->
            Log.w(TAG, "no se pudo leer el perfil; «Entrenar» va sin nivel", failure)
            emit(null)
        }
        .map { profile -> profile?.let { p -> levelTable.levels.firstOrNull { it.id == p.currentLevel } } }
        .distinctUntilChanged()

    val uiState: StateFlow<HomeUiState> = combine(
        library.onEach { lookUpCovers(it) },
        continueProgress,
        resumable,
        currentLevel,
        coverPaths,
    ) { entries, progress, session, level, paths ->
        HomeMapping.state(entries, progress, session, level, covers = paths)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), HomeUiState())

    /**
     * El inicio ha pasado a primer plano: vuelve a mirar si hay sesión que retomar —al volver del
     * lector, la que había puede haberse cerrado— y después barre las pendientes. Lo llama la ruta en
     * cada `ON_RESUME`; ver el KDoc de la clase.
     */
    fun onResumed() {
        viewModelScope.launch {
            resumable.value = openSessionOrNull()
            applyPendingOutcomes()
        }
    }

    /**
     * Pide la portada de los textos que el inicio pinta y por los que todavía no se ha preguntado (G666). Cada
     * una se busca en su corrutina, sin esperar a las demás ni frenar la emisión de la biblioteca; la que se
     * encuentra entra en [coverPaths] y el inicio vuelve a pintarse con ella.
     */
    private fun lookUpCovers(entries: List<LibraryEntry>) {
        HomeMapping.coverTexts(entries)
            .filter { askedCovers.add(it.contentHash) }
            .forEach { text ->
                viewModelScope.launch {
                    coverPathOrNull(text)?.let { path -> coverPaths.update { it + (text.contentHash to path) } }
                }
            }
    }

    /**
     * La ruta de la portada real de [text], o null si no tiene o no se pudo mirar: un fallo se registra, se pinta
     * la generada y no sube a `viewModelScope`. La cancelación sí se relanza.
     */
    private suspend fun coverPathOrNull(text: TextRecord): String? = runCatching { covers.pathOf(text) }
        .onFailure { failure ->
            if (failure is CancellationException) throw failure
            Log.w(TAG, "no se pudo mirar la portada de un texto; se pinta la generada", failure)
        }
        .getOrNull()

    /**
     * La ficha del texto con el que se sigue, o null si no se puede leer: sin «Seguir leyendo», y el
     * resto del inicio igual. El `catch` va dentro del `flatMapLatest` para que un fallo de una ficha no
     * corte el flujo de fuera: al cambiar de texto se vuelve a intentar con la siguiente.
     */
    private fun bookProgressOf(textId: String): Flow<BookProgress?> = observeBookProgress(textId)
        .catch { failure ->
            Log.w(TAG, "no se pudo leer dónde va el texto con el que se sigue", failure)
            emit(null)
        }

    /**
     * [openSession], sin dejar que un fallo de la base suba a `viewModelScope`: se registra con su
     * excepción y no hay nada que retomar. La cancelación sí se relanza.
     */
    private suspend fun openSessionOrNull(): OpenSession? = runCatching { openSession() }
        .onFailure { failure ->
            if (failure is CancellationException) throw failure
            Log.w(TAG, "no se pudo mirar si hay sesión que retomar; el inicio sigue sin ofrecerla", failure)
        }
        .getOrNull()

    /**
     * La sesión que se puede retomar y, si tiene plan, por dónde va: el primer paso pendiente y cuántos
     * tiene el plan. Si entre mirar y preguntar por su paso se cerró, no hay nada que retomar.
     */
    private suspend fun openSession(): OpenSession? {
        val session = lifecycle.resumable()
        return when {
            session == null -> null
            session.planKind == SessionPlanKind.READING -> OpenSession(session)
            else -> when (val next = nextStep(session.id)) {
                is NextStepResult.Next ->
                    OpenSession(session, PlanProgress(next.destination.step.stepIndex, next.destination.total))
                NextStepResult.AllDone -> OpenSession(session, PlanProgress(nextStepIndex = null, stepCount = null))
                NextStepResult.Closed -> null
            }
        }
    }

    /**
     * El barrido de pendientes, entero aunque se limpie el ViewModel. Lo que haga se registra dentro
     * del bloque sin cancelación, para que un fallo después de salir del inicio también quede dicho.
     */
    private suspend fun applyPendingOutcomes() {
        withContext(NonCancellable + sweepDispatcher) {
            runCatching { applyPending() }
                .onSuccess { applied ->
                    if (applied.isNotEmpty()) Log.i(TAG, "aplicadas ${applied.size} sesiones pendientes")
                }
                .onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    Log.w(TAG, sweepFailureMessage(failure), failure)
                }
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L
        const val TAG = "Lectio"
    }
}

/**
 * Qué dice el registro cuando el barrido falla: la sesión que lo detuvo, si fue una, porque las que
 * vienen detrás esperan a que esa se pueda aplicar y sin su identificador no hay por dónde empezar.
 */
internal fun sweepFailureMessage(failure: Throwable): String = when (failure) {
    is PendingOutcomeException ->
        "el barrido de pendientes se detuvo en la sesión ${failure.sessionId}; las siguientes esperan"
    else -> "el barrido de pendientes falló antes de aplicar ninguna sesión"
}
