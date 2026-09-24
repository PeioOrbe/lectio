package app.lectio.engine.scheduling

/**
 * El reloj de un bloque, que sobrevive a las pausas y a los saltos (docs/02 §2.3). Es la lógica
 * del bucle `withFrameNanos` del lector, sacada de la interfaz para poder probarla en JVM con
 * fotogramas simulados: la interfaz solo le pasa el `frameTimeNanos` de cada fotograma y dibuja
 * el ítem que devuelve.
 *
 * - El tiempo de bloque avanza con las marcas de fotograma y se detiene en las pausas: los
 *   fotogramas que llegan entre [pause] y [resume] no lo mueven, y al reanudar el primero vuelve
 *   a fijar el origen y el bloque sigue donde estaba.
 * - Cada salto abre un tramo nuevo que empieza en el fotograma siguiente (hueco G1).
 * - Objeto plano y sin asignaciones por fotograma: escribirlo no recompone.
 * - **Mide el periodo de fotograma real** ([frameIntervals]): cada fotograma que mueve el reloj anota
 *   su intervalo con el anterior, y al cerrar se compara su mediana con el periodo declarado
 *   ([framePeriod]). Hace falta porque el jitter de [TimingReport] no lo ve: compara los instantes
 *   reales con una línea temporal cuantizada con ese mismo periodo declarado, así que un display que
 *   va a otro ritmo pasa por válido con todos los milisegundos mal (`FramePeriodCheck`). Un ensayo de
 *   un ejercicio pasa [FrameIntervals.none]: lleva los suyos solo durante las fijaciones.
 */
class PresentationClock(
    private val recorder: TimingRecorder,
    /** Dónde se anotan los intervalos entre fotogramas; sin medir, [FrameIntervals.none]. */
    val frameIntervals: FrameIntervals = FrameIntervals.none(),
) {
    /** Tiempo de bloque transcurrido, sin pausas. */
    var elapsedNanos: Long = 0L
        private set

    /** Ítem en pantalla, o -1 antes de empezar y al terminar. */
    var shownItem: Int = -1
        private set

    /** El bloque llegó al final de su último tramo. */
    var finished: Boolean = false
        private set

    private var origin = 0L

    /** El próximo fotograma fija el origen: al empezar y al reanudar. */
    private var rebase = true
    private var paused = false

    /**
     * Veces que se detuvo el reloj, venga de donde venga: un toque, el panel, un diálogo o el
     * segundo plano. Algunas no son interacciones (abrir el panel no lo es), y la verificación de
     * timing necesita saber si el reloj paró, no solo si alguien tocó.
     */
    var pauseCount: Int = 0
        private set
    private var scheduler: PresentationScheduler? = null
    private var pending: PresentationScheduler? = null
    private var tramoStart = 0L

    /** El primer ítem del tramo que espera al próximo fotograma, o -1 si no hay tramo pendiente. */
    val pendingFirstItem: Int get() = pending?.firstItem ?: -1

    /** Empieza o salta: el tramo [scheduler] arranca en el próximo fotograma. */
    fun startTramo(scheduler: PresentationScheduler) {
        recorder.reserve(scheduler.itemCount) // fuera del fotograma: onFrame no asigna
        pending = scheduler
        finished = false
    }

    /**
     * Detiene el reloj: los fotogramas que lleguen hasta [resume] no lo mueven ni cambian el
     * ítem. Hay que ignorarlos porque la interfaz entrega al menos uno más después de pausar
     * (Compose despacha los `withFrameNanos` pendientes antes de aplicar la recomposición que
     * para el bucle); si ese fotograma fijara el origen, el siguiente sumaría la pausa entera.
     */
    fun pause() {
        if (!paused) pauseCount++
        paused = true
    }

    /** Reanuda: el próximo fotograma vuelve a fijar el origen y el bloque sigue donde estaba. */
    fun resume() {
        paused = false
        rebase = true
        // el hueco de la pausa no es un periodo de fotograma
        frameIntervals.breakSequence()
    }

    /**
     * El periodo de fotograma medido frente al declarado ([recorder]), con lo anotado hasta ahora. Se
     * pide al cerrar el fragmento, nunca en un fotograma.
     */
    fun framePeriod(): FramePeriodVerdict = frameIntervals.verdict(recorder.frameNanos)

    /**
     * Avanza al fotograma de marca [frameTimeNanos] (de `withFrameNanos`, en el reloj de
     * `System.nanoTime`) y devuelve el ítem que debe verse, o -1 si el bloque terminó. En pausa
     * no avanza: devuelve lo que se ve, o se vería, y nada más.
     */
    fun onFrame(frameTimeNanos: Long): Int {
        if (paused) return currentItem()
        if (rebase) {
            origin = frameTimeNanos - elapsedNanos
            rebase = false
            frameIntervals.breakSequence() // el primero tras un origen nuevo no cierra intervalo
        }
        frameIntervals.onFrame(frameTimeNanos)
        elapsedNanos = frameTimeNanos - origin
        pending?.let { next ->
            recorder.beginTramo(next, elapsedNanos)
            scheduler = next
            tramoStart = elapsedNanos
            shownItem = -1
            pending = null
        }
        val current = scheduler?.takeUnless { finished }
        val item = current?.indexForFrame(elapsedNanos - tramoStart) ?: -1
        when {
            current == null -> Unit // sin empezar, o ya terminado
            item < 0 -> {
                finished = true
                shownItem = -1
                recorder.finish(elapsedNanos)
            }
            item != shownItem -> {
                shownItem = item // también registra el primer ítem
                recorder.onShown(item, elapsedNanos)
            }
        }
        return item
    }

    /** El ítem en pantalla o, si aún no hay ninguno, el primero del tramo que espera o del vigente. */
    private fun currentItem(): Int = if (shownItem >= 0) shownItem else (pending ?: scheduler)?.firstItem ?: -1
}
