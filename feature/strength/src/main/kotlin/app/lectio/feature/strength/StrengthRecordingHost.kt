package app.lectio.feature.strength

import android.util.Log
import app.lectio.domain.DeviceContext
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.CloseInterruptedStrengthSessions
import app.lectio.domain.strength.LiveRecording
import app.lectio.domain.strength.StartStrengthSession
import app.lectio.domain.strength.StopStrengthSession
import app.lectio.domain.strength.StoppedStrengthSession
import app.lectio.domain.strength.StrengthRecorder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * **Lo que de una grabación vive en el proceso y no en una pantalla** (fase 12, G750; contrato de la capa B §8.2). La
 * grabación es del proceso —la cámara tiene su propio `LifecycleOwner` (§4.1) y [StrengthRecorder] la guarda en
 * `active`—, y lo que la acompaña tiene que vivir lo mismo que ella, no lo que viva un ViewModel:
 *
 * - **El ámbito de la grabación.** `StartStrengthSession` corre en él las corrutinas de [LiveRecording] —los
 *   reintentos del directo, los huecos que se guardan—, y su KDoc pide uno del proceso: con el de un ViewModel, salir
 *   de la pantalla a mitad dejaría de guardar los cortes del directo. Es un [SupervisorJob]: un fallo no tumba a los
 *   demás.
 * - **Los dos vigilantes**, que se ponen al empezar y no al pintar la pantalla de grabación: la batería
 *   ([BatteryGuard.watch], que para con `INTERRUPTED_BATTERY` al 2 % sin cargar) y el primer fallo de la captura
 *   ([StopStrengthSession.onCaptureFailure], `INTERRUPTED_CAMERA` o `INTERRUPTED_STORAGE`). Si la actividad se destruye
 *   con la grabación en marcha, siguen mirando.
 * - **Empezar** también corre aquí, y el que pide solo espera ([start]): desde que la cámara está lista
 *   `StartStrengthSession` no se cancela, y si a quien tocó «Grabar» lo cancelaran a mitad la grabación quedaría sin
 *   sus vigilantes. La pantalla de Fuerza la encuentra después en [active].
 * - **Parar** ([stop]), por lo mismo: `StopStrengthSession` es una sola vez y entera, y cómo acabó se publica en
 *   [ending] para la pantalla que esté mirando, venga la parada del usuario, de la batería o de la cámara.
 * - **Cerrar las interrumpidas** ([closeInterrupted]) va bajo el **mismo cerrojo** que empezar. Si no, una sesión que
 *   se está abriendo —ya con fila y todavía no activa— podría leerse como abierta justo después de que
 *   `activeSessionId` se mirara sin ella, y se cerraría como interrumpida por el proceso con la grabación en marcha.
 *
 * **Lo que no hace**: no decide nada de una sesión —eso es de los casos de uso de `:domain`— ni sobrevive a la muerte
 * del proceso, que deja la sesión abierta para [closeInterrupted]. No toca el encuadre: lo que pide la pantalla de
 * Fuerza con una grabación en curso, el controlador de la cámara lo apunta y lo cumple al parar
 * (`StrengthCameraController`). Tampoco sube nada: la subida va solo con la sección abierta (§4.4), en los ViewModels
 * de sus pantallas.
 */
