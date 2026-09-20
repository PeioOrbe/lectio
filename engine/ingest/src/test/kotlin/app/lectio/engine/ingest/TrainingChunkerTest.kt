package app.lectio.engine.ingest

import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

private val tokenizer = Tokenizer()

/** Palabras que pueden cerrar frase sin parecer abreviatura ni inicial: su punto siempre la cierra. */
private val closingWords = SpanishText.words.filter { it.length >= 4 }

/**
 * Una frase de exactamente [words] palabras del vocabulario de SpanishText, con mayúscula y punto.
 * Cada palabra del vocabulario es un token, así que el recuento se sabe de antemano.
 */
private fun sentence(
    words: Int,
    random: Random,
): String {
    val list = List(words - 1) { SpanishText.words.random(random) } + closingWords.random(random)
    return list.joinToString(" ").replaceFirstChar { it.uppercaseChar() } + "."
}

/** Un párrafo de exactamente [words] palabras en frases de 1 a [maxSentence]. */
private fun paragraph(
    words: Int,
    random: Random,
    maxSentence: Int = 20,
): String {
    val sentences = ArrayList<String>()
    var left = words
    while (left > 0) {
        val n = minOf(left, random.nextInt(1, maxSentence + 1))
        sentences += sentence(n, random)
        left -= n
    }
    return sentences.joinToString(" ")
}

/** Prosa con un párrafo por cada tamaño de [sizes], en palabras. */
private fun prose(
    vararg sizes: Int,
    random: Random = Random(sizes.sum()),
): String = sizes.joinToString("\n") { paragraph(it, random) }

private fun chunksOf(
    text: String,
    sections: List<IntRange> = emptyList(),
    config: ChunkConfig = ChunkConfig(),
): List<Chunk> = TrainingChunker.chunk(text, tokenizer.tokenize(text), sections, config)

private fun sizesOf(
    text: String,
    sections: List<IntRange> = emptyList(),
    config: ChunkConfig = ChunkConfig(),
): List<Int> = chunksOf(text, sections, config).map { it.wordCount }

/** Dónde empieza cada párrafo: el 0 y lo que sigue a cada racha de saltos de línea. */
private fun paragraphStarts(text: String): List<Int> =
    listOf(0) + (1 until text.length).filter { text[it - 1] == '\n' && text[it] != '\n' }

/**
 * Capítulos al azar que empiezan en principio de párrafo, como los que salen de los títulos
 * (docs/10 §65b). A veces ninguno, a veces dos títulos seguidos (una sección vacía) o uno al final.
 */
private fun randomSections(
    text: String,
    random: Random,
): List<IntRange> {
    if (random.nextInt(4) == 0) return emptyList()
    val cuts = paragraphStarts(text).drop(1)
        .filter { random.nextInt(3) == 0 }
        .flatMap { if (random.nextInt(8) == 0) listOf(it, it) else listOf(it) }
    val end = if (random.nextInt(8) == 0) listOf(text.length, text.length) else listOf(text.length)
    return (listOf(0) + cuts + end).zipWithNext { a, b -> a until b }
}

/** Las secciones como pares `[inicio, fin)`: la lista vacía es el texto entero. */
private fun bounds(
    text: String,
    sections: List<IntRange>,
): List<Pair<Int, Int>> = (sections.ifEmpty { listOf(0 until text.length) }).map { it.first to it.last + 1 }

private fun List<Token>.content(): List<Token> = filter { it.kind != Token.Kind.PARAGRAPH_BREAK }

/** Las frases de [tokens] como el rango de caracteres de sus núcleos y sus palabras. */
private fun sentences(tokens: List<Token>): List<Pair<IntRange, Int>> {
    val out = ArrayList<Pair<IntRange, Int>>()
    var first: Token? = null
    var words = 0
    for (t in tokens.content()) {
        if (first == null) first = t
        if (t.isWord) words++
        if (t.isSentenceEnd) {
            out += (first.start until t.end) to words
            first = null
            words = 0
        }
    }
    return out
}

