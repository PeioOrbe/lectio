package app.lectio.domain

import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.domain.BookQuizSamples.bookCandidate
import app.lectio.domain.BookQuizSamples.chapterCandidate
import app.lectio.domain.BookQuizSamples.chunkCandidate
import app.lectio.domain.BookQuizSamples.onBook
import app.lectio.domain.BookQuizSamples.onChapter
import app.lectio.domain.BookQuizSamples.onChunk
import app.lectio.domain.BookQuizSamples.question
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.text
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/**
 * La selección `book_quiz_v1` del cuestionario del libro (fase 9): qué se puede preguntar sobre lo leído
 * y qué entra, repartido por capítulos, con los sorteos fijados por la semilla.
 */
class BookQuizSelectionTest : StringSpec({

    /**
     * Un libro de candidatos sacado de [structure]: de 1 a 6 capítulos, cada uno con 0 a 3 preguntas de
     * capítulo y de 1 a 3 trozos con 0 a 4 preguntas cada uno, y de 0 a 4 del libro; cada una preguntada
     * de 0 a 2 veces. Con semilla, como todo lo que sortea en los tests.
     */
    fun randomBook(structure: Long): List<QuizCandidate> {
        val random = Random(structure)
        val candidates = mutableListOf<QuizCandidate>()
        var position = 0
        repeat(random.nextInt(1, 7)) { c ->
            repeat(random.nextInt(0, 4)) { i ->
                candidates += chapterCandidate("c$c-$i", c, timesAsked = random.nextInt(0, 3), orderIndex = i)
            }
            repeat(random.nextInt(1, 4)) {
                val pos = position++
                repeat(random.nextInt(0, 5)) { i ->
                    candidates += chunkCandidate("k$pos-$i", c, pos, timesAsked = random.nextInt(0, 3), orderIndex = i)
                }
            }
        }
        repeat(random.nextInt(0, 5)) { i -> candidates += bookCandidate("b-$i", random.nextInt(0, 3), i) }
        return candidates
    }

    /** Cuántas caben en la cola de cada capítulo: las de capítulo, hasta 2, y todas las de sus trozos. */
    fun queueSizes(candidates: List<QuizCandidate>): Map<Int, Int> = candidates
        .filter { it.level != SummaryLevel.BOOK }
        .groupBy { it.chapter!!.index }
        .mapValues { (_, of) ->
            minOf(of.count { it.level == SummaryLevel.CHAPTER }, 2) + of.count { it.level == SummaryLevel.CHUNK }
        }

    val config = PropTestConfig(iterations = 300, seed = 20_260_930L)

    // --- select: propiedades ---

    "tamaño, sin repetidas, determinista, sin depender del orden de entrada y con el barajado bien hecho (propiedad)" {
        checkAll(config, Arb.long(), Arb.long(), Arb.int(0..20)) { structure, seed, target ->
            val candidates = randomBook(structure)
            val picks = BookQuizSelection.select(candidates, seed, target)
            val books = candidates.count { it.level == SummaryLevel.BOOK }
            val capped = minOf(books, 2) + queueSizes(candidates).values.sum()
            withClue("unas 15 como mucho, con los topes del libro y de cada capítulo") {
                picks.size shouldBe minOf(target, capped)
                BookQuizSelection.sizeOf(candidates, target) shouldBe picks.size
            }
            picks.map { it.candidate.question.id }.toSet().size shouldBe picks.size
            BookQuizSelection.select(candidates, seed, target) shouldBe picks
            BookQuizSelection.select(candidates.shuffled(Random(seed)), seed, target) shouldBe picks
            picks.forAll { pick ->
                pick.optionOrder.sorted() shouldContainExactly listOf(0, 1, 2, 3)
                val question = pick.candidate.question
                pick.shownOptions[pick.shownCorrectIndex] shouldBe question.options[question.correctIndex]
            }
        }
    }

    "las del libro entran todas si son 2 o menos; nunca más de 2 de capítulo por capítulo (propiedad)" {
        checkAll(config, Arb.long(), Arb.long()) { structure, seed ->
            val candidates = randomBook(structure)
            val picks = BookQuizSelection.select(candidates, seed)
            val books = candidates.count { it.level == SummaryLevel.BOOK }
            picks.count { it.candidate.level == SummaryLevel.BOOK } shouldBe minOf(books, 2)
            picks.filter { it.candidate.level == SummaryLevel.CHAPTER }
                .groupingBy { it.candidate.chapter!!.index }
                .eachCount()
                .values
                .forAll { it shouldBeLessThanOrEqual 2 }
        }
    }

    "por rondas: con plazas para todos, cada capítulo tiene una; entre los no agotados, uno de diferencia (propiedad)" {
        checkAll(config, Arb.long(), Arb.long(), Arb.int(1..20)) { structure, seed, target ->
            val candidates = randomBook(structure)
            val picks = BookQuizSelection.select(candidates, seed, target)
            val sizes = queueSizes(candidates)
            val perChapter = picks.filter { it.candidate.level != SummaryLevel.BOOK }
                .groupingBy { it.candidate.chapter!!.index }
                .eachCount()
            val slots = target - picks.count { it.candidate.level == SummaryLevel.BOOK }
            val withCandidates = sizes.filterValues { it > 0 }.keys
            if (withCandidates.size <= slots) {
                withClue("$slots plazas para ${withCandidates.size} capítulos") {
                    withCandidates.forAll { (perChapter[it] ?: 0) shouldBeGreaterThanOrEqual 1 }
                }
            }
            val most = perChapter.values.maxOrNull() ?: 0
            withCandidates.filter { (perChapter[it] ?: 0) < sizes.getValue(it) }.forAll { chapter ->
                withClue("el capítulo $chapter no agotó su cola: $perChapter de $sizes") {
                    (perChapter[chapter] ?: 0) shouldBeGreaterThanOrEqual most - 1
                }
            }
        }
    }

    "con más capítulos que plazas, van a los de posición ⌊(2i+1)n/2p⌋: 20 capítulos y 13 plazas" {
        // 2 del libro y 20 capítulos de una pregunta: quedan 13 plazas para 20 capítulos
        val candidates = (0 until 20).map { chunkCandidate("k$it", chapter = it, position = it) } +
            listOf(bookCandidate("b-1", orderIndex = 0), bookCandidate("b-2", orderIndex = 1))
        listOf(1L, 7L, 20_260_930L).forAll { seed ->
            val picks = BookQuizSelection.select(candidates, seed)
            val (book, chapters) = picks.map { it.candidate }.partition { it.level == SummaryLevel.BOOK }
            chapters.map { it.chapter!!.index } shouldContainExactly
                listOf(0, 2, 3, 5, 6, 8, 10, 11, 13, 14, 16, 17, 19)
            book.map { it.question.id } shouldContainExactly listOf("b-1", "b-2")
        }
    }

    "dentro de una clase, la nunca preguntada va antes que una ya preguntada, y la menos antes que la más" {
        (1L..40L).toList().forAll { seed ->
            withClue("las del libro, semilla $seed") {
                val book = listOf(
                    bookCandidate("b-old", timesAsked = 1, orderIndex = 0),
                    bookCandidate("b-new", timesAsked = 0, orderIndex = 1),
                    bookCandidate("b-older", timesAsked = 2, orderIndex = 2),
                )
                BookQuizSelection.select(book, seed).map { it.candidate.question.id } shouldContainExactlyInAnyOrder
                    listOf("b-new", "b-old")
            }
            withClue("las de capítulo, semilla $seed") {
                val chapter = listOf(
                    chapterCandidate("c-old", 0, timesAsked = 1, orderIndex = 0),
                    chapterCandidate("c-new1", 0, orderIndex = 1),
                    chapterCandidate("c-new2", 0, orderIndex = 2),
                )
                BookQuizSelection.select(chapter, seed).map { it.candidate.question.id } shouldContainExactlyInAnyOrder
                    listOf("c-new1", "c-new2")
            }
            withClue("las de los trozos de un capítulo con una plaza, semilla $seed") {
                val chunks = listOf(
                    chunkCandidate("k0-old", chapter = 0, position = 0, timesAsked = 1),
                    chunkCandidate("k1-new", chapter = 0, position = 1),
                    chunkCandidate("k1-old", chapter = 0, position = 1, timesAsked = 1, orderIndex = 1),
                )
                BookQuizSelection.select(chunks, seed, target = 1).single().candidate.question.id shouldBe "k1-new"
            }
        }
    }

    "un capítulo con una plaza no pregunta siempre por su primer trozo: el turno se sortea" {
        val chunks = (0 until 4).map { chunkCandidate("k$it", chapter = 0, position = it) }
        val chosen = (1L..60L).map { BookQuizSelection.select(chunks, it, target = 1).single().candidate.question.id }
        chosen.toSet() shouldContainExactlyInAnyOrder listOf("k0", "k1", "k2", "k3")
    }

    "se enseña en el orden del libro: por capítulo, sus trozos y después las del capítulo; el libro al final" {
        val candidates = listOf(
            bookCandidate("b"),
            chapterCandidate("c1", 1),
            chunkCandidate("k3", chapter = 1, position = 3),
            chunkCandidate("k2", chapter = 1, position = 2),
            chapterCandidate("c0", 0),
            chunkCandidate("k1", chapter = 0, position = 1),
            chunkCandidate("k0", chapter = 0, position = 0),
        )
        BookQuizSelection.select(candidates, 3L).map { it.candidate.question.id } shouldContainExactly
            listOf("k0", "k1", "c0", "k2", "k3", "c1", "b")
    }

    "un vector fijo de book_quiz_v1: tres capítulos y la semilla 7; si cambia, es otra selectionId" {
        fun chunk(
            chapter: Int,
            position: Int,
            count: Int,
            asked: Set<Int> = emptySet(),
        ) = (0 until count).map { i ->
            val times = if (i in asked) 1 else 0
            chunkCandidate("k$position-${i + 1}", chapter, position, timesAsked = times, orderIndex = i)
        }

        fun chapterLevel(
            chapter: Int,
            count: Int,
        ) = (0 until count).map { i -> chapterCandidate("c$chapter-${i + 1}", chapter, orderIndex = i) }

        val candidates = chunk(0, 0, 2) + chunk(0, 1, 1) + chapterLevel(0, 1) +
            chunk(1, 2, 3, asked = setOf(0)) + chunk(1, 3, 2) + chapterLevel(1, 3) +
            chunk(2, 4, 2) + chunk(2, 5, 2) + chunk(2, 6, 1) + chapterLevel(2, 1) +
            listOf(
                bookCandidate("b-1", timesAsked = 1, orderIndex = 0),
                bookCandidate("b-2", orderIndex = 1),
                bookCandidate("b-3", orderIndex = 2),
            )
        val picks = BookQuizSelection.select(candidates, 7L)
        picks.map { it.candidate.question.id to it.optionOrder } shouldContainExactly listOf(
            "k0-1" to listOf(0, 2, 1, 3),
            "k0-2" to listOf(2, 3, 0, 1),
            "k1-1" to listOf(3, 0, 1, 2),
            "c0-1" to listOf(0, 3, 2, 1),
            "k2-2" to listOf(3, 2, 1, 0),
            "k3-2" to listOf(3, 2, 0, 1),
            "c1-1" to listOf(2, 3, 0, 1),
            "c1-2" to listOf(0, 3, 1, 2),
            "k4-1" to listOf(2, 1, 3, 0),
            "k4-2" to listOf(1, 2, 0, 3),
            "k5-1" to listOf(3, 2, 1, 0),
            "k6-1" to listOf(2, 1, 0, 3),
            "c2-1" to listOf(1, 0, 3, 2),
            "b-2" to listOf(3, 0, 2, 1),
            "b-3" to listOf(0, 2, 3, 1),
        )
        withClue("la correcta se reindexa: la B original (1) se enseña donde el barajado la puso") {
            picks.first().shownCorrectIndex shouldBe 2
            picks.first().shownOptions shouldContainExactly listOf("A k0-1", "C k0-1", "B k0-1", "D k0-1")
        }
        BookQuizSelection.ID shouldBe "book_quiz_v1"
    }

    // --- eligible: qué se puede preguntar hoy ---

    /**
     * Un libro de dos capítulos, «Uno» (`c0`, con `k0` y `k1`) y «Dos» (`c1`, con `k2` y `k3`), con
     * [read] leídos.
     */
    fun overview(read: Set<String>): TextOverview {
        val chapters = listOf(
            segment("c0", "b", SegmentKind.CHAPTER, 0, 0, 200, "Uno"),
            segment("c1", "b", SegmentKind.CHAPTER, 1, 200, 400, "Dos"),
        )
        val chunks = (0 until 4).map { segment("k$it", "b", SegmentKind.CHUNK, it, it * 100, (it + 1) * 100) }
        val entries = chunks.mapIndexed { i, s -> ChunkEntry(s, position = i, read = s.id in read) }
        return TextOverview(
            text = text("b"),
            chapters = listOf(ChapterEntry(chapters[0], entries.take(2)), ChapterEntry(chapters[1], entries.drop(2))),
            chunkCount = 4,
            chunksRead = entries.count { it.read },
            suggestion = ReadingSuggestion(continueWith = null, repeat = null),
            lastSession = null,
            noteCount = 0,
        )
    }

    "solo lo leído: el trozo leído entero, el capítulo con todos sus trozos leídos y el libro terminado" {
        val stored = listOf(
            onChunk(question("q-k0"), "k0"),
            onChunk(question("q-k2"), "k2"),
            onChapter(question("q-c0"), "c0"),
            onChapter(question("q-c1"), "c1"),
            onBook(question("q-b")),
        )
        val someRead = BookQuizSelection.eligible(overview(setOf("k0", "k1", "k3")), stored, emptyMap())
        withClue("k2 sin leer deja fuera su pregunta y la de su capítulo; sin terminar, nada del libro") {
            someRead.map { it.question.id } shouldContainExactlyInAnyOrder listOf("q-k0", "q-c0")
        }
        val all = BookQuizSelection.eligible(overview(setOf("k0", "k1", "k2", "k3")), stored, mapOf("q-k2" to 3))
        all.map { it.question.id } shouldContainExactlyInAnyOrder listOf("q-k0", "q-k2", "q-c0", "q-c1", "q-b")
        all.single { it.question.id == "q-k2" }.let {
            it.level shouldBe SummaryLevel.CHUNK
            it.chunkSegmentId shouldBe "k2"
            it.chunkPosition shouldBe 2
            it.chapter shouldBe QuizChapter(index = 1, segmentId = "c1", order = 1, label = "Dos")
            it.timesAsked shouldBe 3
        }
        all.single { it.question.id == "q-c0" }.let {
            it.level shouldBe SummaryLevel.CHAPTER
            it.chapter shouldBe QuizChapter(index = 0, segmentId = "c0", order = 0, label = "Uno")
            it.chunkSegmentId shouldBe null
            it.timesAsked shouldBe 0
        }
        all.single { it.question.id == "q-b" }.let {
            it.level shouldBe SummaryLevel.BOOK
            it.chapter shouldBe null
        }
    }

    "no admite otro tipo, otras opciones, la correcta fuera de rango ni una trampa (defensa en profundidad)" {
        val rejected = listOf(
            question("literal", type = QuestionType.LITERAL),
            question("detail", type = QuestionType.DETAIL),
            question("tres", options = listOf("uno", "dos", "tres")),
            question("cinco", options = listOf("uno", "dos", "tres", "cuatro", "cinco")),
            question("repetidas", options = listOf("uno", "dos", "Uno ", "cuatro")),
            question("vacía", options = listOf("uno", "dos", " ", "cuatro")),
            question("fuera", correct = 4),
            question("negativa", correct = -1),
            question("trampa", trap = true),
        )
        val accepted = QuestionType.entries.filter { it in BookQuizSelection.ALLOWED_TYPES }.map {
            question("ok-${it.name}", type = it)
        }
        accepted.map { it.type } shouldContainExactlyInAnyOrder
            listOf(QuestionType.MAIN_IDEA, QuestionType.INFERENCE, QuestionType.CAUSAL)
        val stored = (rejected + accepted).map { onChunk(it, "k0") }
        val eligible = BookQuizSelection.eligible(overview(setOf("k0")), stored, emptyMap())
        eligible.map { it.question.id } shouldContainExactlyInAnyOrder accepted.map { it.id }
    }

    "una pregunta que no se sitúa en la ficha no entra, y las repetidas por id entran una vez" {
        val stored = listOf(
            onChunk(question("otro-texto"), "x9"),
            onChapter(question("otro-capítulo"), "x8"),
            StoredBookQuestion(question("sin-tipo"), "k0", segmentKind = null),
            onChunk(question("dos-veces"), "k0"),
            onChunk(question("dos-veces"), "k0"),
        )
        val candidates = BookQuizSelection.eligible(overview(setOf("k0", "k1")), stored, emptyMap())
        candidates.map { it.question.id } shouldContainExactly listOf("dos-veces")
        BookQuizSelection.eligible(overview(emptySet()), stored, emptyMap()).shouldBeEmpty()
    }

    "un texto sin títulos: sus trozos son de un capítulo sin segmento ni título" {
        val chunks = (0 until 2).map { segment("k$it", "t", SegmentKind.CHUNK, it, it * 10, (it + 1) * 10) }
        val plain = TextOverview(
            text = text("t"),
            chapters = listOf(ChapterEntry(null, chunks.mapIndexed { i, s -> ChunkEntry(s, i, read = true) })),
            chunkCount = 2,
            chunksRead = 2,
            suggestion = ReadingSuggestion(continueWith = null, repeat = null),
            lastSession = null,
            noteCount = 0,
        )
        val stored = listOf(onChunk(question("q"), "k1"), onBook(question("b")))
        val candidates = BookQuizSelection.eligible(plain, stored, emptyMap())
        candidates.single { it.question.id == "q" }.chapter shouldBe
            QuizChapter(index = 0, segmentId = null, order = null, label = "")
        candidates.map { it.level } shouldContain SummaryLevel.BOOK
    }
})
