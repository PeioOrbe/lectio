package app.lectio.engine.scheduling

/**
 * El reloj de un bloque, que sobrevive a las pausas y a los saltos (docs/02 §2.3). Es la lógica
 * del bucle `withFrameNanos` del lector, sacada de la interfaz para poder probarla en JVM con
 * fotogramas simulados: la interfaz solo le pasa el `frameTimeNanos` de cada fotograma y dibuja
 * el ítem que devuelve.
 *
 * - El tiempo de bloque avanza con las marcas de fotograma y se detiene en las pausas: al
 *   reanudar, el primer fotograma vuelve a fijar el origen y el bloque sigue donde estaba.
 * - Cada salto abre un tramo nuevo que empieza en el fotograma siguiente (hueco G1).
 * - Objeto plano y sin asignaciones por fotograma: escribirlo no recompone.
 */
class PresentationClock(private val recorder: TimingRecorder) {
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
    private var scheduler: PresentationScheduler? = null
    private var pending: PresentationScheduler? = null
    private var tramoStart = 0L

    /** Empieza o salta: el tramo [scheduler] arranca en el próximo fotograma. */
    fun startTramo(scheduler: PresentationScheduler) {
        recorder.reserve(scheduler.itemCount) // fuera del fotograma: onFrame no asigna
        pending = scheduler
        finished = false
    }

    /** Detiene el reloj. El próximo fotograma, al reanudar, fija de nuevo el origen. */
    fun pause() {
        rebase = true
    }

    /**
     * Avanza al fotograma de marca [frameTimeNanos] (de `withFrameNanos`, en el reloj de
     * `System.nanoTime`) y devuelve el ítem que debe verse, o -1 si el bloque terminó.
     */
    fun onFrame(frameTimeNanos: Long): Int {
        if (rebase) {
            origin = frameTimeNanos - elapsedNanos
            rebase = false
        }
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
}
