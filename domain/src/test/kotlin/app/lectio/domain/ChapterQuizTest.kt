package app.lectio.domain

import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.domain.BookQuizSamples.chapterCandidate
import app.lectio.domain.BookQuizSamples.chunkCandidate
import app.lectio.domain.ChapterQuizRig.Companion.DOS_CHAPTER
import app.lectio.domain.ChapterQuizRig.Companion.DOS_CHUNKS
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.text
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContainAnyOf
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.flow.first

/**
 * El cuestionario de un capítulo (fase 11, G595, G631 y G633): su selección `book_quiz_chapter_v1`, los
 * recuentos del capítulo, «el último capítulo terminado» de una tanda, y empezarlo, retomarlo y ofrecerlo por
 * su alcance. Como el del libro, **no es una medida**: los casos de uso son los mismos y no reciben ningún
 * puerto nuevo (lo comprueba `BookQuizTest`).
 */
class ChapterQuizTest : StringSpec({

    /**
     * Las candidatas de un solo capítulo, sacadas de [structure]: de 0 a 6 de nivel de capítulo y de 1 a 5
     * trozos con 0 a 4 cada uno, cada una preguntada de 0 a 2 veces. Con semilla.
     */
    fun randomChapter(structure: Long): List<QuizCandidate> {
        val random = Random(structure)
        val candidates = mutableListOf<QuizCandidate>()
        repeat(random.nextInt(0, 7)) { i ->
            candidates += chapterCandidate("c-$i", 0, timesAsked = random.nextInt(0, 3), orderIndex = i)
        }
        repeat(random.nextInt(1, 6)) { pos ->
            repeat(random.nextInt(0, 5)) { i ->
                candidates += chunkCandidate("k$pos-$i", 0, pos, timesAsked = random.nextInt(0, 3), orderIndex = i)
            }
        }
        return candidates
    }

    val config = PropTestConfig(iterations = 300, seed = 20_261_017L)

    // --- la selección ---

    "book_quiz_chapter_v1: 8 como mucho, hasta 3 de capítulo y las de capítulo primero (propiedad)" {
        checkAll(config, Arb.long(), Arb.long()) { structure, seed ->
            val candidates = randomChapter(structure)
            val picks = ChapterQuizSelection.select(candidates, seed)
            val chapterLevel = candidates.count { it.level == SummaryLevel.CHAPTER }
            val chunkLevel = candidates.count { it.level == SummaryLevel.CHUNK }
            withClue("$chapterLevel de capítulo y $chunkLevel de trozo") {
                picks.size shouldBe minOf(8, minOf(chapterLevel, 3) + chunkLevel)
                ChapterQuizSelection.sizeOf(candidates) shouldBe picks.size
                withClue("la cola del capítulo empieza por las de capítulo, y caben las 3") {
                    picks.count { it.candidate.level == SummaryLevel.CHAPTER } shouldBe minOf(chapterLevel, 3)
                }
            }
            picks.map { it.candidate.question.id }.toSet().size shouldBe picks.size
            ChapterQuizSelection.select(candidates, seed) shouldBe picks
            ChapterQuizSelection.select(candidates.shuffled(Random(seed)), seed) shouldBe picks
            picks.forAll { pick ->
                pick.optionOrder.sorted() shouldContainExactly listOf(0, 1, 2, 3)
                val question = pick.candidate.question
                pick.shownOptions[pick.shownCorrectIndex] shouldBe question.options[question.correctIndex]
            }
        }
    }

    "los números de la selección del capítulo, y los del libro no cambian" {
        ChapterQuizSelection.ID shouldBe "book_quiz_chapter_v1"
        ChapterQuizSelection.TARGET shouldBe 8
        ChapterQuizSelection.MAX_CHAPTER_LEVEL shouldBe 3
        withClue("sin topes explícitos, la del libro sigue con los suyos: book_quiz_v1 no cambia") {
            BookQuizSelection.ID shouldBe "book_quiz_v1"
            val four = (0 until 4).map { chapterCandidate("c-$it", 0, orderIndex = it) }
            BookQuizSelection.sizeOf(four) shouldBe 2
            BookQuizSelection.select(four, 1L).size shouldBe 2
            BookQuizSelection.sizeOf(four, maxChapterLevel = 3) shouldBe 3
            BookQuizSelection.select(four, 1L, maxChapterLevel = 3).size shouldBe 3
        }
    }

    "un vector fijo de book_quiz_chapter_v1: «Dos» entero y la semilla 7; si cambia, es otra selectionId" {
        val rig = ChapterQuizRig()
        rig.readAllBut()
        val view = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        val candidates = ChapterQuizSelection.eligible(view, "c1", ChapterQuizRig.STORED, emptyMap())
        val picks = ChapterQuizSelection.select(candidates, 7L)
        picks.map { it.candidate.question.id } shouldContainExactly FIXED_IDS
        picks.map { it.optionOrder } shouldContainExactly FIXED_ORDERS
    }

    "solo las de su capítulo: sus trozos leídos y el capítulo leído entero, nunca las del libro" {
        val rig = ChapterQuizRig()
        rig.read("k2", "k3")
        val partial = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        withClue("«Dos» a medias: las de sus dos trozos leídos, sin las de capítulo") {
            ChapterQuizSelection.eligible(partial, "c1", ChapterQuizRig.STORED, emptyMap())
                .map { it.question.id } shouldContainExactlyInAnyOrder DOS_CHUNKS.take(4)
        }
        rig.readAllBut("k2", "k3")
        val finished = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        BookQuizSelection.isFinished(finished).shouldBeTrue()
        val dos = ChapterQuizSelection.eligible(finished, "c1", ChapterQuizRig.STORED, emptyMap())
        withClue("con el libro terminado tampoco entran las del libro: no preguntan por este capítulo") {
            dos.map { it.question.id } shouldContainExactlyInAnyOrder DOS_CHUNKS + DOS_CHAPTER
            dos.forAll { it.chapter.shouldNotBeNull().segmentId shouldBe "c1" }
        }
        ChapterQuizSelection.eligible(finished, "c0", ChapterQuizRig.STORED, emptyMap())
            .map { it.question.id } shouldContainExactlyInAnyOrder listOf("q-k0", "q-k1", "q-c0")
        withClue("un capítulo que no está en la ficha, o un trozo, no tiene nada que preguntar") {
            ChapterQuizSelection.eligible(finished, "otro", ChapterQuizRig.STORED, emptyMap()).shouldBeEmpty()
            ChapterQuizSelection.eligible(finished, "k2", ChapterQuizRig.STORED, emptyMap()).shouldBeEmpty()
        }
    }

    // --- los recuentos y el último capítulo terminado ---

    "chapterCounts: leídos y total de los trozos del capítulo; null si no es un capítulo de la ficha" {
        val rig = ChapterQuizRig()
        rig.read("k1", "k3")
        val view = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        view.chapterCounts("c0") shouldBe (1 to 2)
        view.chapterCounts("c1") shouldBe (1 to 3)
        view.chapterCounts("c2") shouldBe (0 to 1)
        view.chapterCounts("otro").shouldBeNull()
        view.chapterCounts("k1").shouldBeNull()
    }

    "G633: del último trozo de la tanda al primero, el primer capítulo con todos sus trozos leídos" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1", "k2")
        val view = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        withClue("terminó «Uno» y empezó «Dos»: es «Uno», no el capítulo del último trozo") {
            view.lastChapterFinishedAmong(listOf("k0", "k1", "k2")).shouldNotBeNull().chapter?.id shouldBe "c0"
        }
        withClue("una tanda que solo leyó en un capítulo a medias no termina ninguno") {
            view.lastChapterFinishedAmong(listOf("k2")).shouldBeNull()
            view.lastChapterFinishedAmong(emptyList()).shouldBeNull()
        }
        withClue("un trozo que no está en la ficha se salta") {
            view.lastChapterFinishedAmong(listOf("k1", "otro")).shouldNotBeNull().chapter?.id shouldBe "c0"
        }

        rig.read("k3", "k4", "k5")
        val later = rig.overview(ChapterQuizRig.TEXT).first().shouldNotBeNull()
        withClue("cuentan los trozos leídos antes de la tanda: k4 termina «Dos» aunque k2 se leyera ayer") {
            later.lastChapterFinishedAmong(listOf("k4")).shouldNotBeNull().chapter?.id shouldBe "c1"
        }
        withClue("el orden es el de la tanda: el último que terminó, aunque esté antes en el libro") {
            later.lastChapterFinishedAmong(listOf("k5", "k4")).shouldNotBeNull().chapter?.id shouldBe "c1"
            later.lastChapterFinishedAmong(listOf("k4", "k5")).shouldNotBeNull().chapter?.id shouldBe "c2"
        }
    }

    "G633: un texto sin títulos no tiene último capítulo terminado, aunque esté leído entero" {
        val sessions = FakeSessionRepository()
        val texts = FakeTextRepository(sessions)
        val chunks = (0 until 2).map { segment("p$it", "plano", SegmentKind.CHUNK, it, it * 100, (it + 1) * 100) }
        texts.put(text("plano"), "x".repeat(200), chunks)
        sessions.create(TestRecords.session("s1", "plano", "p0", 1_000, completed = true))
        sessions.create(TestRecords.session("s2", "plano", "p1", 2_000, completed = true))
        val view = ObserveTextOverview(texts, sessions)("plano").first().shouldNotBeNull()
        view.chunksRead shouldBe 2
        view.lastChapterFinishedAmong(listOf("p0", "p1")).shouldBeNull()
    }

    // --- StartBookQuiz con un capítulo ---

    "crea el del capítulo con su selección: alcance CHAPTER, recuentos del capítulo y el libro terminado del libro" {
        val rig = ChapterQuizRig()
        rig.generation.state.value = BookGeneration.idle(RemoteModelAccess.READY).copy(chunksPending = 2)
        rig.readAllBut()
        val ready = rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>()
        ready.resumed.shouldBeFalse()
        ready.quiz.let {
            it.scope shouldBe BookQuizScope.CHAPTER
            it.chapterSegmentId shouldBe "c1"
            it.selectionId shouldBe "book_quiz_chapter_v1"
            withClue("G631: los trozos son los del capítulo; si el libro está terminado lo dice el libro") {
                it.chunksRead shouldBe 3
                it.chunkCount shouldBe 3
                it.bookFinished.shouldBeTrue()
            }
            withClue("lo pendiente es el del libro: la cola no lo cuenta por capítulos") { it.chunksPending shouldBe 2 }
        }
        withClue("8 como mucho, 3 de capítulo, todas de «Dos» y ninguna del libro aunque esté terminado") {
            ready.items.size shouldBe 8
            ready.items.count { it.level == SummaryLevel.CHAPTER } shouldBe 3
            ready.items.forAll {
                it.level shouldBe (if (it.questionId in DOS_CHAPTER) SummaryLevel.CHAPTER else SummaryLevel.CHUNK)
                it.chapterSegmentId shouldBe "c1"
                it.chapterLabel shouldBe "Dos"
            }
            ready.items.map { it.questionId } shouldNotContainAnyOf listOf("q-b1", "q-b2")
        }
        rig.quizzes.openOf(ChapterQuizRig.TEXT, BookQuizScope.CHAPTER, "c1") shouldBe ready.quiz
        withClue("no toca el del libro") {
            rig.quizzes.openOf(ChapterQuizRig.TEXT, BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
        }
    }

    "un capítulo sin nada leído, o que no está, no se empieza aunque haya otros leídos: no se crea nada" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1")
        listOf("c1", "otro").forAll { chapter ->
            rig.start(ChapterQuizRig.TEXT, chapter).shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
                BookQuizUnavailable.NOTHING_READ
        }
        rig.start("nada", "c0").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.TEXT_MISSING
        rig.quizzes.timesAskedIn(ChapterQuizRig.TEXT) shouldBe emptyMap()
        withClue("el del libro, en cambio, sí tiene lo leído de «Uno»") {
            rig.start(ChapterQuizRig.TEXT).shouldBeInstanceOf<BookQuizStart.Ready>().quiz.scope shouldBe
                BookQuizScope.BOOK
        }
    }

    "se retoma con los mismos trozos leídos del capítulo, y si se leyó más de él se crea otro" {
        val rig = ChapterQuizRig()
        rig.read("k2")
        val first = rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>()
        first.quiz.chunksRead shouldBe 1
        first.items.map { it.questionId } shouldContainExactlyInAnyOrder listOf("q-k2a", "q-k2b")
        rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>().let {
            it.resumed.shouldBeTrue()
            it.quiz shouldBe first.quiz
            it.items shouldBe first.items
        }
        withClue("retomar no sortea: la semilla no se volvió a pedir") { rig.seeds.n shouldBe 1L }

        rig.read("k3")
        val second = rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("se leyó más del capítulo: otro, y el viejo se queda sin entregar") {
            second.resumed.shouldBeFalse()
            second.quiz.chunksRead shouldBe 2
            rig.quizzes.quiz(first.quiz.id).shouldNotBeNull().completedAt.shouldBeNull()
        }
    }

    "G631: leer otro capítulo, aunque termine el libro, no rehace el del capítulo empezado antes" {
        val rig = ChapterQuizRig()
        rig.read("k2", "k3", "k4")
        val dos = rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>()
        dos.quiz.bookFinished.shouldBeFalse()
        rig.read("k0")
        withClue("leer en «Uno» no toca el de «Dos»") {
            rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>().quiz shouldBe dos.quiz
        }
        rig.read("k1", "k5")
        rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>().let {
            withClue("el libro pasó a terminado, y uno de capítulo no tiene preguntas del libro") {
                it.resumed.shouldBeTrue()
                it.quiz shouldBe dos.quiz
            }
        }
        withClue("el del libro sí lo mira: con el libro terminado entran las del libro") {
            rig.start(ChapterQuizRig.TEXT).shouldBeInstanceOf<BookQuizStart.Ready>().quiz.bookFinished.shouldBeTrue()
        }
    }

    "openOf por alcance: ni el del libro ni el de otro capítulo se retoman como el de este" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1", "k5")
        val book = rig.start(ChapterQuizRig.TEXT).shouldBeInstanceOf<BookQuizStart.Ready>().quiz
        val uno = rig.start(ChapterQuizRig.TEXT, "c0").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("el del libro empezado no es el de «Uno»") {
            uno.resumed.shouldBeFalse()
            uno.quiz.id shouldBe "quiz2"
        }
        val tres = rig.start(ChapterQuizRig.TEXT, "c2").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("ni el de «Uno» es el de «Tres»") {
            tres.resumed.shouldBeFalse()
            tres.items.map { it.questionId } shouldContainExactlyInAnyOrder listOf("q-k5", "q-c2")
        }
        withClue("y los tres siguen abiertos, cada uno en su alcance") {
            rig.quizzes.openOf(ChapterQuizRig.TEXT, BookQuizScope.BOOK, null) shouldBe book
            rig.quizzes.openOf(ChapterQuizRig.TEXT, BookQuizScope.CHAPTER, "c0") shouldBe uno.quiz
            rig.quizzes.openOf(ChapterQuizRig.TEXT, BookQuizScope.CHAPTER, "c2") shouldBe tres.quiz
            rig.start(ChapterQuizRig.TEXT).shouldBeInstanceOf<BookQuizStart.Ready>().quiz shouldBe book
        }

        withClue("aunque el repositorio devolviera el de otro capítulo, el alcance no casa y no se retoma") {
            val confused = object : BookQuizRepository by rig.quizzes {
                override suspend fun openOf(
                    textId: String,
                    scope: BookQuizScope,
                    chapterSegmentId: String?,
                ) = rig.quizzes.openOf(textId, BookQuizScope.CHAPTER, "c0")
            }
            val start = StartBookQuiz(rig.overview, confused, rig.generation, CountingIds("otro"), rig.seeds, rig.clock)
            start(ChapterQuizRig.TEXT, "c2").shouldBeInstanceOf<BookQuizStart.Ready>().resumed.shouldBeFalse()
        }
    }

    "las veces preguntadas cuentan los dos alcances: el del capítulo prefiere las que no salieron en el del libro" {
        val rig = ChapterQuizRig()
        rig.read("k2", "k3", "k4")
        rig.asked("viejo", BookQuizScope.BOOK, chapter = null, questionIds = listOf("q-c1a", "q-k2a"))
        val ready = rig.start(ChapterQuizRig.TEXT, "c1").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("de las diez de «Dos» entran ocho, y las dos que fuera son las ya preguntadas") {
            ready.items.map { it.questionId } shouldContainExactlyInAnyOrder
                (DOS_CHUNKS + DOS_CHAPTER) - setOf("q-c1a", "q-k2a")
        }
    }

    // --- ObserveBookQuizOffer con un capítulo ---

    "la oferta del capítulo cuenta el capítulo, con el libro terminado del libro y como mucho 8" {
        val rig = ChapterQuizRig()
        rig.read("k2", "k3", "k4")
        rig.offers(ChapterQuizRig.TEXT, "c1").first().shouldNotBeNull().let {
            it.eligible shouldBe 10
            it.quizSize shouldBe 8
            it.chunksRead shouldBe 3
            it.chunkCount shouldBe 3
            it.bookFinished.shouldBeFalse()
            it.unavailable.shouldBeNull()
            it.openQuiz.shouldBeNull()
        }
        withClue("la del libro sigue siendo la del libro") {
            rig.offers(ChapterQuizRig.TEXT).first().shouldNotBeNull().let {
                it.chunksRead shouldBe 3
                it.chunkCount shouldBe 6
                it.quizSize shouldBe 8
            }
        }
        rig.readAllBut("k2", "k3", "k4")
        rig.offers(ChapterQuizRig.TEXT, "c1").first().shouldNotBeNull().bookFinished.shouldBeTrue()
    }

    "la oferta de un capítulo sin nada leído no se puede empezar y no cuenta nada; null solo sin el texto" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1")
        listOf("c1", "otro").forAll { chapter ->
            rig.offers(ChapterQuizRig.TEXT, chapter).first().shouldNotBeNull().let {
                it.eligible shouldBe 0
                it.quizSize shouldBe 0
                it.chunksRead shouldBe 0
                it.unavailable shouldBe BookQuizUnavailable.NOTHING_READ
            }
        }
        rig.offers("nada", "c0").first().shouldBeNull()
    }

    "la oferta del capítulo es la de su alcance: su empezado y su último entregado, no los del libro ni de otro" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1", "k2")
        val book = rig.start(ChapterQuizRig.TEXT).shouldBeInstanceOf<BookQuizStart.Ready>()
        rig.clock.advance(Duration.ofMinutes(1))
        val uno = rig.start(ChapterQuizRig.TEXT, "c0").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("en la de «Dos» no sale ni el del libro ni el de «Uno»") {
            rig.offers(ChapterQuizRig.TEXT, "c1").first().shouldNotBeNull().let {
                it.openQuiz.shouldBeNull()
                it.lastCompleted.shouldBeNull()
            }
        }
        rig.offers(ChapterQuizRig.TEXT, "c0").first().shouldNotBeNull().openQuiz shouldBe uno.quiz
        withClue("y en la del libro, el del libro") {
            rig.offers(ChapterQuizRig.TEXT).first().shouldNotBeNull().openQuiz shouldBe book.quiz
        }

        rig.complete(uno.quiz.id, uno.items.map { BookQuizAnswer(it.orderIndex, it.correctIndex, 500) })
        rig.offers(ChapterQuizRig.TEXT, "c0").first().shouldNotBeNull().let {
            it.openQuiz.shouldBeNull()
            it.lastCompleted.shouldNotBeNull().let { last ->
                last.quiz.id shouldBe uno.quiz.id
                last.correct shouldBe uno.items.size
            }
        }
        withClue("entregar el de «Uno» no lo hace el último del libro ni el de «Dos»") {
            rig.offers(ChapterQuizRig.TEXT).first().shouldNotBeNull().lastCompleted.shouldBeNull()
            rig.offers(ChapterQuizRig.TEXT, "c1").first().shouldNotBeNull().lastCompleted.shouldBeNull()
        }
    }

    "el capítulo es parte del alcance: el de otro capítulo con los mismos recuentos no es el empezado de este" {
        val rig = ChapterQuizRig()
        rig.read("k0", "k1")
        // uno de «Tres» con los recuentos que hoy tiene «Uno»: lo único que los distingue es el capítulo
        val tres = rig.asked("tres", BookQuizScope.CHAPTER, "c2", listOf("q-k5"), chunksRead = 2, chunkCount = 2)
        rig.offers(ChapterQuizRig.TEXT, "c0").first().shouldNotBeNull().openQuiz.shouldBeNull()
        val confused = object : BookQuizRepository by rig.quizzes {
            override suspend fun openOf(
                textId: String,
                scope: BookQuizScope,
                chapterSegmentId: String?,
            ) = tres
        }
        val start = StartBookQuiz(rig.overview, confused, rig.generation, CountingIds("otro"), rig.seeds, rig.clock)
        withClue("aunque el repositorio lo devolviera, no se retoma como el de «Uno»") {
            start(ChapterQuizRig.TEXT, "c0").shouldBeInstanceOf<BookQuizStart.Ready>().let {
                it.resumed.shouldBeFalse()
                it.quiz.chapterSegmentId shouldBe "c0"
            }
        }
    }
}) {
    private companion object {
        /** Lo que elige `book_quiz_chapter_v1` de «Dos» entero con la semilla 7, en el orden en que se enseña. */
        val FIXED_IDS = listOf("q-k2a", "q-k3a", "q-k3b", "q-k4a", "q-k4b", "q-c1a", "q-c1c", "q-c1d")

        /** El barajado de las opciones de cada una, en el mismo orden. */
        val FIXED_ORDERS = listOf(
            listOf(1, 3, 2, 0),
            listOf(0, 1, 2, 3),
            listOf(0, 2, 1, 3),
            listOf(2, 3, 0, 1),
            listOf(3, 0, 1, 2),
            listOf(0, 3, 2, 1),
            listOf(3, 2, 1, 0),
            listOf(3, 2, 0, 1),
        )
    }
}
