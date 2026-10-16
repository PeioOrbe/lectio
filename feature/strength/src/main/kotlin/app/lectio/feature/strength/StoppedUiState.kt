package app.lectio.feature.strength

import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.PcState
import app.lectio.domain.strength.UploadProgress

/*
 * «Sesión terminada» (fase 12, G750; contrato de la capa B §4.3 y §6.1; maqueta «Al parar»): lo que duró la grabación,
 * por qué paró si no fue a mano, si el PC la tiene entera o falta subirla —con su barra—, y que **todavía no se
 * analiza**. Lo que la maqueta enseñaba de series, preguntas pendientes y registro definitivo es de capas siguientes.
 */

/** Lo que se sabe de la sesión. */
sealed interface StoppedContent {
    data object Loading : StoppedContent

    /** No se pudo leer, o no está: se llega aquí con su id, así que no debería pasar. */
    data object Missing : StoppedContent

    /**
     * @property durationMicros el `ptsMicros` del último fotograma escrito: la duración del vídeo; null sin ninguno.
     * @property lastError el código del último intento de subida que no acabó (`UploadErrors`); nunca un texto de la
     * red.
     * @property fileBytes lo que ocupa la grabación, si está pendiente y se pudo mirar.
     */
    data class Ready(
        val durationMicros: Long?,
        val endReason: StrengthEndReason?,
        val linkMode: StrengthLinkMode,
        val liveGapCount: Int,
        val uploadState: StrengthUploadState,
        val lastError: String?,
        val fileBytes: Long?,
    ) : StoppedContent
}

/** Por qué una sesión parada sigue pendiente de subir, en el orden en que se comprueba (§4.3). */
enum class PendingReason {
    /** Se grabó sin directo. */
    OFFLINE,

    /** El directo se cortó: el PC tiene trozos, no la grabación entera. */
    GAPS,

    /** No se cerró en orden (`INTERRUPTED_PROCESS`): el PC no pudo confirmar lo que tenía. */
    UNCLOSED,

    /** Directo limpio, pero el `ack` final no llegó a tiempo o su SHA-256 no era el del fichero. */
    UNCONFIRMED,
}

/** La subida de esta sesión vista desde aquí. */
sealed interface UploadLine {
    /** Nada en marcha. */
    data object Idle : UploadLine

    data object CheckingPc : UploadLine

    /** Se pidió subir y todavía no hay progreso: preguntando al PC cuánto tiene. */
    data object Preparing : UploadLine

    /** Subiéndose: lo que el PC dice tener de [totalBytes]. */
    data class Uploading(
        val sentBytes: Long,
        val totalBytes: Long,
    ) : UploadLine

    /** En espera: el PC está recibiendo otra grabación, y las subidas van de una en una. */
    data object Queued : UploadLine

    /** No se puede subir ahora: [pc] dice por qué. */
    data class NoPc(val pc: PcState) : UploadLine
}

data class StoppedUiState(
    val content: StoppedContent = StoppedContent.Loading,
    val upload: UploadLine = UploadLine.Idle,
)

sealed interface StoppedIntent {
    /** «Volver a probar» la subida. */
    data object RetryUpload : StoppedIntent

    /** «Volver a Fuerza»: navegación. */
    data object BackToStrength : StoppedIntent
}

/** En qué va la subida que pidió esta pantalla, sin el progreso, que es de `UploadPendingRecording`. */
internal sealed interface UploadPhase {
    data object Idle : UploadPhase

    data object Checking : UploadPhase

    /** Se llamó a la subida: subiendo, o esperando a la que hay en curso. */
    data object Requested : UploadPhase

    data class NoPc(val pc: PcState) : UploadPhase
}

internal object StoppedMapping {
    /** La sesión tal como se enseña; null es que no se pudo leer o no está. */
    fun content(session: RecordedSession?): StoppedContent {
        val record = session?.record ?: return StoppedContent.Missing
        return StoppedContent.Ready(
            durationMicros = record.recordedDurationMicros,
            endReason = record.endReason,
            linkMode = record.linkMode,
            liveGapCount = record.liveGapCount,
            uploadState = record.uploadState,
            lastError = record.uploadLastError,
            fileBytes = session.fileBytes,
        )
    }

    /**
     * Por qué falta subirla, en el orden de G746 al revés: sin directo no hubo copia; con cortes, la copia tiene
     * huecos; sin cerrar en orden no hubo `ack` final; y si no, fue el `ack` el que no llegó o no cuadró.
     */
    fun pendingReason(ready: StoppedContent.Ready): PendingReason = when {
        ready.linkMode == StrengthLinkMode.OFFLINE -> PendingReason.OFFLINE
        ready.liveGapCount > 0 -> PendingReason.GAPS
        ready.endReason == StrengthEndReason.INTERRUPTED_PROCESS -> PendingReason.UNCLOSED
        else -> PendingReason.UNCONFIRMED
    }

    /**
     * La línea de la subida. **El progreso de esta sesión manda siempre**: la puede estar subiendo la pasada de Fuerza
     * y no esta pantalla, y entonces se ve igual. Si no, lo que pidió esta pantalla: comprobando el PC, sin PC, o
     * pedida —preparándose si todavía no hay progreso de nadie, y en espera si el progreso es de otra sesión—.
     */
    fun uploadLine(
        sessionId: String,
        phase: UploadPhase,
        progress: UploadProgress?,
    ): UploadLine {
        val own = progress?.takeIf { it.sessionId == sessionId }
        return if (own != null) {
            UploadLine.Uploading(own.sentBytes, own.totalBytes)
        } else {
            when (phase) {
                UploadPhase.Idle -> UploadLine.Idle
                UploadPhase.Checking -> UploadLine.CheckingPc
                is UploadPhase.NoPc -> UploadLine.NoPc(phase.pc)
                UploadPhase.Requested -> if (progress == null) UploadLine.Preparing else UploadLine.Queued
            }
        }
    }
}
