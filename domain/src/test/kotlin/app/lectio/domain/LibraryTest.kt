package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockKind
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryTest : StringSpec({
    /**
     * Un libro de dos capítulos y seis trozos de 100 caracteres: c1 cubre 0–300 con k0–k2 y c2,
     * 300–600 con k3–k5.
     */
    fun book(
        texts: FakeTextRepository,
        id: String = "b",
    ) {
        val chapters = listOf(
            segment("${id}c1", id, SegmentKind.CHAPTER, 0, 0, 300, "Uno"),
            segment("${id}c2", id, SegmentKind.CHAPTER, 1, 300, 600, "Dos"),
        )
        val chunks = (0 until 6).map { i ->
            segment("${id}k$i", id, SegmentKind.CHUNK, i, i * 100, (i + 1) * 100, if (i < 3) "Uno" else "Dos")
        }
        // en desorden, como puede devolverlos una consulta sin ORDER BY
        texts.put(text(id, title = "Libro $id"), "x".repeat(600), (chunks + chapters).shuffled(kotlin.random.Random(1)))
    }

    fun repos(): Triple<FakeTextRepository, FakeSessionRepository, ObserveTextOverview> {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        return Triple(texts, sessions, ObserveTextOverview(texts, sessions))
    }

    // --- la ficha y seguir o repetir (docs/10 §70d) ---

    "la ficha agrupa los trozos por capítulo, por rango de caracteres, y cuenta los leídos" {
        val (texts, sessions, overview) = repos()
        book(texts)
        texts.notesByText["b"] = listOf("Nota 1", "Nota 2")
        sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
        val o = overview("b").first().shouldNotBeNull()
        o.chapters.map { it.chapter?.label } shouldContainExactly listOf("Uno", "Dos")
        o.chapters.map { c -> c.chunks.map { it.segment.id } } shouldContainExactly
            listOf(listOf("bk0", "bk1", "bk2"), listOf("bk3", "bk4", "bk5"))
        o.chapters.flatMap { it.chunks }.map { it.position } shouldContainExactly (0 until 6).toList()
        o.chapters.flatMap { it.chunks }.map { it.read } shouldContainExactly
            listOf(true, false, false, false, false, false)
        o.chunkCount shouldBe 6
        o.chunksRead shouldBe 1
        o.noteCount shouldBe 2
        o.lastSession?.id shouldBe "s1"
    }

    "sin sesiones, se propone empezar por el primer trozo y no hay nada que repetir" {
        val (texts, _, overview) = repos()
        book(texts)
        val s = overview("b").first().shouldNotBeNull().suggestion
        s.continueWith?.segment?.id shouldBe "bk0"
        s.repeat.shouldBeNull()
    }

    "tras una sesión a medias se sigue con ese mismo trozo, y se repite el último completo" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
        sessions.create(session("s2", "b", "bk1", 2_000, completed = true))
        sessions.create(session("s3", "b", "bk2", 3_000, completed = false))
        val s = overview("b").first().shouldNotBeNull().suggestion
        s.continueWith?.segment?.id shouldBe "bk2" // se recuerda dónde te quedaste
        s.repeat?.segment?.id shouldBe "bk1"
    }

    "tras una sesión completa se sigue con el siguiente, aunque sea de otro capítulo" {
        val (texts, sessions, overview) = repos()
        book(texts)
        (0..2).forEach { sessions.create(session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true)) }
        val s = overview("b").first().shouldNotBeNull().suggestion
        s.continueWith?.segment?.id shouldBe "bk3"
        s.repeat?.segment?.id shouldBe "bk2"
    }

    "tras repetir un trozo anterior, seguir no propone uno ya leído" {
        val (texts, sessions, overview) = repos()
        book(texts)
        (0..2).forEach { sessions.create(session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true)) }
        sessions.create(session("r", "b", "bk0", 9_000, completed = true)) // releer lo de ayer
        val s = overview("b").first().shouldNotBeNull().suggestion
        s.repeat?.segment?.id shouldBe "bk0"
        s.continueWith?.segment?.id shouldBe "bk3"
    }

    "si el último completo es el final y quedan trozos sin leer, se sigue por el primero de ellos" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
        sessions.create(session("s2", "b", "bk5", 2_000, completed = true))
        overview("b").first().shouldNotBeNull().suggestion.continueWith?.segment?.id shouldBe "bk1"
    }

    "un texto terminado no propone seguir, pero sí repetir" {
        val (texts, sessions, overview) = repos()
        book(texts)
        (0..5).forEach { sessions.create(session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true)) }
        sessions.create(session("x", "b", "bk2", 9_000, completed = false)) // una relectura a medias
        val o = overview("b").first().shouldNotBeNull()
        o.chunksRead shouldBe 6
        o.suggestion.continueWith.shouldBeNull()
        o.suggestion.repeat?.segment?.id shouldBe "bk5"
    }

    // --- leído = completado o continuación terminada (v11, fase 9) ---

    "una continuación que llegó al final deja su trozo leído: cuenta, se repite y seguir pasa al siguiente" {
        val (texts, sessions, overview) = repos()
        book(texts)
        // empezó a mitad de bk0, continuando la lectura de otro día, y lo vio hasta el final: no es completa
        sessions.create(session("c", "b", "bk0", 1_000, completed = false).copy(continuedToEnd = true))
        val o = overview("b").first().shouldNotBeNull()
        o.chunksRead shouldBe 1
        o.chapters.flatMap { it.chunks }.map { it.read } shouldContainExactly
            listOf(true, false, false, false, false, false)
        o.suggestion.repeat?.segment?.id shouldBe "bk0"
        o.suggestion.continueWith?.segment?.id shouldBe "bk1"
    }

    "el libro terminado a base de continuaciones está terminado, también en la biblioteca" {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val observe = ObserveLibrary(texts, sessions)
        book(texts, "a")
        (0..5).forEach {
            val read = session("s$it", "a", "ak$it", 1_000L * (it + 1), completed = it % 2 == 0)
            sessions.create(read.copy(continuedToEnd = it % 2 == 1))
        }
        with(observe().first().single { it.text.id == "a" }) {
            chunksRead shouldBe 6
            finished.shouldBeTrue()
        }
        val o = ObserveTextOverview(texts, sessions)("a").first().shouldNotBeNull()
        o.chunksRead shouldBe 6
        o.suggestion.continueWith.shouldBeNull()
        o.suggestion.repeat?.segment?.id shouldBe "ak5"
    }

    // --- la relectura a medias no mueve el marcador (fase 9, docs/05 §5.3) ---

    "releer a medias un trozo ya leído, como última lectura, no es seguir: se sigue tras el último leído" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
        sessions.create(session("s2", "b", "bk3", 2_000, completed = true)) // un salto desde la ficha
        sessions.create(session("r", "b", "bk0", 3_000, completed = false)) // releer bk0, a medias
        val s = overview("b").first().shouldNotBeNull().suggestion
        withClue("antes de la fase 9 salía bk0, que ya estaba leído") {
            s.continueWith?.segment?.id shouldBe "bk4"
        }
        s.repeat?.segment?.id shouldBe "bk3"
    }

    "releer a medias un trozo que una continuación dejó leído tampoco mueve el marcador" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("c", "b", "bk1", 1_000, completed = false).copy(continuedToEnd = true))
        sessions.create(session("r", "b", "bk1", 2_000, completed = false))
        overview("b").first().shouldNotBeNull().suggestion.continueWith?.segment?.id shouldBe "bk2"
    }

    "una lectura a medias de un trozo que sigue sin leer sí es seguir, aunque haya leídos detrás" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s1", "b", "bk4", 1_000, completed = true))
        sessions.create(session("m", "b", "bk1", 2_000, completed = false))
        overview("b").first().shouldNotBeNull().suggestion.continueWith?.segment?.id shouldBe "bk1"
    }

    // --- el siguiente al leer de corrido (fase 9) ---

    "nextToReadAfter se salta los leídos, no vuelve al principio y no conoce lo que no es un trozo" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s0", "b", "bk0", 1_000, completed = true))
        sessions.create(session("s2", "b", "bk2", 2_000, completed = true))
        sessions.create(session("s3", "b", "bk3", 3_000, completed = false).copy(continuedToEnd = true))
        val o = overview("b").first().shouldNotBeNull()
        o.nextToReadAfter("bk0")?.segment?.id shouldBe "bk1"
        withClue("bk2 y bk3 están leídos, uno de ellos por una continuación") {
            o.nextToReadAfter("bk1")?.segment?.id shouldBe "bk4"
        }
        o.nextToReadAfter("bk4")?.segment?.id shouldBe "bk5"
        withClue("tras el último no hay siguiente, aunque bk1 siga sin leer antes: es el final del libro") {
            o.nextToReadAfter("bk5").shouldBeNull()
        }
        o.nextToReadAfter("bc1").shouldBeNull() // un capítulo no es un trozo
        o.nextToReadAfter("nada").shouldBeNull()

        sessions.create(session("s5", "b", "bk5", 4_000, completed = true))
        sessions.create(session("s4", "b", "bk4", 5_000, completed = true))
        withClue("con todo lo de detrás leído, fin del libro aunque quede bk1") {
            overview("b").first().shouldNotBeNull().nextToReadAfter("bk3").shouldBeNull()
        }
    }

    "una sesión de la fase 1, sin trozo, no dice dónde seguir" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
        sessions.create(session("old", "b", null, 2_000, completed = false))
        val s = overview("b").first().shouldNotBeNull().suggestion
        s.continueWith?.segment?.id shouldBe "bk1"
        s.repeat?.segment?.id shouldBe "bk0"
    }

    "un texto sin trozos (de la fase 1) sale sin capítulos y sin propuesta; uno que no existe, null" {
        val (texts, sessions, overview) = repos()
        texts.put(text("p"), "Un texto viejo.")
        sessions.create(session("s1", "p", null, 1_000, completed = true))
        val o = overview("p").first().shouldNotBeNull()
        o.chapters.shouldBeEmpty()
        o.chunkCount shouldBe 0
        o.suggestion shouldBe ReadingSuggestion(null, null)
        o.lastSession?.id shouldBe "s1"
        overview("nada").first().shouldBeNull()
    }

    "un texto leído entero antes de los trozos lo dice, aunque ahora esté troceado y sin ninguno leído" {
        val (texts, sessions, overview) = repos()
        book(texts)
        sessions.create(session("vieja", "b", null, 1_000, completed = true))
        val o = overview("b").first().shouldNotBeNull()
        o.readWholeBeforeChunks.shouldBeTrue() // la verdad, en lugar de «0 de 6 trozos, sin terminar»
        o.chunksRead shouldBe 0 // y no se inventa ningún trozo leído
        // una sesión sin terminar, o con trozo, no lo dice
        val (t2, s2, o2) = repos()
        book(t2, "c")
        s2.create(session("aMedias", "c", null, 1_000, completed = false))
        s2.create(session("conTrozo", "c", "ck0", 2_000, completed = true))
        o2("c").first().shouldNotBeNull().readWholeBeforeChunks.shouldBeFalse()
    }

    "la ficha cuenta las notas y las entradas de bibliografía apartadas al importar" {
        val (texts, _, overview) = repos()
        texts.put(
            text("a"),
            "Un texto con notas.",
            notes = listOf("1 Una nota."),
            bibliography = listOf("García, J. (1998). La memoria. Madrid: Cátedra.", "Pérez, A. (2004). Leer. Ariel."),
        )
        val o = overview("a").first().shouldNotBeNull()
        o.noteCount shouldBe 1
        o.bibliographyCount shouldBe 2
    }

    "sin títulos, un solo grupo sin capítulo" {
        val (texts, _, overview) = repos()
        val chunks = (0 until 3).map { segment("k$it", "t", SegmentKind.CHUNK, it, it * 10, (it + 1) * 10) }
        texts.put(text("t"), "x".repeat(30), chunks)
        val o = overview("t").first().shouldNotBeNull()
        o.chapters.single().chapter.shouldBeNull()
        o.chapters.single().chunks.map { it.segment.id } shouldContainExactly listOf("k0", "k1", "k2")
    }

    "la ficha está al día: una sesión nueva cambia el progreso, y las notas se leen una vez" {
        runTest {
            val (texts, sessions, overview) = repos()
            book(texts)
            val seen = mutableListOf<TextOverview?>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { overview("b").toList(seen) }
            sessions.create(session("s1", "b", "bk0", 1_000, completed = true))
            texts.setGenre("b", TextGenre.ENSAYO)
            testScheduler.advanceUntilIdle()
            job.cancel()
            seen.first().shouldNotBeNull().chunksRead shouldBe 0
            seen.last().shouldNotBeNull().let {
                it.chunksRead shouldBe 1
                it.suggestion.continueWith?.segment?.id shouldBe "bk1"
                it.text.genre shouldBe TextGenre.ENSAYO
            }
            texts.notesCalls shouldBe 1
        }
    }

    // --- la biblioteca (docs/05 §6) ---

    fun library(): Triple<FakeTextRepository, FakeSessionRepository, ObserveLibrary> {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        return Triple(texts, sessions, ObserveLibrary(texts, sessions))
    }

    "cada texto con sus trozos, los leídos y su última lectura; el último leído o importado primero" {
        val (texts, sessions, observe) = library()
        book(texts, "a") // importado en EPOCH, leído a los 5 s
        texts.put(text("n", importedAt = Instant.ofEpochMilli(3_000))) // importado a los 3 s, sin leer
        texts.put(text("v", importedAt = Instant.ofEpochMilli(1_000))) // el más viejo, sin leer
        sessions.create(session("s1", "a", "ak0", 4_000, completed = true))
        sessions.create(session("s2", "a", "ak1", 5_000, completed = false))
        val entries = observe().first()
        entries.map { it.text.id } shouldContainExactly listOf("a", "n", "v")
        with(entries.first()) {
            chunkCount shouldBe 6
            chunksRead shouldBe 1
            lastReadAt shouldBe Instant.ofEpochMilli(5_000)
            finished shouldBe false
        }
        entries[1].lastReadAt.shouldBeNull()
        entries[1].chunkCount shouldBe 0
    }

    "la búsqueda mira título y autor, sin mayúsculas ni tildes y con las palabras en cualquier orden" {
        val (texts, _, observe) = library()
        texts.put(text("c", title = "Cien años de soledad", author = "Gabriel García Márquez"))
        texts.put(text("h", title = "Historia de España", author = null))
        texts.put(text("o", title = "Otro libro", author = "Nadie"))
        val rows = listOf(
            "" to listOf("c", "h", "o"),
            "garcia" to listOf("c"),
            "GARCÍA" to listOf("c"),
            "márquez cien" to listOf("c"),
            "espana" to listOf("h"),
            "ESPAÑA" to listOf("h"),
            "  de  " to listOf("c", "h"),
            "soledad nadie" to emptyList(),
        )
        for ((query, expected) in rows) {
            observe(LibraryFilter(query = query)).first().map { it.text.id }.sorted() shouldBe expected
        }
    }

    "filtros por género, dificultad y sin terminar" {
        val (texts, sessions, observe) = library()
        book(texts, "a") // terminado abajo
        texts.put(text("e", genre = TextGenre.ENSAYO, difficulty = 0.8))
        texts.put(text("d", genre = TextGenre.DIVULGACION, difficulty = 0.2))
        (0..5).forEach { sessions.create(session("s$it", "a", "ak$it", 1_000L * (it + 1), completed = true)) }
        suspend fun ids(filter: LibraryFilter) = observe(filter).first().map { it.text.id }.sorted()

        ids(LibraryFilter(genres = setOf(TextGenre.ENSAYO))) shouldBe listOf("e")
        ids(LibraryFilter(genres = setOf(TextGenre.ENSAYO, TextGenre.DIVULGACION))) shouldBe listOf("a", "d", "e")
        ids(LibraryFilter(difficulty = 0.0..0.3)) shouldBe listOf("d")
        ids(LibraryFilter(difficulty = 0.4..1.0)) shouldBe listOf("a", "e")
        // un texto sin trozos no está terminado: sigue en «sin terminar»
        ids(LibraryFilter(unfinishedOnly = true)) shouldBe listOf("d", "e")
        observe().first().single { it.text.id == "a" }.finished.shouldBeTrue()
    }

    "el leído entero antes de los trozos lo dice en la biblioteca, y «sin terminar» no lo esconde" {
        val (texts, sessions, observe) = library()
        book(texts, "a")
        sessions.create(session("vieja", "a", null, 1_000, completed = true))
        with(observe().first().single { it.text.id == "a" }) {
            readWholeBeforeChunks.shouldBeTrue()
            chunksRead shouldBe 0
            // no cuenta como terminado: ningún trozo está leído y releerlo por trozos sigue pendiente
            finished.shouldBeFalse()
        }
        observe(LibraryFilter(unfinishedOnly = true)).first().map { it.text.id } shouldBe listOf("a")
    }

    "los textos quitados no están en la biblioteca" {
        val (texts, _, observe) = library()
        texts.put(text("q", removedAt = Instant.ofEpochMilli(1)))
        texts.put(text("k"))
        observe().first().map { it.text.id } shouldContainExactly listOf("k")
    }

    // --- quitar un texto (docs/03 §2.1) ---

    val clock = fixedClock(50_000)

    "con sesiones se quita de la biblioteca y la fila se queda; sin ellas se borra entero" {
        val (texts, sessions, _) = library()
        val remove = RemoveText(texts, sessions, clock)
        book(texts, "a")
        sessions.create(session("s1", "a", "ak0", 1_000, completed = false))
        texts.put(text("n"), "contenido")

        remove("a") shouldBe Removal.REMOVED
        texts.stored("a").shouldNotBeNull().removedAt shouldBe Instant.ofEpochMilli(50_000)
        texts.get("a").shouldNotBeNull() // una sesión antigua tiene que poder decir qué leyó
        texts.observeAll().first().map { it.id } shouldContainExactly listOf("n")

        remove("n") shouldBe Removal.DELETED
        texts.get("n").shouldBeNull()
        texts.contents.containsKey("n") shouldBe false
    }

    // Un plan se escribe entero al crear la sesión (docs/07 §7.1): un texto que solo nombra un
    // paso que no llegó a empezar se quita mientras la sesión puede retomarse, y se borra cuando se cerró.
    "un texto que solo está en un paso sin empezar de una sesión cerrada se borra, como en Room" {
        val (texts, sessions, _) = library()
        book(texts, "a")
        val config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
        val full = session("f", "a", null, 1_000, completed = false, open = true)
            .copy(textId = null, planKind = SessionPlanKind.FULL)
        sessions.createWithSteps(
            full,
            listOf(
                SessionStepRecord("f", 0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, config = config),
                SessionStepRecord(
                    sessionId = "f",
                    stepIndex = 1,
                    kind = BlockKind.RSVP,
                    mode = ReadingMode.RSVP,
                    textId = "a",
                    segmentId = "ak0",
                    config = config,
                ),
            ),
        )
        sessions.hasSessions("a").shouldBeTrue()
        sessions.anyReadSegment(setOf("ak0")).shouldBeTrue()

        sessions.update(full.copy(endedAt = Instant.ofEpochMilli(2_000)))
        sessions.hasSessions("a").shouldBeFalse()
        sessions.anyReadSegment(setOf("ak0")).shouldBeFalse()
        RemoveText(texts, sessions, clock)("a") shouldBe Removal.DELETED
    }

    "un curado no se quita; uno que ya no existe cuenta como borrado; quitarlo dos veces no cambia la fecha" {
        val (texts, sessions, _) = library()
        texts.put(text("c", curated = true))
        texts.put(text("a"))
        sessions.create(session("s1", "a", null, 1_000, completed = true))
        RemoveText(texts, sessions, clock)("c") shouldBe Removal.NOT_ALLOWED
        texts.stored("c").shouldNotBeNull().removedAt.shouldBeNull()
        RemoveText(texts, sessions, clock)("nada") shouldBe Removal.DELETED

        RemoveText(texts, sessions, clock)("a") shouldBe Removal.REMOVED
        RemoveText(texts, sessions, fixedClock(99_000))("a") shouldBe Removal.REMOVED
        texts.stored("a").shouldNotBeNull().removedAt shouldBe Instant.ofEpochMilli(50_000)
    }

    "si el repositorio no deja borrarlo, se quita" {
        val sessions = FakeSessionRepository()
        val texts = object : TextRepository by FakeTextRepository(sessions) {
            override suspend fun delete(id: String): Boolean = false
        }
        texts.save(text("a"), "contenido")
        RemoveText(texts, sessions, clock)("a") shouldBe Removal.REMOVED
        texts.get("a").shouldNotBeNull().removedAt shouldBe Instant.ofEpochMilli(50_000)
    }

    // --- trocear los textos de la fase 1 ---

    val paragraph = List(10) { "Uno dos tres cuatro cinco." }.joinToString(" ") // 50 palabras
    val phase1 = List(12) { paragraph }.joinToString("\n") // 600 palabras
    val sized = FakeSettingsRepository(UserPreferences(chunkMinWords = 100, chunkMaxWords = 200))

    "un texto sin trozos se trocea con el tamaño de los ajustes, y la segunda vez no hace nada" {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        texts.put(text("p"), phase1)
        sessions.create(session("old", "p", null, 1_000, completed = true)) // de la fase 1: sin trozo
        val ensure = EnsureSegments(texts, sized, SpanishProfile(), CountingIds("g"))

        val chunks = ensure("p")
        (chunks.size > 1).shouldBeTrue()
        chunks.forAll {
            (it.wordCount in 100..200).shouldBeTrue()
            it.label shouldBe ""
            it.textId shouldBe "p"
        }
        chunks.map { it.orderIndex } shouldContainExactly chunks.indices.toList()
        chunks.first().charStart shouldBe 0
        chunks.last().charEnd shouldBe phase1.length
        texts.segments("p", SegmentKind.CHAPTER).shouldBeEmpty()
        texts.replaceCalls shouldBe 1

        ensure("p") shouldBe chunks
        texts.replaceCalls shouldBe 1
    }

    "un texto que ya tiene trozos se deja como está" {
        val texts = FakeTextRepository()
        book(texts)
        val before = texts.segments("b", SegmentKind.CHUNK)
        EnsureSegments(texts, sized, SpanishProfile(), CountingIds("g"))("b") shouldBe before
        texts.replaceCalls shouldBe 0
    }

    // --- género y poda ---

    "corregir el género a mano lo deja como del usuario (docs/05 §6)" {
        val texts = FakeTextRepository()
        texts.put(text("a").copy(genreAssignedBy = AssignedBy.HEURISTIC))
        ChangeGenre(texts)("a", TextGenre.LITERATURA)
        texts.get("a").shouldNotBeNull().let {
            it.genre shouldBe TextGenre.LITERATURA
            it.genreAssignedBy shouldBe AssignedBy.USER
        }
    }

    "la poda borra las muestras de hace más de 183 días (docs/10 §29b)" {
        val sessions = object : SessionRepository by FakeSessionRepository() {
            var before: Instant? = null

            override suspend fun pruneSamplesRecordedBefore(before: Instant): Int {
                this.before = before
                return 3
            }
        }
        val now = Instant.parse("2027-03-21T10:00:00Z")
        PruneTimingSamples(sessions, java.time.Clock.fixed(now, java.time.ZoneOffset.UTC))() shouldBe 3
        sessions.before shouldBe now.minus(Duration.ofDays(183))
    }
})
