package app.lectio.engine.drills.trial

import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.TimingRecorder

/**
 * Un ensayo en marcha: el reloj, el registro y la línea temporal de un solo ensayo, como el
 * `BlockRunner` del lector (docs/02 §2.3). Objeto plano, uno por ensayo y construido fuera del
 * fotograma; el bucle de `withFrameNanos` solo llama a [onFrame] y dibuja la fase del ítem que
 * devuelve. [onFrame] no asigna memoria.
 *
 * Al terminar, [evaluate] comprueba la exposición **exacta** (criterio de aceptación de docs/08 §8:
 * «ningún estímulo que se desvía un fotograma pasa sin quedar marcado»): cada estímulo tiene que
 * haber durado exactamente los fotogramas pedidos, la máscara al menos los suyos, y el reloj no
 * puede haberse detenido. El `report()` del registro no sirve para esto —su umbral es de 1,5
 * fotogramas, excluye la primera aparición y se calcula sobre instantes— y aquí se lee cada
 * aparición por su ítem ([TimingRecorder.itemOf]).
 *
 * Lo que el reloj de fotogramas no ve, tampoco lo ve esto: que el compositor pierda su plazo después
 * de que la app entregó el fotograma (docs/02 §2.3).
 */
class TrialRun(val timeline: TrialTimeline) {
    private val recorder = TimingRecorder(timeline.itemCount, timeline.frameNanos)
    private val clock = PresentationClock(recorder)

    /** Intervalos entre fotogramas del punto de fijación; sitio de sobra si el display va más rápido. */
    private val intervals = LongArray(timeline.fixationFrames * INTERVAL_CAPACITY_FACTOR + INTERVAL_SLACK)
    private var intervalCount = 0
    private var lastFixationTick = NO_TICK
    private var paused = false

    /**
     * Marca absoluta (`frameTimeNanos`, en el reloj de `System.nanoTime`) del fotograma en que el
     * ensayo terminó; [NOT_ENDED] mientras no ha terminado. Es el origen del tiempo de respuesta.
     */
    var endFrameNanos: Long = NOT_ENDED
        private set

    init {
        clock.startTramo(timeline.scheduler()) // reserva el registro aquí, no en el primer fotograma
    }

    /** El ítem en pantalla, o -1 antes de empezar y al terminar. */
    val shownItem: Int get() = clock.shownItem

    /** El ensayo llegó al final de la máscara. */
    val finished: Boolean get() = clock.finished

    /**
     * Avanza al fotograma de marca [frameTimeNanos] (la de `withFrameNanos`) y devuelve el ítem que
     * debe verse —0 la fijación, luego los estímulos, luego la máscara— o -1 si el ensayo terminó.
     * La pantalla sigue mostrando la máscara hasta la respuesta.
     */
    fun onFrame(frameTimeNanos: Long): Int {
        val item = clock.onFrame(frameTimeNanos)
        if (!paused) {
            if (item == TrialTimeline.FIXATION_ITEM) {
                if (lastFixationTick != NO_TICK && intervalCount < intervals.size) {
                    intervals[intervalCount++] = frameTimeNanos - lastFixationTick
                }
                lastFixationTick = frameTimeNanos
            } else {
                lastFixationTick = NO_TICK
                if (item < 0 && endFrameNanos == NOT_ENDED) endFrameNanos = frameTimeNanos
            }
        }
        return item
    }

    /**
     * Detiene el reloj: un toque, un diálogo, el segundo plano. El ensayo queda marcado aunque se
     * reanude ([TrialFlag.PAUSED]); lo normal es abandonarlo y pasar al siguiente.
     */
    fun pause() {
        paused = true
        lastFixationTick = NO_TICK
        clock.pause()
    }

    /**
     * Reanuda el reloj donde estaba (el ensayo sigue marcado). Sin un [pause] antes no hace nada:
     * el reloj vuelve a fijar su origen al reanudar, y un `resume` suelto —un efecto de ciclo de
     * vida que se relanza— repetiría el instante de un fotograma y dejaría el estímulo un refresco
     * más en pantalla sin que el registro lo viera ni el ensayo quedara marcado.
     */
    fun resume() {
        if (!paused) return
        paused = false
        clock.resume()
    }

