package app.lectio.core.model

import kotlin.random.Random

/**
 * Generador con semilla cuya secuencia no depende de la versión de Kotlin. La biblioteca estándar
 * solo garantiza la misma secuencia para la misma semilla «dentro de la misma versión del
 * runtime», y el reparto A/B tiene que poder reconstruirse con la semilla guardada años después
 * (docs/03 §2.3, `orpAbSeed`), y los estímulos de los ejercicios con la semilla de su pasada
 * (`drill_result.seed`, docs/04 §8). SplitMix64 (Steele, Lea y Flood, 2014): un contador de 64 bits
 * y una mezcla fija; `SplitMix64RandomTest` y `OrpTest` fijan un vector de prueba para que no
 * cambie nunca.
 *
 * Vive en `:core:model` y no en `:engine:orp` desde la fase 6: lo usan el reparto A/B del ORP y
 * `:engine:drills`, y el `ExperimentRunner` de la fase 8 lo necesitará también; ningún motor
 * tiene que depender de otro solo para sortear. Solo es estable [nextBits]: los métodos que
 * `Random` construye encima (`nextInt(until)`, `shuffle`…) son de la biblioteca estándar y su
 * algoritmo puede cambiar entre versiones, así que quien necesite una secuencia reproducible para
 * siempre los escribe sobre [nextBits], como `SeededDraws` en `:engine:drills`.
 */
class SplitMix64Random(seed: Long) : Random() {
    private var state = seed

    override fun nextBits(bitCount: Int): Int {
        state += GOLDEN_GAMMA
        var z = state
        z = (z xor (z ushr SHIFT_1)) * MIX_1
        z = (z xor (z ushr SHIFT_2)) * MIX_2
        z = z xor (z ushr SHIFT_3)
        // los bitCount bits altos, en los bajos del resultado; con 0 bits, ushr 64 no desplazaría
        return if (bitCount == 0) 0 else (z ushr (Long.SIZE_BITS - bitCount)).toInt()
    }

    private companion object {
        val GOLDEN_GAMMA = 0x9E3779B97F4A7C15uL.toLong()
        val MIX_1 = 0xBF58476D1CE4E5B9uL.toLong()
        val MIX_2 = 0x94D049BB133111EBuL.toLong()
        const val SHIFT_1 = 30
        const val SHIFT_2 = 27
        const val SHIFT_3 = 31
    }
}
