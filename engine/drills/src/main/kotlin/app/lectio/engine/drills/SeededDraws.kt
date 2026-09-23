package app.lectio.engine.drills

import app.lectio.core.model.SplitMix64Random

/**
 * Los sorteos de los ejercicios, reproducibles para siempre a partir de una semilla guardada
 * (`drill_result.seed`, docs/04 §8).
 *
 * [SplitMix64Random] garantiza su secuencia de bits, pero los métodos que `kotlin.random.Random`
 * construye encima —`nextInt(until)`, `nextDouble`, `shuffled`— son de la biblioteca estándar y su
 * algoritmo puede cambiar entre versiones de Kotlin: una semilla guardada hoy daría otros estímulos
 * mañana. Por eso aquí todo sale de `nextBits` con algoritmos escritos y fijados en este fichero, y
 * `SeededDrawsTest` fija un vector.
 *
 * Cada ensayo sortea con su propio generador, derivado de la semilla de la pasada y de su índice
 * ([forTrial]): el estímulo del ensayo *k* depende solo de la semilla, de *k* y del valor de la
 * escalera, no de cuántos sorteos gastaron los ensayos anteriores. Un ensayo marcado que se repite
 * recibe otro índice y, con él, otro estímulo.
 */
class SeededDraws(seed: Long) {
    private val source = SplitMix64Random(seed)

    /** Un entero uniforme en `0 until bound`, por rechazo sobre 31 bits (el método de `java.util.Random`). */
    fun nextInt(bound: Int): Int {
        require(bound > 0) { "cota no positiva: $bound" }
        if (bound and (bound - 1) == 0) {
            return ((bound.toLong() * source.nextBits(INT_BITS)) shr INT_BITS).toInt()
        }
        var bits: Int
        var value: Int
        do {
            bits = source.nextBits(INT_BITS)
            value = bits % bound
        } while (bits - value + (bound - 1) < 0) // el último tramo incompleto sesgaría los restos
        return value
    }

    /** Un real uniforme en [0, 1), con 53 bits como `java.util.Random.nextDouble`. */
    fun nextDouble(): Double {
        val high = source.nextBits(HIGH_BITS).toLong() shl LOW_BITS
        return (high + source.nextBits(LOW_BITS)) * DOUBLE_UNIT
    }

    /** Uno de [items], uniforme. */
    fun <T> pick(items: List<T>): T {
        require(items.isNotEmpty()) { "no hay de dónde elegir" }
        return items[nextInt(items.size)]
    }

    /** Una permutación uniforme de [items] (Fisher–Yates desde el final). */
    fun <T> shuffled(items: List<T>): List<T> {
        val result = items.toMutableList()
        for (i in result.lastIndex downTo 1) {
            val j = nextInt(i + 1)
            val tmp = result[i]
            result[i] = result[j]
            result[j] = tmp
        }
        return result
    }

    /** [count] elementos distintos de [items] (por posición), en orden aleatorio: Fisher–Yates parcial. */
    fun <T> sample(
        items: List<T>,
        count: Int,
    ): List<T> {
        require(count in 0..items.size) { "no se pueden sacar $count de ${items.size}" }
        val pool = items.toMutableList()
        for (i in 0 until count) {
            val j = i + nextInt(pool.size - i)
            val tmp = pool[i]
            pool[i] = pool[j]
            pool[j] = tmp
        }
        return pool.subList(0, count).toList()
    }

    companion object {
        private const val INT_BITS = 31
        private const val HIGH_BITS = 26
        private const val LOW_BITS = 27
        private const val DOUBLE_UNIT = 1.0 / (1L shl 53)
        private const val HALF_BITS = 32
        private const val LOW_MASK = 0xFFFF_FFFFL

        /**
         * La semilla del ensayo [trialIndex] de una pasada sembrada con [passSeed]:
         * `mezcla(mezcla(passSeed) + trialIndex)`, donde `mezcla` es la primera salida de 64 bits de
         * SplitMix64 sembrado con su argumento. La mezcla de SplitMix64 separa dos entradas
         * consecutivas, así que las semillas de ensayos vecinos no se parecen.
         *
         * La semilla de la pasada se mezcla **antes** de sumarle el índice: con `mezcla(passSeed +
         * trialIndex)`, el ensayo *k* de la pasada `s + 1` era el ensayo *k + 1* de la pasada `s`, y
         * quien sembrara las pasadas con un contador vería los mismos estímulos desplazados un
         * ensayo. Así, dos pasadas solo comparten semillas de ensayo si sus semillas mezcladas
         * distan menos que su número de ensayos, del orden de una vez en 2⁶⁴ / 100.
         */
        fun trialSeed(
            passSeed: Long,
            trialIndex: Int,
        ): Long = mix(mix(passSeed) + trialIndex)

        /** La primera salida de 64 bits de SplitMix64 sembrado con [seed]: dos de 32, la alta primero. */
        private fun mix(seed: Long): Long {
            val mixer = SplitMix64Random(seed)
            val high = mixer.nextBits(HALF_BITS).toLong() shl HALF_BITS
            return high or (mixer.nextBits(HALF_BITS).toLong() and LOW_MASK)
        }

        /** El generador del ensayo [trialIndex] (ver [trialSeed]). */
        fun forTrial(
            passSeed: Long,
            trialIndex: Int,
        ): SeededDraws = SeededDraws(trialSeed(passSeed, trialIndex))
    }
}
