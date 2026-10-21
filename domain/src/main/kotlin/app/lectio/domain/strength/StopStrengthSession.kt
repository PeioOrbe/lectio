package app.lectio.domain.strength

import app.lectio.core.model.StrengthDefinitions
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import java.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Parar una sesión de fuerza (fase 12, contrato de la capa B, §4.3 y §8.2, y de la capa D, §4.3), en este orden:
 *
 * 1. `camera.stop`, que vacía el códec y cierra el fichero.
 * 2. Deja de mandar y de reconectar ([LiveRecording.close]); lo que el PC manda por la última conexión sigue llegando.
 * 3. El `stop` del directo, con su `ack` final esperado hasta [FINAL_ACK_TIMEOUT_MILLIS].
 * 4. **Lo último del PC, a la sesión en vivo** ([EventRelay.drain]): con `ack` final, hasta que su `FinalAck` —que va
 *    en el flujo detrás de todo lo que el PC mandó antes, también el `progress` final— llega al actor; sin él, la
 *    conexión se cancela y se espera a que su flujo se acabe. Como mucho `EventRelay.DRAIN_WAIT_MILLIS`.
 * 5. **El final, al actor**, detrás de todo lo anterior: cierra la serie abierta con sus dudas al final, pasa al final
 *    las del descanso que nadie contestó y dice cómo acabó lo contado en vivo.
 * 6. Si hace falta subir la grabación (G746, [uploadStateAfterStop], sin cambios) y `finish` de la fila.
 * 7. **`markDefinitive`** solo con todas las condiciones de [notDefinitive]; si no, el registro sigue `PROVISIONAL` y
 *    lo hará definitivo la pasada del fichero (capas C y E).
 * 8. La sesión en vivo sigue contestando las dudas del final ([StrengthRecorder.lastStopped]), y la grabación deja de
 *    ser la activa.
 *
 * **`NOT_NEEDED` solo si el PC tiene una copia exacta** (G746): una sola conexión, ningún hueco y el `ack` final a
 * tiempo con un SHA-256 **igual** al del fichero de la tableta. Con las tres cosas, el `live-1.lfz` del PC es el
 * fichero de la tableta byte a byte (`protocol.md` §3.3), y subirlo otra vez sería gastar gigas. En cualquier otro
 * caso, `PENDING`: sin directo, con un corte, con un `ack` que no llegó o con un SHA-256 distinto. **Sin ningún
 * fotograma escrito**, tampoco hay nada que subir —un toque en «Grabar» y otro en «Parar» antes del primer fotograma
 * clave deja solo la cabecera—, y es `NOT_NEEDED` con la duración nula: subir una cabecera sería un intento sin nada
 * que analizar. Lo que no hace nunca es borrar la grabación: eso es de la capa E, con el registro definitivo.
 *
 * Para **una sola vez** aunque lo pidan a la vez el usuario, la batería ([BatteryGuard]) y un fallo de la cámara
 * ([onCaptureFailure]): el primero manda y los demás reciben lo mismo. Y para entera aunque cancelen a quien la pidió,
 * porque una cámara que no se para sigue grabando y una fila que no se cierra se daría luego por interrumpida.
 *
 * Si `camera.stop` falla, el fallo sube y la sesión se queda abierta: ya no es la activa, su sesión en vivo se para
 * sin preguntar nada, y la cierra [CloseInterruptedStrengthSessions] con lo que diga su fichero, dudas incluidas.
 */