/** Las palabras de cada párrafo. */
private fun paragraphWords(tokens: List<Token>): List<Int> {
    val out = ArrayList<Int>()
    var words = 0
    for (t in tokens.content()) {
        if (t.isWord) words++
        if (t.isParagraphEnd) {
            out += words
            words = 0
        }
    }
    return out
}

/** El último token con contenido antes de [cut]. */
private fun lastBefore(
    tokens: List<Token>,
    cut: Int,
): Token = tokens.content().last { it.start < cut }

/**
 * Lo que la especificación exige de los trozos de una sección (docs/05 §5, docs/10 §68d y §69b),
 * como una lista de incumplimientos: vacía si todo va bien.
 */
private fun violations(
    text: String,
    tokens: List<Token>,
    sections: List<IntRange>,
    config: ChunkConfig,
    chunks: List<Chunk>,
): List<String> {
    val problems = ArrayList<String>()
    var placed = 0
    for ((s, e) in bounds(text, sections)) {
        val mine = chunks.filter { it.charStart >= s && it.charEnd <= e }
        placed += mine.size
        val words = tokens.count { it.isWord && it.start in s until e }
        if (words == 0) {
            if (mine.isNotEmpty()) problems += "sección [$s, $e) sin palabras con trozos: $mine"
            continue
        }
        if (mine.firstOrNull()?.charStart != s || mine.last().charEnd != e) problems += "[$s, $e) sin cubrir: $mine"
        if (mine.zipWithNext().any { (a, b) -> a.charEnd != b.charStart }) problems += "hueco o solape: $mine"
        if (mine.sumOf { it.wordCount } != words) problems += "[$s, $e): $words palabras, trozos $mine"
        if (words < config.minWords && mine.size != 1) problems += "sección corta en varios trozos: $mine"
    }
    if (placed != chunks.size) problems += "trozos que cruzan una sección: $chunks"
    return problems
}

