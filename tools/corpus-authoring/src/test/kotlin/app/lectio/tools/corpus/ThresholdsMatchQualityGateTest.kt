package app.lectio.tools.corpus

import app.lectio.qgen.api.QuestionQualityGate
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Los mismos números en dos sitios, vigilados.
 *
 * `docs/06` §3.3 fija una sola puerta de calidad para los ítems. Quien la aplica son dos: este
 * validador, sobre los ficheros del corpus escrito a mano, y `QuestionQualityGate`, sobre los
 * ítems que genera la app. Están duplicados porque este módulo es una aplicación de consola que
 * el código de producción no puede enlazar —y no debe: valida ficheros, no objetos—, así que la
 * única forma de que no se separen es este test.
 *
 * **Si falla, no se toca el número para que pase.** Se decide cuál de los dos tenía razón, se
 * cambian los dos, y se anota por qué en `Thresholds`, que es donde vive la justificación de cada
 * uno con su meseta medida.
 */
class ThresholdsMatchQualityGateTest : StringSpec({

    val t = Thresholds()

    "la razón de longitudes es la misma a los dos lados" {
        withClue("docs/06 §3.3: la correcta no puede sacarle esto a la más larga de las demás") {
            t.ratioError shouldBe QuestionQualityGate.LENGTH_RATIO
        }
    }

    "y el suelo por debajo del cual la razón no significa nada, también" {
        t.ratioMinLongest shouldBe QuestionQualityGate.MIN_LONGEST
    }

    "el mínimo del enunciado es el mismo" {
        t.stemMinChars shouldBe QuestionQualityGate.MIN_STEM_CHARS
    }

    "y el suelo de la cita literal dentro del enunciado" {
        t.verbatimMinChars shouldBe QuestionQualityGate.MIN_VERBATIM_CHARS
    }

    "los dos miran la razón en los dos sentidos, no solo el del documento" {
        // El informe del piloto señala que la correcta mucho más corta delata igual que la más
        // larga. Los dos lo aplican; si uno dejara de hacerlo, los corpus y lo generado se
        // medirían con varas distintas.
        val destacaPorCorta = app.lectio.qgen.api.GeneratedQuestion(
            type = app.lectio.core.model.QuestionType.DETAIL,
            stem = "¿Qué provoca la niebla en el valle durante el invierno?",
            options = listOf(
                "El rocío",
                "La presión atmosférica de la capa superior",
                "El viento que sopla desde el mar por la tarde",
                "La altitud a la que se encuentra el observador",
            ),
            correctIndex = 0,
        )

        QuestionQualityGate.accept(destacaPorCorta) shouldBe false
    }
})
