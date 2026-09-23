package app.lectio.engine.drills.staircase

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlin.math.pow

/** La escalera de Kaernbach de los ejercicios: pasos, rejilla, reversiones, umbral, censura y parada. */
class DrillStaircaseTest : StringSpec({

    @Suppress("LongParameterList") // cada número de la escalera con su nombre; el test pone solo los suyos
    fun params(
        harder: HarderWhen = HarderWhen.HIGHER,
        start: Double = 5.0,
        floor: Double = 2.0,
        ceiling: Double = 12.0,
        grid: Double = 1.0,
        step: Double = 1.0,
        minStep: Double = 0.25,
        target: Double = 0.8,
        maxTrials: Int = 1_000,
        maxReversals: Int = 1_000,
        alpha: Double = 0.05,
    ) = StaircaseParams(
        start = start,
        floor = floor,
        ceiling = ceiling,
        gridStep = grid,
        harderWhen = harder,
        target = target,
        initialStep = step,
        minStep = minStep,
        stepDecay = 0.5,
        discardReversals = 2,
        minCountedReversals = 4,
        minTrialsAtBound = 5,
        maxTrials = maxTrials,
        maxReversals = maxReversals,
        censoringAlpha = alpha,
    )

    "un acierto endurece un paso y un fallo facilita p/(1 − p) pasos: 4 con p = 0,80" {
        DrillStaircase(params()).apply { record(true) }.internalValue shouldBe (6.0 plusOrMinus 1e-12)
        DrillStaircase(params(start = 8.0)).apply { record(false) }.internalValue shouldBe (4.0 plusOrMinus 1e-12)
        // con «menos es más difícil», al revés
        val lower = params(harder = HarderWhen.LOWER, start = 8.0)
        DrillStaircase(lower).apply { record(true) }.internalValue shouldBe (7.0 plusOrMinus 1e-12)
        DrillStaircase(lower).apply { record(false) }.internalValue shouldBe (12.0 plusOrMinus 1e-12)
        // con otro objetivo, otra razón: 0,75 → 3
        DrillStaircase(params(start = 8.0, target = 0.75)).apply { record(false) }.internalValue shouldBe
            (5.0 plusOrMinus 1e-12)
    }

    "se presenta la casilla más cercana del valor interno, sin salir de la rejilla" {
        val staircase = DrillStaircase(params(start = 5.0, step = 0.25, floor = 2.0, ceiling = 6.0))
        staircase.value shouldBe 5.0
        staircase.record(true) // 5,25
        staircase.value shouldBe 5.0
        staircase.record(true) // 5,5: la mitad sube
        staircase.value shouldBe 6.0
        repeat(10) { staircase.record(true) }
        staircase.internalValue shouldBe 6.0 // el tope
        staircase.value shouldBe 6.0
        // una rejilla de medio grado
        val degrees = DrillStaircase(params(start = 1.2, floor = 0.5, ceiling = 5.0, grid = 0.5, step = 0.5))
        degrees.value shouldBe 1.0
        degrees.params.gridSize shouldBe 10
        degrees.params.valueAt(9) shouldBe 5.0
    }

    "cada cambio de sentido es una reversión, anotada en el valor presentado; el paso se reduce cada dos" {
        val staircase = DrillStaircase(params(start = 6.0, step = 1.0, minStep = 0.25))
        // acierto en 6 (→7), fallo en 7 (reversión 1, →3), acierto en 3 (reversión 2, →4; el paso
        // pasa a 0,5 desde el ensayo siguiente)
        staircase.record(true)
        staircase.record(false)
        staircase.record(true)
        staircase.reversalValues shouldContainExactly listOf(7.0, 3.0)
        staircase.internalValue shouldBe (4.0 plusOrMinus 1e-9)
        staircase.step shouldBe 0.5
        // fallo en 4 (reversión 3, →2), acierto en 2 (reversión 4: el paso, a 0,25), y ya no baja
        staircase.record(false)
        staircase.record(true)
        staircase.reversalValues shouldContainExactly listOf(7.0, 3.0, 4.0, 2.0)
        staircase.step shouldBe 0.25
        repeat(6) { staircase.record(it % 2 == 0) }
        staircase.step shouldBe 0.25
    }

    "el umbral es la media de las reversiones sin las dos primeras, y sin cuatro contadas no hay" {
        val staircase = DrillStaircase(params(start = 6.0, step = 0.25, minStep = 0.25))
        // alterna fallo y acierto: cada respuesta desde la segunda es una reversión
        listOf(false, true, false, true, false).forEach(staircase::record)
        staircase.reversalCount shouldBe 4
        withClue("dos contadas no bastan") { staircase.estimate().value.shouldBeNull() }
        staircase.record(false) // mismo sentido: no es reversión
        staircase.reversalCount shouldBe 4
        staircase.record(true)
        staircase.reversalCount shouldBe 5
        withClue("tres tampoco") { staircase.estimate().value.shouldBeNull() }
        staircase.record(false)
        staircase.reversalCount shouldBe 6
        val values = staircase.reversalValues
        staircase.estimate().let {
            it.censoring shouldBe Censoring.NONE
            it.countedReversals shouldBe 4
            it.value!! shouldBe (values.drop(2).average() plusOrMinus 1e-12)
        }
    }

    "quien lo acierta todo se queda contra el tope: umbral censurado «≥ tope», no un número" {
        // dos ensayos para llegar al tope y catorce en él: 14 de 14 con una tasa del 80 % saldría
        // un 4,4 % de las veces; 13 de 13, un 5,5 %, que no basta
        val staircase = DrillStaircase(params(start = 10.0))
        repeat(15) { staircase.record(true) }
        staircase.estimate().censoring shouldBe Censoring.NONE
        staircase.record(true)
        staircase.estimate().let {
            it.censoring shouldBe Censoring.AT_CEILING
            it.value shouldBe 12.0
            it.censoredAtHardEnd.shouldBeTrue()
        }
        // con exposiciones, el extremo difícil es el suelo: «≤ 1 fotograma»
        val exposure = DrillStaircase(params(harder = HarderWhen.LOWER, start = 3.0, floor = 1.0, ceiling = 30.0))
        repeat(16) { exposure.record(true) }
        exposure.estimate().let {
            it.censoring shouldBe Censoring.AT_FLOOR
            it.value shouldBe 1.0
            it.censoredAtHardEnd.shouldBeTrue()
        }
    }

    "quien falla también en lo más fácil se queda contra el otro extremo, que no es el difícil" {
        val staircase = DrillStaircase(params(start = 3.0))
        repeat(8) { staircase.record(false) }
        staircase.estimate().let {
            it.censoring shouldBe Censoring.AT_FLOOR
            it.value shouldBe 2.0
            it.censoredAtHardEnd.shouldBeFalse()
        }
    }

    "la censura pide una prueba binomial en el extremo, no una tasa puntual: 4 de 5 no basta" {
        fun atCeiling(
            hits: Int,
            misses: Int,
            alpha: Double = 0.05,
        ): Censoring {
            // con paso fijo de una casilla, un fallo baja cuatro y cuatro aciertos vuelven al tope
            // sin pasar por él: solo los ensayos de la lista cuentan en el extremo
            val staircase = DrillStaircase(params(start = 12.0, step = 1.0, minStep = 1.0, alpha = alpha))
            (List(misses) { false } + List(hits) { true }).forEach { answer ->
                // se vuelve siempre al tope para que cada ensayo cuente en él
                check(staircase.value == 12.0) { "el ensayo no fue en el tope" }
                staircase.record(answer)
                if (!answer) repeat(4) { staircase.record(true) }
            }
            return staircase.estimate().censoring
        }
        data class Row(val hits: Int, val misses: Int, val censoring: Censoring)
        listOf(
            // con una tasa verdadera de 0,70, un 4 de 5 sale la mitad de las veces
            Row(4, 1, Censoring.NONE),
            Row(5, 0, Censoring.NONE),
            Row(13, 0, Censoring.NONE), // P = 0,055
            Row(14, 0, Censoring.AT_CEILING), // P = 0,044
            Row(20, 1, Censoring.NONE), // P = 0,058
            Row(21, 1, Censoring.AT_CEILING), // P = 0,048
            Row(28, 2, Censoring.AT_CEILING), // P = 0,044
        ).forAll { row ->
            withClue("${row.hits} aciertos y ${row.misses} fallos en el tope") {
                atCeiling(row.hits, row.misses) shouldBe row.censoring
            }
        }
        // con un nivel laxo decide el mínimo de ensayos: 4 de 4 no, 5 de 5 sí (P = 0,33)
        atCeiling(4, 0, alpha = 0.5) shouldBe Censoring.NONE
        atCeiling(5, 0, alpha = 0.5) shouldBe Censoring.AT_CEILING
    }

    "en el extremo fácil, lo mismo al revés: censurado solo si acertar tan poco sería raro con el 80 %" {
        fun atFloor(
            hits: Int,
            misses: Int,
        ): Censoring {
            // en el suelo, con paso fijo de una casilla: un acierto sube una y un fallo la devuelve
            val staircase = DrillStaircase(params(start = 2.0, step = 1.0, minStep = 1.0))
            (List(hits) { true } + List(misses) { false }).forEach { answer ->
                check(staircase.value == 2.0) { "el ensayo no fue en el suelo" }
                staircase.record(answer)
                if (answer) staircase.record(false) // en 3 un fallo baja cuatro: vuelve al suelo
            }
            return staircase.estimate().censoring
        }
        atFloor(hits = 3, misses = 2) shouldBe Censoring.NONE // P(X ≤ 3) = 0,26
        atFloor(hits = 9, misses = 7) shouldBe Censoring.AT_FLOOR // P(X ≤ 9) = 0,027
        atFloor(hits = 0, misses = 5) shouldBe Censoring.AT_FLOOR
    }

    "las colas de la binomial: exactas, complementarias y sin desbordarse con miles de ensayos" {
        Binomial.upperTail(14, 14, 0.8) shouldBe (0.8.pow(14) plusOrMinus 1e-12)
        Binomial.lowerTail(0, 7, 0.8) shouldBe (0.2.pow(7) plusOrMinus 1e-15)
        Binomial.upperTail(0, 9, 0.8) shouldBe 1.0
        Binomial.lowerTail(9, 9, 0.8) shouldBe 1.0
        checkAll(Arb.int(1..400), Arb.double(0.05..0.95, includeNaNs = false)) { n, p ->
            (0..n).sumOf { Binomial.pmf(it, n, p) } shouldBe (1.0 plusOrMinus 1e-9)
            val k = n / 2
            Binomial.upperTail(k + 1, n, p) + Binomial.lowerTail(k, n, p) shouldBe (1.0 plusOrMinus 1e-9)
        }
        Binomial.upperTail(4_100, 5_000, 0.8).let { (it > 0.0 && it < 1.0).shouldBeTrue() }
        shouldThrow<IllegalArgumentException> { Binomial.pmf(3, 2, 0.5) }
        shouldThrow<IllegalArgumentException> { Binomial.pmf(1, 2, 1.0) }
    }

    "el valor presentado nunca sale de la rejilla, conteste lo que conteste" {
        checkAll(Arb.list(Arb.boolean(), 0..200)) { answers ->
            val staircase = DrillStaircase(params(start = 7.0))
            answers.forEach { answer ->
                staircase.record(answer)
                staircase.value shouldBeGreaterThanOrEqual 2.0
                staircase.value shouldBeLessThanOrEqual 12.0
                (staircase.value % 1.0) shouldBe 0.0
            }
        }
    }

    "termina al llegar a su máximo de ensayos o de reversiones" {
        val byTrials = DrillStaircase(params(maxTrials = 5))
        repeat(5) { byTrials.record(true) }
        byTrials.isFinished.shouldBeTrue()
        shouldThrow<IllegalStateException> { byTrials.record(true) }
        val byReversals = DrillStaircase(params(maxReversals = 3))
        listOf(true, false, true, false).forEach(byReversals::record)
        byReversals.isFinished.shouldBeTrue()
        byReversals.trialCount shouldBe 4
    }

    "los parámetros incoherentes no construyen una escalera" {
        shouldThrow<IllegalArgumentException> { params(floor = 5.0, ceiling = 4.0) }
        shouldThrow<IllegalArgumentException> { params(floor = 0.5, ceiling = 5.2, grid = 0.5) }
        shouldThrow<IllegalArgumentException> { params(target = 1.0) }
        shouldThrow<IllegalArgumentException> { params(step = 0.1, minStep = 0.25) }
        shouldThrow<IllegalArgumentException> { params(grid = 0.0) }
        shouldThrow<IllegalArgumentException> { params(alpha = 0.0) }
        shouldThrow<IllegalArgumentException> { params(alpha = 1.0) }
    }

    "la especificación en milisegundos se convierte a fotogramas del display" {
        val spec = StaircaseSpec(
            unit = ParameterUnit.FRAMES,
            harderWhen = HarderWhen.LOWER,
            start = 150.0,
            floor = 0.0,
            ceiling = 500.0,
            initialStep = 25.0,
        )
        spec.toParams(16_666_666L, 0.8).let {
            it.start shouldBe 9.0
            it.floor shouldBe 1.0 // un fotograma como mínimo
            it.ceiling shouldBe 30.0
            it.gridStep shouldBe 1.0
            it.initialStep shouldBe (1.5 plusOrMinus 1e-6)
            it.minStep shouldBe 0.25
        }
        spec.toParams(8_333_333L, 0.8).let {
            it.start shouldBe 18.0
            it.ceiling shouldBe 60.0
            it.initialStep shouldBe (3.0 plusOrMinus 1e-6)
        }
    }

    "los límites de la pantalla estrechan la rejilla hacia dentro, sobre sus casillas" {
        val spec = StaircaseSpec(
            unit = ParameterUnit.DEGREES,
            harderWhen = HarderWhen.HIGHER,
            start = 1.0,
            floor = 0.5,
            ceiling = 20.0,
            gridStep = 0.5,
            initialStep = 0.5,
        )
        spec.toParams(16_666_666L, 0.8, ceilingLimit = 5.74).let {
            it.ceiling shouldBe 5.5
            it.floor shouldBe 0.5
        }
        spec.toParams(16_666_666L, 0.8, ceilingLimit = 5.74, floorLimit = 1.1).let {
            it.floor shouldBe 1.5
            it.start shouldBe 1.5 // el punto de partida entra en la rejilla
        }
        shouldThrow<IllegalArgumentException> { spec.toParams(16_666_666L, 0.8, ceilingLimit = 0.3) }
    }
})
