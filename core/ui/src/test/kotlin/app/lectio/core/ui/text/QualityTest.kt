package app.lectio.core.ui.text

import app.lectio.engine.ingest.QualityConfig
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll

/** La calidad de la extracción se enseña igual en las dos pantallas que la dicen (docs/05 §7). */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class QualityTest : StringSpec({

    "la proporción se enseña como porcentaje entero" {
        extractionQualityPercent(0.61) shouldBe 61
        extractionQualityPercent(0.414) shouldBe 41
        extractionQualityPercent(0.415) shouldBe 41
        extractionQualityPercent(1.0) shouldBe 100
        extractionQualityPercent(0.0) shouldBe 0
    }

    "una puntuación baja nunca se escribe como el umbral" {
        // Redondeando, 0,799 se enseñaba «80 %» dentro del aviso de estar por debajo del 80 %
        // (`QualityConfig.DEFAULT_LOW_THRESHOLD`). Se trunca: la cifra nunca promete de más.
        extractionQualityPercent(0.799) shouldBe 79
        extractionQualityPercent(0.7999) shouldBe 79
        extractionQualityPercent(QualityConfig.DEFAULT_LOW_THRESHOLD) shouldBe 80
    }

    "truncar no arrastra el error de los Double" {
        // 0,29 × 100 es 28,999999999999996 en coma flotante: sin el margen de la función, la
        // pantalla diría «28 %» de una puntuación de 0,29.
        extractionQualityPercent(0.29) shouldBe 29
        extractionQualityPercent(0.58) shouldBe 58
        extractionQualityPercent(0.07) shouldBe 7
    }

    "una puntuación fuera de rango no se enseña como tal" {
        // El informe promete 0..1, pero la ficha lee un número guardado meses atrás: si alguna
        // versión lo dejara fuera de rango, la pantalla no diría «-20 %» ni «140 %».
        extractionQualityPercent(-0.2) shouldBe 0
        extractionQualityPercent(1.4) shouldBe 100
    }

    "cualquier puntuación cae entre 0 y 100" {
        // La semilla va fija: el plugin de los motores la pone para :engine:*, aquí no hay quien lo
        // haga (nada de aleatoriedad sin semilla).
        checkAll(PropTestConfig(seed = SEED, iterations = 500), Arb.numericDouble(0.0, 1.0)) { score ->
            extractionQualityPercent(score) shouldBeGreaterThanOrEqual 0
            extractionQualityPercent(score) shouldBeLessThanOrEqual 100
        }
    }
})

private const val SEED = 20_260_920L
