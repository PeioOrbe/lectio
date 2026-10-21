package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import app.lectio.engine.strength.StrengthFixtures.disc
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll

/**
 * Las reglas de la carga como propiedades (encargo §2 y §3): toda carga leída es simétrica, alcanzable con el
 * inventario y nunca mayor que lo que este da; cualquier fallo añadido a una lectura buena la vuelve dudosa, con su
 * razón entre las que da; y lo que se propone en una duda es lo leído cuando se puede decir algo.
 *
 * Los pesos y la barra son múltiplos de 0,25 kg, y los umbrales y las confianzas, de 1/1024: las sumas son exactas.
 */
class LoadRulesProperties : StringSpec({
    // Una lectura buena con un inventario cualquiera: de cada peso, de mayor a menor, como mucho count / 2 discos;
    // los dos lados iguales, la tarjeta a la vista y la confianza en el umbral o por encima.
    val scenarios = arbitrary { rs ->
        val inventory = POOL.filter { rs.random.nextBoolean() }.map { disc(it, rs.random.nextInt(0, 9)) }
        val side = ArrayList<Double>()
        for (spec in inventory.sortedByDescending { it.weightKg }) {
            repeat(rs.random.nextInt(0, spec.count / 2 + 1)) { side.add(spec.weightKg) }
        }
        val floor = rs.random.nextInt(512, 1015)
        LoadScenario(
            inventory = inventory,
            barKg = rs.random.nextInt(20, 161) / 4.0,
            threshold = floor / 1024.0,
            side = side.toList(),
            reading = LoadReading(
                atMicros = 0,
                leftKg = side.toList(),
                rightKg = side.toList(),
                confidence = rs.random.nextInt(floor, 1025) / 1024.0,
                referenceCardVisible = true,
            ),
        )
    }

    // Cada fallo que se le puede añadir a una lectura, con la razón que tiene que salir.
    val faults: List<Pair<LoadDoubt, (LoadScenario) -> LoadReading>> = listOf(
        LoadDoubt.CARD_NOT_VISIBLE to { s: LoadScenario -> s.reading.copy(referenceCardVisible = false) },
        LoadDoubt.LOW_CONFIDENCE to { s: LoadScenario -> s.reading.copy(confidence = s.threshold - 1.0 / 1024) },
        LoadDoubt.SIDE_UNREADABLE to { s: LoadScenario -> s.reading.copy(leftKg = null) },
        LoadDoubt.SIDE_UNREADABLE to { s: LoadScenario -> s.reading.copy(rightKg = null) },
        LoadDoubt.ASYMMETRIC to { s: LoadScenario -> s.reading.copy(rightKg = s.side + FOREIGN) },
        LoadDoubt.NOT_IN_INVENTORY to { s: LoadScenario -> s.both(s.side + FOREIGN) },
        LoadDoubt.OUTER_HEAVIER to { s: LoadScenario -> s.both(listOf(FOREIGN) + s.side.ifEmpty { listOf(1.0) }) },
        LoadDoubt.TOO_MANY_DISCS to { s: LoadScenario ->
            s.both(s.side + List(perSide(s.inventory) + 1 - s.side.size) { FOREIGN })
        },
    )

    // Una lectura cualquiera: una buena con cada fallo añadido con probabilidad 1/4, así que una de cada diez, más o
    // menos, se queda sin ninguno.
    val messy = arbitrary { rs ->
        val scenario = scenarios.bind()
        var reading = scenario.reading
        for ((_, fault) in faults) {
            if (rs.random.nextInt(4) == 0) reading = fault(scenario.copy(reading = reading))
        }
        scenario.copy(reading = reading)
    }

    "una lectura buena se lee: la barra más dos veces un lado, y nunca más de lo que da el inventario" {
        checkAll(scenarios) { s ->
            val read = LoadRules.verdict(s.reading, s.inventory, s.barKg, s.threshold)
                .shouldBeInstanceOf<LoadVerdict.Read>()
            read.kg shouldBe s.barKg + 2 * s.side.sum()
            read.kg shouldBeLessThanOrEqual s.barKg + 2 * s.inventory.sumOf { it.weightKg * (it.count / 2) }
            read.kg shouldBeGreaterThanOrEqual s.barKg
            read.confidence shouldBe s.reading.confidence
        }
    }

    "cualquier fallo añadido a una lectura buena la vuelve dudosa, con su razón entre las que da" {
        checkAll(scenarios) { s ->
            for ((reason, fault) in faults) {
                val verdict = LoadRules.verdict(fault(s), s.inventory, s.barKg, s.threshold)
                withClue("$reason sobre ${s.reading}") {
                    verdict.shouldBeInstanceOf<LoadVerdict.Doubtful>().reasons shouldContain reason
                }
            }
        }
    }

    "una lectura solo se da por buena si no falla ninguna regla: simétrica, de fiar y alcanzable con el inventario" {
        checkAll(messy) { s ->
            val verdict = LoadRules.verdict(s.reading, s.inventory, s.barKg, s.threshold)
            val left = s.reading.leftKg
            // Simétrica por las sumas: dos lados de la misma suma son la misma carga, los lleve como los lleve.
            val right = s.reading.rightKg
            val symmetric = left != null && right != null && left.sum() == right.sum()
            val trusted = s.reading.referenceCardVisible && s.reading.confidence >= s.threshold
            val reachable = left != null && isReachable(left, s.inventory)
            withClue(s.reading) {
                (verdict is LoadVerdict.Read) shouldBe (symmetric && trusted && reachable)
            }
        }
    }

    "lo que se propone en una duda: lo que suman los lados si suman lo mismo, el único legible, y si no, nada" {
        checkAll(messy) { s ->
            val verdict = LoadRules.verdict(s.reading, s.inventory, s.barKg, s.threshold)
            if (verdict is LoadVerdict.Doubtful) {
                val sums = listOfNotNull(s.reading.leftKg, s.reading.rightKg).map { it.sum() }.distinct()
                verdict.bestGuessKg shouldBe sums.singleOrNull()?.let { s.barKg + 2 * it }
            }
        }
    }
})

/** Los pesos de los inventarios generados: los cuatro del usuario y tres que podría tener, todos múltiplos de 0,25. */
private val POOL = listOf(1.25, 2.5, 5.0, 10.0, 15.0, 20.0, 25.0)

/** Un peso que no está en ningún inventario y es más ligero que todos: añadido fuera, no desordena un lado. */
private const val FOREIGN = 0.5

/** Cuántos discos caben en un lado con todo el inventario: la mitad de los de cada peso, sumada. */
private fun perSide(inventory: List<DiscSpec>): Int = inventory.sumOf { it.count / 2 }

/**
 * Si un lado se puede cargar con el inventario, contado aparte de [LoadRules]: no más discos de los que caben por
 * lado, de mayor a menor, y de cada peso no más de la mitad de los que hay.
 */
private fun isReachable(
    side: List<Double>,
    inventory: List<DiscSpec>,
): Boolean {
    val ordered = side.zipWithNext().all { (inner, outer) -> outer <= inner }
    val available = side.distinct().all { kg ->
        side.count { it == kg } <= inventory.filter { it.weightKg == kg }.sumOf { it.count / 2 }
    }
    return side.size <= perSide(inventory) && ordered && available
}

private data class LoadScenario(
    val inventory: List<DiscSpec>,
    val barKg: Double,
    val threshold: Double,
    /** El lado bueno del que sale la lectura, aunque los fallos se la cambien. */
    val side: List<Double>,
    val reading: LoadReading,
) {
    fun both(discs: List<Double>): LoadReading = reading.copy(leftKg = discs, rightKg = discs)
}
