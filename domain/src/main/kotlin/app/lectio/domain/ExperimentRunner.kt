package app.lectio.domain

import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.SplitMix64Random
import app.lectio.core.model.TextSegmentRecord

/*
 * El reparto de un experimento (docs/08 §3.1): en qué orden se alternan sus dos brazos y qué trozo lee
 * cada plaza. Lo escribe entero [PreregisterExperiment] al preregistrar —de una vez y sin parada
 * anticipada (docs/10 §130b)—, y desde entonces no cambia.
 */

/**
 * El reparto contrapesado de un experimento, **determinista y sin más entrada que su semilla**: las
 * mismas plazas años después, que es lo que hace que `experiment_run.textAssignmentSeed` sirva para algo.
 *
 * **El contrapeso es ABBA por bloques de cuatro sesiones.** Por cada bloque se sortea qué brazo abre y
 * salen cuatro plazas `a, b, b, a`: dentro del bloque cada brazo lee dos veces, una en cada mitad, así
 * que una tendencia lineal —irse acostumbrando a la app, cansarse a lo largo de las semanas— afecta igual
 * a los dos. Con N=1 esas tendencias son grandes comparadas con lo que se busca, y contrapesarlas es el
 * único control que queda cuando no hay dos grupos de sujetos. Con las 12 sesiones por condición de
 * docs/10 §130b son 6 bloques y 24 plazas.
 *
 * **Los textos van emparejados por dificultad**: se ordenan, se parten en parejas y de cada pareja uno va
 * a cada brazo, sorteando con la misma semilla cuál de los dos. Así ningún brazo se queda con el tramo
 * fácil del corpus. Lo que esto **no** garantiza es que la dificultad media de los dos brazos sea
 * idéntica, y conviene no decirlo de más: la diferencia de medias es la media de las diferencias **dentro
 * de** cada pareja con el signo que le tocó a cada una, así que el emparejamiento la **acota** por lo que
 * se parecen las parejas y solo la anula si empatan. Es lo más que se puede hacer sin elegir los textos a
 * mano, y es esa cota lo que `ExperimentRunnerTest` prueba.
 *
 * **Sortea solo con [SplitMix64Random.nextBits]**, un bit por sorteo. Los métodos que
 * `kotlin.random.Random` construye encima —`nextBoolean`, `nextInt`, `shuffled`— son de la biblioteca
 * estándar y su algoritmo puede cambiar entre versiones de Kotlin, así que el esbozo de docs/08 §3.1, que
 * sortea con `rng.nextBoolean()`, no cumple lo que él mismo promete («reproducible también entre versiones
 * de Kotlin»). Hoy dan lo mismo, porque `nextBoolean` es `nextBits(1) != 0`; mañana puede que no.
 *
 * **El orden de los sorteos es parte del reparto**: primero un bit por bloque, en su orden, y después un
 * bit por pareja, también en su orden. Cambiarlo cambia el reparto de todas las semillas ya guardadas, y
 * con él lo que ya se leyó deja de coincidir con lo que la fila dice que tocaba.
 */
class ExperimentRunner(private val ids: IdSource) {
    /**
     * Las plazas del experimento [runId], de la 0 a la `2 × sessionsPerArm − 1`, en el orden en que se
     * ofrecen ([ExperimentRepository.nextSlot] toma la primera sin cumplir).
     *
     * [segments] son los trozos curados nunca leídos entre los que repartir. Si sobran, se quedan fuera
     * los más difíciles: cuáles entran **no se sortea**, porque lo que tiene que poder reconstruirse con
     * la semilla es qué lee cada plaza, y lo que hace comparables los dos brazos es el emparejamiento y
     * no cuál sea el tramo de dificultad.
     *
     * Las tres condiciones que pide están comprobadas antes, en [PreregisterExperiment], y cada una tiene
     * allí su negativa con lo que hace falta para arreglarla ([PreregisterResult.OddSessionsPerArm],
     * [PreregisterResult.NotEnoughTexts]): aquí son `require` porque llegar sin cumplirlas es un error de
     * programación y no algo que el lector pueda provocar desde la pantalla.
     */
    fun plan(
        runId: String,
        arms: List<String>,
        sessionsPerArm: Int,
        segments: List<TextSegmentRecord>,
        seed: Long,
    ): List<ExperimentSlotRecord> {
        require(arms.distinct().size == ARMS) { "un experimento compara dos brazos distintos: $arms" }
        require(sessionsPerArm > 0 && sessionsPerArm % 2 == 0) {
            "el contrapeso ABBA pide un número par de sesiones por brazo, y mayor que cero: $sessionsPerArm"
        }
        require(segments.size >= segmentsNeeded(sessionsPerArm)) {
            "faltan trozos curados: ${segments.size} de ${segmentsNeeded(sessionsPerArm)} (docs/06 §2.5)"
        }
        val draws = SplitMix64Random(seed)
        val order = armOrder(arms, sessionsPerArm, draws)
        val reading = assign(order, arms, pairs(segments, sessionsPerArm), draws)
        return order.mapIndexed { index, arm ->
            val segment = reading.getValue(index)
            ExperimentSlotRecord(
                id = ids.newId(),
                runId = runId,
                sessionIndex = index,
                arm = arm,
                textId = segment.textId,
                segmentId = segment.id,
                // la plaza nace sin sesión: mientras lo esté, su trozo queda reservado (docs/08 §3.1)
                sessionId = null,
            )
        }
    }

