package app.lectio.feature.strength

import android.media.AudioManager
import android.media.ToneGenerator
import app.lectio.domain.strength.LiveSignal
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Los pitidos de una sesión de fuerza (fase 12, contrato de la capa D, §6; G817): uno corto por cada rep que cuenta el
 * PC y otro distinto al cerrarse una serie por su pausa, para quien entrena a dos metros de la tableta y no la mira.
 *
 * Detrás de una interfaz para probar sin altavoz quién los toca y cuándo. Los toca **el anfitrión del proceso**
 * ([StrengthRecordingHost]) y no una pantalla: suenan aunque la pantalla de grabación no esté delante, y no suenan dos
 * veces porque haya dos pantallas mirando.
 */
interface BeepPlayer {
    fun play(beep: Beep)
}

/** Qué pitido. */
enum class Beep {
    /** Una rep contada: corto. */
    REP,

    /** Una serie cerrada por su pausa: doble, para que no se confunda con el de una rep. */
    SET_CLOSED,
}

/**
 * Qué pitido toca cada señal de la sesión en vivo (`LiveSession.signals`), y si todavía toca (contrato §6). Las señales
 * llevan instantes **del vídeo**, y quien toca decide si ya es tarde: **sin ráfagas**, una señal cuyo instante queda a
 * más de [MAX_DISTANCE_MICROS] del vídeo que se graba ahora no suena. Una reconexión o el vaciado del final traen
 * varias de golpe, y sonarían todas juntas y tarde, como si fueran reps de ahora. Sin el vídeo empezado no hay con qué
 * comparar, y no suena nada.
 */
internal object BeepRule {
    /** Cuánto puede distar el instante de una señal del vídeo actual para que todavía suene 🟦 (contrato §6). */
    const val MAX_DISTANCE_MICROS = 3_000_000L

    /** El pitido de [signal] con el vídeo en [videoMicros] (`LiveRecording.elapsedMicros`); null si no suena. */
    fun beepFor(
        signal: LiveSignal,
        videoMicros: Long?,
    ): Beep? {
        val now = videoMicros ?: return null
        val (beep, atMicros) = when (signal) {
            is LiveSignal.RepCounted -> Beep.REP to signal.endMicros
            is LiveSignal.SetClosed -> Beep.SET_CLOSED to signal.atMicros
        }
        return beep.takeIf { abs(now - atMicros) <= MAX_DISTANCE_MICROS }
    }
}

/**
 * [BeepPlayer] con el `ToneGenerator` de Android, en el volumen de los medios: el que se sube y se baja con los botones
 * de la tableta. Los tonos son los de confirmación del sistema, sin probar todavía en el gimnasio 🟦: uno breve por rep
 * y dos seguidos por serie cerrada.
 *
 * Un generador que el sistema no da —sin salida de audio, o con el audio ocupado— deja la sesión sin pitidos, no sin
 * grabación: un pitido que no suena no cambia ningún registro.
 */
@Singleton
class ToneBeepPlayer @Inject constructor() : BeepPlayer {
    private val tones: ToneGenerator? by lazy {
        runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME) }.getOrNull()
    }

    override fun play(beep: Beep) {
        val generator = tones ?: return
        runCatching {
            when (beep) {
                Beep.REP -> generator.startTone(ToneGenerator.TONE_PROP_BEEP, REP_MILLIS)
                Beep.SET_CLOSED -> generator.startTone(ToneGenerator.TONE_PROP_ACK, SET_CLOSED_MILLIS)
            }
        }
    }

    private companion object {
        /** Lo que dura el de una rep 🟦: lo bastante para oírlo, sin pisar el de la siguiente. */
        const val REP_MILLIS = 150

        /** Lo que dura el de una serie cerrada 🟦: los dos pulsos del tono de confirmación enteros. */
        const val SET_CLOSED_MILLIS = 400
    }
}
