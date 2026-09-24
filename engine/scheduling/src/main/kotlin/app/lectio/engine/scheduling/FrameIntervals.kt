package app.lectio.engine.scheduling

/**
 * Los intervalos entre fotogramas consecutivos de una presentación, para saber si el periodo de
 * fotograma **real** es el declarado ([FramePeriodCheck]). Lo alimenta [PresentationClock] en cada
 * fotograma que mueve el reloj; el veredicto se pide al cerrar, fuera del bucle.
 *
 * - **No asigna memoria por fotograma** (docs/02 §2.3): un `LongArray` fijo, reservado al construirlo.
 *   Cuando se llena deja de anotar, y lo que hay son los primeros [capacity] intervalos: unos 30
 *   segundos de presentación a 240 Hz con el valor por defecto. Basta para la pregunta —el refresco
 *   declarado, ¿es el real?— y acota la memoria de un fragmento que dure lo que dure.
 * - **Un intervalo que cruza una pausa no cuenta**: el reloj vuelve a fijar su origen al reanudar
 *   ([PresentationClock.resume]), y la diferencia entre el último fotograma de antes y el primero de
 *   después es el rato parado, no un periodo de fotograma. [breakSequence] lo corta.
 * - **Un fotograma perdido suelto** sí cuenta, y por eso el veredicto usa la mediana y no la media:
 *   un salto deja un intervalo del doble, y la mediana lo ignora mientras sean menos de la mitad.
 */
class FrameIntervals(capacity: Int = DEFAULT_CAPACITY) {
    private val intervals = LongArray(capacity)
    private var count = 0
    private var last = NO_TICK

    /** Cuántos intervalos se han anotado. */
    val recorded: Int get() = count

    /** Un fotograma en [frameTimeNanos] (la marca de `withFrameNanos`). No asigna memoria. */
    fun onFrame(frameTimeNanos: Long) {
        if (last != NO_TICK && count < intervals.size) intervals[count++] = frameTimeNanos - last
        last = frameTimeNanos
    }

    /** Corta la serie: el próximo fotograma no cierra ningún intervalo (una pausa, un origen nuevo). */
    fun breakSequence() {
        last = NO_TICK
    }

    /**
     * El veredicto sobre [declaredFrameNanos] con lo anotado hasta ahora. Se llama al cerrar el
     * fragmento, nunca en un fotograma: aquí sí se asigna.
     */
    fun verdict(
        declaredFrameNanos: Long,
        tolerance: Double = FramePeriodCheck.DEFAULT_TOLERANCE,
        minIntervals: Int = FramePeriodCheck.DEFAULT_MIN_INTERVALS,
    ): FramePeriodVerdict = FramePeriodCheck.evaluate(
        intervalsNanos = intervals.take(count),
        declaredFrameNanos = declaredFrameNanos,
        tolerance = tolerance,
        minIntervals = minIntervals,
    )

    companion object {
        /**
         * 🟦 Sitio para 7.200 intervalos: 30 s a 240 Hz, dos minutos a 60. Un fragmento más largo se
         * mide con sus primeros 30 segundos, que es de sobra para una mediana (el veredicto pide 20
         * intervalos) y deja el array en 57 KB, lo mismo que el registro de un texto de 7.000 palabras.
         */
        const val DEFAULT_CAPACITY = 7_200

        /** No mide nada: el ensayo de un ejercicio, que lleva los suyos solo en las fijaciones. */
        fun none() = FrameIntervals(capacity = 0)

        private const val NO_TICK = Long.MIN_VALUE
    }
}