@Singleton
class StrengthRecordingHost internal constructor(
    private val recorder: StrengthRecorder,
    private val startSession: StartStrengthSession,
    private val stopSession: StopStrengthSession,
    private val battery: BatteryGuard,
    private val closeInterruptedSessions: CloseInterruptedStrengthSessions,
    private val scope: CoroutineScope,
) {
    /** El que usa Hilt: con un ámbito propio que dura lo que el proceso. */
    @Inject
    constructor(
        recorder: StrengthRecorder,
        startSession: StartStrengthSession,
        stopSession: StopStrengthSession,
        battery: BatteryGuard,
        closeInterruptedSessions: CloseInterruptedStrengthSessions,
    ) : this(recorder, startSession, stopSession, battery, closeInterruptedSessions, processScope())

    private val ends = MutableStateFlow<Map<String, RecordingEnd>>(emptyMap())
    private val watched = MutableStateFlow<Set<String>>(emptySet())
    private val lock = Mutex()

    /** La grabación en curso, ya empezada; null sin ninguna (`StrengthRecorder.active`). */
    val active: StateFlow<LiveRecording?>
        get() = recorder.active

    /**
     * Empieza a grabar con [device] —el de la pantalla al tocar «Grabar»— y devuelve la grabación, que ya es la
     * [active]; con una en curso, devuelve esa. Lanza lo que lance `StartStrengthSession`
     * (`CameraUnavailableException`, `IOException`). Cancelar a quien espera no cancela el arranque (KDoc de la clase).
     */
    suspend fun start(device: DeviceContext): LiveRecording = scope.async {
        lock.withLock { startSession(device, scope) }.also(::watch)
    }.await()

    /** «Mantén pulsado para parar»: para una sola vez, aunque ya la esté parando la batería o la cámara. */
    fun stop(recording: LiveRecording) {
        scope.launch { settle(recording.sessionId) { stopSession(recording) } }
    }

    /** Cómo acabó la grabación de [sessionId]; null mientras no ha acabado o si no es de este proceso. */
    fun ending(sessionId: String): Flow<RecordingEnd?> = ends.map { it[sessionId] }.distinctUntilChanged()

    /**
     * Cierra las sesiones abiertas que no son la que se graba o se está abriendo (`CloseInterruptedStrengthSessions`):
     * las que dejó el proceso al morir, y la que no se pudo parar en orden. Devuelve sus ids.
     */
    suspend fun closeInterrupted(): List<String> = lock.withLock { closeInterruptedSessions(recorder.activeSessionId) }

    /** Los dos vigilantes de [recording], una sola vez aunque «Grabar» devuelva la que ya estaba en curso. */
    private fun watch(recording: LiveRecording) {
        val id = recording.sessionId
        if (id in watched.getAndUpdate { it + id }) return
        scope.launch { settle(id) { battery.watch(recording) } }
        scope.launch { settle(id) { stopSession.onCaptureFailure(recording) } }
    }

    /**
     * Lo que dio una de las tres paradas, si fue ella quien paró: la primera que llega se queda, y las demás traen lo
     * mismo, porque `StopStrengthSession` para una sola vez. Un fallo al parar es [RecordingEnd.Failed]: la sesión se
     * queda abierta, ya no es la activa, y la cierra [closeInterrupted] con lo que diga su fichero.
     */
    @Suppress("TooGenericExceptionCaught") // cualquier fallo de la parada es «no se paró en orden», y se dice
    private suspend fun settle(
        sessionId: String,
        stop: suspend () -> StoppedStrengthSession?,
    ) {
        val end = try {
            stop()?.let(RecordingEnd::Stopped) ?: return
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            warn("la grabación $sessionId no se pudo parar en orden", failure)
            RecordingEnd.Failed
        }
        ends.update { if (sessionId in it) it else it + (sessionId to end) }
    }

    private companion object {
        const val TAG = "LectioStrength"

        /** El de la grabación: del proceso, con un fallo inesperado a logcat en vez de tumbarlo. */
        fun processScope(): CoroutineScope = CoroutineScope(
            SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, failure ->
                warn("fallo inesperado en la grabación de la fuerza", failure)
            },
        )

        /** A logcat con el tipo y sin el mensaje. En los tests de JVM `Log` no existe, y no se cae por eso. */
        fun warn(
            message: String,
            failure: Throwable,
        ) {
            runCatching { Log.w(TAG, "$message: ${failure.javaClass.name}") }
        }
    }
}

/** Cómo acabó una grabación de este proceso (`StrengthRecordingHost.ending`). */
sealed interface RecordingEnd {
    /** Se paró en orden: lo que enseña «Sesión terminada». */
    data class Stopped(val session: StoppedStrengthSession) : RecordingEnd

    /**
     * No se pudo parar en orden (`camera.stop` falló): la sesión sigue abierta y la cierra
     * `CloseInterruptedStrengthSessions` con lo que diga su fichero.
     */
    data object Failed : RecordingEnd
}
