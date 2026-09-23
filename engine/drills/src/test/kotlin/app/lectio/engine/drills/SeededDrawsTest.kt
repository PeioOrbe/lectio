package app.lectio.engine.drills

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/**
 * Los sorteos de los ejercicios: reproducibles por semilla y con algoritmos propios sobre
 * `SplitMix64Random.nextBits`, no con los de `kotlin.random.Random`, que pueden cambiar entre
 * versiones de Kotlin. El vector fija la secuencia: si cambia, cambian los estímulos de todas las
 * semillas guardadas.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class SeededDrawsTest : StringSpec({

    "un vector fijo: la misma semilla da los mismos sorteos hoy y en cualquier versión" {
        val draws = SeededDraws(42L)
        List(8) { draws.nextInt(10) } shouldBe listOf(1, 3, 1, 5, 5, 7, 2, 3)
        List(3) { SeededDraws.trialSeed(42L, it) } shouldBe
            listOf(-2025908500129719855L, -2482749756529823993L, 8997238441863844318L)
        SeededDraws(7L).shuffled((1..6).toList()) shouldBe listOf(6, 1, 2, 4, 3, 5)
        SeededDraws(7L).nextDouble() shouldBe 0.38982974017841054
    }

    "nextInt cae en su rango, también con potencias de dos, y reparte uniforme" {
        checkAll(Arb.long(), Arb.int(1..1_000)) { seed, bound ->
            val draws = SeededDraws(seed)
            repeat(20) { draws.nextInt(bound) shouldBeInRange (0 until bound) }
        }
        // 60.000 tiradas de un dado de 6 (rechazo) y de 8 (potencia de dos): cada cara ±5 % de lo esperado
        listOf(6, 8).forEach { faces ->
            val draws = SeededDraws(20_260_923L)
            val counts = IntArray(faces)
            repeat(60_000) { counts[draws.nextInt(faces)]++ }
            val expected = 60_000 / faces
            val range = (expected * 95 / 100)..(expected * 105 / 100)
            counts.forEach { withClue("$faces caras: ${counts.toList()}") { it shouldBeInRange range } }
        }
        shouldThrow<IllegalArgumentException> { SeededDraws(1L).nextInt(0) }
    }

    "nextDouble está en [0, 1)" {
        checkAll(Arb.long()) { seed ->
            val value = SeededDraws(seed).nextDouble()
            value shouldBeGreaterThanOrEqual 0.0
            value shouldBeLessThan 1.0
        }
    }

    "shuffled es una permutación, sample saca distintos y pick uno de la lista" {
        checkAll(Arb.long(), Arb.int(0..30)) { seed, size ->
            val items = (0 until size).toList()
            val draws = SeededDraws(seed)
            draws.shuffled(items) shouldContainExactlyInAnyOrder items
            val count = if (size == 0) 0 else draws.nextInt(size + 1)
            val sample = draws.sample(items, count)
            sample.size shouldBe count
            sample.distinct().size shouldBe count
            if (size > 0) draws.pick(items) shouldBeIn items
        }
        shouldThrow<IllegalArgumentException> { SeededDraws(1L).sample(listOf(1, 2), 3) }
        shouldThrow<IllegalArgumentException> { SeededDraws(1L).pick(emptyList<Int>()) }
    }

    "dos pasadas de semillas vecinas no comparten ningún ensayo, ni desplazado" {
        // quien siembra las pasadas con un contador (semilla de sesión + paso) no debe ver en la
        // pasada p + 1 los estímulos de la p corridos un ensayo
        checkAll(PropTestConfig(iterations = 200), Arb.long(), Arb.int(1..16)) { seed, distance ->
            val here = (0 until 300).map { SeededDraws.trialSeed(seed, it) }.toSet()
            val there = (0 until 300).map { SeededDraws.trialSeed(seed + distance, it) }.toSet()
            withClue("semillas $seed y ${seed + distance}") { (here intersect there) shouldBe emptySet() }
        }
    }

    "cada ensayo sortea con su propia semilla: la del ensayo k no depende de los anteriores" {
        checkAll(PropTestConfig(iterations = 200), Arb.long(), Arb.int(0..500)) { seed, index ->
            val a = SeededDraws.forTrial(seed, index)
            val b = SeededDraws.forTrial(seed, index)
            List(5) { a.nextInt(1_000_000) } shouldBe List(5) { b.nextInt(1_000_000) }
            SeededDraws.trialSeed(seed, index) shouldNotBe SeededDraws.trialSeed(seed, index + 1)
        }
    }
})
