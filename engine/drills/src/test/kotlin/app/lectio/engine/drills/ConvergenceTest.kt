package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.staircase.Censoring
import app.lectio.engine.drills.staircase.DrillStaircase
import app.lectio.engine.drills.staircase.HarderWhen
import app.lectio.engine.drills.staircase.StaircaseParams
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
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
 *    pasadas den un umbral normal a menos de W del verdadero. La mediana del error sale siempre del
 *    lado fácil —la escalera pasa más tiempo donde la curva se aplana (hacia el 97 %) que donde
 *    cae—, un sesgo conocido de la escalera ponderada y no un error del código, y se pide eso: del
 *    lado fácil y a menos de W/2. El lado importa más que el ancho: una escalera que convergiera al
 *    75 % pondría su umbral entre 0,2 y 2,6 fotogramas o elementos más del lado difícil, y la
 *    mediana quedaría en cero o del otro lado (medido: de 0 a −0,7, frente a 0,2–2,5 con el 80 %),
 *    mientras que |mediana| ≤ W/2 la dejaba pasar.
 * 3. **La censura no se declara sin pruebas.** Con el umbral verdadero a una o dos casillas de un
 *    extremo, como mucho un 5 % de las pasadas lo declaran censurado; y quien acierta todo salvo los
 *    lapsus queda censurado en el extremo difícil en la mayoría de ellas.
 */
class ConvergenceTest : StringSpec({
    val lapse = 0.03
    val frame60 = Fixtures.frameNanosOf(60)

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
    val half: (Double) -> Double = { 0.5 }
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
            // dos respuestas: el azar es ½ y el 80 % queda al 60 % del tramo útil (docs/04 §8.2)
            Case(DrillType.AGREEMENT, hz, half, Observer.weibullAtFrames(200e6 / frame, 3.0, frame, 0.5)),
            Case(DrillType.SCATTERED_SERIES, hz, quarter, Observer.weibullAtFrames(300e6 / frame, 2.5, frame, 0.25)),
        )
    }

    fun paramsOf(case: Case): StaircaseParams =
        DrillPass(DrillConfig.defaultFor(case.type, 1, Fixtures.PHONE), 1L, Fixtures.POOL, case.frame).staircaseParams

    val allCases = cases(60) + cases(120).filter {
        it.type in setOf(
            DrillType.ODD_ONE_OUT,
            DrillType.TARGET_DETECTION,
            DrillType.COLUMN_SWITCH,
            DrillType.AGREEMENT,
            DrillType.SCATTERED_SERIES,
        )
    }

    /**
     * Las pasadas de [type] en el nivel [level] a 60 Hz con un observador de curva [ease] (γ el de
     * la pregunta, λ = 0,03): el umbral de cada una.
     */
    fun thresholds(
        type: DrillType,
        level: Int,
        ease: (Double) -> Double,
        passes: Int = 200,
    ): List<DrillThreshold> = (1..passes).map { seed ->
        val pass = DrillPass(DrillConfig.defaultFor(type, level, Fixtures.PHONE), seed * 7_919L, Fixtures.POOL, frame60)
        val observer = Observer(lapse, Random(seed), ease)
        while (true) {
            val trial = pass.nextTrial() ?: break
            pass.submit(trial, Fixtures.present(trial).second, observer.answer(trial), 600L)
        }
        pass.result().threshold
    }

    fun logisticAt(
        x80: Double,
        sigma: Double,
        guess: Double,
    ) = Observer.decreasingAt(x80, sigma, guess, lapse)

    fun weibullAt(
        x80: Double,
        beta: Double,
        guess: Double,
    ) = Observer.weibullAtFrames(x80, beta, frame60, guess, lapse)

    fun staircaseOf(
        type: DrillType,
        level: Int,
    ) = DrillPass(DrillConfig.defaultFor(type, level, Fixtures.PHONE), 1L, Fixtures.POOL, frame60).staircaseParams

    "un umbral a una o dos casillas de un extremo no se declara censurado (como mucho un 5 % de las pasadas)" {
        // la partida del campo visual C y del recuento cae en el suelo, que es el extremo fácil: los
        // primeros ensayos son todos de él. Con una tasa puntual sobre cinco ensayos se declaraban
        // censurados entre un 17 y un 29 % de las pasadas a una casilla de un extremo
        val fieldC = staircaseOf(DrillType.VISUAL_FIELD, 3).floor
        val fieldA = staircaseOf(DrillType.VISUAL_FIELD, 1).ceiling
        class Near(val label: String, val type: DrillType, val level: Int, val ease: (Double) -> Double) {
            override fun toString() = label
        }
        val cases = listOf(1, 2).flatMap { cells ->
            listOf(
                Near(
                    "campo visual C, suelo + $cells",
                    DrillType.VISUAL_FIELD,
                    3,
                    logisticAt(fieldC + 0.5 * cells, 0.8, 0.25),
                ),
                Near(
                    "campo visual A, tope − $cells",
                    DrillType.VISUAL_FIELD,
                    1,
                    logisticAt(fieldA - 0.5 * cells, 0.8, 0.25),
                ),
                Near("recuento, suelo + $cells", DrillType.COUNTING, 1, logisticAt(5.0 + cells, 1.5, 0.25)),
                Near("números, suelo + $cells", DrillType.NUMBER_FLASH, 1, logisticAt(2.0 + cells, 0.6, 0.0)),
                Near("números, tope − $cells", DrillType.NUMBER_FLASH, 1, logisticAt(12.0 - cells, 0.6, 0.0)),
                Near(
                    "elemento distinto, 1 fotograma + $cells",
                    DrillType.ODD_ONE_OUT,
                    1,
                    weibullAt(1.0 + cells, 3.0, 0.25),
                ),
            )
        }
        cases.forAll { near ->
            val censored = thresholds(near.type, near.level, near.ease).count { it.censoring != Censoring.NONE }
            withClue("${near.label}: $censored de 200 censuradas") { censored shouldBeLessThanOrEqual 10 }
        }
    }

    "quien acierta todo lo que no es un lapsus queda censurado en el extremo difícil casi siempre" {
        // no siempre: un lapsus con el paso aún grande cuesta seis o siete ensayos fuera del tope, y
        // con tres en una pasada de 50 quedan unos 22 en él, y 19 de 22 no descartan el 80 % (P = 0,33)
        val always: (Double) -> Double = { 1.0 }
        listOf(
            DrillType.ODD_ONE_OUT to 1,
            DrillType.NUMBER_FLASH to 1,
            DrillType.VISUAL_FIELD to 1,
        ).forAll { (type, level) ->
            val results = thresholds(type, level, always, passes = 100)
            val hard = results.count { it.censoredAtHardEnd }
            withClue("$type: $hard de 100 censuradas en el extremo difícil") { hard shouldBeGreaterThanOrEqual 75 }
        }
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
            // el error hacia el lado fácil: más fotogramas en las exposiciones, menos en las cantidades
            val easier = if (params.harderWhen == HarderWhen.LOWER) 1.0 else -1.0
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
                    errors += easier * (value - truth)
                    if (abs(value - truth) <= width) near++
                }
            }
            val median = errors.sorted()[errors.size / 2]
            withClue(
                "verdadero ${"%.2f".format(truth)}, ancho ${"%.2f".format(width)}; " +
                    "mediana del error hacia lo fácil ${"%.2f".format(median)}, cerca $near de $passes",
            ) {
                near shouldBeGreaterThanOrEqual 90
                median shouldBeGreaterThan 0.0
                median shouldBeLessThanOrEqual width / 2
            }
        }
    }
})