    /**
     * Milisegundos desde el fotograma en que terminó la máscara hasta [answeredAtNanos], medido con
     * `System.nanoTime()` al recibir la respuesta. Incluye la latencia fija entre la marca de
     * fotograma y la pantalla, igual en todos los ensayos.
     */
    fun responseMillis(answeredAtNanos: Long): Long {
        check(endFrameNanos != NOT_ENDED) { "el ensayo no ha terminado" }
        require(answeredAtNanos >= endFrameNanos) {
            "la respuesta ($answeredAtNanos) es anterior al final del ensayo ($endFrameNanos)"
        }
        return (answeredAtNanos - endFrameNanos) / NANOS_PER_MILLI
    }

    /**
     * La comprobación exacta de la exposición. Se llama al terminar el ensayo, o al abandonarlo;
     * fuera del bucle de fotograma, así que puede asignar.
     */
    fun evaluate(): TrialTiming {
        val seen = Appearances()
        val flags = sortedSetOf<TrialFlag>()
        if (clock.pauseCount > 0) flags += TrialFlag.PAUSED
        if (!clock.finished) flags += TrialFlag.INTERRUPTED

        val stimulusItems = timeline.stimulusFrames.indices.map(timeline::stimulusItem)
        val stimulusShown = stimulusItems.map(seen::frames)
        stimulusItems.forEachIndexed { index, item ->
            val shown = stimulusShown[index]
            when {
                shown == 0 -> flags += TrialFlag.STIMULUS_NOT_SHOWN
                seen.count[item] > 1 || shown != timeline.stimulusFrames[index] -> flags += TrialFlag.STIMULUS_DURATION
            }
        }
        val stimulusNanos = if (stimulusShown.any { it == TrialTiming.UNKNOWN }) {
            TrialTiming.UNKNOWN_NANOS
        } else {
            stimulusItems.sumOf(seen::nanos)
        }
        val maskShown = seen.frames(timeline.maskItem)
        if (maskShown < timeline.maskFrames) flags += TrialFlag.SHORT_MASK

        return TrialTiming(
            plannedStimulusFrames = timeline.plannedStimulusFrames,
            shownStimulusFrames = stimulusShown.sumOf { maxOf(it, 0) },
            stimulusShownFrames = stimulusShown,
            stimulusNanos = stimulusNanos,
            plannedMaskFrames = timeline.maskFrames,
            shownMaskFrames = maskShown,
            maskNanos = seen.nanos(timeline.maskItem),
            flags = flags,
            fixationIntervalsNanos = intervals.copyOf(intervalCount).toList(),
        )
    }

    /** Lo que el registro vio de cada ítem: cuántas veces apareció y cuánto duró la última. */
    private inner class Appearances {
        val count = IntArray(timeline.itemCount)
        private val durations = LongArray(timeline.itemCount)

        init {
            for (event in 0 until recorder.eventCount) {
                val item = recorder.itemOf(event)
                count[item]++
                durations[item] = recorder.actualDurationNanos(event)
            }
        }

        /** Nanosegundos en pantalla: 0 si no se vio, [TrialTiming.UNKNOWN_NANOS] si no se sabe. */
        fun nanos(item: Int): Long = if (count[item] == 0) 0L else durations[item]

        /** Fotogramas enteros más cercanos a lo medido: 0 si no se vio, [TrialTiming.UNKNOWN] si no se sabe. */
        fun frames(item: Int): Int {
            val nanos = nanos(item)
            if (nanos < 0) return TrialTiming.UNKNOWN
            return ((nanos + timeline.frameNanos / 2) / timeline.frameNanos).toInt()
        }
    }

    companion object {
        /** [endFrameNanos] de un ensayo que no ha terminado. */
        const val NOT_ENDED = Long.MIN_VALUE

        private const val NO_TICK = Long.MIN_VALUE
        private const val NANOS_PER_MILLI = 1_000_000L

        /** Un display que vaya hasta cuatro veces más rápido que el declarado sigue cabiendo. */
        private const val INTERVAL_CAPACITY_FACTOR = 4
        private const val INTERVAL_SLACK = 16
    }
}
