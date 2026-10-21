package app.lectio.feature.strength

import app.lectio.core.model.DoubtKind
import app.lectio.domain.strength.CaptureFailure
import app.lectio.domain.strength.LiveLinkState
import app.lectio.domain.strength.LivePhase
import app.lectio.domain.strength.LiveView
import app.lectio.domain.strength.RecordingStatus

/*
 * La pantalla de grabación (fase 12, G807 y G817; contratos de la capa B §6.1 y de la capa D §6), en oscuro: el tiempo
 * grabado corriendo, el enlace con el PC y «Mantén pulsado para parar», y encima **lo que cuenta el PC en vivo**
 * ([LivePanel]): sin recuento, esperando la primera serie, en serie, o en el descanso con su duda.
 *
 * El tiempo que corre no es un resultado sino lo que lleva el vídeo, contado con el reloj monótono desde el primer
 * fotograma (`LiveRecording`, G776), y el descanso, lo mismo desde el final de la última rep. El recuento de una serie
 * abierta es en curso, como el WPM del lector (G783); el resultado de una serie sale al cerrarla, con su origen.
 */

/**
 * @property elapsedMicros el tiempo grabado (`LiveRecording.elapsedMicros`); null antes del primer fotograma.
 * @property liveGapCount las veces que se cortó el directo, contadas por transición (G808).
 * @property failure el fallo de la captura que la va a parar, si lo hubo: la para el vigilante del proceso, no la
 *   pantalla (`StrengthRecordingHost`).
 * @property stopping se pidió parar, o ya no graba: hasta que «Sesión terminada» sustituya a esta pantalla, que espera
 *   como mucho el `ack` final del PC (10 s, `StopStrengthSession.FINAL_ACK_TIMEOUT_MILLIS`).
 * @property backHint atrás se tocó: atrás no para nada, y la pantalla dice cómo se para.
 * @property panel lo que cuenta el PC en vivo, por fase; null mientras no hay sesión en vivo que mirar y al terminar.
 * @property detectorChanged el PC mandó otro análisis: desde ahí no se cuenta nada (`LiveView.detectorChanged`).
 * @property saving se está guardando una respuesta: los botones de la pregunta no responden hasta que acabe (L6-1), y
 *   un toque de más no contesta la que salga después.
 * @property answerFailed la última respuesta no se pudo guardar: la pregunta sigue ahí.
 */
data class RecordingUiState(
    val elapsedMicros: Long? = null,
    val link: LiveLinkState = LiveLinkState.OFFLINE,
    val liveGapCount: Int = 0,
    val failure: CaptureFailure? = null,
    val stopping: Boolean = false,
    val backHint: Boolean = false,
    val panel: LivePanel? = null,
    val detectorChanged: Boolean = false,
    val saving: Boolean = false,
    val answerFailed: Boolean = false,
)

sealed interface RecordingIntent {
    /** «Mantén pulsado para parar», cumplido el segundo. */
    data object Stop : RecordingIntent

    /** Atrás del sistema: no para (`BackHandler`), dice cómo se para. */
    data object Back : RecordingIntent

    /** «Corregir esta serie», en el descanso sin ninguna duda delante. */
    data object CorrectSet : RecordingIntent

    /** Lo que se hace con la pregunta en pantalla: la duda que toca o «Corregir esta serie». */
    data class Ask(val intent: QuestionIntent) : RecordingIntent
}

/** Lo que se hace con una pregunta: la misma en el descanso, al corregir y en «Sesión terminada». */
sealed interface QuestionIntent {
    /** La pantalla enseña la duda [doubtId]: se apunta cuándo (`LiveSession.shown`), una vez. */
    data class Shown(val doubtId: String) : QuestionIntent

    /**
     * Una respuesta, en forma canónica (`StrengthDoubtValues`), **a la pregunta [target]**: la que había en pantalla
     * cuando se tocó. Si al llegar al ViewModel ya se enseña otra —la respuesta anterior acaba de escribirse y salió la
     * siguiente—, no contesta nada (L6-1): un toque de más no puede contestar una pregunta que nadie ha leído.
     */
    data class Answer(
        val answer: String,
        val target: AnswerTarget,
    ) : QuestionIntent

    /** «Otra»: abre el selector. */
    data object Other : QuestionIntent

    /** «Una menos» o «una más» en el selector de reps. */
    data class Step(val delta: Int) : QuestionIntent

    /** «Volver»: cierra el selector, o vuelve a elegir qué se corrige, o deja de corregir. */
    data object Back : QuestionIntent

    /** Lo que se corrige de la serie. */
    data class Choose(val kind: DoubtKind) : QuestionIntent
}

/**
 * A qué pregunta va una respuesta ([QuestionIntent.Answer.target], L6-1): una duda del detector, o lo que se corrige de
 * una serie en «Corregir esta serie». Es lo que tiene [Question.target] la pregunta que se enseña, y el ViewModel solo
 * contesta si coinciden.
 */
sealed interface AnswerTarget {
    data class Doubt(val doubtId: String) : AnswerTarget

    data class Correction(
        val setId: String,
        val kind: DoubtKind,
    ) : AnswerTarget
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

/**
 * Lo que hace con lo abierto cada gesto sobre una pregunta, igual en «Grabando» y en «Sesión terminada»: el selector de
 * reps no baja de 0 ni pasa de [MAX_REPS], y «Volver» deshace un paso.
 */
internal object Overlays {
    /** «Corregir esta serie» de la serie cuyo descanso corre en [view], si no hay ninguna duda delante; null si no. */
    fun correcting(view: LiveView): Overlay.Correction? {
        val rest = (view.phase as? LivePhase.Rest)?.takeIf { it.doubt == null } ?: return null
        return Overlay.Correction(rest.set.set.id, kind = null, reps = rest.set.set.repCount)
    }

    /** Lo que se corrige, elegido; sin «Corregir esta serie» abierto no cambia nada. */
    fun choose(
        overlay: Overlay?,
        kind: DoubtKind,
    ): Overlay? = (overlay as? Overlay.Correction)?.copy(kind = kind) ?: overlay

    fun step(
        overlay: Overlay?,
        delta: Int,
    ): Overlay? = when (overlay) {
        is Overlay.Other -> step(overlay, delta)
        is Overlay.Correction -> overlay.copy(reps = stepped(overlay.reps, delta))
        null -> null
    }

    fun step(
        other: Overlay.Other,
        delta: Int,
    ): Overlay.Other = other.copy(reps = stepped(other.reps, delta))

    private fun stepped(
        reps: Int,
        delta: Int,
    ): Int = (reps + delta).coerceIn(0, MAX_REPS)

    /** Un paso atrás: del valor a elegir qué se corrige, y de ahí, o de «Otra», a nada. */
    fun back(overlay: Overlay?): Overlay? =
        (overlay as? Overlay.Correction)?.takeIf { it.kind != null }?.copy(kind = null)
}
