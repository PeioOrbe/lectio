package app.lectio.feature.strength

import android.util.Log
import app.lectio.domain.DeviceContext
import app.lectio.domain.strength.BatteryGuard
import app.lectio.domain.strength.CloseInterruptedStrengthSessions
import app.lectio.domain.strength.LiveRecording
import app.lectio.domain.strength.LiveSession
import app.lectio.domain.strength.StartStrengthSession
import app.lectio.domain.strength.StopStrengthSession
import app.lectio.domain.strength.StoppedStrengthSession
import app.lectio.domain.strength.StrengthRecorder
import app.lectio.domain.strength.TidyDefinitiveSessions
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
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
 * - **Los pitidos** (capa D, §6; G760): uno por rep y otro por serie cerrada, con [BeepPlayer], desde que empieza la
 *   grabación hasta que acaba. Aquí y no en la pantalla, por lo mismo que los vigilantes: suenan aunque la pantalla de
 *   grabación no esté delante, y una pantalla que se vuelve a crear no los duplica. Las señales no se repiten
 *   (`LiveSession.signals`), así que se escuchan desde el mismo momento en que la grabación existe.
 * - **Cerrar las preguntas del final** ([endQuestions]), al salir de «Sesión terminada»: en el ámbito del proceso,
 *   porque quien sale es una pantalla que se está destruyendo y su ámbito ya no acaba nada.
 * - **Ordenar lo de las sesiones definitivas** (`TidyDefinitiveSessions`, capa E, G768) en los dos momentos que son de
 *   la grabación: **se cancela al tocar «Grabar»**, antes de `StartStrengthSession` —la reserva de la sesión, que es lo
 *   que la pasada mira para no correr grabando, llega después de preparar la cámara, y cortar clips o borrar gigas le
 *   quita disco y red a una grabación que empieza—; y **se lanza cuando una parada vuelve definitiva**, en el ámbito
 *   del proceso, que es cuando una sesión pasa a tener clips que pedir y una grabación que se puede borrar. La otra
 *   vez que se lanza, al abrir Fuerza, es de su ViewModel.
 *
 * **Lo que no hace**: no decide nada de una sesión —eso es de los casos de uso de `:domain`— ni sobrevive a la muerte
 * del proceso, que deja la sesión abierta para [closeInterrupted]. No toca el encuadre: lo que pide la pantalla de
 * Fuerza con una grabación en curso, el controlador de la cámara lo apunta y lo cumple al parar
 * (`StrengthCameraController`). Tampoco sube nada: la subida va solo con la sección abierta (§4.4), en los ViewModels
 * de sus pantallas.
 */
