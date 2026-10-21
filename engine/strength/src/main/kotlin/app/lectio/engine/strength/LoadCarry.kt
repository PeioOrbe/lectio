package app.lectio.engine.strength

/**
 * Cuánto confía el PC en que los discos de una lectura son los de antes (capa C2a): el **camino** de «los mismos
 * discos» que va de una lectura hacia atrás por sus `previous`. Cada paso es una afirmación del PC con su confianza
 * ([PreviousReading.sameConfidence]) —que la pila no cambió entre dos lecturas suyas—, y el camino entero vale el
 * producto: que no cambió en ninguno de los pasos. Lo decide la tableta, con su umbral congelado ([SetJudge], G723);
 * el PC solo dice lo que vio.
 *
 * Lo que **no** hace: no sabe de series ni de cargas, y no aprende nada de las respuestas.
 */
object LoadCarry {
    /**
     * El producto de las `sameConfidence` del camino que va de [reading] hacia atrás por `previous` hasta la primera
     * lectura con `atMicros ≤ beforeMicros`; 1 si [reading] ya lo es, porque el camino está vacío. null si se corta
     * antes: un `previous` null, o uno cuyo `atMicros` no es el de ninguna lectura de [readings] —con dos en el mismo
     * instante, la última de la lista, que es la que llegó después, como en [LoadForSet]—. **Nunca a través de una
     * lectura que no está**: un paso del que no se tiene la lectura no dice de qué discos habla.
     *
     * Termina siempre: los `atMicros` del camino bajan estrictamente, porque el constructor de [LoadReading] exige que
     * su `previous` sea de antes, y [readings] es finita.
     */
    fun chainConfidence(
        reading: LoadReading,
        readings: List<LoadReading>,
        beforeMicros: Long,
    ): Double? {
        // null en cuanto el camino se corta; si no, la lectura del paso al que se ha llegado.
        var current: LoadReading? = reading
        var product = 1.0
        while (current != null && current.atMicros > beforeMicros) {
            val step = current.previous
            product *= step?.sameConfidence ?: 0.0
            current = step?.let { previous -> readings.lastOrNull { it.atMicros == previous.atMicros } }
        }
        return product.takeIf { current != null }
    }
}
