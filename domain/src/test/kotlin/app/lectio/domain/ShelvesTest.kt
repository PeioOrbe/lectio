package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.domain.ShelfBooks.entry
import app.lectio.domain.ShelfBooks.overview
import app.lectio.domain.ShelfBooks.progress
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Los estantes, los autores y las series de la biblioteca (fase 11, G641, G646), y lo que la lista dice
 * del lugar de un libro con la regla de la ficha (G643).
 */
class ShelvesTest : StringSpec({

    val es = Locale.forLanguageTag("es-ES")

    "cada libro propio está en un estante y solo uno, las cuentas suman los propios y ningún curado entra (propiedad)" {
        checkAll(PropTestConfig(iterations = 200, seed = 20_261_017L), Arb.list(Arb.int(0..255), 0..30)) { codes ->
            // cada código decide un libro: trozos, leídos, lectura, fase 1 y si es curado
            val all = codes.mapIndexed { i, code ->
                val chunks = code % 4
                entry(
                    id = "t$i",
                    chunkCount = chunks,
                    chunksRead = (code / 4 % 4).coerceAtMost(chunks),
                    lastReadAtMillis = if (code / 16 % 2 == 1) 1_000L * i else null,
                    readWholeBeforeChunks = code / 32 % 2 == 1,
                    record = text("t$i", curated = code / 64 % 2 == 1),
                )
            }
            val own = Shelves.own(all)
            own.none { it.text.isCurated } shouldBe true
            own.size shouldBe all.count { !it.text.isCurated }
            val counts = Shelves.counts(own)
            counts.reading + counts.toRead + counts.read shouldBe own.size
            Shelf.entries.forEach { shelf -> counts.of(shelf) shouldBe own.count { it.shelf == shelf } }
        }
    }

    "terminado es «Leídos»; leído solo en páginas o entero antes de los trozos, «Leyendo»; sin nada, «Por leer»" {
        runTest {
            val sessions = FakeSessionRepository()
            val texts = FakeTextRepository(sessions)
            fun chunks(id: String) = (0..1).map { segment("${id}k$it", id, SegmentKind.CHUNK, it, it * 9, it * 9 + 9) }
            listOf("hecho", "paginas", "nuevo").forEach { texts.put(text(it), "x", chunks(it)) }
            texts.put(text("fase1"), "x")
            (0..1).forEach { sessions.create(session("h$it", "hecho", "hechok$it", 1_000L + it, completed = true)) }
            // una lectura en el lector cómodo que no dejó ningún trozo leído
            val comfort = session("c", "paginas", "paginask0", 2_000, completed = false)
                .copy(mode = ReadingMode.COMFORT)
            sessions.create(comfort)
            sessions.create(session("w", "fase1", segmentId = null, startedAtMillis = 3_000, completed = true))

            val shelves = ObserveLibrary(texts, sessions)().first().associate { it.text.id to it.shelf }

            shelves shouldBe mapOf(
                "hecho" to Shelf.READ,
                "paginas" to Shelf.READING,
                "fase1" to Shelf.READING,
                "nuevo" to Shelf.TO_READ,
            )
            withClue("leído entero antes de los trozos, aunque no constara cuándo") {
                entry("x", chunkCount = 0, readWholeBeforeChunks = true).shelf shouldBe Shelf.READING
            }
        }
    }

    "un autor es la cadena entera normalizada, con la grafía más frecuente; sin autor no sale" {
        val books = listOf(
            entry("a", record = text("a", author = "Pérez Galdós, Benito")),
            entry("b", record = text("b", author = "perez galdos,  benito")),
            entry("c", record = text("c", author = " Pérez Galdós, Benito ")),
            entry("d", record = text("d", author = "Alas, Leopoldo, Ana y Juan")),
            entry("e", record = text("e", author = null)),
            entry("f", record = text("f", author = "   ")),
        )

        val authors = Shelves.authors(books, es)

        authors.map { it.name } shouldContainExactly listOf("Alas, Leopoldo, Ana y Juan", "Pérez Galdós, Benito")
        authors.last().books.map { it.text.id } shouldContainExactly listOf("a", "b", "c")
        authors.last().key shouldBe Shelves.keyOf("perez galdos, benito")
        withClue("«A, B y C» es un autor, no tres") { authors.first().books.map { it.text.id } shouldBe listOf("d") }
    }

    "a igualdad de grafías, el nombre es el del libro más reciente" {
        val books = listOf(
            entry("viejo", record = text("viejo", author = "pérez galdós", importedAt = Instant.ofEpochMilli(1_000))),
            entry(
                "nuevo",
                lastReadAtMillis = 9_000,
                record = text("nuevo", author = "Pérez Galdós", importedAt = Instant.ofEpochMilli(500)),
            ),
        )
        Shelves.authors(books, es).single().name shouldBe "Pérez Galdós"
    }

    "los libros de una serie van por su número, los que no lo tienen al final, y luego por título" {
        fun book(
            id: String,
            title: String,
            index: Double?,
        ) = entry(id, record = text(id, title = title).copy(series = "Episodios nacionales", seriesIndex = index))
        val books = listOf(
            book("sin-b", "Zaragoza", null),
            book("dos", "La corte de Carlos IV", 2.0),
            book("sin-a", "Bailén", null),
            book("uno", "Trafalgar", 1.0),
            book("medio", "El 19 de marzo", 2.5),
            entry("suelto", record = text("suelto")),
        )

        val series = Shelves.series(books, es).single()

        series.name shouldBe "Episodios nacionales"
        series.books.map { it.text.id } shouldContainExactly listOf("uno", "dos", "medio", "sin-a", "sin-b")
    }

    "el capítulo de la lista es un ordinal entre los que tienen título: un prólogo sin título no corre la cuenta" {
        val book = overview(chapters = listOf("" to 1, "Capítulo I" to 2, "Capítulo II" to 1, "Capítulo III" to 1))

        progress(book.copy(suggestion = ReadingSuggestion(book.chunks[3], null))).chapterNumber() shouldBe
            ChapterNumber(number = 2, of = 3)
        progress(book.copy(suggestion = ReadingSuggestion(book.chunks[1], null))).chapterNumber() shouldBe
            ChapterNumber(number = 1, of = 3)
        withClue("con el marcador en el prólogo no hay número que decir") {
            progress(book.copy(suggestion = ReadingSuggestion(book.chunks[0], null))).chapterNumber().shouldBeNull()
        }
        withClue("sin capítulos con título, tampoco: la lista dice el porcentaje") {
            progress(overview(plainChunks = 3, marker = 1)).chapterNumber().shouldBeNull()
            progress(overview(chapters = listOf("" to 2), marker = 1)).chapterNumber().shouldBeNull()
        }
        withClue("terminado no hay marcador") { progress(book).chapterNumber().shouldBeNull() }
    }

    "con un trozo leído detrás del de seguir, el lugar es una posición y no lo leído; sin él, no" {
        overview(plainChunks = 4, read = setOf(0, 2), marker = 1).readPastSuggestion shouldBe true
        overview(plainChunks = 4, read = setOf(0, 1), marker = 2).readPastSuggestion shouldBe false
        overview(plainChunks = 4, read = setOf(0, 1, 2, 3)).readPastSuggestion shouldBe false
    }
})
