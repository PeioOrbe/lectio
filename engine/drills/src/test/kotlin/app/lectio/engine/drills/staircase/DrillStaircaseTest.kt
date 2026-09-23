package app.lectio.engine.drills.staircase

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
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
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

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
        val staircase = DrillStaircase(params(start = 10.0))
        repeat(12) { staircase.record(true) }
        staircase.estimate().let {
            it.censoring shouldBe Censoring.AT_CEILING
            it.value shouldBe 12.0
            it.censoredAtHardEnd.shouldBeTrue()
        }
        // con exposiciones, el extremo difícil es el suelo: «≤ 1 fotograma»
        val exposure = DrillStaircase(params(harder = HarderWhen.LOWER, start = 3.0, floor = 1.0, ceiling = 30.0))
        repeat(12) { exposure.record(true) }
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

    "en el extremo hace falta un mínimo de ensayos y llegar al objetivo: 4 de 5 sí, 3 de 5 no" {
        fun atCeiling(answers: List<Boolean>): Censoring {
            // con paso fijo de una casilla, un fallo baja cuatro y cuatro aciertos vuelven al tope
            // sin pasar por él: solo los ensayos de la lista cuentan en el extremo
            val staircase = DrillStaircase(params(start = 12.0, step = 1.0, minStep = 1.0))
            answers.forEach { answer ->
                // se vuelve siempre al tope para que cada ensayo cuente en él
                check(staircase.value == 12.0) { "el ensayo no fue en el tope" }
                staircase.record(answer)
                if (!answer) repeat(4) { staircase.record(true) }
            }
            return staircase.estimate().censoring
        }
        atCeiling(listOf(true, true, false, true, true)) shouldBe Censoring.AT_CEILING
        atCeiling(listOf(true, false, true, false, true)) shouldBe Censoring.NONE
        atCeiling(listOf(true, true, true, true)) shouldBe Censoring.NONE // solo cuatro en el tope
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
