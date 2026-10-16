package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import app.lectio.engine.ingest.PageMap
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * El marcador y el lugar en el libro (fase 9): de qué palabra sigue «Seguir leyendo» y qué capítulo,
 * página y porcentaje es eso, igual en el lector que en la ficha y el inicio.
 */
class BookProgressTest : StringSpec({

    /** Las palabras de los cuatro trozos del libro de prueba: 600 en total. */
    val sizes = listOf(50, 120, 130, 300)

    /**
     * Un libro con un preámbulo sin título y dos capítulos: `<id>c0` (0–100) con `<id>k0`, «La memoria»
     * (`<id>c1`, 100–300) con `<id>k1` y `<id>k2`, y «La atención» (`<id>c2`, 300–600) con `<id>k3`.
     */
    fun chapters(id: String = "b"): List<TextSegmentRecord> = listOf(
        segment("${id}c0", id, SegmentKind.CHAPTER, 0, 0, 100, ""),
        segment("${id}c1", id, SegmentKind.CHAPTER, 1, 100, 300, "La memoria"),
        segment("${id}c2", id, SegmentKind.CHAPTER, 2, 300, 600, "La atención"),
    )

    fun chunks(id: String = "b"): List<TextSegmentRecord> {
        val bounds = listOf(0, 100, 200, 300, 600)
        val labels = listOf("", "La memoria", "La memoria", "La atención")
        return sizes.indices.map { i ->
            segment("${id}k$i", id, SegmentKind.CHUNK, i, bounds[i], bounds[i + 1], labels[i])
                .copy(wordCount = sizes[i])
        }
    }

    /** Un PDF de cuatro páginas del original, que empiezan en las palabras 0, 150, 320 y 480. */
    val pdfMap = PageMap(intArrayOf(0, 1, 2, 3), intArrayOf(0, 150, 320, 480))

    fun pdf(id: String = "b"): TextRecord =
        text(id).copy(source = TextSource.PDF, pageMap = pdfMap.encode(), sourcePageCount = 4)

    fun contextOf(
        record: TextRecord,
        index: Int,
    ): BookContext = BookContext.of(record, chunks(), chapters(), chunks()[index])

    /** El libro guardado en los repositorios de mentira, con los segmentos en desorden. */
    fun stored(record: TextRecord = text("b")): Pair<FakeTextRepository, FakeSessionRepository> {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        texts.put(record, "x".repeat(600), (chunks(record.id) + chapters(record.id)).shuffled(Random(1)))
        return texts to sessions
    }

    /** Un fragmento de la sesión [sessionId] que se cerró en [endedAtMillis] con su última palabra en [endWord]. */
    @Suppress("LongParameterList") // lo que mira el marcador de «Seguir leyendo», cada uno con su nombre
    fun fragment(
        id: String,
        sessionId: String,
        orderIndex: Int,
        endedAtMillis: Long,
        endWord: Int,
        stepIndex: Int = 0,
    ) = BlockRecord(
        id = id, sessionId = sessionId, orderIndex = orderIndex, kind = BlockKind.RSVP, mode = ReadingMode.RSVP,
        startedAt = Instant.ofEpochMilli(endedAtMillis - 500), endedAt = Instant.ofEpochMilli(endedAtMillis),
        nominalWpm = 300, achievedWpm = 290.0, wordsPresented = 10, charsPresented = 50, syllablesPresented = 20,
        itemsPresented = 10, activeMillis = 500, nominalMillis = 500, backtrackCount = 0, timingErrorMeanNanos = 0,
        timingJitterP95Nanos = 0, timingValid = true, timingErrorSignedNanos = 0, timingEventCount = 9,
        comprehension = null, comprehensionCorrected = null, accuracy = null,
        startWordIndex = if (endWord < 0) endWord else 0, endWordIndex = endWord, stepIndex = stepIndex,
    )

    /** Un fragmento de una sesión de un texto, sin segmentos, muestras ni eventos. */
    suspend fun FakeSessionRepository.save(
        session: SessionRecord,
        block: BlockRecord,
    ) = saveBlock(session, block, emptyList(), emptyList(), emptyList())

    // --- el contexto de un trozo ---

    "cada trozo sabe las palabras de antes, su capítulo y si es el primero de él, con los segmentos en desorden" {
        val all = chunks()
        val contexts = all.map { BookContext.of(text("b"), all.shuffled(Random(3)), chapters().reversed(), it) }
        contexts.map { it.wordsBefore } shouldContainExactly listOf(0, 50, 170, 300)
        contexts.map { it.chunkWords } shouldContainExactly sizes
        contexts.forAll { it.totalWords shouldBe 600 }
        contexts.map { it.chapterId } shouldContainExactly listOf("bc0", "bc1", "bc1", "bc2")
        withClue("la etiqueta es la del título, no un ordinal; el preámbulo es un capítulo sin título") {
            contexts.map { it.chapterLabel } shouldContainExactly listOf("", "La memoria", "La memoria", "La atención")
        }
        contexts.map { it.firstChunkOfChapter } shouldContainExactly listOf(true, true, false, true)
    }

    "un texto sin títulos no nombra capítulo, y solo su primer trozo abre uno" {
        val plain = (0 until 3).map { segment("k$it", "t", SegmentKind.CHUNK, it, it * 10, (it + 1) * 10) }
        val contexts = plain.map { BookContext.of(text("t"), plain, emptyList(), it) }
        contexts.forAll {
            it.chapterId.shouldBeNull()
            it.chapterLabel shouldBe ""
            it.placeAt(0).chapterLabel shouldBe ""
        }
        contexts.map { it.firstChunkOfChapter } shouldContainExactly listOf(true, false, false)
    }

    // --- el porcentaje ---

    "el primer trozo empieza en el 0 % y el final del último es el 100 %, terminado" {
        contextOf(text("b"), 0).placeAt(0) shouldBe
            BookPlace("", page = null, pageCount = null, percent = 0, finished = false)
        val last = contextOf(text("b"), 3)
        last.placeAt(300) shouldBe
            BookPlace("La atención", page = null, pageCount = null, percent = 100, finished = true)
        withClue("a una palabra del final todavía no: 599 de 600 es el 99 %, redondeado hacia abajo") {
            last.placeAt(299).percent shouldBe 99
            last.placeAt(299).finished shouldBe false
        }
        withClue("la palabra se acota a su trozo") {
            last.placeAt(10_000) shouldBe last.placeAt(300)
            contextOf(text("b"), 0).placeAt(-5) shouldBe contextOf(text("b"), 0).placeAt(0)
        }
    }

    "el porcentaje no decrece palabra a palabra, es el suelo de 100·global/total y es 100 solo al final (propiedad)" {
        checkAll(PropTestConfig(iterations = 200, seed = 20_260_930L), Arb.list(Arb.int(1..300), 1..25)) { words ->
            val all = words.mapIndexed { i, n ->
                segment("k$i", "t", SegmentKind.CHUNK, i, i * 10, (i + 1) * 10).copy(wordCount = n)
            }
            val total = words.sum()
            val percents = all.flatMap { chunk ->
                val context = BookContext.of(text("t"), all, emptyList(), chunk)
                (0 until chunk.wordCount).map { context.placeAt(it).percent }
            }
            percents shouldBe percents.sorted()
            percents shouldBe List(total) { g -> (100L * g / total).toInt() }
            val end = BookContext.of(text("t"), all, emptyList(), all.last()).placeAt(words.last())
            end.percent shouldBe 100
            end.finished shouldBe true
        }
    }

    // --- las páginas ---

    "con mapa, la página es la del mapa en la palabra global más 1, de las páginas del documento" {
        (0 until 4).forEach { i ->
            val context = contextOf(pdf(), i)
            context.pageCount shouldBe 4
            (0..context.chunkWords).forEach { w ->
                val place = context.placeAt(w)
                place.page shouldBe pdfMap.pageAt(context.wordsBefore + w)!! + 1
                place.pageCount shouldBe 4
            }
        }
        withClue("k1 empieza en la palabra 50: su palabra 99 es la 149, página 1; la 100 es la 150, página 2") {
            contextOf(pdf(), 1).placeAt(99).page shouldBe 1
            contextOf(pdf(), 1).placeAt(100).page shouldBe 2
        }
        contextOf(pdf(), 3).placeAt(300) shouldBe
            BookPlace("La atención", page = 4, pageCount = 4, percent = 100, finished = true)
    }

    "la página es la del PDF original: con un rango, conserva su índice y su total" {
        val range = text("b").copy(
            source = TextSource.PDF,
            pageMap = PageMap(intArrayOf(12, 13, 14), intArrayOf(0, 200, 400)).encode(),
            sourcePageCount = 300,
        )
        contextOf(range, 0).placeAt(0).let {
            it.page shouldBe 13
            it.pageCount shouldBe 300
        }
        contextOf(range, 3).placeAt(150).page shouldBe 15 // la palabra 450
    }

    "sin mapa, con UNKNOWN, con un mapa vacío o sin total de páginas, ni página ni total" {
        val cases = listOf(
            "pegado, sin páginas" to text("b"),
            "PDF anterior a la v11" to
                text("b").copy(source = TextSource.PDF, pageMap = ImportProvenance.UNKNOWN, sourcePageCount = 40),
            "PDF sin ninguna página localizada" to
                text("b").copy(source = TextSource.PDF, pageMap = PageMap.EMPTY.encode(), sourcePageCount = 40),
            "mapa sin total de páginas" to
                text("b").copy(source = TextSource.PDF, pageMap = pdfMap.encode(), sourcePageCount = null),
            "un formato que no se entiende" to
                text("b").copy(source = TextSource.PDF, pageMap = "pm1:a,b", sourcePageCount = 40),
        )
        for ((why, record) in cases) {
            withClue(why) {
                (0 until 4).forEach { i ->
                    val context = contextOf(record, i)
                    context.pageCount.shouldBeNull()
                    context.placeAt(10).page.shouldBeNull()
                    context.placeAt(10).pageCount.shouldBeNull()
                }
            }
        }
    }

    "antes de la primera página localizada, o fuera del total del documento, no se dice página" {
        val late = text("b").copy(source = TextSource.PDF, pageMap = "pm1:1,100", sourcePageCount = 40)
        contextOf(late, 0).placeAt(10).let {
            it.page.shouldBeNull()
            it.pageCount.shouldBeNull() // nunca una página sin total ni un total sin página
        }
        contextOf(late, 1).placeAt(60).page shouldBe 2 // la palabra 110
        val beyond = text("b").copy(source = TextSource.PDF, pageMap = "pm1:0,0;5,300", sourcePageCount = 3)
        contextOf(beyond, 0).placeAt(0).page shouldBe 1
        withClue("«página 6 de 3» sería falso: mejor no decir página") {
            contextOf(beyond, 3).placeAt(0).page.shouldBeNull()
            contextOf(beyond, 3).placeAt(0).pageCount.shouldBeNull()
        }
    }

    // --- el marcador ---

    "el marcador es la palabra siguiente a la última leída, acotada al trozo; sin fragmentos, la 0" {
        runTest {
            val (texts, sessions) = stored()
            (0..2).forEach { sessions.create(session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true)) }
            val overview = ObserveTextOverview(texts, sessions)("b").first().shouldNotBeNull()
            val next = overview.suggestion.continueWith.shouldNotBeNull()
            next.segment.id shouldBe "bk3"

            BookProgresses.of(overview, lastWord = 199).position shouldBe ReadingPosition(next, 200)
            withClue("la última palabra no se pasa: quien la vio sin dejar el trozo leído sigue en ella") {
                BookProgresses.of(overview, lastWord = 299).position?.word shouldBe 299
                BookProgresses.of(overview, lastWord = 5_000).position?.word shouldBe 299
            }
            BookProgresses.of(overview, lastWord = null).position?.word shouldBe 0
            withClue("el lugar es el de esa palabra: 300 + 200 de 600") {
                BookProgresses.of(overview, lastWord = 199).place shouldBe
                    BookPlace("La atención", page = null, pageCount = null, percent = 83, finished = false)
            }
        }
    }

    "con el libro terminado no hay marcador, y el lugar es «terminado» al 100 %" {
        runTest {
            val (texts, sessions) = stored(pdf())
            (0..3).forEach { sessions.create(session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true)) }
            val done = BookProgresses.of(ObserveTextOverview(texts, sessions)("b").first().shouldNotBeNull(), 17)
            done.position.shouldBeNull()
            done.place shouldBe BookPlace("La atención", page = 4, pageCount = 4, percent = 100, finished = true)
        }
    }

    "un texto sin trozos no tiene marcador ni lugar" {
        runTest {
            val sessions = FakeSessionRepository()
            val texts = FakeTextRepository(sessions)
            texts.put(text("p"), "Un texto de la fase 1.")
            val progress = BookProgresses.of(ObserveTextOverview(texts, sessions)("p").first().shouldNotBeNull(), null)
            progress.position.shouldBeNull()
            progress.place.shouldBeNull()
        }
    }

    // --- el lector y la ficha dicen lo mismo ---

    "el lector sitúa cada palabra del trozo que toca leer igual que la ficha" {
        runTest {
            val (texts, sessions) = stored(pdf())
            sessions.create(session("s0", "b", "bk0", 1_000, completed = true))
            val overview = ObserveTextOverview(texts, sessions)("b").first().shouldNotBeNull()
            val next = overview.suggestion.continueWith.shouldNotBeNull()
            next.segment.id shouldBe "bk1"
            val prepare = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())
            val book = prepare("b", next.segment.id).book.shouldNotBeNull()
            (0 until next.segment.wordCount).forEach { w ->
                book.placeAt(w) shouldBe BookProgresses.of(overview, lastWord = w - 1).place
            }
            withClue("el material del texto entero y el de la calibración no son un trozo de ningún libro") {
                prepare("b").book.shouldBeNull()
                prepare.calibration().book.shouldBeNull()
            }
        }
    }

    // --- al día, desde los fragmentos guardados ---

    "ObserveBookProgress lee el marcador del fragmento más reciente del trozo, también el de un paso de un plan" {
        runTest {
            val (texts, sessions) = stored()
            val closed = (0..2).map { session("s$it", "b", "bk$it", 1_000L * (it + 1), completed = true) }
            closed.forEach { sessions.create(it) }
            val observe = ObserveBookProgress(ObserveTextOverview(texts, sessions), sessions)
            withClue("sin fragmentos del trozo, la palabra 0") {
                observe("b").first().shouldNotBeNull().position?.word shouldBe 0
            }

            val reading = session("r", "b", "bk3", 10_000, completed = false, open = true)
            sessions.create(reading)
            sessions.save(reading, fragment("f1", "r", 0, endedAtMillis = 11_000, endWord = 40))
            sessions.save(reading, fragment("f2", "r", 1, endedAtMillis = 12_000, endWord = 99))
            // el último no llegó a ninguna palabra (RecordBlock.NO_WORD): no dice dónde se quedó nadie
            sessions.save(reading, fragment("f3", "r", 2, endedAtMillis = 13_000, endWord = RecordBlock.NO_WORD))
            // uno de otro trozo, más reciente: no cuenta
            sessions.save(closed[2], fragment("x", "s2", 0, endedAtMillis = 20_000, endWord = 129))
            observe("b").first().shouldNotBeNull().position?.word shouldBe 100

            // un paso de una sesión completa que sigue el mismo trozo después
            val config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)
            val plan = session("p", "b", null, 30_000, completed = false, open = true)
                .copy(textId = null, planKind = SessionPlanKind.FULL)
            val step = SessionStepRecord(
                sessionId = "p",
                stepIndex = 1,
                kind = BlockKind.RSVP,
                mode = ReadingMode.RSVP,
                textId = "b",
                segmentId = "bk3",
                config = config,
                startedAt = Instant.ofEpochMilli(30_000),
            )
            val warmup = SessionStepRecord("p", 0, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, config = config)
            sessions.createWithSteps(plan, listOf(warmup, step))
            sessions.saveStepBlock(
                step,
                fragment("f4", "p", 0, endedAtMillis = 31_000, endWord = 149, stepIndex = 1),
                emptyList(),
                emptyList(),
                emptyList(),
            )
            val progress = observe("b").first().shouldNotBeNull()
            progress.position?.chunk?.segment?.id shouldBe "bk3"
            progress.position?.word shouldBe 150
            progress.place?.percent shouldBe 75 // 300 + 150 de 600
        }
    }

    "ObserveBookProgress da null con un texto que no existe" {
        runTest {
            val (texts, sessions) = stored()
            ObserveBookProgress(ObserveTextOverview(texts, sessions), sessions)("nada").first().shouldBeNull()
        }
    }
})
