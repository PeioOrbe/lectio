package app.lectio.qgen.local

import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.QuestionQualityGate
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlin.random.Random

/**
 * Los cinco generadores que puntúan y la trampa, uno por uno (docs/06 §3.1). Cada bloque comprueba
 * la regla concreta que hace que el tipo mida algo, no que devuelva ítems.
 */
class GeneratorsTest : StringSpec({

    val source = PASSAGE.trim()
    val sentences = sentencesOfPassage(source)

    fun draft(
        seed: Long = 1L,
        names: List<String> = listOf("Ribera", "Aranda", "Peñafiel"),
    ) = Draft(source, sentences, optionCount = 4, random = Random(seed), outsideNames = names)

    // --- El corte en frases -------------------------------------------------------------------

    "las frases salen con sus offsets al texto original, y el texto está de verdad allí" {
        sentences.size shouldBeGreaterThan 8
        sentences.forEach { s ->
            withClue("«${s.text(source).take(30)}…»") {
                source.substring(s.start, s.end) shouldBe s.text(source)
            }
        }
    }

    "los párrafos se cuentan, porque los distractores de la idea principal los necesitan" {
        sentences.map { it.paragraph }.distinct() shouldHaveSize 3
    }

    // --- 1. Cloze -----------------------------------------------------------------------------

    "el cloze deja un hueco y la respuesta no está en el enunciado" {
        val items = ClozeGenerator.generate(draft(), count = 3)

        items.size shouldBeGreaterThan 0
        items.forEach {
            it.type shouldBe QuestionType.DETAIL
            it.stem shouldContain ClozeGenerator.BLANK
            withClue("si la palabra oculta sigue en el enunciado, el hueco se rellena copiando") {
                it.stem.lowercase() shouldNotContain it.correct.lowercase()
            }
        }
    }

    "y el hueco apunta a la palabra que se ocultó, no a otra" {
        val items = ClozeGenerator.generate(draft(), count = 3)

        items.forEach {
            source.substring(it.sourceCharStart!!, it.sourceCharEnd!!) shouldBe it.correct
        }
    }

    // --- 2. Frase alterada --------------------------------------------------------------------

    "la frase correcta aparece en el texto y las tres alteradas no" {
        val items = AlteredSentenceGenerator.generate(draft(), count = 3)

        items.size shouldBeGreaterThan 0
        items.forEach { item ->
            item.type shouldBe QuestionType.LITERAL
            val fromText = item.options.filter { normalized(source).contains(normalized(it)) }
            withClue("las opciones eran ${item.options}") {
                fromText shouldContain item.correct
                fromText shouldHaveSize 1
            }
        }
    }

    "la frase alterada también cambia una palabra de contenido por otra de su forma, y así casi toda frase da ítem" {
        val items = AlteredSentenceGenerator.generate(draft(), count = 8)

        withClue("con las cuatro operaciones solas, el pasaje daba uno o dos") { items.size shouldBeGreaterThan 2 }
        items.forAll { item ->
            item.options.filterIndexed { i, _ -> i != item.correctIndex }.forAll { wrong ->
                normalized(source) shouldNotContain normalized(wrong)
            }
        }
    }

    // --- 3. Orden de acontecimientos ----------------------------------------------------------

    "el orden se responde eligiendo entre cuatro órdenes, para que el azar siga siendo 1/4" {
        val items = EventOrderGenerator.generate(draft(), count = 2)

        items.forEach { item ->
            item.type shouldBe QuestionType.CAUSAL
            item.options shouldHaveSize 4
            withClue("cuatro etiquetas por opción: ordenar libremente sería un azar de 1/24") {
                item.options.forEach { it.split(" → ") shouldHaveSize 4 }
            }
            withClue("los cuatro hechos se listan en el enunciado, si no no hay nada que ordenar") {
                listOf("A. ", "B. ", "C. ", "D. ").forEach { item.stem shouldContain it }
            }
        }
    }

    // --- 4. Señuelo semántico -----------------------------------------------------------------

    "los señuelos de un nombre vienen de fuera del trozo, y ninguno estaba dentro" {
        val items = DecoyDetailGenerator.generate(draft(), count = 6)
            .filter { it.stem == DecoyDetailGenerator.STEM_ENTITY }

        items.forEach { item ->
            val wrong = item.options.filterIndexed { i, _ -> i != item.correctIndex }
            wrong.forEach { source shouldNotContain it }
            source shouldContain item.correct
        }
    }

    "y los de una cifra conservan el número de dígitos sin ser otra cifra del texto" {
        val items = DecoyDetailGenerator.generate(draft(), count = 6)
            .filter { it.stem == DecoyDetailGenerator.STEM_NUMBER }

        items.size shouldBeGreaterThan 0
        items.forEach { item ->
            item.options.map { it.length }.distinct() shouldHaveSize 1
            item.options.filterIndexed { i, _ -> i != item.correctIndex }
                .forEach { source shouldNotContain it }
        }
    }

    // --- 5. Idea principal --------------------------------------------------------------------

    "la idea principal no señala un sitio del texto, porque no está en uno solo" {
        val items = MainIdeaGenerator.generate(draft(), count = 1)

        items shouldHaveSize 1
        items.first().type shouldBe QuestionType.MAIN_IDEA
        items.first().sourceCharStart shouldBe null
        items.first().sourceCharEnd shouldBe null
    }

    "y sus cuatro opciones son frases del texto: lo que se elige es cuál resume" {
        val item = MainIdeaGenerator.generate(draft(), count = 1).first()

        item.options.forEach { option ->
            withClue("«${option.take(40)}…» tendría que ser una frase del texto") {
                option shouldBeIn sentences.map { it.display(source) }
            }
        }
    }

    // --- 6. Trampa ----------------------------------------------------------------------------

    "la trampa afirma que nada de eso estaba, y es verdad" {
        val trap = TrapGenerator.generate(draft())!!

        trap.isTrap shouldBe true
        trap.correct shouldBe TrapGenerator.NONE_OF_THEM
        trap.options.filterNot { it == TrapGenerator.NONE_OF_THEM }
            .forEach { source shouldNotContain it }
    }

    "la trampa no se coloca siempre en el mismo sitio" {
        // Si la correcta fuera siempre la última, se acertaría sin leer a partir de la tercera
        // sesión, y la trampa dejaría de medir lo que mide.
        val posiciones = (1L..20L).mapNotNull { TrapGenerator.generate(draft(seed = it))?.correctIndex }

        posiciones.distinct().size shouldBeGreaterThan 1
    }

    // --- Todo lo anterior, por la puerta ------------------------------------------------------

    "ningún generador produce algo que la puerta de calidad rechace por forma" {
        val todos = ClozeGenerator.generate(draft(), 3) +
            AlteredSentenceGenerator.generate(draft(), 3) +
            EventOrderGenerator.generate(draft(), 2) +
            DecoyDetailGenerator.generate(draft(), 4) +
            MainIdeaGenerator.generate(draft(), 1) +
            listOfNotNull(TrapGenerator.generate(draft()))

        val rechazados = todos.mapNotNull { q -> QuestionQualityGate.reject(q)?.let { it to q.stem.take(30) } }
        withClue("la puerta es el mínimo, no el objetivo: si tira algo aquí, el generador está mal") {
            rechazados shouldBe emptyList()
        }
    }
})

/** Sin saltos de línea ni espacios dobles: el texto se compara con lo que se presenta. */
private fun normalized(s: String) = s.replace(Regex("\\s+"), " ").trim()