class StopStrengthSession(
    private val recorder: StrengthRecorder,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        recording: LiveRecording,
        endReason: StrengthEndReason = StrengthEndReason.USER_STOPPED,
    ): StoppedStrengthSession = recording.stopOnce { withContext(NonCancellable) { stop(recording, endReason) } }

    /**
     * Espera al primer fallo de la captura y para con su motivo (`INTERRUPTED_CAMERA` o `INTERRUPTED_STORAGE`, §4.1);
     * null si la grabación se paró antes por otra cosa.
     */
    suspend fun onCaptureFailure(recording: LiveRecording): StoppedStrengthSession? {
        val status = recording.status.first { it.failure != null || !it.recording }
        return status.failure?.let { invoke(recording, it.endReason) }
    }

    private suspend fun stop(
        recording: LiveRecording,
        endReason: StrengthEndReason,
    ): StoppedStrengthSession {
        var parked = false
        try {
            val outcome = recorder.camera.stop()
            val link = recording.close()
            val ack = finalAck(link, outcome)
            recording.relay.drain(link.channel, finalAck = ack?.final == true)
            val live = recording.live.finish() ?: LiveOutcome.NOTHING
            val upload = uploadStateAfterStop(link, ack, outcome)
            // El último recuento, aunque ya estuviera: los que se guardan en el acto pueden ir un paso por detrás.
            recorder.sessions.setLiveGapCount(recording.sessionId, link.gaps)
            recorder.sessions.finish(
                id = recording.sessionId,
                endedAt = clock.instant(),
                endReason = endReason,
                recordedDurationMicros = outcome.recordedDurationMicros,
                uploadState = upload,
            )
            val definitive = notDefinitive(upload, outcome, link, live).isEmpty() && markDefinitive(recording, live)
            recorder.park(recording.live)
            parked = true
            return StoppedStrengthSession(
                sessionId = recording.sessionId,
                endReason = endReason,
                recordedDurationMicros = outcome.recordedDurationMicros,
                uploadState = upload,
                liveGapCount = link.gaps,
                sets = live.sets,
                pendingDoubts = live.pending,
                unreliable = live.unreliable,
                definitive = definitive,
                analyzed = live.analyzer != null,
            )
        } finally {
            recording.dispose()
            if (!parked) recording.live.cancel()
            recorder.release(recording)
        }
    }

    /**
     * El `ack` final de la última conexión, si sigue abierta y tiene su cabecera; null si no se pudo pedir o no llegó.
     */
    private suspend fun finalAck(
        link: LinkSummary,
        outcome: RecordingOutcome,
    ): LiveAck? = link.channel
        ?.takeIf { link.headerSent && it.state.value == LiveState.Open }
        ?.stop(outcome.recordedDurationMicros, outcome.records, outcome.bytes, FINAL_ACK_TIMEOUT_MILLIS)

    /**
     * El registro de la sesión, definitivo con el analizador que lo dio. Si no se puede escribir, sigue provisional
     * —lo dirá la pasada del fichero— y la parada acaba igual: la fila ya está cerrada.
     */
    private suspend fun markDefinitive(
        recording: LiveRecording,
        live: LiveOutcome,
    ): Boolean {
        val analyzer = live.analyzer ?: return false
        return attempt {
            recorder.liveStore.markDefinitive(
                recording.sessionId,
                clock.instant(),
                analyzer.id,
                analyzer.thresholdsHash,
            )
        }.isSuccess
    }

    companion object {
        /** Cuánto se espera el `ack` final del PC tras `stop` 🟦 (§4.3). */
        const val FINAL_ACK_TIMEOUT_MILLIS = 10_000L

        /**
         * El principio del `id` de un analizador del modo de prueba (`pc/fuerza/protocol.md` §3.4): lo que manda es un
         * guion y no una medida, y una sesión analizada por él no se hace definitiva nunca.
         *
         * Es **un alias** de [StrengthDefinitions.REPLAY_ANALYZER_PREFIX], que es donde vive desde la capa E porque lo
         * miran la parada y el panel, y tienen que decir lo mismo (G309, G766). Queda para quien todavía lo nombra por
         * aquí —«Sesión terminada»—; lo nuevo nombra el de `:core:model`.
         */
        const val REPLAY_ANALYZER_PREFIX = StrengthDefinitions.REPLAY_ANALYZER_PREFIX
    }
}

/** Cómo quedó una sesión al pararla: lo que enseña «Sesión terminada». */
data class StoppedStrengthSession(
    val sessionId: String,
    val endReason: StrengthEndReason,
    /** El `ptsMicros` del último fotograma escrito; null si no se escribió ninguno. */
    val recordedDurationMicros: Long?,
    /** `NOT_NEEDED` si el PC la tiene entera; `PENDING` si falta subirla. */
    val uploadState: StrengthUploadState,
    val liveGapCount: Int,
    /** Las series que salieron del directo, en su orden y con sus reps; ninguna si no hubo análisis. */
    val sets: List<LiveSet>,
    /**
     * Las dudas que quedan por contestar, todas del final, en el orden en que se preguntan. Contestarlas va por
     * [AnswerStrengthDoubt]; la vista al día, en la sesión en vivo ([StrengthRecorder.lastStopped]).
     */
    val pendingDoubts: List<LiveDoubt>,
    /** Las dudas del detector pasaron del tope: «poco fiable». */
    val unreliable: Boolean,
    /** El registro quedó definitivo al parar; si no, es provisional hasta la pasada del fichero. */
    val definitive: Boolean,
    /** Hubo análisis en vivo: llegó un analizador. Sin él, «sin analizar» y «todavía no se analiza». */
    val analyzed: Boolean,
)

/**
 * La regla de G746, sola para poder probarla fila a fila: `NOT_NEEDED` con una sola conexión, ningún hueco y un `ack`
 * **final** con el SHA-256 del fichero de la tableta (en mayúsculas o minúsculas, que son el mismo); `PENDING` si falta
 * cualquiera de las tres. Y `NOT_NEEDED` también sin ningún fotograma escrito, porque entonces no hay nada que subir.
 */
