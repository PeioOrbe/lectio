package app.lectio.core.i18n

import app.lectio.engine.difficulty.DifficultyWeights
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain

/**
 * El texto 🟦 que explica la dificultad compuesta nombra **todos** los términos de la fórmula.
 *
 * La revisión de P2 encontró la explicación describiendo cuatro de los cinco términos de
 * `difficultyScore` (docs/04 §5.3): faltaban las palabras poco frecuentes, que pesan 0,25, el
 * segundo peso más grande. Esa lista de cuatro es la del caso sin lista de frecuencias, en el que
 * el término se omite y los demás se renormalizan; la app siempre carga la de P7
 * (`DomainModule.languageProfile`), así que el caso normal es el de cinco. Una explicación que P2
 * clasifica no puede describir mal el número que clasifica.
 */
class DifficultyNoteTest : StringSpec({

    "la explicación nombra los cinco términos de la fórmula, en los dos idiomas" {
        val spanish = note("values")
        val english = note("values-en")
        TERMS.forEach { (_, texts) ->
            val (es, en) = texts
            withClue("difficulty_composite_note (es) no nombra «$es»") { spanish shouldContain es }
            withClue("difficulty_composite_note (en) no nombra «$en»") { english shouldContain en }
        }
    }

    "los términos nombrados son todos los que pesan" {
        // Si `difficultyScore` estrenara un sexto término, sus pesos dejarían de sumar 1 aquí y este
        // test pediría nombrarlo también en la explicación, que es justo lo que se escapó.
        val w = DifficultyWeights()
        val named = w.inflesz + w.sentenceLength + w.rareWords + w.abstractSuffixes + w.subordination
        named shouldBe (1.0 plusOrMinus TOLERANCE)
    }
}) {
    private companion object {
        const val TOLERANCE = 1e-9

        /** Término de `difficultyScore` → cómo lo nombra la explicación en español y en inglés. */
        val TERMS: Map<String, Pair<String, String>> = mapOf(
            "inflesz" to ("legibilidad" to "readability"),
            "sentenceLength" to ("longitud de frase" to "sentence length"),
            "rareWords" to ("palabras poco frecuentes" to "infrequent words"),
            "abstractSuffixes" to ("abstracción" to "abstraction"),
            "subordination" to ("subordinación" to "subordination"),
        )

        /** La nota en ese idioma, en el fichero de cadenas de `:core:i18n` que la tenga (G624: puede haber varios). */
        fun note(values: String): String = StringResources.files()
            .filter { StringResources.moduleOf(it) == "core/i18n" && it.parentFile?.name == values }
            .firstNotNullOf { StringResources.stringsIn(it)["difficulty_composite_note"] }
    }
}
