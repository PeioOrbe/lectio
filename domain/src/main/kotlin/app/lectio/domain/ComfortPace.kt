package app.lectio.domain

/**
 * «quedan aprox. N min del capítulo» (fase 11, G608): cuánto falta, en minutos, al ritmo con que **este libro** se ha
 * leído en páginas. Sale de las palabras y el tiempo activo de sus fragmentos cómodos más recientes ([ComfortHistory],
 * también los de la sesión abierta) y de las palabras que quedan.
 *
 * **Nunca devuelve un WPM** (regla 2, `docs/00` P1): el ritmo es un paso intermedio que no sale de aquí. Lo que se
 * enseña es un tiempo de lectura por delante, y no una velocidad de resultado sin su comprensión.
 *
 * Las tres cifras son conjeturas 🟦:
 * - [MIN_WORDS]: sin al menos 600 palabras de fragmentos creíbles, el ritmo sería el de un par de páginas, y no sale.
 * - [MIN_WPM] y [MAX_WPM]: un fragmento fuera de 50–1.000 palabras por minuto no se usa. Por debajo, la página se
 *   quedó a la vista sin leer (hasta el tope de una visita, G621); por encima no puede haber ninguno, porque una
 *   página pasada más deprisa es un salto (G581) y no se guarda. Los dos bordes cuentan como creíbles.
 */
object ComfortPace {
    /** Lo mínimo leído en páginas, en palabras de fragmentos creíbles, para estimar el ritmo. 🟦 */
    const val MIN_WORDS = 600

    /** El ritmo más lento de un fragmento que se usa, en palabras por minuto. 🟦 */
    const val MIN_WPM = 50.0

    /** El ritmo más rápido de un fragmento que se usa, en palabras por minuto: el tope de G581. 🟦 */
    const val MAX_WPM = 1_000.0

    /**
     * Los minutos que faltan para leer [wordsLeft] palabras al ritmo de [newestFirst] —los fragmentos cómodos del
     * libro, el más reciente primero, como los da [ComfortHistory]—: redondeados **hacia arriba** y al menos 1.
     *
     * El ritmo es el de todos los fragmentos creíbles juntos, sus palabras entre su tiempo, así que el orden no cambia
     * nada: cuántos fragmentos recientes entran lo decide quien pide la historia, con su `limit`.
     *
     * null —y entonces no se dice nada— si los fragmentos creíbles no llegan a [MIN_WORDS] palabras, o si no queda
     * nada que leer ([wordsLeft] ≤ 0): «aprox. 1 min» de un capítulo terminado sería falso.
     */
    fun minutesLeft(
        newestFirst: List<ComfortPaceSample>,
        wordsLeft: Int,
    ): Int? {
        val kept = newestFirst.filter(::credible)
        val words = kept.sumOf { it.words.toLong() }
        val millis = kept.sumOf { it.activeMillis }
        return if (wordsLeft <= 0 || words < MIN_WORDS) {
            null
        } else {
            // minutos = palabras que quedan / (palabras / minutos leídos), con enteros y hacia arriba
            ceilDiv(wordsLeft.toLong() * millis, words * MILLIS_PER_MINUTE).coerceAtLeast(1L).toInt()
        }
    }

    /** Si [sample] tiene palabras, tiempo y un ritmo dentro de [MIN_WPM]–[MAX_WPM], los dos bordes incluidos. */
    private fun credible(sample: ComfortPaceSample): Boolean {
        if (sample.words <= 0 || sample.activeMillis <= 0L) return false
        val wordsPerMinute = sample.words * MILLIS_PER_MINUTE.toDouble() / sample.activeMillis
        return wordsPerMinute in MIN_WPM..MAX_WPM
    }

    /** [numerator] / [denominator] redondeado hacia arriba, los dos no negativos y el divisor positivo. */
    private fun ceilDiv(
        numerator: Long,
        denominator: Long,
    ): Long = (numerator + denominator - 1) / denominator

    private const val MILLIS_PER_MINUTE = 60_000L
}
