package app.lectio.feature.strength

import androidx.camera.core.SurfaceRequest
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.DeviceContext
import app.lectio.domain.strength.ApplyFilePass
import app.lectio.domain.strength.DeviceStatus
import app.lectio.domain.strength.FilePassOutcome
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.PcStatus
import app.lectio.domain.strength.SessionFilePass
import app.lectio.domain.strength.StrengthPreflight
import app.lectio.domain.strength.StrengthSettingsRepository
import app.lectio.domain.strength.StrengthTimer
import app.lectio.domain.strength.TidyDefinitiveSessions
import app.lectio.engine.strength.DiscWidths
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La sección de la fuerza (fase 12, G807; contrato de la capa B §6.1): el encuadre, el PC, la batería, «Grabar» y las
 * últimas sesiones. Es la raíz de la sección: su entrada está en la pila mientras la sección está abierta, debajo de
 * «Grabando», de «Sesión terminada» y de «El PC».
 *
 * Lo que hace al pasar a primer plano ([onResume]), y por qué ahí:
 * - **Si hay una grabación en curso, va a ella** y no hace nada más: la sección se puede volver a abrir con la
 *   grabación en marcha —el acceso directo de Lectio dev la abre encima de lo que haya, con la actividad viva (G761,
 *   L6-2)—, y la pantalla de grabación es la única desde la que se para.
 * - **Cierra las interrumpidas** (`CloseInterruptedStrengthSessions`, por [StrengthRecordingHost.closeInterrupted]),
 *   que es lo que el contrato pide al abrir la sección: las que dejó el proceso al morir y la que no se pudo parar.
 * - **Pregunta al PC** (`PcStatus`) y mira la batería y el espacio (`StrengthPreflight`): avisos que no impiden nada.
 * - **Si responde el PC de verdad, sube lo pendiente** (§4.4), una a la vez y de la más vieja a la más nueva, en este
 *   ViewModel y no en el proceso: **solo con la sección abierta**, porque un fichero de gigas en segundo plano pide un
 *   servicio en primer plano, que es de la capa E. La pasada sigue con «Sesión terminada» o «El PC» encima —esta
 *   entrada sigue en la pila— y acaba al cerrar la sección, al tocar «Grabar» —el directo necesita la Wi-Fi— o cuando
 *   el PC deja de responder. Con la app en segundo plano sigue solo mientras el sistema deje vivo el proceso: no hay
 *   servicio en primer plano que la sostenga. Lo que se corta a mitad no se pierde: la subida es reanudable y el PC
 *   guarda lo que le llega. **Al modo de prueba no se le sube nada, ni se le ordena** ([takesUploads], L4-2): aunque
 *   responda, no es el de verdad, y las sesiones de verdad se quedarían en su carpeta.
 * - **Detrás de la subida, la pasada del fichero** (`ApplyFilePass`, capa C): recoge lo que el PC vio al analizar
 *   cada grabación que ya tiene entera y lo aplica con las reglas del directo; si el análisis llega hasta el final, el
 *   registro de esa sesión se hace definitivo. Va **entre** la subida y el orden de las definitivas: lo que sube ahora
 *   el PC lo analiza después, y una sesión que la pasada hace definitiva se ordena en la misma vuelta. Con el modo de
 *   prueba no corre, y grabando tampoco.
 * - **Y detrás, ordena lo de las sesiones definitivas** (`TidyDefinitiveSessions`, capa E, G825): sus clips en el PC
 *   y, con todos, el borrado de la grabación entera, en el PC y en la tableta. Va **después** de la subida, en la misma
 *   pasada: las dos hablan con el mismo PC, y cortar clips de gigas mientras se suben otros gigas no le hace bien a
 *   ninguna de las dos. «Grabar» la para con la subida (y `StrengthRecordingHost` la cancela antes de empezar). Sin
 *   nada que ordenar no le pregunta nada al PC, así que abrir Fuerza no cuesta más por esto.
 * - **Y lo vuelve a intentar sola** (22-10-2026, [RETRY_MILLIS]): con el PC sin responder, le vuelve a preguntar cada
 *   30 s mientras la sección siga en primer plano y no se grabe, sin vaciar la tarjeta ni cerrar interrumpidas otra
 *   vez; y con una subida que el PC todavía analiza, vuelve a pedir su análisis cada 30 s. Antes, enchufar el cable o
 *   abrir el servicio con Fuerza ya abierta dejaba «El PC no responde» hasta tocar «Volver a probar», y el registro de
 *   una grabación analizada no llegaba hasta salir y volver a entrar. Al salir de primer plano, al tocar «Grabar» y al
 *   tocar «Volver a probar» el reintento pendiente se cancela.
 *
 * **El encuadre**: se pide abierto en primer plano con el permiso concedido, y cerrado sin él, al salir de primer plano
 * y al destruirse. **También con la grabación empezándose o en marcha**: lo que se pide entonces, el controlador de la
 * cámara lo apunta y lo cumple al parar (`StrengthCameraController`), así que el códec no se toca y, al acabar, la
 * cámara no vuelve a un encuadre que nadie mira. Con una grabación en curso, al volver no se pide abrirlo: se va a
 * ella.
 *
 * **Lo único que escribe es la sesión que empieza** ([start]); la subida y el cierre de las interrumpidas los escriben
 * sus casos de uso.
 *
 * **Los discos** (capa C2a): si a los de los ajustes les falta lo que el PC necesita para leer la carga, la pantalla lo
 * avisa antes de grabar, al día con los ajustes (`DiscWidths.check`). Avisa y no impide nada: la carga se preguntará.
 */
