package app.lectio.feature.library

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.domain.BookPlace
import app.lectio.domain.BookProgress
import app.lectio.domain.CorpusEntry
import app.lectio.domain.CorpusState
import app.lectio.domain.LibraryEntry
import app.lectio.domain.ReadingPosition
import app.lectio.domain.ReadingReservation
import app.lectio.domain.Shelf
import app.lectio.domain.TextReading
import app.lectio.domain.WatchedDocument
import app.lectio.domain.WatchedScan
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.numericDouble
import io.kotest.property.checkAll
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Lo que decide la lista (§3.2–§3.4 del diseño de la capa E), sin Compose ni base: el estante que se ve, lo que dice
 * cada fila con la misma regla que la ficha (G643), los grupos, el corpus, el aviso de la carpeta y los vacíos por
 * pestaña. Y lo de antes que sigue: cuándo se leyó, los tramos de dificultad y los filtros del dominio.
 *
 * Los tramos de dificultad se comprueban contra `difficultyLabel` de `:core:ui`, no contra los números que escribió
 * este módulo: el invariante es que el filtro y la etiqueta partan el intervalo por el mismo sitio.
 */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que es donde va la semilla
class LibraryMappingTest : StringSpec({

    "sin ninguna lectura no se dice nada de cuándo se leyó" {
        lastReadOf(at = null, now = NOW, zone = MADRID) shouldBe null
    }

    "el mismo día es hoy, aunque el instante sea de ayer en UTC" {
        // 23:30 UTC del 19 son las 01:30 del 20 en Madrid: «hoy» es el día del usuario, no el del reloj.
        lastReadOf(Instant.parse("2026-09-19T23:30:00Z"), NOW, MADRID) shouldBe LastRead.Today
    }

    "lo reciente se cuenta en días, y más atrás del límite se da la fecha" {
        listOf(1, 3, 30).forEach { days ->
            withClue("hace $days días") { lastReadOf(daysAgo(days), NOW, MADRID) shouldBe LastRead.DaysAgo(days) }
        }
        lastReadOf(daysAgo(31), NOW, MADRID) shouldBe LastRead.OnDate(LocalDate.of(2026, 8, 20).toEpochDay())
    }

    "cada dificultad cae en un solo tramo, y es el que dice su etiqueta" {
        // La semilla va fija (.claude/rules/tests.md: nada de aleatoriedad sin semilla).
        checkAll(PropTestConfig(seed = SEED, iterations = 500), Arb.numericDouble(0.0, 1.0)) { score ->
            val bands = DifficultyBand.entries.filter { score in it.range(LibraryPresentation.DEFAULT) }
            withClue("$score") {
                bands.size shouldBe 1
                bands.single().label shouldBe difficultyLabel(score)
            }
        }
    }

    "los filtros de la pantalla son los del dominio, y una búsqueda de espacios no es un filtro" {
        val filters = LibraryFilters(
            query = "  memoria ",
            genres = setOf(TextGenre.ENSAYO),
            difficulty = DifficultyBand.HARD,
        )
        val filter = filters.toDomain()
        filter.query shouldBe "memoria"
        filter.genres shouldBe setOf(TextGenre.ENSAYO)
        filter.difficulty shouldBe LibraryPresentation.DEFAULT.hardFrom..1.0
        filter.unfinishedOnly shouldBe false
        LibraryFilters(query = "   ").active shouldBe false
        LibraryFilters(genres = setOf(TextGenre.NOTICIAS)).active shouldBe true
    }

    "en el móvil se ve «Leyendo» si hay alguno; sin ninguno, todos; buscando, todos" {
        val reading = entry("r1", lastReadAt = daysAgo(1))
        val toRead = entry("p1")
        val mobile = state(listOf(reading, toRead))
        mobile.shelf shouldBe Shelf.READING
        mobile.chips shouldContainExactly listOf(
            ShelfChip(Shelf.READING, count = 1, selected = true),
            ShelfChip(Shelf.TO_READ, count = 1, selected = false),
            ShelfChip(Shelf.READ, count = 0, selected = false),
        )
        mobile.books.map { it.id } shouldContainExactly listOf("r1")

        state(listOf(toRead)).shelf shouldBe null
        val searching = state(listOf(reading, toRead), applied = LibraryFilters(query = "aprend"))
        withClue("buscar dentro de «Leyendo» por defecto escondería lo que se busca (G642)") {
            searching.shelf shouldBe null
            searching.books.map { it.id } shouldContainExactly listOf("r1", "p1")
        }
    }

    "lo elegido manda, también buscando; y en la tableta, «Todos» y tres más sin cuenta" {
        val books = listOf(entry("r1", lastReadAt = daysAgo(1)), entry("p1"))
        val chosen = LibraryView(shelf = ShelfChoice.Chosen(Shelf.TO_READ))
        val searching = state(books, view = chosen, applied = LibraryFilters(query = "aprend"))
        searching.books.map { it.id } shouldBe listOf("p1")

        val tablet = state(books, view = LibraryView(wide = true))
        tablet.shelf shouldBe null
        tablet.chips.map { it.shelf } shouldContainExactly listOf(null, Shelf.READING, Shelf.TO_READ, Shelf.READ)
        tablet.chips.map { it.count }.toSet() shouldBe setOf(null)
        tablet.chips.single { it.selected }.shelf shouldBe null
    }

    "en la tableta, sin elección se ve el primero de lo que se ve, y lo elegido aguanta aunque se quite (G659)" {
        val books = listOf(entry("r1", lastReadAt = daysAgo(1)), entry("p1"))
        state(books).selectedId shouldBe null
        state(books, view = LibraryView(wide = true)).selectedId shouldBe "r1"

        val chosen = LibraryView(wide = true, selectedId = "p1")
        state(books, view = chosen).selectedId shouldBe "p1"
        withClue("tras «Quitar», el panel sigue con su aviso hasta «Volver a la biblioteca», y no salta al primero") {
            state(listOf(books.first()), view = chosen).selectedId shouldBe "p1"
        }
        withClue("«Autores» sin grupo abierto no elige nada: el panel dice «Elige un libro»") {
            state(books, view = LibraryView(wide = true, tab = LibraryTab.AUTHORS)).selectedId shouldBe null
        }
        val corpus = listOf(CorpusEntry(curated("c1"), CorpusState.UNREAD, first = null, reservation = null))
        val inCorpus = LibraryView(wide = true, tab = LibraryTab.CORPUS)
        state(books, corpus = corpus, view = inCorpus).selectedId shouldBe "c1"
    }

    "cada estante dice lo suyo: capítulo y barra leyendo, «Por leer», y el mes de la última lectura" {
        val reading = entry("r1", source = TextSource.EPUB, chunkCount = 3, chunksRead = 1, lastReadAt = daysAgo(1))
        val toRead = entry("p1")
        val read = entry("l1", chunkCount = 3, chunksRead = 3, lastReadAt = Instant.parse("2026-09-02T10:00:00Z"))
        val old = entry("l2", chunkCount = 3, chunksRead = 3, lastReadAt = Instant.parse("2025-11-02T10:00:00Z"))
        val all = state(
            listOf(reading, toRead, read, old),
            places = mapOf("r1" to progressAtChapter()),
            view = LibraryView(shelf = ShelfChoice.Chosen(null)),
        ).books.associateBy { it.id }

        all.getValue("r1").where shouldBe BookWhere.Chapter(number = 1, of = 2)
        all.getValue("r1").percent shouldBe PLACE_PERCENT
        all.getValue("r1").lastRead shouldBe LastRead.DaysAgo(1)
        all.getValue("p1").where shouldBe BookWhere.ToRead
        all.getValue("p1").percent shouldBe null
        all.getValue("p1").lastRead shouldBe null
        all.getValue("l1").where shouldBe BookWhere.Finished(LocalDate.of(2026, 9, 2).toEpochDay(), sameYear = true)
        all.getValue("l1").lastRead shouldBe null
        all.getValue("l2").where shouldBe BookWhere.Finished(LocalDate.of(2025, 11, 2).toEpochDay(), sameYear = false)
    }

    "con trozos leídos detrás del marcador, cuántos trozos y sin barra, aunque haya capítulos con título" {
        val reading = entry("r1", chunkCount = 3, chunksRead = 2, lastReadAt = daysAgo(1))
        val row = state(listOf(reading), places = mapOf("r1" to progressReadPast())).books.single()
        withClue("la ficha del mismo libro dice «2 de 3 trozos leídos»: la lista no puede decir «Cap. 1 de 2 · 4 %»") {
            row.where shouldBe BookWhere.Chunks(read = 2, of = 3)
            row.percent shouldBe null
        }
    }

    "un libro que se está leyendo sin su lugar dice «Leyendo» y ningún número sacado de otra cuenta" {
        val row = state(listOf(entry("r1", chunkCount = 12, chunksRead = 4, lastReadAt = daysAgo(2)))).books.single()
        row.where shouldBe BookWhere.Reading
        row.percent shouldBe null
    }

    "«Sin serie» solo en un EPUB, y la serie con su número cuando la hay" {
        val epub = entry("e1", source = TextSource.EPUB)
        val pdf = entry("d1", source = TextSource.PDF)
        val serial = entry("s1", source = TextSource.EPUB, series = "Episodios nacionales", seriesIndex = 1.0)
        val rows = state(listOf(epub, pdf, serial)).books.associateBy { it.id }
        rows.getValue("e1").noSeries shouldBe true
        rows.getValue("d1").noSeries shouldBe false
        rows.getValue("s1").noSeries shouldBe false
        rows.getValue("s1").series shouldBe SeriesLabel("Episodios nacionales", 1.0)
    }

    "un autor abierto con la clave de Library(author) enseña sus libros de todos los estantes" {
        val books = listOf(
            entry("g1", author = "Benito Pérez Galdós", chunkCount = 3, chunksRead = 3, lastReadAt = daysAgo(3)),
            entry("g2", author = "benito perez galdos"),
            entry("o1", author = "Emilia Pardo Bazán"),
        )
        val open = state(books, view = LibraryViewModel.initialView(author = "Benito Pérez Galdós", series = null))
        open.tab shouldBe LibraryTab.AUTHORS
        open.group?.name shouldBe "Benito Pérez Galdós"
        open.books.map { it.id } shouldContainExactly listOf("g1", "g2")
        open.authors.map { it.count } shouldContainExactly listOf(2, 1)

        withClue("un autor que ya no está vuelve a la lista de autores, sin un grupo vacío") {
            val gone = state(books, view = LibraryViewModel.initialView(author = "Leopoldo Alas", series = null))
            gone.group shouldBe null
            gone.empty shouldBe null
        }
    }

    "el corpus dice la comprensión de la primera lectura, y un reservado no ofrece medir" {
        val measured = CorpusEntry(curated("c1"), CorpusState.READ, reservation = null, first = firstReading(5, 6))
        val unmeasured = CorpusEntry(curated("c2"), CorpusState.READ, reservation = null, first = null)
        val reserved = CorpusEntry(curated("c3"), CorpusState.UNREAD, ReadingReservation.BASELINE, first = null)
        val started = CorpusEntry(curated("c4"), CorpusState.STARTED, reservation = null, first = null)

        val rows = state(emptyList(), corpus = listOf(measured, unmeasured, reserved, started))
            .corpus.associate { it.id to it.state }

        withClue("con seis ítems es una medida: porcentaje y no «5 de 6» (G647)") {
            rows["c1"] shouldBe CorpusRowState.Read(ReadingScore.Percent(83))
        }
        rows["c2"] shouldBe CorpusRowState.Read(ReadingScore.NotMeasured)
        rows["c3"] shouldBe CorpusRowState.Reserved(ReadingReservation.BASELINE)
        rows["c4"] shouldBe CorpusRowState.Started
    }

    "el aviso de la carpeta, en sus cuatro casos, y la hoja con los nuevos" {
        val a = WatchedDocument("a", "content://tree/a", "Trafalgar.epub")
        val b = WatchedDocument("b", "content://tree/b", "notas")
        val found = WatchedScan.Found("Libros", listOf(a, b), truncated = true)

        state(emptyList(), watched = found, seen = setOf("b")).watched shouldBe
            WatchedBanner.Fresh("Libros", count = 1, truncated = true)
        state(emptyList(), watched = found, seen = setOf("a", "b")).watched shouldBe WatchedBanner.Truncated("Libros")
        state(emptyList(), watched = WatchedScan.Lost).watched shouldBe WatchedBanner.Lost
        state(emptyList(), watched = found.copy(truncated = false), seen = setOf("a", "b")).watched shouldBe null
        state(emptyList(), watched = WatchedScan.NoFolder).watched shouldBe null

        val sheet = state(emptyList(), view = LibraryView(watchedOpen = true), watched = found).watchedSheet
        sheet shouldBe listOf(
            WatchedRow("a", "content://tree/a", "Trafalgar.epub", "EPUB"),
            WatchedRow("b", "content://tree/b", "notas", null),
        )
        state(emptyList(), watched = found).watchedSheet shouldBe null
    }

    "un vacío por pestaña, dentro de ella" {
        val none = state(emptyList())
        none.empty shouldBe LibraryEmpty.NO_BOOKS
        none.chips shouldBe emptyList()
        state(listOf(entry("p1")), view = LibraryView(shelf = ShelfChoice.Chosen(Shelf.READ))).empty shouldBe
            LibraryEmpty.EMPTY_SHELF
        state(listOf(entry("p1", author = null)), view = LibraryView(tab = LibraryTab.AUTHORS)).empty shouldBe
            LibraryEmpty.NO_AUTHORS
        withClue("una búsqueda en «Corpus» sin nada no se queda en blanco (G674)") {
            state(
                emptyList(),
                view = LibraryView(tab = LibraryTab.CORPUS),
                applied = LibraryFilters(query = "zz"),
            ).empty shouldBe LibraryEmpty.NO_MATCHES
        }
    }
})

