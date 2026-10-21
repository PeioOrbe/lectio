package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant

/**
 * Abrir un libro en el lector cómodo (G579 y G603): lo que no se abre se dice —y un curado o uno quitado, sin leer
 * nada—; lo que se abre trae su cuerpo, sus estilos, sus trozos por orden y sus capítulos con sus palabras. Y «Ir al
 * primero sin leer» de la página «Fin» (G583), que busca desde el principio.
 */
class OpenComfortBookTest : StringSpec({

    val body = ComfortBooks.BODY
    val p = ComfortBooks.PARAGRAPHS

    class Fixture {
        val sessions = FakeSessionRepository()
        val store = FakeTextRepository(sessions)
        val texts = WatchedTexts(store)
        val assets = FakeTextAssets()
        val profile = SpanishProfile()
        val open = OpenComfortBook(
            texts = texts,
            assets = assets,
            ensureSegments = EnsureSegments(texts, FakeSettingsRepository(), profile, CountingIds("seg")),
            profile = profile,
        )
    }

    suspend fun Fixture.ready(textId: String = ComfortBooks.TEXT): ComfortBook =
        open(textId).shouldBeInstanceOf<ComfortOpening.Ready>().book

    // --- lo que no se abre ---

    "un curado no se abre, y se decide sin leer ni el cuerpo ni los trozos (G579)" {
        val f = Fixture()
        f.store.put(TestRecords.text("cur", curated = true), body, ComfortBooks.chunks(textId = "cur"))

        f.open("cur") shouldBe ComfortOpening.Unavailable(ComfortUnavailable.CURATED)
        f.texts.reads.shouldBeEmpty()
    }

    "uno quitado de la biblioteca tampoco, ni uno curado y quitado, que dice que es curado" {
        val f = Fixture()
        val removed = TestRecords.text("q", removedAt = Instant.EPOCH)
        f.store.put(removed, body, ComfortBooks.chunks(textId = "q"))
        f.store.put(TestRecords.text("cq", curated = true, removedAt = Instant.EPOCH), body)

        f.open("q") shouldBe ComfortOpening.Unavailable(ComfortUnavailable.REMOVED)
        f.open("cq") shouldBe ComfortOpening.Unavailable(ComfortUnavailable.CURATED)
        f.texts.reads.shouldBeEmpty()
    }

    "uno que no existe" {
        Fixture().open("no-existe") shouldBe ComfortOpening.Unavailable(ComfortUnavailable.NOT_FOUND)
    }

    "uno sin cuerpo, como tras restaurar de la nube, lo dice: directamente o como causa de otro fallo" {
        val f = Fixture()
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, ComfortBooks.chunks())
        f.texts.bodyMissing = true

        f.open(ComfortBooks.TEXT) shouldBe ComfortOpening.Unavailable(ComfortUnavailable.BODY_MISSING)

        f.texts.bodyMissing = false
        f.texts.failure = IllegalStateException("al leer", TextBodyMissingException(ComfortBooks.TEXT))
        f.open(ComfortBooks.TEXT) shouldBe ComfortOpening.Unavailable(ComfortUnavailable.BODY_MISSING)
    }

    "cualquier otro fallo al leer no se disfraza de nada: sale" {
        val f = Fixture()
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, ComfortBooks.chunks())
        f.texts.failure = IllegalStateException("disco")

        shouldThrow<IllegalStateException> { f.open(ComfortBooks.TEXT) }.message shouldBe "disco"
    }

    "uno sin ninguna palabra no tiene trozos ni se le pueden hacer" {
        val f = Fixture()
        f.store.put(TestRecords.text("vacio"), " \n — \n")

        f.open("vacio") shouldBe ComfortOpening.Unavailable(ComfortUnavailable.NO_CHUNKS)
    }

    // --- lo que se abre ---

    "uno de la fase 1, guardado sin trozos, se trocea al abrirlo como antes de leerlo en el RSVP" {
        val f = Fixture()
        f.store.put(TestRecords.text("fase1"), body)

        val book = f.ready("fase1")

        book.chunks.size shouldBe 1
        book.chunks.single().kind shouldBe SegmentKind.CHUNK
        book.words.totalWords shouldBe ComfortBooks.chunks().sumOf { it.wordCount }
    }

    "sin capítulos es uno solo, sin segmento ni etiqueta, con el cuerpo entero y todas las palabras" {
        val f = Fixture()
        val words = ComfortBooks.chunks().map { it.wordCount }
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, ComfortBooks.chunks())

        val book = f.ready()

        book.body shouldBe body
        book.chapters shouldContainExactly listOf(
            BookChapter(0, null, "", bodyStart = 0, bodyEnd = body.length, firstWord = 0, endWord = words.sum()),
        )
        book.words.totalWords shouldBe words.sum()
    }

    "con capítulos, cada uno lleva las palabras de los trozos que empiezan en él" {
        val f = Fixture()
        val chunks = ComfortBooks.chunks()
        val words = chunks.map { it.wordCount }
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, chunks + ComfortBooks.chapters())

        val book = f.ready()

        val half = words[0] + words[1]
        book.chapters shouldContainExactly listOf(
            BookChapter(0, "${ComfortBooks.TEXT}-c0", "Capítulo 1", 0, p[2], 0, half),
            BookChapter(1, "${ComfortBooks.TEXT}-c1", "Capítulo 2", p[2], body.length, half, words.sum()),
        )
        book.chunks shouldContainExactly chunks
    }

    "un capítulo donde no empieza ningún trozo se queda sin palabras: las de un trozo son de donde empieza" {
        val f = Fixture()
        // el trozo 0 cubre los dos primeros párrafos, aunque el segundo es otro capítulo: la regla de la ficha
        val chunks = ComfortBooks.chunks(starts = listOf(0, p[2], p[3]))
        val words = chunks.map { it.wordCount }
        val chapters = ComfortBooks.chapters(starts = listOf(0, p[1], p[2]))
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, chunks + chapters)

        val book = f.ready()

        book.chapters.map { it.firstWord to it.endWord } shouldContainExactly listOf(
            0 to words[0],
            words[0] to words[0],
            words[0] to words.sum(),
        )
    }

    "trae los estilos guardados del libro, y sin fichero se pinta en redonda y sin títulos" {
        val f = Fixture()
        f.store.put(TestRecords.text(ComfortBooks.TEXT), body, ComfortBooks.chunks())
        f.store.put(TestRecords.text("otro").copy(contentHash = "otro"), body, ComfortBooks.chunks(textId = "otro"))
        val styles = TextStyles(spans = listOf(StyleSpan(StyleKind.ITALIC, 4, 9)), headings = emptyList())
        f.assets.saveStyles(ComfortBooks.TEXT, styles)

        f.ready().styles shouldBe styles
        f.ready("otro").styles shouldBe TextStyles.EMPTY
    }

    // --- «Ir al primero sin leer» ---

    class Shelf {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val chunks = ComfortBooks.chunks()
        val first = FindFirstUnread(ObserveTextOverview(texts, sessions), sessions)

        init {
            texts.put(TestRecords.text(ComfortBooks.TEXT), ComfortBooks.BODY, chunks)
        }

        /** Una lectura cerrada del trozo [chunk]: completa si [read], y con un fragmento hasta [lastWord] si lo hay. */
        suspend fun reading(
            chunk: Int,
            read: Boolean,
            lastWord: Int? = null,
        ) {
            val id = "s$chunk"
            val session = TestRecords.session(id, ComfortBooks.TEXT, chunks[chunk].id, chunk * 1_000L, completed = read)
            sessions.create(session)
            lastWord?.let { word ->
                sessions.saveBlock(session, fragment(id, word), emptyList(), emptyList(), emptyList())
            }
        }

        private fun fragment(
            sessionId: String,
            lastWord: Int,
        ) = BlockRecord(
            id = "b-$sessionId", sessionId = sessionId, orderIndex = 0, kind = BlockKind.REAL_TEXT,
            mode = ReadingMode.COMFORT, startedAt = Instant.EPOCH, endedAt = Instant.EPOCH, nominalWpm = 0,
            achievedWpm = 0.0, wordsPresented = lastWord + 1, charsPresented = 0, syllablesPresented = 0,
            itemsPresented = 0, activeMillis = 0, nominalMillis = 0, backtrackCount = 0, timingErrorMeanNanos = 0,
            timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 0,
            comprehension = null, comprehensionCorrected = null, accuracy = null, startWordIndex = 0,
            endWordIndex = lastWord,
        )
    }

    "el primero sin leer desde el principio, en la palabra que sigue a la última leída de él, o en la 0" {
        val shelf = Shelf()
        withClue("sin leer nada, el primer trozo en su palabra 0") {
            shelf.first(ComfortBooks.TEXT) shouldBe (shelf.chunks[0].id to 0)
        }
        shelf.reading(0, read = true)
        shelf.reading(2, read = true)
        shelf.reading(1, read = false, lastWord = 3)

        shelf.first(ComfortBooks.TEXT) shouldBe (shelf.chunks[1].id to 4)
    }

    "no lo mueve que la última lectura sea de un trozo de más adelante: busca desde el principio" {
        val shelf = Shelf()
        shelf.reading(3, read = false, lastWord = 2)

        shelf.first(ComfortBooks.TEXT) shouldBe (shelf.chunks[0].id to 0)
    }

    "la palabra se acota al trozo: quien vio la última sin dejarlo leído sigue en ella" {
        val shelf = Shelf()
        val last = shelf.chunks[0].wordCount - 1
        shelf.reading(0, read = false, lastWord = last)

        shelf.first(ComfortBooks.TEXT) shouldBe (shelf.chunks[0].id to last)
    }

    "con todo leído, sin trozos o sin texto no hay a dónde ir" {
        val shelf = Shelf()
        shelf.chunks.indices.forEach { shelf.reading(it, read = true) }
        shelf.texts.put(TestRecords.text("sin-trozos").copy(contentHash = "sin-trozos"), "Hola.")

        shelf.first(ComfortBooks.TEXT).shouldBeNull()
        shelf.first("sin-trozos").shouldBeNull()
        shelf.first("no-existe").shouldBeNull()
    }
})
