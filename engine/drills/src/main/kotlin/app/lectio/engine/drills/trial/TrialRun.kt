package app.lectio.engine.drills.trial

import app.lectio.engine.scheduling.FramePeriodCheck
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.TimingRecorder
import kotlin.math.abs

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
 * Contar fotogramas redondeando lo medido al periodo declarado solo es exacto mientras los
 * fotogramas llegan a ese periodo: si el display cambia de ritmo a mitad de pasada (limitación
 * térmica, ahorro de batería, refresco adaptativo), el redondeo tolera medio fotograma —declarado a
 * 60 Hz y yendo a 90, un estímulo de 3 fotogramas (50 ms) se ve 44,4 ms y redondea a 3—. Por eso
 * cada estímulo tiene que durar además, **en tiempo**, lo pedido con [CADENCE_TOLERANCE_NANOS] de
 * tolerancia, y la máscara no menos de lo pedido con esa misma tolerancia. Con el ritmo declarado,
 * lo medido se separa de un múltiplo del periodo solo por el ruido de las marcas de vsync.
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
     *
     * La máscara **no** sigue en pantalla hasta la respuesta: con el -1 la pantalla pasa a la pregunta.
     * En la de los ejercicios (`TrialSurface`, de `:feature:drills`), el fotograma que devuelve -1 aún
     * dibuja la máscara y la pregunta sale en el siguiente, un fotograma después del final medido
     * ([endFrameNanos]). Ese fotograma de más no cambia la comprobación de [evaluate], que solo exige que
     * la máscara no dure menos de lo pedido; el tiempo de respuesta ([responseMillis]) lo lleva dentro.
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
     * `System.nanoTime()` al recibir la respuesta.
     *
     * **Lleva dentro el rato entre el final de la máscara y el primer fotograma en que la pregunta se
     * dibuja**: la continuación del bucle, el aviso al ViewModel, el cambio de estado, la recomposición y
     * la medida del panel de respuesta. No se ha medido, y no hay razón para darlo por constante: el
     * primer ensayo de una pasada paga la composición en frío del panel, y el panel coloca un número de
     * botones que cambia entre ensayos del mismo ejercicio. Sirve para comparar ensayos dentro de una
     * pasada con esa reserva, y `drill_result.meanResponseMillis` la hereda. Medirlo pide una marca del
     * primer fotograma del panel, y **está sin hacer**.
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

        val tolerance = CADENCE_TOLERANCE_NANOS
        val stimulusItems = timeline.stimulusFrames.indices.map(timeline::stimulusItem)
        val stimulusShown = stimulusItems.map(seen::frames)
        stimulusItems.forEachIndexed { index, item ->
            val shown = stimulusShown[index]
            val requested = timeline.stimulusFrames[index]
            when {
                shown == 0 -> flags += TrialFlag.STIMULUS_NOT_SHOWN
                seen.count[item] > 1 || shown != requested -> flags += TrialFlag.STIMULUS_DURATION
                // los fotogramas cuadran por redondeo, pero en tiempo no: el display va a otro ritmo
                abs(seen.nanos(item) - requested * timeline.frameNanos) > tolerance ->
                    flags += TrialFlag.STIMULUS_DURATION
            }
        }
        val stimulusNanos = if (stimulusShown.any { it == TrialTiming.UNKNOWN }) {
            TrialTiming.UNKNOWN_NANOS
        } else {
            stimulusItems.sumOf(seen::nanos)
        }
        val maskShown = seen.frames(timeline.maskItem)
        val maskNanos = seen.nanos(timeline.maskItem)
        if (maskShown < timeline.maskFrames || maskNanos < timeline.maskFrames * timeline.frameNanos - tolerance) {
            flags += TrialFlag.SHORT_MASK
        }

        return TrialTiming(
            plannedStimulusFrames = timeline.plannedStimulusFrames,
            shownStimulusFrames = stimulusShown.sumOf { maxOf(it, 0) },
            stimulusShownFrames = stimulusShown,
            stimulusNanos = stimulusNanos,
            plannedMaskFrames = timeline.maskFrames,
            shownMaskFrames = maskShown,
            maskNanos = maskNanos,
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

        /**
         * 🟦 Cuánto puede separarse en tiempo una exposición de la pedida: 1,25 ms. Por encima del
         * peor ruido que suponen los tests (±0,5 ms en cada marca de vsync, ±1 ms en una duración;
         * en un móvil son microsegundos, docs/02 §2.3) y por debajo de medio fotograma a cualquier
         * refresco de móvil (2,1 ms a 240 Hz), donde el redondeo ya marca. Un cambio de ritmo lo
         * supera en las exposiciones cortas, donde está el umbral: un fotograma declarado a 60 Hz
         * se separa 5,6 ms a 90 Hz, 3,3 a 50 y 4,2 a 48; declarado a 120, 1,4 ms a 144. Lo que
         * queda dentro —un fotograma declarado a 90 y visto a 96 Hz, 0,7 ms— no se marca; si el
         * ritmo dura, lo ve la comprobación del periodo de la pasada ([FramePeriodCheck]).
         */
        const val CADENCE_TOLERANCE_NANOS = 1_250_000L

        /** Un display que vaya hasta cuatro veces más rápido que el declarado sigue cabiendo. */
        private const val INTERVAL_CAPACITY_FACTOR = 4
        private const val INTERVAL_SLACK = 16
    }
}
