package app.lectio.engine.drills.trial

import app.lectio.engine.scheduling.FramePeriodCheck

/**
 * Por qué un ensayo queda marcado (`drill_trial.flagReason`). Un ensayo marcado no cuenta: no mueve
 * la escalera y se repite con otro estímulo (docs/fase-6-diseno.md §6), así que ningún ensayo que
 * cuenta tuvo una exposición distinta de la pedida: ni en fotogramas ni, más allá de
 * [TrialRun.CADENCE_TOLERANCE_NANOS], en tiempo. El orden de las constantes es el de
 * [TrialTiming.flagReason].
 */
enum class TrialFlag {
    /** El reloj se detuvo durante el ensayo: un toque, un diálogo, el segundo plano. */
    PAUSED,

    /** El ensayo no llegó al final de la máscara: se abandonó a mitad. */
    INTERRUPTED,

    /** Algún estímulo no llegó a verse: se perdió el fotograma que lo mostraba. */
    STIMULUS_NOT_SHOWN,

    /**
     * Algún estímulo se vio un número de fotogramas distinto del pedido, por uno que sea, o duró en
     * tiempo más de [TrialRun.CADENCE_TOLERANCE_NANOS] más o menos de lo pedido: el display no iba
     * al periodo declarado.
     */
    STIMULUS_DURATION,

    /**
     * La máscara no se vio, o se vio menos fotogramas de los pedidos, o duró en tiempo menos de lo
     * pedido por más de [TrialRun.CADENCE_TOLERANCE_NANOS]. Más larga no importa.
     */
    SHORT_MASK,
}

/**
 * Lo que duró de verdad cada fase de un ensayo, medido entre marcas de fotograma
 * ([TrialRun.evaluate]). Los fotogramas mostrados salen de redondear la duración medida al periodo
 * declarado: el ruido de vsync (décimas de milisegundo) no cambia el redondeo, y un fotograma de más
 * o de menos sí. Si el display va a otro ritmo, el redondeo puede cuadrar y la duración no: por eso
 * el ensayo se marca también por el tiempo medido, no solo por los fotogramas.
 *
 * @property plannedStimulusFrames fotogramas pedidos de todos los estímulos (`plannedStimulusFrames`).
 * @property shownStimulusFrames fotogramas vistos de todos los estímulos, contando 0 los que no se vieron.
 *   En una serie, la suma puede coincidir con lo pedido y el ensayo estar marcado: un fotograma de
 *   más en un estímulo y uno de menos en el siguiente se compensan en la suma, no en [stimulusShownFrames].
 * @property stimulusShownFrames los fotogramas vistos de cada estímulo, en orden; 0 si no se vio y
 *   [UNKNOWN] si se vio pero no se sabe cuánto (el ensayo se cortó con él en pantalla).
 * @property stimulusNanos tiempo medido de todos los estímulos (`stimulusNanos`), o [UNKNOWN_NANOS]
 *   si alguno no se sabe.
 * @property maskNanos tiempo medido de la máscara: 0 si no se vio, [UNKNOWN_NANOS] si no terminó.
 * @property fixationIntervalsNanos los intervalos entre fotogramas consecutivos del punto de
 *   fijación, sin los que cruzan una pausa: la materia de [FramePeriodCheck].
 */
data class TrialTiming(
    val plannedStimulusFrames: Int,
    val shownStimulusFrames: Int,
    val stimulusShownFrames: List<Int>,
    val stimulusNanos: Long,
    val plannedMaskFrames: Int,
    val shownMaskFrames: Int,
    val maskNanos: Long,
    val flags: Set<TrialFlag>,
    val fixationIntervalsNanos: List<Long>,
) {
    /** El ensayo no cuenta: no mueve la escalera y se repite con otro estímulo. */
    val flagged: Boolean get() = flags.isNotEmpty()

    /** Los motivos, por su nombre y en el orden de [TrialFlag], separados por comas; null si no hay. */
    val flagReason: String?
        get() = flags.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(",") { it.name }

    companion object {
        /** Fotogramas de un estímulo que se vio pero cuya duración no se conoce. */
        const val UNKNOWN = -1

        /** Nanosegundos que no se conocen. */
        const val UNKNOWN_NANOS = -1L
    }
}