class TrainingChunkerTest : StringSpec({
    "párrafos de 100: dos trozos de 600 antes que tres de 400, más lejos del centro" {
        sizesOf(prose(*IntArray(12) { 100 })) shouldContainExactly listOf(600, 600)
    }

    "no se corta a ciegas cada 600: 1.250 palabras en párrafos de 100 caben en tres trozos del rango" {
        // cortando a 600 quedarían 600 + 600 + 50, y el resto de 50 no tendría arreglo
        sizesOf(prose(*IntArray(12) { 100 }, 50)).sorted() shouldContainExactly listOf(400, 400, 450)
    }

    "una sección de menos del mínimo es un solo trozo" {
        sizesOf(prose(120, 80, 100)) shouldContainExactly listOf(300)
    }

    "un resto final de menos de la mitad del mínimo se suma al trozo anterior" {
        sizesOf(prose(600, 100)) shouldContainExactly listOf(700)
        sizesOf(prose(600, 199)) shouldContainExactly listOf(799)
    }

    "un resto de la mitad del mínimo o más se queda como trozo propio" {
        sizesOf(prose(600, 250)) shouldContainExactly listOf(600, 250)
    }

    "cuando ningún reparto cabe en el rango, el que deja menos palabras fuera" {
        // 650 no caben en uno ni llegan para dos de 400
        sizesOf(prose(650)) shouldContainExactly listOf(650)
        // 150 | 600 | 150 dejaría fuera 500 palabras; un solo trozo, 300
        sizesOf(prose(150, 600, 150)) shouldContainExactly listOf(900)
    }

    "un párrafo de más del máximo se parte en fin de frase" {
        val random = Random(7)
        val text = List(150) { sentence(10, random) }.joinToString(" ")
        val chunks = chunksOf(text)
        chunks.map { it.wordCount } shouldContainExactly listOf(500, 500, 500)
        chunks.dropLast(1).forEach { text.substring(it.charStart, it.charEnd).trimEnd().last() shouldBe '.' }
    }

    "una frase de más del máximo queda entera en un trozo mayor" {
        val random = Random(11)
        sizesOf(sentence(800, random)) shouldContainExactly listOf(800)
        val text = listOf(paragraph(500, random), sentence(800, random), paragraph(500, random)).joinToString("\n")
        sizesOf(text) shouldContainExactly listOf(500, 800, 500)
    }

    "los trozos no cruzan un capítulo aunque juntos cupieran en el rango" {
        val text = prose(300, 300)
        val second = text.indexOf('\n') + 1
        sizesOf(text) shouldContainExactly listOf(600)
        val chunks = chunksOf(text, listOf(0 until second, second until text.length))
        chunks shouldContainExactly listOf(Chunk(0, second, 300), Chunk(second, text.length, 300))
    }

    "sin palabras no hay trozo: un texto vacío, una sección vacía o un cambio de escena" {
        chunksOf("").shouldBeEmpty()
        val text = "* * *\nUna frase corta."
        val scene = text.indexOf('\n') + 1
        chunksOf(text, listOf(0 until scene, scene until scene, scene until text.length)) shouldContainExactly
            listOf(Chunk(scene, text.length, 3))
    }

    "lo que queda antes del primer capítulo no va a ningún trozo" {
        val text = "Prólogo breve.\nCapítulo con texto."
        val start = text.indexOf('\n') + 1
        chunksOf(text, listOf(start until text.length)) shouldContainExactly listOf(Chunk(start, text.length, 3))
    }

    "el corte cae al principio de lo que sigue: el salto y el espacio atrás, los signos de apertura delante" {
        val config = ChunkConfig(minWords = 4, maxWords = 4)
        fun pieces(text: String) = chunksOf(text, config = config).map { text.substring(it.charStart, it.charEnd) }

        pieces("Uno dos tres cuatro.\n\n«Cinco seis siete ocho.»\n¿Nueve diez once doce?") shouldContainExactly
            listOf("Uno dos tres cuatro.\n\n", "«Cinco seis siete ocho.»\n", "¿Nueve diez once doce?")
        pieces("Uno dos tres cuatro . «Cinco seis siete ocho.» —Nueve diez once doce.") shouldContainExactly
            listOf("Uno dos tres cuatro . ", "«Cinco seis siete ocho.» ", "—Nueve diez once doce.")
        pieces("Uno dos tres cuatro.—Cinco seis siete ocho.") shouldContainExactly
            listOf("Uno dos tres cuatro.", "—Cinco seis siete ocho.")
    }

    "una configuración o unas secciones imposibles fallan al pedirlas" {
        shouldThrow<IllegalArgumentException> { ChunkConfig(minWords = 0) }
        shouldThrow<IllegalArgumentException> { ChunkConfig(minWords = 500, maxWords = 400) }
        val text = prose(50)
        val tokens = tokenizer.tokenize(text)
        val end = text.length
        listOf(
            listOf(0 until 5, 6 until end), // hueco
            listOf(0 until 10, 5 until end), // solape
            listOf(0 until end + 1), // fuera del texto
            listOf(IntRange(5, 2)), // al revés
        ).forEach { sections ->
            shouldThrow<IllegalArgumentException> { TrainingChunker.chunk(text, tokens, sections) }
        }
    }

    "cubren cada sección sin huecos ni solapes, no la cruzan y suman sus palabras (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(10..150), Arb.int(0..100), Arb.long()) {
                text,
                min,
                extra,
                seed,
            ->
            val config = ChunkConfig(min, min + min * extra / 100)
            val tokens = tokenizer.tokenize(text)
            val sections = randomSections(text, Random(seed))
            violations(text, tokens, sections, config, TrainingChunker.chunk(text, tokens, sections, config))
                .shouldBeEmpty()
        }
    }

    "cada trozo, tokenizado aparte, presenta las mismas palabras con los mismos signos (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(10..150), Arb.long()) { text, min, seed ->
            val config = ChunkConfig(min, min * 3 / 2)
            val tokens = tokenizer.tokenize(text)
            val chunks = TrainingChunker.chunk(text, tokens, randomSections(text, Random(seed)), config)
            val mismatched = chunks.filter { c ->
                val inside = tokens.content().filter { it.start in c.charStart until c.charEnd }
                val piece = text.substring(c.charStart, c.charEnd)
                val alone = tokenizer.tokenize(piece).content()
                alone.map { it.display(piece) } != inside.map { it.display(text) } ||
                    c.wordCount != inside.count { it.isWord }
            }
            mismatched.shouldBeEmpty()
            // y todo corte, de sección o no, cae tras un fin de frase
            chunks.map { it.charEnd }.filter { it < text.length }.filterNot { lastBefore(tokens, it).isSentenceEnd }
                .shouldBeEmpty()
        }
    }

    "tamaños: nadie baja de la mitad del mínimo ni llega al doble del máximo sin una frase que lo pase (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(10..150), Arb.int(0..100), Arb.long()) {
                text,
                min,
                extra,
                seed,
            ->
            val config = ChunkConfig(min, min + min * extra / 100)
            val tokens = tokenizer.tokenize(text)
            val sections = randomSections(text, Random(seed))
            val chunks = TrainingChunker.chunk(text, tokens, sections, config)
            val long = sentences(tokens).filter { (_, words) -> words > config.maxWords }.map { it.first }
            val alone = bounds(text, sections).map { (s, e) -> chunks.count { it.charStart >= s && it.charEnd <= e } }
            val single = bounds(text, sections).zip(alone).filter { it.second == 1 }.map { it.first.first }.toSet()
            chunks.filter { c ->
                val short = 2 * c.wordCount < config.minWords && c.charStart !in single
                val hasLong = long.any { it.first < c.charEnd && it.last >= c.charStart }
                short || (c.wordCount > 2 * config.maxWords && !hasLong)
            }.shouldBeEmpty()
        }
    }

    "sin párrafos de más del máximo, todos los cortes caen en fin de párrafo (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.int(0..100), Arb.int(1..100)) { text, extra, minPct ->
            val tokens = tokenizer.tokenize(text)
            val max = paragraphWords(tokens).max() + extra
            val config = ChunkConfig(maxOf(1, max * minPct / 100), max)
            TrainingChunker.chunk(text, tokens, config = config)
                .dropLast(1)
                .filterNot { lastBefore(tokens, it.charEnd).isParagraphEnd }
                .shouldBeEmpty()
        }
    }

    "si existe un reparto dentro del rango, todos los trozos quedan dentro (propiedad)" {
        checkAll(PropTestConfig(iterations = 100), Arb.int(20..200), Arb.int(0..100), Arb.int(1..6), Arb.long()) {
                min,
                extra,
                count,
                seed,
            ->
            val max = min + min * extra / 100
            val random = Random(seed)
            // cada trozo posible, partido en párrafos al azar: el reparto existe por construcción
            val sizes = List(count) { random.nextInt(min, max + 1) }.flatMap { target ->
                val cuts = List(random.nextInt(0, 4)) { random.nextInt(1, target) }.distinct().sorted()
                (listOf(0) + cuts + target).zipWithNext { a, b -> b - a }
            }
            val text = prose(*sizes.toIntArray(), random = random)
            val chunks = chunksOf(text, config = ChunkConfig(min, max))
            chunks.filter { it.wordCount !in min..max }.shouldBeEmpty()
            chunks.sumOf { it.wordCount } shouldBe sizes.sum()
        }
    }

    "con el rango por defecto, sobre textos de hasta 3.000 palabras (propiedad)" {
        checkAll(PropTestConfig(iterations = 25), SpanishText.text(minWords = 300, maxWords = 3000), Arb.long()) {
                text,
                seed,
            ->
            val tokens = tokenizer.tokenize(text)
            val sections = randomSections(text, Random(seed))
            val config = ChunkConfig()
            val chunks = TrainingChunker.chunk(text, tokens, sections, config)
            violations(text, tokens, sections, config, chunks).shouldBeEmpty()
            // los párrafos de SpanishText no llegan a 600 palabras: todos los cortes, en fin de párrafo
            chunks.map { it.charEnd }.filter { it < text.length }.filterNot { lastBefore(tokens, it).isParagraphEnd }
                .shouldBeEmpty()
        }
    }
})
