package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.Heading
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.NoLexicon
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext

/**
 * De un offset del cuerpo a una palabra del libro y al revés (fase 11, G603): la numeración global de las páginas y
 * la local de los fragmentos dicen la misma palabra que el lector cuando lee el trozo aparte (`PrepareReading`), y el
 * porcentaje es el de la ficha y el inicio (`BookContext.placeAt`).
 */
class BodyWordMapTest : StringSpec({
    val tokenizer = Tokenizer(SpanishProfile())

    /** Las propiedades recorren cada offset de libros de hasta 1.200 palabras: cien libros, con la semilla fija. */
    val config = PropTestConfig(seed = 20_261_016L, iterations = 100)

    /**
     * Prosa con títulos al principio de párrafos al azar y una de cada tres líneas sangrada: hay capítulos, y trozos
     * que empiezan con los blancos que el recorte quita.
     */
    val books: Arb<ComposedText> = arbitrary { rs ->
        val body = SpanishText.text(minWords = 60, maxWords = 1_200).bind()
            .lines()
            .joinToString("\n") { line -> if (line.isNotEmpty() && rs.random.nextInt(3) == 0) "  $line" else line }
        val headings = body.indices
            .filter { i -> body[i] != '\n' && (i == 0 || body[i - 1] == '\n') }
            .filter { rs.random.nextInt(4) == 0 }
            .map { offset -> Heading("Título $offset", rs.random.nextInt(1, 4), offset) }
        ComposedText(body, headings)
    }

    /** El libro troceado como al importarlo, con sus palabras como las cuenta el tokenizador en el cuerpo entero. */
    suspend fun bookOf(composed: ComposedText): WordMapBook {
        val tokens = tokenizer.tokenize(composed.body)
        val plan = SegmentPlanner.plan(composed, tokens, NoLexicon, ChunkConfig(minWords = 40, maxWords = 80))
        return WordMapBook(composed.body, plan.toRecords("t", CountingIds("s")), tokens.filter { it.isWord })
    }

    /*
     * Dos trozos a mano: «¿Qué hora es?» y, tras los dos saltos que el recorte quita, ««cuidado», dijo el buitre.».
     * Las palabras globales son Qué 0, hora 1, es 2, cuidado 3, dijo 4, el 5 y buitre 6: siete en total.
     */
    val example = "¿Qué hora es?\n\n«cuidado», dijo el buitre.\n"
    val firstEnd = example.indexOf('\n')
    val k0 = TestRecords.segment("k0", "t", SegmentKind.CHUNK, 0, 0, firstEnd).copy(wordCount = 3)
    val k1 = TestRecords.segment("k1", "t", SegmentKind.CHUNK, 1, firstEnd, example.length).copy(wordCount = 4)

    // los trozos llegan en cualquier orden: el mapa los ordena por orderIndex
    fun exampleMap() = BodyWordMap(example, listOf(k1, k0), SpanishProfile())

    /** Si la palabra global [global] vuelve a sí misma pasando por su trozo y su palabra local. */
    fun BodyWordMap.roundTrips(global: Int): Boolean = locate(global).let { globalOf(it.segmentId, it.word) } == global

    "un offset da la palabra cuyo núcleo lo contiene y, en un blanco o en un signo como ¿, « o la coma, la siguiente" {
        val map = exampleMap()
        map.totalWords shouldBe 7
        listOf(
            0 to 0, // el ¿
            example.indexOf("Qué") + 1 to 0,
            example.indexOf(" hora") to 1,
            example.indexOf('?') to 3, // tras la última palabra del primer trozo, la primera del segundo
            example.indexOf('\n') to 3, // en los blancos que el recorte quita
            example.indexOf('«') to 3,
            example.indexOf("cuidado") to 3,
            example.indexOf('»') to 4,
            example.indexOf(',') to 4,
            example.indexOf("buitre") + 5 to 6,
            example.indexOf('.') to 7,
            example.length - 1 to 7,
            example.length to 7,
            example.length + 50 to 7,
            -3 to 0,
        ).forEach { (offset, word) -> withClue("offset $offset") { map.wordAt(offset) shouldBe word } }
    }

    "cada palabra empieza en su núcleo, sin los signos de delante, y el final del libro es el final del cuerpo" {
        val map = exampleMap()
        val starts = listOf(
            example.indexOf("Qué"),
            example.indexOf("hora"),
            example.indexOf("es?"),
            example.indexOf("cuidado"),
            example.indexOf("dijo"),
            example.indexOf(" el ") + 1,
            example.indexOf("buitre"),
        )
        (0..6).map { map.startOffsetOf(it) } shouldBe starts
        map.startOffsetOf(7) shouldBe example.length
        map.startOffsetOf(40) shouldBe example.length
        map.startOffsetOf(-2) shouldBe starts[0]
        (0..7).map { map.wordAt(map.startOffsetOf(it)) } shouldBe (0..7).toList()
    }

    "la página de una palabra se busca por el último carácter de su núcleo, y el final del libro es el del cuerpo" {
        val map = exampleMap()
        val lasts = listOf(
            example.indexOf("Qué") + 2,
            example.indexOf("hora") + 3,
            example.indexOf("es?") + 1,
            example.indexOf("cuidado") + 6,
            example.indexOf("dijo") + 3,
            example.indexOf(" el ") + 2,
            example.indexOf("buitre") + 5,
        )
        (0..6).map { map.landingOffsetOf(it) } shouldBe lasts
        map.landingOffsetOf(7) shouldBe example.length
        map.landingOffsetOf(40) shouldBe example.length
        map.landingOffsetOf(-2) shouldBe lasts[0]
        (0..7).map { map.wordAt(map.landingOffsetOf(it)) } shouldBe (0..7).toList()
    }

    "una palabra partida entre dos páginas es de la que empieza a mitad de ella, y se aterriza en esa" {
        // un compuesto es una sola palabra, y el renglón se puede partir tras su guion; con un guion de corte
        // («felici-» / «dad») pasa lo mismo: la página siguiente empieza dentro de la palabra
        val body = "Un teórico-práctico y la felicidad."
        val one = TestRecords.segment("u", "t", SegmentKind.CHUNK, 0, 0, body.length).copy(wordCount = 5)
        val map = BodyWordMap(body, listOf(one), SpanishProfile())
        listOf(body.indexOf("práctico") to 1, body.indexOf("dad.") to 4).forEach { (pageStart, word) ->
            withClue("una página que empieza en $pageStart") {
                map.wordAt(pageStart) shouldBe word
                // su primer carácter está en la página anterior; el último, en la que empieza en pageStart
                (map.startOffsetOf(word) < pageStart) shouldBe true
                (map.landingOffsetOf(word) >= pageStart) shouldBe true
            }
        }
        map.landingOffsetOf(1) shouldBe body.indexOf(" y") - 1
        map.landingOffsetOf(4) shouldBe body.indexOf('.') - 1
    }

    "locate y globalOf van de palabra global a trozo y palabra local, acotadas; el final del libro es el del último" {
        val map = exampleMap()
        map.bounds.starts.toList() shouldBe listOf(0, 3)
        map.bounds.totalWords shouldBe 7
        map.locate(0) shouldBe WordPlace(0, "k0", 0)
        map.locate(2) shouldBe WordPlace(0, "k0", 2)
        map.locate(3) shouldBe WordPlace(1, "k1", 0)
        map.locate(6) shouldBe WordPlace(1, "k1", 3)
        map.locate(7) shouldBe WordPlace(1, "k1", 4)
        map.locate(50) shouldBe WordPlace(1, "k1", 4)
        map.locate(-4) shouldBe WordPlace(0, "k0", 0)
        map.globalOf("k0", 0) shouldBe 0
        map.globalOf("k0", 3) shouldBe 3 // el final de un trozo es la primera palabra del siguiente
        map.globalOf("k1", 0) shouldBe 3
        map.globalOf("k1", 4) shouldBe 7
        map.globalOf("k1", 10) shouldBe 7
        map.globalOf("k1", -2) shouldBe 3
        map.globalOf("otro", 0).shouldBeNull()
    }

    "un fragmento suma sus palabras, sus letras y cifras sin signos y sus sílabas" {
        val map = exampleMap()
        // cuidado (7 letras, 3 sílabas), dijo (4, 2), el (2, 1) y buitre (6, 2)
        map.counts(1, 0, 3) shouldBe WordCounts(words = 4, chars = 19, syllables = 8)
        map.counts(1, 1, 2) shouldBe WordCounts(words = 2, chars = 6, syllables = 3)
        map.counts(1, -5, 99) shouldBe WordCounts(words = 4, chars = 19, syllables = 8)
        map.counts(1, 2, 1) shouldBe WordCounts(words = 0, chars = 0, syllables = 0)
        // la cifra es una palabra y sus dígitos cuentan; la coma decimal y el guion de unión, no
        val body = "Un teórico-práctico de 3,14."
        val one = TestRecords.segment("u", "t", SegmentKind.CHUNK, 0, 0, body.length).copy(wordCount = 4)
        val counts = BodyWordMap(body, listOf(one), SpanishProfile()).counts(0, 0, 3)
        counts.words shouldBe 4
        counts.chars shouldBe 22
    }

    "el porcentaje es el suelo de 100 · palabra / total, y llega a 100 solo al final" {
        val map = exampleMap()
        listOf(-1 to 0, 0 to 0, 1 to 14, 6 to 85, 7 to 100, 9 to 100).forEach { (word, percent) ->
            withClue("palabra $word") { map.percentAt(word) shouldBe percent }
        }
    }

    "el texto de un trozo es el recortado de PrepareReading, y su base salta los blancos de delante" {
        val body = "uno\n\n  dos tres  \n"
        val text = ChunkText.of(body, TestRecords.segment("k", "t", SegmentKind.CHUNK, 1, 3, body.length))
        text.content shouldBe "dos tres"
        text.base shouldBe body.indexOf("dos")
    }

    "si wordCount se queda corto, la palabra local se acota a su trozo y las palabras siguen en orden" {
        // el primer trozo dice tener dos palabras y tiene tres: «es» cae ya en la primera del segundo
        val map = BodyWordMap(example, listOf(k0.copy(wordCount = 2), k1), SpanishProfile())
        map.totalWords shouldBe 6
        map.wordAt(example.indexOf("hora")) shouldBe 1
        map.wordAt(example.indexOf("es?")) shouldBe 2
        map.wordAt(example.indexOf("cuidado")) shouldBe 2
        map.locate(2) shouldBe WordPlace(1, "k1", 0)
    }

    "un mapa necesita trozos, solo trozos, y dentro del cuerpo" {
        shouldThrow<IllegalArgumentException> { BodyWordMap(example, emptyList(), SpanishProfile()) }
        shouldThrow<IllegalArgumentException> {
            BodyWordMap(example, listOf(k0.copy(kind = SegmentKind.CHAPTER)), SpanishProfile())
        }
        shouldThrow<IllegalArgumentException> {
            BodyWordMap(example, listOf(k0, k1.copy(charEnd = example.length + 1)), SpanishProfile())
        }
    }

    "tokeniza cada trozo la primera vez que hace falta y guarda los ocho usados más recientemente" {
        val (body, chunks) = oneWordChunks(10)
        val profile = SyllableCountingProfile()
        val map = BodyWordMap(body, chunks, profile)
        map.locate(5)
        map.globalOf("k3", 1)
        map.percentAt(4)
        profile.words shouldBe 0 // abrir el libro y situar palabras no tokeniza nada
        (0..7).forEach { map.startOffsetOf(it) }
        profile.words shouldBe 8
        (0..7).forEach { map.startOffsetOf(it) }
        profile.words shouldBe 8
        map.wordAt(0) // el trozo 0 vuelve a ser el más reciente
        profile.words shouldBe 8
        map.startOffsetOf(8) // el noveno desaloja al usado hace más tiempo, que ya no es el 0 sino el 1
        profile.words shouldBe 9
        map.startOffsetOf(0)
        profile.words shouldBe 9
        map.startOffsetOf(1)
        profile.words shouldBe 10
    }

    "es seguro entre hilos: ocho a la vez, con el LRU desalojando sin parar, dan lo mismo que uno solo" {
        val (body, chunks) = oneWordChunks(40)
        val map = BodyWordMap(body, chunks, SpanishProfile())
        val starts = chunks.map { it.charStart } + body.length
        val wrong = withContext(Dispatchers.Default) {
            (1..8).map { thread ->
                async {
                    val random = Random(thread)
                    (0 until 5_000).count {
                        val word = random.nextInt(starts.size)
                        map.startOffsetOf(word) != starts[word] || map.wordAt(starts[word]) != word
                    }
                }
            }.awaitAll().sum()
        }
        wrong shouldBe 0
    }

    "ida y vuelta: cada palabra empieza en su núcleo del cuerpo y wordAt la devuelve, en cualquier orden (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val map = BodyWordMap(book.body, book.chunks.shuffled(Random(book.body.length)), SpanishProfile())
            map.totalWords shouldBe book.words.size
            (0 until map.totalWords).filter { map.startOffsetOf(it) != book.words[it].start }.shouldBeEmpty()
            (0..map.totalWords).filter { map.wordAt(map.startOffsetOf(it)) != it }.shouldBeEmpty()
            map.startOffsetOf(map.totalWords) shouldBe book.body.length
        }
    }

    "la página de una palabra se busca por el último carácter de su núcleo, que wordAt devuelve a ella (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val map = BodyWordMap(book.body, book.chunks.shuffled(Random(book.body.length)), SpanishProfile())
            (0 until map.totalWords).filter { map.landingOffsetOf(it) != book.words[it].end - 1 }.shouldBeEmpty()
            (0..map.totalWords).filter { map.wordAt(map.landingOffsetOf(it)) != it }.shouldBeEmpty()
            map.landingOffsetOf(map.totalWords) shouldBe book.body.length
            // una página que empieza en cualquier offset —también a mitad de una palabra— lleva la palabra que
            // wordAt le da, y el offset de aterrizaje de esa palabra no cae antes que ella, en la anterior
            (0 until book.body.length).filter { pageStart ->
                val word = map.wordAt(pageStart)
                word < map.totalWords && map.landingOffsetOf(word) < pageStart
            }.shouldBeEmpty()
        }
    }

    "un offset da la palabra cuyo núcleo lo contiene o, en un blanco o un signo, la siguiente (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val map = BodyWordMap(book.body, book.chunks, SpanishProfile())
            // [ended] cuenta los núcleos que acaban en el offset o antes: la palabra que lo contiene, o si no la
            // siguiente, es la que lleva ese número
            var ended = 0
            val wrong = ArrayList<Int>()
            for (offset in 0..book.body.length) {
                while (ended < book.words.size && book.words[ended].end <= offset) ended++
                if (map.wordAt(offset) != ended) wrong += offset
            }
            wrong.shouldBeEmpty()
        }
    }

    "aunque wordCount no case con el tokenizador, wordAt crece con el offset y no sale del libro (propiedad)" {
        checkAll(config, books, Arb.long()) { c, seed ->
            val book = bookOf(c)
            val random = Random(seed)
            val skewed = book.chunks.map { chunk ->
                chunk.copy(wordCount = (chunk.wordCount + random.nextInt(-5, 6)).coerceAtLeast(0))
            }
            val map = BodyWordMap(book.body, skewed, SpanishProfile())
            map.totalWords shouldBe skewed.sumOf { it.wordCount }
            val found = (0..book.body.length).map { map.wordAt(it) }
            found.zipWithNext().filter { (a, b) -> b < a }.shouldBeEmpty()
            found.filter { it !in 0..map.totalWords }.shouldBeEmpty()
            found.last() shouldBe map.totalWords
            (0..map.totalWords).filterNot { map.roundTrips(it) }.shouldBeEmpty()
        }
    }

    "en los trozos de SegmentPlanner, cada uno tiene wordCount palabras y sus recuentos son los del trozo (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val map = BodyWordMap(book.body, book.chunks, SpanishProfile())
            book.chunks.forEachIndexed { k, chunk ->
                withClue("trozo ${chunk.id}") {
                    map.bounds.endOf(k) - map.bounds.startOf(k) shouldBe chunk.wordCount
                    // hasta donde haya: el recuento de palabras es el de los tokens del trozo leído aparte
                    val whole = map.counts(k, 0, Int.MAX_VALUE)
                    whole shouldBe WordCounts(chunk.wordCount, chunk.charCount, chunk.syllableCount)
                    // dos fragmentos seguidos suman lo mismo que uno solo
                    val half = chunk.wordCount / 2
                    val first = map.counts(k, 0, half - 1)
                    val second = map.counts(k, half, chunk.wordCount - 1)
                    WordCounts(
                        first.words + second.words,
                        first.chars + second.chars,
                        first.syllables + second.syllables,
                    ) shouldBe whole
                }
            }
        }
    }

    "locate y globalOf son inversas, y el final del libro es el del último trozo (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val map = BodyWordMap(book.body, book.chunks, SpanishProfile())
            (0..map.totalWords).filterNot { map.roundTrips(it) }.shouldBeEmpty()
            val last = book.chunks.last()
            map.locate(map.totalWords) shouldBe WordPlace(book.chunks.lastIndex, last.id, last.wordCount)
            book.chunks.forEachIndexed { k, chunk ->
                map.globalOf(chunk.id, chunk.wordCount) shouldBe map.bounds.endOf(k)
            }
        }
    }

    "el recorte, las palabras y el porcentaje son los de PrepareReading y BookContext en cada trozo (propiedad)" {
        checkAll(config, books) { c ->
            val book = bookOf(c)
            val texts = FakeTextRepository()
            texts.save(TestRecords.text("t"), book.body, book.segments, emptyList(), emptyList())
            val prepare = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())
            val map = BodyWordMap(book.body, book.chunks, SpanishProfile())
            book.chunks.forEach { chunk ->
                withClue("trozo ${chunk.id}") {
                    val material = prepare("t", chunk.id)
                    val text = ChunkText.of(book.body, chunk)
                    text.content shouldBe material.content
                    book.body.substring(text.base, text.base + text.content.length) shouldBe material.content
                    // la palabra i del lector empieza donde el mapa sitúa la palabra local i del trozo
                    val words = material.tokens.filter { it.isWord }
                    words.indices.filter { i ->
                        map.startOffsetOf(map.globalOf(chunk.id, i).shouldNotBeNull()) != text.base + words[i].start
                    }.shouldBeEmpty()
                    val context = material.book.shouldNotBeNull()
                    (0..chunk.wordCount).filter { w ->
                        map.percentAt(map.globalOf(chunk.id, w).shouldNotBeNull()) != context.placeAt(w).percent
                    }.shouldBeEmpty()
                }
            }
        }
    }
})

