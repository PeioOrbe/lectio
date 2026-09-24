package app.lectio.engine.adaptive

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Los `require` de la configuración del motor, uno por fila: cada valor fuera de rango que el
 * `init` rechaza, y que los valores por defecto pasan.
 */
class AdaptiveConfigTest : StringSpec({

    val config = AdaptiveConfig()

    "la configuración por defecto es válida y la vida media nace apagada" {
        config.recencyHalfLife shouldBe null
        config.copy(recencyHalfLife = 1).recencyHalfLife shouldBe 1
        config.copy(priorWeight = 0.0).priorWeight shouldBe 0.0
    }

    "los dos mecanismos de exploración por racha son interruptores, con el valor por defecto que eligió la rejilla" {
        // Un Boolean no tiene rango que un `require` pueda rechazar: la fila comprueba el valor por
        // defecto (el de la rejilla de `:tools:simulator`, en el KDoc de AdaptiveConfig) y que los
        // dos se apagan y se encienden por separado.
        config.exploreOnHighStreak shouldBe false
        config.probeOnHighStreak shouldBe false
        config.copy(exploreOnHighStreak = true).exploreOnHighStreak shouldBe true
        config.copy(probeOnHighStreak = true).probeOnHighStreak shouldBe true
        config.copy(exploreOnHighStreak = false, probeOnHighStreak = false).let {
            it.exploreOnHighStreak shouldBe false
            it.probeOnHighStreak shouldBe false
        }
    }

    "cada require de AdaptiveConfig rechaza su valor fuera de rango" {
        val invalid: List<Pair<String, () -> AdaptiveConfig>> = listOf(
            "curva desde 0 observaciones" to { config.copy(minObservationsForCurve = 0) },
            "tope de 0" to { config.copy(maxStepFraction = 0.0) },
            "tope de 1" to { config.copy(maxStepFraction = 1.0) },
            "ventana menor que lo que activa la curva" to { config.copy(window = config.minObservationsForCurve - 1) },
            "vida media 0" to { config.copy(recencyHalfLife = 0) },
            "vida media negativa" to { config.copy(recencyHalfLife = -3) },
            "peso del prior negativo" to { config.copy(priorWeight = -0.1) },
            "escala de A a 0" to { config.copy(priorScale = config.priorScale.copy(asymptote = 0.0)) },
            "escala de w50 a 0" to { config.copy(priorScale = config.priorScale.copy(w50 = 0.0)) },
            "suelo de ruido a 0" to { config.copy(unitNoiseVariance = 0.0) },
            "sondeo que no lee por encima" to { config.copy(probeFactor = 1.0) },
            "sondeo cada 0 sesiones" to { config.copy(probeEvery = 0) },
            "meseta con dos puntos" to { config.copy(plateauWindow = AdaptiveConfig.MIN_PLATEAU_WINDOW - 1) },
            "tolerancia de meseta negativa" to { config.copy(plateauSlopeTolerance = -0.01) },
            "frenar antes que no subir" to { config.copy(fatigueHoldAt = 8, fatigueBrakeAt = 7) },
            "racha de fatiga por encima de 10" to { config.copy(fatigueStreakAbove = 11) },
            "racha de fatiga negativa" to { config.copy(fatigueStreakAbove = -1) },
            "freno a 0" to { config.copy(fatigueBrakeFactor = 0.0) },
            "freno por encima de 1" to { config.copy(fatigueBrakeFactor = 1.01) },
            "acortar con racha 0" to { config.copy(fatigueShortenStreak = 0) },
            "descansar antes que acortar" to { config.copy(fatigueShortenStreak = 7, fatigueRestStreak = 6) },
            "una sola opción" to { config.copy(optionCount = 1) },
            "suelo del objetivo a 0" to { config.copy(minTargetWpm = 0) },
            "reajuste tras un cambio con más observaciones que la ventana" to {
                config.copy(changeDetection = ChangeDetection(3.0, minObservations = config.window + 1))
            },
        )
        invalid.forEach { (name, build) ->
            withClue(name) { shouldThrow<IllegalArgumentException> { build() } }
        }
    }

    "el detector de cambio nace apagado, y cada require de ChangeDetection rechaza su valor fuera de rango" {
        // Apagado por la rejilla 2c de `:tools:simulator` (KDoc de AdaptiveConfig.changeDetection).
        config.changeDetection shouldBe null
        val detector = ChangeDetection(threshold = 3.0)
        detector.minObservations shouldBe ChangeDetection.DEFAULT_MIN_OBSERVATIONS
        detector.reference shouldBe ChangeDetection.DEFAULT_REFERENCE
        detector.prior shouldBe ChangePrior.PRE_CHANGE_FIT
        detector.priorWeight shouldBe null
        config.copy(changeDetection = detector.copy(minObservations = config.window)).changeDetection shouldBe
            detector.copy(minObservations = config.window)
        ChangeDetection(threshold = 3.0, reference = 0.0, priorWeight = 0.0).reference shouldBe 0.0
        val invalid: List<Pair<String, () -> ChangeDetection>> = listOf(
            "umbral 0" to { detector.copy(threshold = 0.0) },
            "umbral negativo" to { detector.copy(threshold = -1.0) },
            "umbral infinito" to { detector.copy(threshold = Double.POSITIVE_INFINITY) },
            "umbral NaN" to { detector.copy(threshold = Double.NaN) },
            "reajuste sin observaciones" to { detector.copy(minObservations = 0) },
            "referencia negativa" to { detector.copy(reference = -0.1) },
            "referencia NaN" to { detector.copy(reference = Double.NaN) },
            "peso del prior del reajuste negativo" to { detector.copy(priorWeight = -1.0) },
            "peso del prior del reajuste infinito" to { detector.copy(priorWeight = Double.POSITIVE_INFINITY) },
        )
        invalid.forEach { (name, build) ->
            withClue(name) { shouldThrow<IllegalArgumentException> { build() } }
        }
    }

    "los requires de CurveParams y de StaircaseConfig" {
        shouldThrow<IllegalArgumentException> { CurveParams(0.9, 400.0, 0.0) }
        shouldThrow<IllegalArgumentException> { CurveParams(0.9, 400.0, -1.0) }
        shouldThrow<IllegalArgumentException> { CurveParams(Double.NaN, 400.0, 30.0) }
        shouldThrow<IllegalArgumentException> { CurveParams(0.9, Double.POSITIVE_INFINITY, 30.0) }
        shouldThrow<IllegalArgumentException> { StaircaseConfig(stepWpm = 0.0) }
        shouldThrow<IllegalArgumentException> { StaircaseConfig(minStep = 0.0) }
        shouldThrow<IllegalArgumentException> { StaircaseConfig(stepWpm = 5.0, minStep = 10.0) }
        shouldThrow<IllegalArgumentException> { StaircaseConfig(decay = 0.0) }
        shouldThrow<IllegalArgumentException> { StaircaseConfig(decay = 1.5) }
    }
})
