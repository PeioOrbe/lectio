package app.lectio.engine.strength

import kotlin.math.abs

/**
 * Vuelve a casar las series provisionales con las de la pasada definitiva (G714, encargo §3). Si el directo tuvo
 * huecos, la tableta sube la grabación entera y esa pasada **sustituye** a la provisional; lo que el usuario confirmó
 * en los descansos se conserva si su serie vuelve a encontrarse en el mismo instante del vídeo, con una tolerancia
 * (`reconciliationToleranceMillis`, 2 s 🟦 de fábrica), y si no, se vuelve a preguntar al terminar.
 *
 * El emparejamiento es voraz por cercanía: primero el par de inicios más cercanos de todos, y así mientras quede
 * alguno dentro de la tolerancia. No busca el de distancia total mínima, que con los valores de fábrica —series que
 * empiezan a más de 15 s unas de otras y 2 s de tolerancia— es el mismo, porque cada inicio tiene como mucho un
 * candidato. Lo que sí garantiza siempre es que no deja sin casar a dos series que se podían casar.
 *
 * Empareja **series**, cada una con su inicio, y no dudas: una duda se casa a través de la serie por la que pregunta,
 * y la que se queda sin serie se vuelve a preguntar enlazando la anterior (`reaskOf`, G714).
 *
 * Lo que **no** hace: no compara nada más que el inicio —ni el ejercicio ni las reps, que son justo lo que la pasada
 * definitiva puede haber corregido— y no decide qué se hace con una duda sin casar.
 */
object Reconciliation {
    /**
     * Qué serie definitiva es cada provisional: de índice de [previousStarts] a índice de [definitiveStarts], los dos
     * en micros del vídeo. Cada índice de un lado se usa como mucho una vez, y solo se casan inicios a
     * [toleranceMicros] o menos. Con dos pares igual de cercanos, primero el de la provisional anterior y luego el de
     * la definitiva anterior, en el orden de las listas. Una provisional sin pareja no está en el mapa.
     */
    fun match(
        previousStarts: List<Long>,
        definitiveStarts: List<Long>,
        toleranceMicros: Long,
    ): Map<Int, Int> {
        require(toleranceMicros >= 0) { "una tolerancia negativa no casa nada: $toleranceMicros µs" }
        val candidates = ArrayList<Candidate>()
        previousStarts.forEachIndexed { previous, previousStart ->
            definitiveStarts.forEachIndexed { definitive, definitiveStart ->
                val distance = abs(previousStart - definitiveStart)
                if (distance <= toleranceMicros) candidates.add(Candidate(previous, definitive, distance))
            }
        }
        candidates.sortWith(CLOSEST_FIRST)
        val matched = sortedMapOf<Int, Int>()
        val taken = HashSet<Int>()
        for (candidate in candidates) {
            if (candidate.previous !in matched && candidate.definitive !in taken) {
                matched[candidate.previous] = candidate.definitive
                taken.add(candidate.definitive)
            }
        }
        return matched
    }

    private class Candidate(
        val previous: Int,
        val definitive: Int,
        val distance: Long,
    )

    private val CLOSEST_FIRST: Comparator<Candidate> = compareBy<Candidate> { it.distance }
        .thenBy { it.previous }
        .thenBy { it.definitive }
}