@Singleton
@Suppress("LongParameterList") // los casos de uso de la grabación, los pitidos y el ámbito, cada uno con su nombre
class StrengthRecordingHost internal constructor(
    private val recorder: StrengthRecorder,
    private val startSession: StartStrengthSession,
    private val stopSession: StopStrengthSession,
    private val battery: BatteryGuard,
    private val closeInterruptedSessions: CloseInterruptedStrengthSessions,
    private val beeps: BeepPlayer,
    private val tidy: TidyDefinitiveSessions,
    private val scope: CoroutineScope,
) {
    /** El que usa Hilt: con un ámbito propio que dura lo que el proceso, y los pitidos con el `ToneGenerator`. */
    @Inject
    constructor(
        recorder: StrengthRecorder,
        startSession: StartStrengthSession,
        stopSession: StopStrengthSession,
        battery: BatteryGuard,
        closeInterruptedSessions: CloseInterruptedStrengthSessions,
        beeps: ToneBeepPlayer,
        tidy: TidyDefinitiveSessions,
    ) : this(recorder, startSession, stopSession, battery, closeInterruptedSessions, beeps, tidy, processScope())

    private val ends = MutableStateFlow<Map<String, RecordingEnd>>(emptyMap())
    private val watched = MutableStateFlow<Set<String>>(emptySet())
    private val lock = Mutex()

    /** La grabación en curso, ya empezada; null sin ninguna (`StrengthRecorder.active`). */
    val active: StateFlow<LiveRecording?>
        get() = recorder.active

    /**
     * La sesión en vivo de la última grabación parada, mientras pregunta sus dudas del final; null sin ninguna
     * (`StrengthRecorder.lastStopped`). La mira «Sesión terminada».
     */
    val lastStopped: StateFlow<LiveSession?>
        get() = recorder.lastStopped

    /**
     * Empieza a grabar con [device] —el de la pantalla al tocar «Grabar»— y devuelve la grabación, que ya es la
     * [active]; con una en curso, devuelve esa. Lanza lo que lance `StartStrengthSession`
     * (`CameraUnavailableException`, `IOException`). Cancelar a quien espera no cancela el arranque (KDoc de la clase).
     *
     * Antes de nada, **para la pasada que ordena las sesiones definitivas** y las que esperaban a ella
     * (`TidyDefinitiveSessions.cancel`): ver el KDoc de la clase.
     */
    suspend fun start(device: DeviceContext): LiveRecording {
        tidy.cancel()
        return scope.async {
            lock.withLock { startSession(device, scope) }.also(::watch)
        }.await()
    }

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

    /**
     * Se sale de «Sesión terminada» de [sessionId] (contrato de la capa D, §4.1): lo que siga sin contestar pasa a «sin
     * confirmar» (`LiveSession.endQuestions`), y su sesión en vivo deja de preguntar. No hace nada si esa sesión ya no
     * pregunta. Si no se pueden cerrar, se dice y se quedan pendientes: las cerrará `CloseInterruptedStrengthSessions`
     * cuando otra sesión deje de ser la que pregunta.
     */
    @Suppress("TooGenericExceptionCaught") // cerrar las preguntas no puede tumbar el proceso: se dice y se sigue
    fun endQuestions(sessionId: String) {
        val live = recorder.lastStopped.value?.takeIf { it.sessionId == sessionId } ?: return
        scope.launch {
            try {
                live.endQuestions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                warn("las preguntas de $sessionId no se pudieron cerrar", failure)
            }
        }
    }

    /** Los vigilantes de [recording] y sus pitidos, una sola vez aunque «Grabar» devuelva la que ya estaba en curso. */
    private fun watch(recording: LiveRecording) {
        val id = recording.sessionId
        if (id in watched.getAndUpdate { it + id }) return
        beep(recording)
        scope.launch { settle(id) { battery.watch(recording) } }
        scope.launch { settle(id) { stopSession.onCaptureFailure(recording) } }
    }

    /**
     * Los pitidos de [recording] (contrato §6), con [BeepRule], hasta que acaba. Se suscribe **en el acto**, antes de
     * volver: las señales no tienen réplica, y la que llegara antes de suscribirse no sonaría nunca. Lo que llega con
     * la parada —el vaciado del final— suena si todavía es de ahora, y lo decide la misma regla.
     */
    private fun beep(recording: LiveRecording) {
        val beeping = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            recording.live.signals.collect { signal ->
                BeepRule.beepFor(signal, recording.elapsedMicros())?.let(beeps::play)
            }
        }
        scope.launch {
            ending(recording.sessionId).first { it != null }
            beeping.cancel()
        }
    }

    /**
     * Lo que dio una de las tres paradas, si fue ella quien paró: la primera que llega se queda, y las demás traen lo
     * mismo, porque `StopStrengthSession` para una sola vez. Un fallo al parar es [RecordingEnd.Failed]: la sesión se
     * queda abierta, ya no es la activa, y la cierra [closeInterrupted] con lo que diga su fichero.
     *
     * Si la que se queda vuelve **definitiva**, se ordena lo de las definitivas ([tidyDefinitive]), una vez: las
     * demás paradas traen lo mismo y no la vuelven a lanzar.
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
        val before = ends.getAndUpdate { if (sessionId in it) it else it + (sessionId to end) }
        if (sessionId !in before && (end as? RecordingEnd.Stopped)?.session?.definitive == true) tidyDefinitive()
    }

    /**
     * Una pasada de `TidyDefinitiveSessions` en el ámbito del proceso: la pantalla que mira la parada se puede ir, y la
     * pasada sigue. No lanza (su KDoc), y si algo se le escapara, se dice y se sigue: lo que no hizo se hará la próxima
     * vez que se abra Fuerza.
     */
    @Suppress("TooGenericExceptionCaught") // ordenar no puede tumbar el proceso: se dice y se sigue
    private fun tidyDefinitive() {
        scope.launch {
            try {
                tidy()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                warn("no se pudo ordenar lo de las sesiones definitivas", failure)
            }
        }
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
