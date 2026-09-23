package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.DrillStaircase
import app.lectio.engine.drills.staircase.HarderWhen
import app.lectio.engine.drills.staircase.StaircaseParams
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import kotlin.math.abs
import kotlin.random.Random

/**
 * Cada escalera converge a su umbral con un observador simulado de curva conocida (criterio de
 * aceptación de la fase 6, docs/08 §8): `P(x) = γ + (1 − γ − λ)·F(x)`, con el azar γ de su pregunta
 * —1/4 con cuatro opciones o posiciones, 0 al teclear, 1/C(2n, n) al elegir el grupo exacto— y un
 * lapsus λ = 0,03. Las curvas son conjeturas de lo que hará un adulto, con el umbral lejos de los
 * extremos de la rejilla; lo que se prueba es la escalera, no el adulto.
 *
 * Dos cosas distintas:
 * 1. **La tasa real tiende a 0,80.** Es la propiedad de Kaernbach: con el paso ya en su mínimo `s`,
 *    cada acierto suma `s` y cada fallo resta `4s` al valor interno, así que en una ventana de N
 *    ensayos `tasa − 0,8 = Δ/(5·s·N)`, con Δ lo que se movió el valor interno entre el primero y el
 *    último. La escalera vaga por la zona de transición de la curva, de ancho W, más un par de
 *    pasos de fallo: |Δ| ≲ W + 8s. Con N = 2.000 y la curva más ancha de estas (las columnas a
 *    120 Hz, W ≈ 14,5 fotogramas = 58·s), |tasa − 0,8| ≲ 0,007. Se pide ±0,02, con margen para las
 *    excursiones largas y las veces que la escalera toca un extremo, donde la cuenta no es exacta.
 *    Una razón de pasos equivocada (3:1 en vez de 4:1) daría 0,75 y no pasaría.
 * 2. **El umbral de una pasada normal cae cerca del verdadero** (el x con P = 0,80). La escalera
 *    oscila por la zona de transición de la curva, entre el 65 % y el 90 % de acierto, y una media
 *    de catorce reversiones no afina más que el ancho W de esa zona: se pide que el 90 % de las
 *    pasadas den un umbral normal a menos de W del verdadero, y que la mediana del error quede
 *    dentro de W/2. La mediana sale siempre del lado fácil —la escalera pasa más tiempo donde la
 *    curva se aplana (hacia el 97 %) que donde cae—, y eso es un sesgo conocido de la escalera
 *    ponderada, no un error del código.
 */