/** El mapeo con lo que cada prueba cambia; lo demás, vacío. */
@Suppress("LongParameterList") // un parámetro por entrada del mapeo que alguna prueba cambia
private fun state(
    entries: List<LibraryEntry>,
    places: Map<String, BookProgress> = emptyMap(),
    corpus: List<CorpusEntry> = emptyList(),
    view: LibraryView = LibraryView(),
    applied: LibraryFilters = LibraryFilters(),
    watched: WatchedScan? = null,
    seen: Set<String> = emptySet(),
): LibraryUiState = LibraryMapping.state(
    LibraryInputs(
        chosen = applied,
        applied = applied,
        entries = entries,
        corpus = corpus,
        places = places,
        covers = emptyMap(),
        watched = watched,
        seen = seen,
        view = view,
    ),
    now = NOW,
    zone = MADRID,
    locale = Locale.forLanguageTag("es-ES"),
)

@Suppress("LongParameterList") // un parámetro por hecho del libro que alguna prueba cambia
private fun entry(
    id: String,
    author: String? = "Ana Beltrán",
    source: TextSource = TextSource.PDF,
    series: String? = null,
    seriesIndex: Double? = null,
    chunkCount: Int = 3,
    chunksRead: Int = 0,
    lastReadAt: Instant? = null,
): LibraryEntry = Fixtures.entry(
    text = Fixtures.text(id = id, author = author, source = source).copy(series = series, seriesIndex = seriesIndex),
    chunkCount = chunkCount,
    chunksRead = chunksRead,
    lastReadAt = lastReadAt,
)

