package app.lectio.engine.metrics

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll

/** El redondeo del coma flotante, que no es una diferencia de medida. */
private const val TOLERANCIA = 1e-9

/**
 * Las tres fórmulas de docs/04 §7.2, y sobre todo **por qué no es indiferente cuál se use**: son
 * tres maneras distintas de decir si una sesión rápida y mal entendida cuenta.
 */
class ScoreFormulaTest : StringSpec({

    // `Arb.double` incluye NaN y los infinitos entre sus casos límite, y ninguno de los tres es una
    // comprensión: `corrected` los rechaza a propósito. `numericDouble` genera números de verdad.
    val comprension = Arb.numericDouble(0.0, 1.0)
    val formulas = listOf(ScoreFormula.Linear, ScoreFormula.ChanceCorrected, ScoreFormula.Thresholded())

    "el ejemplo que el documento da por bueno: 800 × 0,55 frente a 600 × 0,90" {
        val rapida = ScoreFormula.Linear.effectiveWpm(800.0, 0.55, 4)
        val entendida = ScoreFormula.Linear.effectiveWpm(600.0, 0.90, 4)

        rapida shouldBe (440.0 plusOrMinus 0.01)
        entendida shouldBe (540.0 plusOrMinus 0.01)
        withClue("aquí la lineal funciona: la sesión entendida gana") {
            entendida shouldBeGreaterThan rapida
        }
    }

    "y el que enseña por qué la lineal es tramposa: 1000 WPM con un 30 %" {
        // 300 es un número presentable para una sesión en la que no se entendió nada.
        ScoreFormula.Linear.effectiveWpm(1_000.0, 0.30, 4) shouldBe (300.0 plusOrMinus 0.01)
        withClue("descontado el azar, ese 30 % con cuatro opciones es un 6,7 %") {
            ScoreFormula.ChanceCorrected.effectiveWpm(1_000.0, 0.30, 4) shouldBe (66.67 plusOrMinus 0.01)
        }
        withClue("y con umbral, además, se penaliza por quedarse por debajo del 70 %") {
            ScoreFormula.Thresholded().effectiveWpm(1_000.0, 0.30, 4) shouldBeLessThan 10.0
        }
    }

    "la del umbral solo penaliza por debajo de su suelo: por encima es la corregida" {
        val alta = 0.95
        ScoreFormula.Thresholded().effectiveWpm(500.0, alta, 4) shouldBe
            ScoreFormula.ChanceCorrected.effectiveWpm(500.0, alta, 4)
    }

    "justo en el suelo las dos coinciden, así que no hay escalón" {
        // El suelo está en la comprensión **corregida**, así que hay que entrar con la bruta que
        // da 0,70 corregido: 0,70 · 0,75 + 0,25.
        val brutaEnElSuelo = 0.70 * 0.75 + 0.25

        val umbral = ScoreFormula.Thresholded().effectiveWpm(500.0, brutaEnElSuelo, 4)
        val corregida = ScoreFormula.ChanceCorrected.effectiveWpm(500.0, brutaEnElSuelo, 4)
        umbral shouldBe (corregida plusOrMinus 0.01)
    }

    "ninguna fórmula devuelve más WPM efectivo que WPM real" {
        checkAll(Arb.numericDouble(0.0, 1_000.0), comprension) { wpm, c ->
            formulas.forEach { (it.effectiveWpm(wpm, c, 4) <= wpm + TOLERANCIA) shouldBe true }
        }
    }

    "las tres crecen con la comprensión: nunca conviene entender menos" {
        checkAll(Arb.numericDouble(0.0, 0.98)) { c ->
            val siguiente = (c + 0.01).coerceAtMost(1.0)
            formulas.forEach {
                (it.effectiveWpm(400.0, siguiente, 4) >= it.effectiveWpm(400.0, c, 4) - TOLERANCIA) shouldBe true
            }
        }
    }

    "cada identificador guardado encuentra su fórmula, y el que no se conoce no se adivina" {
        ScoreFormula.byId(ScoreFormula.LINEAR) shouldBe ScoreFormula.Linear
        ScoreFormula.byId(ScoreFormula.CHANCE_CORRECTED) shouldBe ScoreFormula.ChanceCorrected
        ScoreFormula.byId(ScoreFormula.THRESHOLDED) shouldBe ScoreFormula.Thresholded()
        withClue("recalcular con otra sería cambiar los números de una sesión antigua sin decirlo") {
            ScoreFormula.byId("la_de_la_v9").shouldBeNull()
            ScoreFormula.byId(ScoreFormula.NONE).shouldBeNull()
        }
    }
})
