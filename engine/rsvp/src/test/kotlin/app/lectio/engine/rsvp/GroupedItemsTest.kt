package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * La disposición agrupada (docs/04 §4): qué ítems salen y, sobre todo, que las búsquedas que
 * el lector hace sobre ellos —retroceder a una frase, retomar en una palabra— encuentren el grupo
 * que contiene lo buscado. Un token o una palabra del interior de un grupo no empiezan ningún
 * ítem, y una búsqueda ingenua devolvía -1: retroceder saltaba al principio del bloque sin avisar.
 */
class GroupedItemsTest : StringSpec({
    val tokenizer = Tokenizer()
    val p = NaturalParams()
    val natural = TimingMode.Natural(p)
    val timing = ChunkTiming.FixedPlusLinear()

    fun layout(
        text: String,
        groups: List<IntRange>,
    ): RsvpItems {
        val tokens = tokenizer.tokenize(text)
        return RsvpItems.layoutGroups(tokens, natural, p, Grouping(groups, timing, text))
    }

    fun naive(
        text: String,
        words: Int,
    ): Pair<List<Token>, RsvpItems> {
        val tokens = tokenizer.tokenize(text)
        return tokens to RsvpItems.layoutGroups(tokens, natural, p, naiveGrouping(text, tokens, words))
    }

    "un grupo es un ítem que abarca sus tokens y cuenta todas sus palabras" {
        val items = layout("Uno dos tres cuatro.", listOf(0 until 3, 3 until 4))

        items.kinds[0] shouldBe ItemKind.GROUP
        items.tokenIndex[0] shouldBe 0
        items.tokenEnd[0] shouldBe 3
        items.wordsIn[0] shouldBe 3
        items.wordsOf(0) shouldBe (0 until 3)
        items.groupChars[0] shouldBe "Unodostres".length
        items.wordCount() shouldBe 4
    }

    "la pausa que sigue a un grupo apunta al grupo, no a su última palabra" {
        val items = layout("Uno dos. Tres cuatro.", listOf(0 until 2, 2 until 4))

        items.kinds[1] shouldBe ItemKind.SENTENCE_PAUSE
        items.wordIndex[1] shouldBe items.wordIndex[0]
        items.firstItemOfWord(1) shouldBe 0
    }

    // docs/10 §50b: cruzar un final de frase se permite. La frase que termina dentro del grupo se
    // queda sin pausa propia; la del último token sí la tiene, y es de párrafo porque el último
    // token del texto cierra párrafo (RsvpItemsTest, fase 1).
    "una frase que termina dentro de un grupo no tiene pausa propia" {
        val items = layout("Uno dos. Tres cuatro.", listOf(0 until 3, 3 until 4))
        items.kinds.toList() shouldBe listOf(ItemKind.GROUP, ItemKind.WORD, ItemKind.PARAGRAPH_PAUSE)
    }

    // Lo encontró la revisión de la fase 4: una palabra suelta contaba su longitud y un grupo sus
    // letras y cifras, y la `b` se resolvía sobre la mezcla. «1.500» son cuatro cifras, sola o no.
    "una palabra suelta y un grupo cuentan sus caracteres igual: letras y cifras" {
        val text = "Costó 1.500 euros franco-alemanes"
        val tokens = tokenizer.tokenize(text)
        val grouped = RsvpItems.layoutGroups(
            tokens,
            natural,
            p,
            Grouping(listOf(0 until 1, 1 until 2, 2 until 4), timing, text),
        )

        grouped.groupChars[1] shouldBe 4 // «1.500», sola
        grouped.groupChars[2] shouldBe "eurosfrancoalemanes".length // un grupo
        grouped.itemChars(1) shouldBe 4
    }

    "un grupo de un solo token se dispone como sin agrupar" {
        val text = "Uno dos"
        val grouped = layout(text, listOf(0 until 1, 1 until 2))
        val serial = RsvpItems.layout(tokenizer.tokenize(text), natural, p)

        grouped.kinds.toList() shouldBe serial.kinds.toList()
        grouped.wordIndex.toList() shouldBe serial.wordIndex.toList()
    }

    "el salto de párrafo no da ítem, igual que sin agrupar" {
        val text = "Uno dos.\n\nTres cuatro."
        val tokens = tokenizer.tokenize(text)
        val breakAt = tokens.indexOfFirst { it.kind == Token.Kind.PARAGRAPH_BREAK }
        val items = layout(text, listOf(0 until breakAt, breakAt until breakAt + 1, breakAt + 1 until tokens.size))

        items.kinds.toList() shouldBe
            listOf(ItemKind.GROUP, ItemKind.PARAGRAPH_PAUSE, ItemKind.GROUP, ItemKind.PARAGRAPH_PAUSE)
        items.firstItemOf(breakAt) shouldBe -1
    }

    "los grupos tienen que cubrir el texto en orden" {
        shouldThrow<IllegalArgumentException> { layout("Uno dos tres", listOf(0 until 1, 2 until 3)) }
    }

    // El fallo silencioso que señaló la revisión: retroceder a una frase engullida por un grupo.
    "cualquier token con ítem lleva a un ítem que lo contiene" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(2..6)) { text, words ->
            val (tokens, items) = naive(text, words)

            tokens.indices.filter { tokens[it].kind != Token.Kind.PARAGRAPH_BREAK }.forEach { t ->
                val i = items.firstItemOf(t)
                withClue("token $t") {
                    i shouldBeGreaterThanOrEqual 0
                    (items.tokenIndex[i] until items.tokenEnd[i]) shouldContain t
                }
            }
        }
    }

    // Retomar una sesión es buscar la palabra en la que se quedó (ReaderViewModel): con grupos,
    // la mayoría de las palabras no empiezan ítem.
    "cualquier palabra lleva a un ítem que la contiene" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(2..6)) { text, words ->
            val (_, items) = naive(text, words)

            (0 until items.wordCount()).forEach { w ->
                val i = items.firstItemOfWord(w)
                withClue("palabra $w") {
                    i shouldBeGreaterThanOrEqual 0
                    items.wordsOf(i) shouldContain w
                }
            }
        }
    }

    // La disposición sin grupos no puede haber cambiado al añadir los grupos: cada palabra sigue
    // empezando su propio ítem y el índice de palabra sigue siendo el de siempre.
    "sin grupos, cada palabra empieza su ítem y el índice de palabra es el de siempre" {
        checkAll(SpanishText.config, SpanishText.sample()) { sample ->
            val items = RsvpItems.layout(tokenizer.tokenize(sample.text), natural, p)

            items.wordCount() shouldBe sample.words
            (0 until items.size).filter { items.startsWord(it) }.map { items.wordIndex[it] } shouldBe
                (0 until sample.words).toList()
            items.chunkTiming shouldBe null
        }
    }
})
