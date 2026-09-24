package app.lectio.engine.adaptive

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import kotlin.math.exp
import kotlin.random.Random

/**
 * La escalera de docs/04 §6.1: la normalización por pregunta, las reversiones y, sobre todo, que
 * converge a la tasa objetivo con tres y con seis preguntas por bloque (docs/08 §6.2).
 */
class ComprehensionStaircaseTest : StringSpec({

    val objetivo = 0.85

    "un bloque perfecto sube exactamente el paso, con tres y con seis preguntas" {
        ComprehensionStaircase(objetivo).next(300.0, correctWeight = 3.0, totalWeight = 3.0) shouldBe
            (325.0 plusOrMinus 1e-9)
        ComprehensionStaircase(objetivo).next(300.0, correctWeight = 6.0, totalWeight = 6.0) shouldBe
            (325.0 plusOrMinus 1e-9)
    }

    "un bloque en blanco baja p/(1 − p) veces el paso: con 0,85, unas 5,7 veces" {
        val siguiente = ComprehensionStaircase(objetivo).next(300.0, correctWeight = 0.0, totalWeight = 6.0)

        siguiente shouldBe (300.0 - 25.0 * 0.85 / 0.15 plusOrMinus 1e-9)
    }

    "acertar justo la tasa objetivo no mueve la escalera" {
        // 17 de 20 es exactamente 0,85: la deriva esperada es nula donde la tasa vale p.
        ComprehensionStaircase(objetivo).next(300.0, correctWeight = 17.0, totalWeight = 20.0) shouldBe
            (300.0 plusOrMinus 1e-9)
    }

    "la pregunta es el ensayo: un 5 de 6 baja menos de un paso, no los 5,7 de un bloque fallado" {
        // Si el ensayo fuera el bloque, 5/6 = 0,83 sería un fallo y bajaría 5,7 pasos; con seis
        // ensayos, cinco aciertos y un fallo suman +5·(1 − p) − 1·p = +0,75 − 0,85 < 0... y baja poco.
        val delta = ComprehensionStaircase(objetivo).next(300.0, correctWeight = 5.0, totalWeight = 6.0) - 300.0

        delta shouldBe (25.0 * (5.0 - 0.85 * 6.0) / (6.0 * 0.15) plusOrMinus 1e-9)
        withClue("un fallo de seis cuesta menos de un paso, no cinco") { delta shouldBeGreaterThan -25.0 }
    }

    "las reversiones reducen el paso cada dos, hasta el mínimo" {
        val escalera = ComprehensionStaircase(objetivo)
        var wpm = 300.0
        // arriba, abajo, arriba, abajo...: cada cambio de dirección es una reversión
        repeat(10) { i ->
            val correct = if (i % 2 == 0) 6.0 else 0.0
            wpm = escalera.next(wpm, correct, 6.0)
        }
        escalera.reversalCount shouldBe 9
        escalera.currentStep shouldBe (25.0 * 0.7 * 0.7 * 0.7 * 0.7 plusOrMinus 1e-9)

        repeat(20) { i -> wpm = escalera.next(wpm, if (i % 2 == 0) 6.0 else 0.0, 6.0) }
        withClue("el paso no baja del mínimo") { escalera.currentStep shouldBe 5.0 }
    }

    "el umbral descarta las dos primeras reversiones, necesita cuatro más y es su media" {
        // Bloques alternos perfecto/en blanco desde 1.000: cada uno a partir del segundo es una
        // reversión, anotada en el WPM al que se llegó. Un bloque perfecto sube el paso; uno en
        // blanco baja 0,85/0,15 = 5,6667 pasos; y el paso se multiplica por 0,7 cada dos
        // reversiones, **para el bloque siguiente**: el desplazamiento de un bloque se calcula con
        // el paso vigente al empezarlo, como en el fragmento de docs/04 §6.1.
        val bajada = 0.85 / 0.15
        val r1 = 1_025.0 // tras +25
        val r2 = r1 - 25.0 * bajada // 883,33; segunda reversión: el paso baja a 17,5 desde el bloque siguiente
        val r3 = r2 + 25.0 // 908,33
        val r4 = r3 - 17.5 * bajada // 809,17; cuarta: el paso baja a 12,25
        val r5 = r4 + 17.5 // 826,67
        val r6 = r5 - 12.25 * bajada // 757,25; sexta: el paso baja a 8,575
        val escalera = ComprehensionStaircase(objetivo)
        var wpm = 1_000.0
        fun bloque(perfecto: Boolean) {
            wpm = escalera.next(wpm, if (perfecto) 6.0 else 0.0, 6.0)
        }

        repeat(6) { i -> bloque(perfecto = i % 2 == 0) }
        withClue("cinco reversiones: las dos de calentamiento y tres más, que no llegan a cuatro") {
            escalera.reversalCount shouldBe 5
            escalera.threshold().shouldBeNull()
        }

        bloque(perfecto = true)
        escalera.reversalCount shouldBe 6
        withClue("la media de las reversiones 3 a 6: (908,33 + 809,17 + 826,67 + 757,25) / 4") {
            escalera.threshold().shouldNotBeNull() shouldBe ((r3 + r4 + r5 + r6) / 4 plusOrMinus 1e-9)
            escalera.threshold()!! shouldBe (825.354 plusOrMinus 0.001)
        }
    }

    "un bloque sin preguntas o con más aciertos que preguntas no es un ensayo" {
        shouldThrow<IllegalArgumentException> { ComprehensionStaircase(objetivo).next(300.0, 0.0, 0.0) }
        shouldThrow<IllegalArgumentException> { ComprehensionStaircase(objetivo).next(300.0, 4.0, 3.0) }
        shouldThrow<IllegalArgumentException> { ComprehensionStaircase(1.0) }
    }

    "converge a la tasa de acierto objetivo con 3 y con 6 preguntas por bloque" {
        // Un lector simulado con probabilidad logística de acertar cada pregunta (docs/08 §6.2):
        // p(w) = 0,97 / (1 + exp((w − 500) / 40)); la tasa 0,85 se cruza a unos 462 WPM. Se mide
        // la tasa de acierto real en los últimos 300 bloques, que es lo que la escalera controla.
        checkAll(Arb.int(1..20)) { seed ->
            listOf(3, 6).forEach { preguntas ->
                val random = Random(seed)
                val escalera = ComprehensionStaircase(objetivo)
                var wpm = 300.0
                var aciertos = 0
                var ensayos = 0
                repeat(600) { bloque ->
                    val p = 0.97 / (1 + exp((wpm - 500.0) / 40.0))
                    val correctos = (1..preguntas).count { random.nextDouble() < p }
                    if (bloque >= 300) {
                        aciertos += correctos
                        ensayos += preguntas
                    }
                    wpm = escalera.next(wpm, correctos.toDouble(), preguntas.toDouble())
                }
                val tasa = aciertos.toDouble() / ensayos
                withClue("con $preguntas preguntas y semilla $seed, la tasa real fue $tasa") {
                    tasa shouldBeGreaterThan objetivo - 0.04
                    tasa shouldBeLessThan objetivo + 0.04
                }
            }
        }
    }
})