    /**
     * El orden de los brazos: por cada bloque de cuatro, un bit decide quién abre y sale `a, b, b, a`.
     *
     * Los bloques son `sessionsPerArm / 2`. Con un [sessionsPerArm] impar la división entera perdería las
     * dos últimas plazas —una por brazo—, así que el experimento tendría menos sesiones de las que
     * preregistró y nadie lo diría: por eso el preregistro no lo deja empezar
     * ([PreregisterResult.OddSessionsPerArm]). Un número **impar de bloques** (6 sesiones por brazo, 3
     * bloques) no tiene nada de malo: cada bloque queda contrapesado por sí mismo.
     */
    private fun armOrder(
        arms: List<String>,
        sessionsPerArm: Int,
        draws: SplitMix64Random,
    ): List<String> = buildList {
        repeat(sessionsPerArm / BLOCK_HALVES) {
            val firstOpens = draws.nextBits(1) != 0
            val opens = if (firstOpens) arms[0] else arms[1]
            val answers = if (firstOpens) arms[1] else arms[0]
            addAll(listOf(opens, answers, answers, opens))
        }
    }

    /**
     * Las parejas: los trozos ordenados por dificultad —y por identificador a igualdad, para que dos
     * trozos igual de difíciles no repartan distinto según el orden en que llegaron— partidos de dos en
     * dos, uno por brazo, y las [sessionsPerArm] primeras.
     */
    private fun pairs(
        segments: List<TextSegmentRecord>,
        sessionsPerArm: Int,
    ): List<List<TextSegmentRecord>> = segments
        .sortedWith(compareBy<TextSegmentRecord> { it.difficultyScore }.thenBy { it.id })
        .chunked(ARMS)
        .take(sessionsPerArm)

    /**
     * Qué trozo lee cada plaza: por cada pareja, un bit decide cuál de los dos va al primer brazo, y cada
     * mitad cae en la siguiente plaza libre de su brazo. Con eso, cada brazo lee **uno de cada pareja** y
     * ningún trozo se lee dos veces, que es lo que metería el recuerdo del texto en la comparación.
     */
    private fun assign(
        order: List<String>,
        arms: List<String>,
        pairs: List<List<TextSegmentRecord>>,
        draws: SplitMix64Random,
    ): Map<Int, TextSegmentRecord> {
        val places = arms.map { arm -> order.indices.filter { order[it] == arm } }
        val reading = mutableMapOf<Int, TextSegmentRecord>()
        pairs.forEachIndexed { pair, both ->
            val swapped = draws.nextBits(1) != 0
            reading[places[0][pair]] = both[if (swapped) 1 else 0]
            reading[places[1][pair]] = both[if (swapped) 0 else 1]
        }
        return reading
    }

    companion object {
        /** Los brazos que compara un experimento: ninguno de los cinco de docs/08 §3 compara tres. */
        private const val ARMS = 2

        /** Las plazas de cada brazo en un bloque ABBA de cuatro: dos, una en cada mitad. */
        private const val BLOCK_HALVES = 2

        /**
         * Los trozos curados nunca leídos que pide un experimento de [sessionsPerArm] sesiones por brazo:
         * uno por plaza, 24 con las 12 de docs/10 §130b (el presupuesto, en docs/06 §2.5). Lo mira el
         * preregistro antes de repartir, y es la misma cuenta que el reparto: está escrita una sola vez.
         */
        fun segmentsNeeded(sessionsPerArm: Int): Int = ARMS * sessionsPerArm
    }
}
