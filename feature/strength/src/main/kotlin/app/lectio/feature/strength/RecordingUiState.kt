package app.lectio.feature.strength

import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import app.lectio.domain.strength.RecordingStatus

/*
 * La pantalla de grabación (fase 12, G750; contrato de la capa B §6.1; maqueta «Grabando sin PC»), en oscuro: el tiempo
 * grabado corriendo, el enlace con el PC y «Mantén pulsado para parar».
 *
 * **Sin recuento**, y la pantalla lo dice: en esta capa el PC solo guarda la grabación. El tiempo que corre no es un
 * resultado sino lo que lleva el vídeo, contado con el reloj monótono desde el primer fotograma (`LiveRecording`,
 * G719); la duración de la sesión es la del último fotograma, y la da «Sesión terminada».
 */

/**
 * @property elapsedMicros el tiempo grabado (`LiveRecording.elapsedMicros`); null antes del primer fotograma.
 * @property liveGapCount las veces que se cortó el directo, contadas por transición (G751).
 * @property failure el fallo de la captura que la va a parar, si lo hubo: la para el vigilante del proceso, no la
 *   pantalla (`StrengthRecordingHost`).
 * @property stopping se pidió parar, o ya no graba: hasta que «Sesión terminada» sustituya a esta pantalla, que espera
 *   como mucho el `ack` final del PC (10 s, `StopStrengthSession.FINAL_ACK_TIMEOUT_MILLIS`).
 * @property backHint atrás se tocó: atrás no para nada, y la pantalla dice cómo se para.
 */
data class RecordingUiState(
    val elapsedMicros: Long? = null,
    val link: LiveLinkState = LiveLinkState.OFFLINE,
    val liveGapCount: Int = 0,
    val failure: CaptureFailure? = null,
    val stopping: Boolean = false,
    val backHint: Boolean = false,
)

sealed interface RecordingIntent {
    /** «Mantén pulsado para parar», cumplido el segundo. */
    data object Stop : RecordingIntent

    /** Atrás del sistema: no para (`BackHandler`), dice cómo se para. */
    data object Back : RecordingIntent
}

internal object RecordingMapping {
    /**
     * Lo que dice [status] de la grabación. [stopRequested]: si ya se pidió parar, la pantalla dice «Parando» aunque el
     * estado todavía no lo diga, que tarda lo que tarda la cámara en soltar su superficie.
     */
    fun withStatus(
        state: RecordingUiState,
        status: RecordingStatus,
        stopRequested: Boolean,
    ): RecordingUiState = state.copy(
        link = status.link,
        liveGapCount = status.liveGapCount,
        failure = status.failure,
        stopping = stopRequested || !status.recording,
    )
}