class ConvergenceTest : StringSpec({
    val lapse = 0.03

    /** Un caso: el ejercicio, su curva, el azar de su pregunta y el refresco. */
    class Case(
        val type: DrillType,
        val hz: Int,
        val guess: (Double) -> Double,
        val ease: (Double) -> Double,
    ) {
        val frame: Long get() = Fixtures.frameNanosOf(hz)

        fun p(x: Double): Double = guess(x) + (1 - guess(x) - 0.03) * ease(x)

        /** Donde P vale [target], por bisección en el sentido de la escalera. */
        fun at(
            target: Double,
            params: StaircaseParams,
        ): Double {
            var easy = if (params.harderWhen == HarderWhen.LOWER) 1_000.0 else 0.0
            var hard = if (params.harderWhen == HarderWhen.LOWER) 0.0 else 1_000.0
            repeat(200) {
                val mid = (easy + hard) / 2
                if (p(mid) >= target) easy = mid else hard = mid
            }
            return (easy + hard) / 2
        }
    }

    val quarter: (Double) -> Double = { 0.25 }
    val typed: (Double) -> Double = { 0.0 }
    val exactSet: (Double) -> Double = { n ->
        val k = n.toInt().coerceAtLeast(1)
        var c = 1.0
        for (i in 1..k) c = c * (k + i) / i
        1 / c
    }

    fun cases(hz: Int): List<Case> {
        val frame = Fixtures.frameNanosOf(hz)
        return listOf(
            Case(DrillType.ODD_ONE_OUT, hz, quarter, Observer.weibullFrames(80.0, 3.0, frame)),
            Case(DrillType.TARGET_DETECTION, hz, quarter, Observer.weibullFrames(120.0, 3.0, frame)),
            Case(DrillType.NUMBER_FLASH, hz, typed, Observer.decreasing(6.5, 0.6)),
            Case(DrillType.LETTER_FLASH, hz, typed, Observer.decreasing(5.5, 0.6)),
            Case(DrillType.COUNTING, hz, quarter, Observer.decreasing(11.0, 1.5)),
            Case(DrillType.WORD_GROUP_FLASH, hz, exactSet, Observer.decreasing(4.0, 0.6)),
            Case(DrillType.VISUAL_FIELD, hz, quarter, Observer.decreasing(4.0, 0.8)),
            Case(DrillType.COLUMN_SWITCH, hz, quarter, Observer.weibullFrames(250.0, 2.5, frame)),
        )
    }

    fun paramsOf(case: Case): StaircaseParams =
        DrillPass(DrillConfig.defaultFor(case.type, 1, Fixtures.PHONE), 1L, Fixtures.POOL, case.frame).staircaseParams

    val allCases = cases(60) + cases(120).filter {
        it.type in setOf(DrillType.ODD_ONE_OUT, DrillType.TARGET_DETECTION, DrillType.COLUMN_SWITCH)
    }

    allCases.forEach { case ->
        "${case.type} a ${case.hz} Hz: la tasa real de acierto tiende a 0,80" {
            val base = paramsOf(case)
            val params = base.copy(maxTrials = 10_000, maxReversals = 10_000)
            (1..20).forEach { seed ->
                val random = Random(seed)
                val staircase = DrillStaircase(params)
                var correct = 0
                var counted = 0
                while (counted < 2_000) {
                    val x = staircase.value
                    val hit = random.nextDouble() < case.p(x)
                    // se cuenta desde que el paso llegó a su mínimo: antes la cuenta de Kaernbach no es la misma
                    if (staircase.step == params.minStep) {
                        counted++
                        if (hit) correct++
                    }
                    staircase.record(hit)
                }
                val rate = correct.toDouble() / counted
                withClue("semilla $seed: tasa $rate") { abs(rate - 0.8) shouldBeLessThanOrEqual 0.02 }
            }
        }

        "${case.type} a ${case.hz} Hz: el umbral de una pasada cae cerca del verdadero" {
            val params = paramsOf(case)
            val truth = case.at(0.80, params)
            val width = abs(case.at(0.65, params) - case.at(0.90, params))
            val errors = ArrayList<Double>()
            var near = 0
            val passes = 100
            for (seed in 1..passes) {
                val pass =
                    DrillPass(
                        DrillConfig.defaultFor(case.type, 1, Fixtures.PHONE),
                        seed.toLong(),
                        Fixtures.POOL,
                        case.frame,
                    )
                val observer = Observer(lapse, Random(seed), case.ease)
                while (true) {
                    val trial = pass.nextTrial() ?: break
                    pass.submit(trial, Fixtures.present(trial).second, observer.answer(trial), 600L)
                }
                val threshold = pass.result().threshold
                val value = threshold.value
                if (value != null && threshold.censoring == Censoring.NONE) {
                    errors += value - truth
                    if (abs(value - truth) <= width) near++
                }
            }
            val median = errors.sorted()[errors.size / 2]
            withClue(
                "verdadero ${"%.2f".format(
                    truth,
                )}, ancho ${"%.2f".format(width)}; mediana del error ${"%.2f".format(median)}, cerca $near de $passes",
            ) {
                near shouldBeGreaterThanOrEqual 90
                abs(median) shouldBeLessThanOrEqual width / 2
            }
        }
    }
})