@HiltViewModel
// lo que la pantalla junta —la grabación, sus listas, el PC, el dispositivo, sus tres pasadas de fondo, su encuadre y
// los discos—, cada uno con su nombre: repartirlo en un objeto lo escondería. Y las funciones son las de un solo ciclo
// de vida —primer plano, el PC, la subida, la pasada, el reintento—: sacarlas a otra clase sería repartirlo
@Suppress("LongParameterList", "TooManyFunctions")
class StrengthViewModel internal constructor(
    private val host: StrengthRecordingHost,
    private val recordings: StrengthRecordings,
    private val pcStatus: PcStatus,
    private val device: DeviceStatus,
    private val tidy: TidyDefinitiveSessions,
    private val viewfinder: StrengthViewfinder,
    private val filePass: ApplyFilePass,
    private val settings: StrengthSettingsRepository,
    private val timer: StrengthTimer,
) : ViewModel() {
    /**
     * El que usa Hilt, con el encuadre de la cámara de verdad: uno propio, del que esta pantalla es dueña
     * ([ControllerViewfinder]). El ascenso a [StrengthViewfinder] no es decorativo: sin él, la delegación vuelve a
     * resolver a **este mismo** constructor, que es la sobrecarga más específica, y el compilador lo rechaza con un
     * ciclo (como en `SettingsViewModel`).
     */
    @Inject
    internal constructor(
        host: StrengthRecordingHost,
        recordings: StrengthRecordings,
        pcStatus: PcStatus,
        device: DeviceStatus,
        tidy: TidyDefinitiveSessions,
        viewfinder: ControllerViewfinder,
        filePass: ApplyFilePass,
        settings: StrengthSettingsRepository,
        timer: StrengthTimer,
    ) : this(host, recordings, pcStatus, device, tidy, viewfinder as StrengthViewfinder, filePass, settings, timer)

    private val preflight = StrengthPreflight(device)
    private val local = MutableStateFlow(Local())
    private val mutableRecording = MutableStateFlow<String?>(null)

    /**
     * La grabación a la que hay que ir, hasta que la navegación la recoge ([onRecordingHandled]): la que acaba de
     * empezar o la que ya estaba en curso al volver a la sección. Va aparte del estado, como en `ExperimentsViewModel`.
     */
    val recordingSession: StateFlow<String?> = mutableRecording.asStateFlow()

    /** Lo que pinta el encuadre; null cerrado o abriéndose. La ruta se lo da a `CameraXViewfinder`. */
    val viewfinderRequest: StateFlow<SurfaceRequest?> = viewfinder.request

    // La zona se lee aquí, al pintar la lista, y no en la pantalla: las capturas pasan horas ya convertidas.
    private val recent: Flow<RecentSessions> =
        combine(recordings.recent(RECENT_LIMIT), recordings.progress, host.active) { rows, progress, active ->
            StrengthMapping.recent(rows, progress, active?.sessionId, ZoneId.systemDefault())
        }.catch { emit(RecentSessions.Failed) }

    /** Qué les falta a los discos de los ajustes para que el PC lea la carga; sin ajustes, nada que avisar. */
    private val discsWarning: Flow<DiscsWarning?> = settings.preferences
        .map { StrengthMapping.discsWarning(DiscWidths.check(it.barWeightKg, it.discs)) }
        .catch { emit(null) }

    val uiState: StateFlow<StrengthUiState> = combine(
        local,
        recent,
        viewfinder.request.map { it != null }.distinctUntilChanged(),
        viewfinder.failed,
        discsWarning,
    ) { now, rows, showing, failed, discs ->
        StrengthUiState(
            viewfinder = StrengthMapping.viewfinder(now.access, showing, failed),
            pc = now.pc,
            battery = now.battery,
            lowStorage = now.lowStorage,
            starting = now.starting,
            startFailure = now.startFailure,
            recent = rows,
            discsWarning = discs,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, StrengthUiState())

    private var resumed = false
    private var refreshing: Job? = null
    private var uploading: Job? = null
    private var retrying: Job? = null

    /** Lo que la ruta sabe del permiso de la cámara, cada vez que cambia o se vuelve a mirar. */
    fun onCameraAccess(access: CameraAccess) {
        local.update { it.copy(access = access) }
        if (resumed) syncViewfinder()
    }

    /** En primer plano: ver el KDoc de la clase. */
    fun onResume() {
        resumed = true
        val active = host.active.value
        if (active != null) {
            mutableRecording.value = active.sessionId
            return
        }
        syncViewfinder()
        refresh()
    }

    /** Fuera de primer plano: ya no se quiere el encuadre, se esté grabando o no (ver el KDoc de la clase). */
    fun onPause() {
        resumed = false
        retrying?.cancel()
        viewfinder.close()
    }

    fun onIntent(intent: StrengthIntent) {
        when (intent) {
            StrengthIntent.RetryPc -> refresh()
            StrengthIntent.RetryViewfinder -> if (resumed) syncViewfinder()
            // los demás los resuelve la ruta: «Grabar» necesita el dispositivo, el permiso y los ajustes del sistema
            // necesitan la actividad, y el resto es navegación
            StrengthIntent.Record,
            StrengthIntent.AllowCamera,
            StrengthIntent.OpenAppSettings,
            is StrengthIntent.Exit,
            -> Unit
        }
    }

    /**
     * «Grabar» con [device], el del momento del toque. No hace nada sin permiso de cámara ni si ya está empezando: un
     * doble toque no abre dos (y `StartStrengthSession` devolvería la misma). Antes, **para la subida** que hubiera: el
     * directo de la sesión nueva necesita la Wi-Fi, y la subida se reanuda desde donde iba.
     */
    @Suppress("TooGenericExceptionCaught") // cualquier fallo al empezar es «no se pudo empezar», y se dice por qué
    fun start(device: DeviceContext) {
        val now = local.value
        if (now.starting || now.access != CameraAccess.GRANTED) return
        uploading?.cancel()
        retrying?.cancel()
        local.update { it.copy(starting = true, startFailure = null) }
        viewModelScope.launch {
            try {
                val recording = host.start(device)
                local.update { it.copy(starting = false) }
                mutableRecording.value = recording.sessionId
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // no empezó: se dice por qué, y el encuadre vuelve, que `prepare` pudo dejar la cámara en otro estado
                local.update { it.copy(starting = false, startFailure = StrengthMapping.startFailure(failure)) }
                if (resumed) syncViewfinder()
            }
        }
    }

    /** La navegación ya fue a la grabación: no hay que volver a ir. */
    fun onRecordingHandled() {
        mutableRecording.value = null
    }

    override fun onCleared() {
        viewfinder.close()
    }

    /**
     * Pide el encuadre con el permiso concedido y lo da por no querido sin él: sin permiso el controlador lo enlazaría
     * igual y no llegaría imagen (`StrengthCameraController`).
     */
    private fun syncViewfinder() {
        if (local.value.access == CameraAccess.GRANTED) viewfinder.open() else viewfinder.close()
    }

    /**
     * Las interrumpidas, el PC, la batería y, si el PC responde, la subida de lo pendiente y lo de las definitivas
     * (ver el KDoc de la clase).
     */
    private fun refresh() {
        refreshing?.cancel()
        retrying?.cancel()
        val warnings = preflight()
        local.update {
            it.copy(
                pc = null,
                battery = StrengthMapping.battery(device.batteryPercent(), warnings),
                lowStorage = warnings.lowStorage,
            )
        }
        refreshing = viewModelScope.launch {
            quietly { host.closeInterrupted() }
            askPc()
        }
    }

    /**
     * Pregunta al PC y actúa según conteste: si responde el de verdad, sube lo pendiente; si no responde, lo vuelve a
     * intentar dentro de un rato (ver el KDoc de la clase). Los demás estados —sin emparejar, el token, otra red— no
     * cambian solos, y no se reintentan.
     */
    private suspend fun askPc() {
        val pc = quietly { pcStatus() } ?: PcState.Unreachable
        local.update { it.copy(pc = pc) }
        when {
            pc.takesUploads() -> uploadPending()
            pc == PcState.Unreachable -> retryLater { askPc() }
        }
    }

    /**
     * Una pasada por lo pendiente, si no hay otra en marcha (ver el KDoc de la clase): sigue mientras no se grabe ni se
     * esté empezando. Detrás, en la misma pasada, recoge lo que el PC ya analizó de las subidas (`ApplyFilePass`) y
     * ordena lo de las sesiones definitivas (`TidyDefinitiveSessions`), que no lanzan y que, si se graba o se empieza
     * a grabar, no corren.
     */
    private fun uploadPending() {
        if (uploading?.isActive == true) return
        uploading = viewModelScope.launch {
            recordings.uploadPending { host.active.value == null && !local.value.starting }
            val passed = if (local.value.starting) null else quietly { filePass() }
            quietly { tidy() }
            if (passed.leavesWorkInThePc()) retryLater { uploadPending() }
        }
    }

    /**
     * [action] dentro de [RETRY_MILLIS], si para entonces la sección sigue en primer plano y no se graba ni se está
     * empezando. Uno a la vez: el siguiente sustituye al que esperaba.
     */
    private fun retryLater(action: suspend () -> Unit) {
        retrying?.cancel()
        retrying = viewModelScope.launch {
            timer.await(RETRY_MILLIS)
            if (resumed && host.active.value == null && !local.value.starting) action()
        }
    }

    /** Lo que se recuerda entre lecturas: el permiso, lo último del PC y del dispositivo, y si se está empezando. */
    private data class Local(
        val access: CameraAccess = CameraAccess.UNKNOWN,
        val pc: PcState? = null,
        val battery: BatteryView = BatteryView(percent = null, charging = false, low = false),
        val lowStorage: Boolean = false,
        val starting: Boolean = false,
        val startFailure: StartFailure? = null,
    )

    companion object {
        /** Las sesiones de la lista 🟦 (G807): las de una o dos semanas; las demás, en «Todas las sesiones». */
        const val RECENT_LIMIT = 5

        /**
         * Cada cuánto se vuelve a preguntar al PC que no responde, y a pedir el análisis que todavía hace 🟦
         * (22-10-2026). Treinta segundos: enchufar el cable o abrir el servicio se nota antes de un minuto, y la pasada
         * de un fichero de once minutos tardó siete en la gráfica, así que pedirla más a menudo no la acelera.
         */
        const val RETRY_MILLIS = 30_000L
    }
}

/** Si el PC se quedó analizando alguna subida: en la cola o a medias. Sin pasada, o sin nada así, no. */
private fun FilePassOutcome?.leavesWorkInThePc(): Boolean = this is FilePassOutcome.Ran &&
    sessions.values.any { it == SessionFilePass.QUEUED || it == SessionFilePass.RUNNING }

/**
 * [block], o null si falla: lo que lee la sección no puede tumbar el proceso desde `viewModelScope`, y una lectura que
 * falla se dice en la pantalla (el PC «no responde», la lista «no se pudo leer»). La cancelación sigue su camino.
 */
@Suppress("TooGenericExceptionCaught") // ver el KDoc: cualquier fallo de una lectura es «no se pudo», y se dice
internal suspend fun <T> quietly(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (ignored: Exception) {
    null
}