internal fun uploadStateAfterStop(
    link: LinkSummary,
    ack: LiveAck?,
    outcome: RecordingOutcome,
): StrengthUploadState {
    val nothingRecorded = outcome.recordedDurationMicros == null
    val oneCleanConnection = link.connections == 1 && link.gaps == 0
    val exactCopy = ack != null && ack.final && ack.sha256.equals(outcome.sha256, ignoreCase = true)
    return if (nothingRecorded || (oneCleanConnection && exactCopy)) {
        StrengthUploadState.NOT_NEEDED
    } else {
        StrengthUploadState.PENDING
    }
}

/**
 * Por qué el registro en vivo de una sesión no queda definitivo al parar: una razón por condición ([notDefinitive]).
 */
internal enum class NotDefinitive {
    /** El PC no tiene una copia exacta de la grabación: hay que subirla, y su pasada dará el registro. */
    UPLOAD_NEEDED,

    /** No se grabó ningún fotograma: no hay nada que registrar. */
    NOTHING_RECORDED,

    /** No llegó ningún analizador: no hubo análisis en vivo. */
    NOT_ANALYZED,

    /** El analizador es el del modo de prueba, que reproduce un guion. */
    REPLAY,

    /**
     * El analizador es un detector todavía sin calibrar (capa C1, [StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX]):
     * sus series cuentan como provisionales, y la grabación se guarda para calibrar y volver a analizar.
     */
    UNCALIBRATED,

    /** Algún mensaje del PC no se entendió, o llegó sin el analizador de su conexión. */
    MALFORMED,

    /** Alguna rep o alguna lectura rompió la promesa del `progress`. */
    PROMISE_BROKEN,

    /** Llegó otro analizador: desde ahí no se usó nada. */
    ANALYZER_CONFLICT,

    /** Algo de lo contado no se pudo aplicar o escribir. */
    NOT_WRITTEN,

    /** El directo tuvo más de una conexión, o ninguna. */
    NOT_ONE_CONNECTION,

    /** El directo tuvo algún hueco. */
    GAPS,

    /** El último `progress` no llega a la duración grabada: puede faltar algo del final. */
    NOT_ANALYZED_TO_END,
}

/**
 * Por qué no es definitivo el registro que dejó el directo (contrato de la capa D, §4.3); vacío si lo es. Lo es solo
 * con **todo**: la subida no hace falta y hay fotogramas grabados; un solo analizador, que no es el del modo de prueba
 * ni uno sin calibrar; ningún mensaje malformado, ninguna violación de la promesa ni conflicto de analizador, y todo
 * escrito; una sola conexión y ningún hueco; y el último `progress` llega a la duración grabada, que es la marca de
 * que el PC lo analizó todo. Una razón por condición, para que cada una se pueda ver fallar sola.
 */
internal fun notDefinitive(
    upload: StrengthUploadState,
    outcome: RecordingOutcome,
    link: LinkSummary,
    live: LiveOutcome,
): Set<NotDefinitive> = buildSet {
    val duration = outcome.recordedDurationMicros
    if (upload != StrengthUploadState.NOT_NEEDED) add(NotDefinitive.UPLOAD_NEEDED)
    if (duration == null) add(NotDefinitive.NOTHING_RECORDED)
    if (live.analyzer == null) add(NotDefinitive.NOT_ANALYZED)
    if (live.analyzer?.id?.startsWith(StrengthDefinitions.REPLAY_ANALYZER_PREFIX) == true) add(NotDefinitive.REPLAY)
    if (live.analyzer.isUncalibrated) add(NotDefinitive.UNCALIBRATED)
    if (live.malformed > 0) add(NotDefinitive.MALFORMED)
    if (live.violations > 0) add(NotDefinitive.PROMISE_BROKEN)
    if (live.analyzerConflict) add(NotDefinitive.ANALYZER_CONFLICT)
    if (live.failures > 0) add(NotDefinitive.NOT_WRITTEN)
    if (link.connections != 1) add(NotDefinitive.NOT_ONE_CONNECTION)
    if (link.gaps > 0) add(NotDefinitive.GAPS)
    if (duration != null && !live.coversUpTo(duration)) add(NotDefinitive.NOT_ANALYZED_TO_END)
}

/**
 * Si este analizador es un detector todavía sin calibrar ([StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX]), que no
 * deja nunca una sesión definitiva: ni en vivo ni con la pasada del fichero (capa C1).
 */
internal val PcEvent.Analyzer?.isUncalibrated: Boolean
    get() = this?.id?.startsWith(StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX) == true

/** Si el último `progress` llega a [durationMicros]: nada de lo grabado hasta ahí puede llegar ya. */
private fun LiveOutcome.coversUpTo(durationMicros: Long): Boolean =
    analyzedUpToMicros?.let { it >= durationMicros } == true