private fun curated(id: String): TextRecord =
    Fixtures.text(id = id, source = TextSource.CURATED, isCurated = true, genre = TextGenre.DIVULGACION)

/** Un libro de tres trozos: el primero, antes de cualquier título; el marcador en el segundo, el del «Capítulo I». */
private fun progressAtChapter(): BookProgress {
    val first = Fixtures.chunk("k1", position = 0, read = true)
    val second = Fixtures.chunk("k2", position = 1)
    val third = Fixtures.chunk("k3", position = 2)
    val overview = Fixtures.overview(
        text = Fixtures.text(id = "r1"),
        chapters = listOf(
            Fixtures.chapter("c0", "", listOf(first)),
            Fixtures.chapter("c1", "Capítulo I", listOf(second)),
            Fixtures.chapter("c2", "Capítulo II", listOf(third)),
        ),
        chunksRead = 1,
        continueWith = second,
    )
    return BookProgress(overview, ReadingPosition(second, word = 0), place("Capítulo I"))
}

/** El mismo libro leído saltando: el segundo y el tercero leídos, y el marcador vuelve al primero (P1). */
private fun progressReadPast(): BookProgress {
    val first = Fixtures.chunk("k1", position = 0)
    val second = Fixtures.chunk("k2", position = 1, read = true)
    val third = Fixtures.chunk("k3", position = 2, read = true)
    val overview = Fixtures.overview(
        text = Fixtures.text(id = "r1"),
        chapters = listOf(
            Fixtures.chapter("c1", "Capítulo I", listOf(first, second)),
            Fixtures.chapter("c2", "Capítulo II", listOf(third)),
        ),
        chunksRead = 2,
        continueWith = first,
    )
    return BookProgress(overview, ReadingPosition(first, word = 0), place("Capítulo I", percent = 4))
}

private fun place(
    chapter: String,
    percent: Int = PLACE_PERCENT,
) = BookPlace(chapterLabel = chapter, page = null, pageCount = null, percent = percent, finished = false)

/** Una primera lectura terminada con [correct] de [of] ítems puntuados. */
private fun firstReading(
    correct: Int,
    of: Int,
) = TextReading(
    step = SessionStepRecord(
        sessionId = "s1",
        stepIndex = 0,
        kind = SessionStepRecord.kindFor(ReadingMode.RSVP),
        mode = ReadingMode.RSVP,
        textId = "c1",
        segmentId = "c1-k1",
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
        startedAt = NOW,
        completed = true,
        comprehension = correct.toDouble() / of,
    ),
    planKind = SessionPlanKind.READING,
    stepCount = 1,
    scoredItems = of,
    correctItems = correct,
)

private fun daysAgo(days: Int): Instant = NOW.minusSeconds(days * SECONDS_PER_DAY)

private val MADRID: ZoneId = ZoneId.of("Europe/Madrid")
private val NOW: Instant = Instant.parse("2026-09-20T09:00:00Z")
private const val SECONDS_PER_DAY = 86_400L
private const val SEED = 20_260_920L
private const val PLACE_PERCENT = 38
