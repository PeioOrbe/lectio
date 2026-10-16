package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthUploadState
import java.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * Parar una sesión de fuerza (fase 12, contrato de la capa B, §4.3 y §8.2): `camera.stop`, el `stop` del directo con su
 * `ack` final esperado hasta [FINAL_ACK_TIMEOUT_MILLIS], decidir si hace falta subir la grabación, y `finish`.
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
 * Si `camera.stop` falla, el fallo sube y la sesión se queda abierta: ya no es la activa, y la cierra
 * [CloseInterruptedStrengthSessions] con lo que diga su fichero.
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
        try {
            val outcome = recorder.camera.stop()
            val link = recording.close()
            val ack = finalAck(link, outcome)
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
            return StoppedStrengthSession(
                sessionId = recording.sessionId,
                endReason = endReason,
                recordedDurationMicros = outcome.recordedDurationMicros,
                uploadState = upload,
                liveGapCount = link.gaps,
            )
        } finally {
            recording.close().channel?.cancel()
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

    companion object {
        /** Cuánto se espera el `ack` final del PC tras `stop` 🟦 (§4.3). */
        const val FINAL_ACK_TIMEOUT_MILLIS = 10_000L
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