/** Un libro troceado: todos sus segmentos, sus trozos por `orderIndex` y sus palabras en el cuerpo entero. */
private class WordMapBook(
    val body: String,
    val segments: List<TextSegmentRecord>,
    val words: List<Token>,
) {
    val chunks: List<TextSegmentRecord> = segments.filter { it.kind == SegmentKind.CHUNK }.sortedBy { it.orderIndex }
}

/** [n] trozos de una palabra cada uno, un párrafo por trozo: el cuerpo y los trozos `k0`, `k1`… */
private fun oneWordChunks(n: Int): Pair<String, List<TextSegmentRecord>> {
    val words = SpanishText.words.take(n)
    val body = words.joinToString("\n")
    val starts = words.runningFold(0) { at, word -> at + word.length + 1 }.dropLast(1)
    val chunks = starts.mapIndexed { i, start ->
        TestRecords.segment("k$i", "t", SegmentKind.CHUNK, i, start, starts.getOrNull(i + 1) ?: body.length)
            .copy(wordCount = 1)
    }
    return body to chunks
}

/** El perfil del español que cuenta las palabras que silabea: una por palabra tokenizada. */
private class SyllableCountingProfile(
    private val inner: LanguageProfile = SpanishProfile(),
) : LanguageProfile by inner {
    var words = 0
        private set

    override fun syllables(word: String): Int {
        words++
        return inner.syllables(word)
    }
}
