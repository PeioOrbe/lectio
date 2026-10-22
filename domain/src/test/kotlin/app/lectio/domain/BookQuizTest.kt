package app.lectio.domain

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.domain.BookQuizSamples.onBook
import app.lectio.domain.BookQuizSamples.onChapter
import app.lectio.domain.BookQuizSamples.onChunk
import app.lectio.domain.BookQuizSamples.question
import app.lectio.domain.TestRecords.segment
import app.lectio.domain.TestRecords.session
import app.lectio.domain.TestRecords.text
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

/**
 * El cuestionario del libro (fase 9): empezarlo o retomarlo, entregarlo y ofrecerlo en la ficha. No es
 * una medida, y los tres casos de uso no reciben nada que pueda escribir una.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BookQuizTest : StringSpec({

    /** Lo que dejó la cola: dos preguntas del trozo `k0`, una de `k1`, una de `k2`, una de `c0` y una del libro. */
    val stored = listOf(
        onChunk(question("q-k0a", type = QuestionType.INFERENCE, start = 3, end = 12), "k0"),
        onChunk(question("q-k0b", type = QuestionType.MAIN_IDEA, start = 20, end = 30), "k0"),
        onChunk(question("q-k1", type = QuestionType.CAUSAL, start = 5, end = 9), "k1"),
        onChunk(question("q-k2"), "k2"),
        onChapter(question("q-c0", type = QuestionType.MAIN_IDEA), "c0"),
        onBook(question("q-b")),
    )

    // --- StartBookQuiz: por qué no se puede ---

    "sin el texto, sin nada leído o, sin preguntas, apagado, esperando a tu PC o sin nada que dejó el PC" {
        val rig = BookQuizRig(access = RemoteModelAccess.OFF)
        rig.start("otro").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.TEXT_MISSING
        rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.NOTHING_READ
        rig.read("k0")
        rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.DISABLED
        rig.pending(chunks = 1)
        rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().let {
            it.reason shouldBe BookQuizUnavailable.WAITING_FOR_PC
            withClue("lleva lo pendiente, para decir qué falta") { it.generation.chunksPending shouldBe 1 }
        }
        rig.pending(chunks = 0, attempted = true)
        rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.NO_QUESTIONS
        withClue("nada escrito en ningún caso") {
            rig.quizzes.openOf("b", BookQuizScope.BOOK, chapterSegmentId = null).shouldBeNull()
        }
    }

    "encendida sin poder enviar pide Ajustes aunque haya cola; sin cola ni intentos, no se ha enviado nada" {
        val rig = BookQuizRig()
        rig.read("k0")
        listOf(RemoteModelAccess.NO_SERVER, RemoteModelAccess.CLEARTEXT_REFUSED, RemoteModelAccess.NOT_CONFIRMED)
            .forAll { access ->
                rig.pending(chunks = 2, access = access)
                withClue("$access: lo pendiente espera a Ajustes, no a tu PC") {
                    rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
                        BookQuizUnavailable.NEEDS_SETTINGS
                }
            }
        rig.pending(chunks = 0, attempted = false)
        withClue("sin ningún intento no se puede decir que el PC procesó lo leído") {
            rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
                BookQuizUnavailable.NOT_SENT
        }
        rig.pending(chunks = 0, problem = QueueProblem.UNREACHABLE)
        withClue("R1: «tu PC procesó» solo si el último intento llegó al PC y se procesó") {
            rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
                BookQuizUnavailable.NOT_SENT
        }
    }

    "un texto que no va al modelo del PC lo dice, esté como esté la función" {
        val rig = BookQuizRig()
        val chunk = segment("ck0", "cur", SegmentKind.CHUNK, 0, 0, 100)
        rig.texts.put(text("cur", curated = true), "x".repeat(100), listOf(chunk))
        withClue("R1: antes que «no hay nada leído», que leer no arreglaría") {
            rig.start("cur").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
                BookQuizUnavailable.NOT_ELIGIBLE
            rig.offers("cur").first().shouldNotBeNull().unavailable shouldBe BookQuizUnavailable.NOT_ELIGIBLE
        }
        rig.sessions.create(session("sc", "cur", "ck0", 5_000, completed = true))
        rig.start("cur").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe
            BookQuizUnavailable.NOT_ELIGIBLE
    }

    "R1: el orden de los motivos, del que se arregla antes al que se arregla después" {
        val ready = RemoteModelAccess.READY

        @Suppress("LongParameterList") // un parámetro por campo de BookGeneration que decide un motivo
        fun generation(
            chunks: Int = 0,
            withoutBody: Int = 0,
            problem: QueueProblem? = null,
            attempted: Boolean = problem != null,
            access: RemoteModelAccess = ready,
            held: Int = 0,
        ) = BookGeneration(
            chunksPending = chunks,
            chaptersPending = 0,
            bookPending = false,
            chunksWithoutBody = withoutBody,
            lastProblem = problem,
            attempted = attempted,
            access = access,
            held = held,
        )

        val rows = listOf(
            Triple(
                "apagada, aunque al PC le falte el modelo",
                generation(1, problem = QueueProblem.MODEL_MISSING, access = RemoteModelAccess.OFF),
                BookQuizUnavailable.DISABLED,
            ),
            Triple(
                "sin confirmar",
                generation(1, problem = QueueProblem.MODEL_MISSING, access = RemoteModelAccess.NOT_CONFIRMED),
                BookQuizUnavailable.NEEDS_SETTINGS,
            ),
            Triple(
                "un servidor que no entiende la petición, con cola",
                generation(2, problem = QueueProblem.SERVER_INCOMPATIBLE),
                BookQuizUnavailable.SERVER_INCOMPATIBLE,
            ),
            Triple(
                "sin el modelo, con cola",
                generation(2, problem = QueueProblem.MODEL_MISSING),
                BookQuizUnavailable.MODEL_MISSING,
            ),
            Triple(
                "cola y el PC apagado",
                generation(2, problem = QueueProblem.UNREACHABLE),
                BookQuizUnavailable.WAITING_FOR_PC,
            ),
            Triple(
                "cola y el PC contestó con un error",
                generation(2, problem = QueueProblem.SERVER_ERROR),
                BookQuizUnavailable.WAITING_FOR_PC,
            ),
            Triple(
                "cola y trozos sin el texto",
                generation(1, withoutBody = 3),
                BookQuizUnavailable.WAITING_FOR_PC,
            ),
            Triple(
                "solo trozos sin el texto",
                generation(withoutBody = 3, attempted = true),
                BookQuizUnavailable.CONTENT_MISSING,
            ),
            Triple(
                "sin el texto y lo último no se pudo enviar",
                generation(withoutBody = 1, problem = QueueProblem.NOT_SENDABLE),
                BookQuizUnavailable.CONTENT_MISSING,
            ),
            Triple(
                "lo leído retenido hasta volver a leer el libro, aunque el PC procesara otra parte",
                generation(attempted = true, held = 2),
                BookQuizUnavailable.HELD,
            ),
            Triple(
                "lo leído retenido sin ningún intento: tampoco es «no se ha enviado nada» a secas",
                generation(held = 1),
                BookQuizUnavailable.HELD,
            ),
            Triple(
                "retenido y con cola que sí sale: espera a tu PC",
                generation(2, held = 1),
                BookQuizUnavailable.WAITING_FOR_PC,
            ),
            Triple(
                "lo último no se pudo enviar",
                generation(problem = QueueProblem.NOT_SENDABLE),
                BookQuizUnavailable.NOT_SENDABLE,
            ),
            Triple(
                "ningún intento",
                generation(),
                BookQuizUnavailable.NOT_SENT,
            ),
            Triple(
                "el último intento no se procesó",
                generation(problem = QueueProblem.SERVER_ERROR),
                BookQuizUnavailable.NOT_SENT,
            ),
            Triple(
                "el PC procesó lo último",
                generation(attempted = true),
                BookQuizUnavailable.NO_QUESTIONS,
            ),
        )
        rows.forAll { (why, status, expected) ->
            withClue(why) {
                BookQuizUnavailable.withoutQuestions(textEligible = true, chunksRead = 1, generation = status) shouldBe
                    expected
            }
        }
        withClue("no eligible y nada leído van delante de todo lo demás") {
            BookQuizUnavailable.withoutQuestions(false, 0, generation(2)) shouldBe BookQuizUnavailable.NOT_ELIGIBLE
            BookQuizUnavailable.withoutQuestions(true, 0, generation(2)) shouldBe BookQuizUnavailable.NOTHING_READ
        }
    }

    // --- StartBookQuiz: crear y retomar ---

    "crea con la semilla y el id de sus fuentes, congela el alcance y lo enseñado; pide por el hash del texto" {
        val rig = BookQuizRig(access = RemoteModelAccess.OFF)
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0", "k1")
        rig.pending(chunks = 2, access = RemoteModelAccess.OFF)
        val ready = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        withClue("apagada, con preguntas guardadas, se crea igual") { ready.resumed.shouldBeFalse() }
        ready.quiz shouldBe BookQuizRecord(
            id = "quiz1",
            textId = "b",
            seed = 1L,
            selectionId = "book_quiz_v1",
            createdAt = rig.clock.instant(),
            completedAt = null,
            bookFinished = false,
            chunksRead = 2,
            chunkCount = 4,
            chunksPending = 2,
        )
        rig.quizzes.hashesAsked.forAll { it shouldBe "hash-b" }
        withClue("lo leído: los dos de k0, el de k1 y el del capítulo Uno; ni k2 ni el libro") {
            ready.items.map { it.questionId } shouldContainExactly listOf("q-k0a", "q-k0b", "q-k1", "q-c0")
        }
        ready.items.map { it.orderIndex } shouldContainExactly listOf(0, 1, 2, 3)
        rig.quizzes.itemsOf("quiz1") shouldBe ready.items
        val originals = stored.associate { it.question.id to it.question }
        ready.items.forAll { item ->
            val original = originals.getValue(item.questionId)
            item.quizId shouldBe "quiz1"
            item.questionSetId shouldBe original.questionSetId
            item.stem shouldBe original.stem
            item.options shouldBe item.optionOrder.map { original.options[it] }
            item.options[item.correctIndex] shouldBe original.options[original.correctIndex]
            item.chapterSegmentId shouldBe "c0"
            item.chapterOrder shouldBe 0
            item.chapterLabel shouldBe "Uno"
            item.selectedIndex.shouldBeNull()
            item.isCorrect.shouldBeNull()
        }
        val byId = ready.items.associateBy { it.questionId }
        withClue("la evidencia de una de trozo es su trozo, con sus offsets") {
            byId.getValue("q-k0a").let {
                it.level shouldBe SummaryLevel.CHUNK
                it.evidenceSegmentId shouldBe "k0"
                it.sourceCharStart shouldBe 3
                it.sourceCharEnd shouldBe 12
            }
            byId.getValue("q-k1").evidenceSegmentId shouldBe "k1"
        }
        withClue("una idea principal no lleva pasaje aunque la cola se lo hubiera dejado (docs/06 §2.2)") {
            byId.getValue("q-k0b").let {
                it.evidenceSegmentId shouldBe "k0"
                it.sourceCharStart.shouldBeNull()
                it.sourceCharEnd.shouldBeNull()
            }
        }
        withClue("una de capítulo no tiene trozo que citar") {
            byId.getValue("q-c0").let {
                it.level shouldBe SummaryLevel.CHAPTER
                it.evidenceSegmentId.shouldBeNull()
                it.sourceCharStart.shouldBeNull()
            }
        }
    }

    "retoma el empezado con el mismo alcance y crea otro si se leyó más; el viejo queda sin entregar" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0")
        val first = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        val again = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        again.resumed.shouldBeTrue()
        again.quiz shouldBe first.quiz
        again.items shouldBe first.items
        withClue("retomar no sortea: la semilla no se volvió a pedir") { rig.seeds.n shouldBe 1L }
        rig.read("k1")
        val next = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        next.resumed.shouldBeFalse()
        next.quiz.id shouldBe "quiz2"
        next.quiz.chunksRead shouldBe 2
        next.quiz.seed shouldBe 2L
        rig.quizzes.quiz("quiz1").shouldNotBeNull().completedAt.shouldBeNull()
    }

    // --- el alcance (v12, G595): esta capa solo sabe hacer el del libro ---

    "uno de capítulo con los mismos recuentos no se retoma como el del libro: se crea el del libro" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0", "k1")
        rig.quizzes.chapterQuiz("cap", rig.clock.instant())

        val ready = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        ready.resumed.shouldBeFalse()
        ready.quiz.scope shouldBe BookQuizScope.BOOK
        ready.quiz.chapterSegmentId.shouldBeNull()
        rig.quizzes.openOf("b", BookQuizScope.BOOK, chapterSegmentId = null) shouldBe ready.quiz
        withClue("el del capítulo sigue como estaba, sin entregar") {
            rig.quizzes.openOf("b", BookQuizScope.CHAPTER, chapterSegmentId = "c0").shouldNotBeNull().id shouldBe
                "cap"
        }

        withClue("y aunque el repositorio lo devolviera al pedir el del libro, el alcance no casa y no se retoma") {
            val confused = object : BookQuizRepository by rig.quizzes {
                override suspend fun openOf(
                    textId: String,
                    scope: BookQuizScope,
                    chapterSegmentId: String?,
                ): BookQuizRecord? = rig.quizzes.openOf(textId, BookQuizScope.CHAPTER, "c0")
            }
            val start = StartBookQuiz(rig.overview, confused, rig.generation, CountingIds("otro"), rig.seeds, rig.clock)
            val again = start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
            again.resumed.shouldBeFalse()
            again.quiz.scope shouldBe BookQuizScope.BOOK
        }
    }

    "la oferta es la del libro: uno de capítulo no es el empezado ni el último entregado" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0", "k1")
        val book = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>().quiz
        rig.clock.advance(Duration.ofMinutes(1))
        // más reciente que el del libro y con sus mismos recuentos
        rig.quizzes.chapterQuiz("cap", rig.clock.instant())

        withClue("el empezado del libro sigue siendo el que «Empezar» retoma") {
            rig.offers("b").first().shouldNotBeNull().openQuiz shouldBe book
        }
        rig.complete("cap", emptyList())
        withClue("y entregar el del capítulo no lo hace el último entregado del libro") {
            rig.offers("b").first().shouldNotBeNull().lastCompleted.shouldBeNull()
        }
    }

    "con el libro terminado entran las del libro, al final, y cada pregunta enseñada cuenta como preguntada" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0", "k1", "k2", "k3")
        val ready = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        ready.quiz.bookFinished.shouldBeTrue()
        ready.items.last().let {
            it.questionId shouldBe "q-b"
            it.level shouldBe SummaryLevel.BOOK
            it.chapterSegmentId.shouldBeNull()
            it.chapterOrder.shouldBeNull()
            it.chapterLabel shouldBe ""
        }
        rig.quizzes.timesAskedIn("b") shouldBe ready.items.associate { it.questionId to 1 }
    }

    // --- CompleteBookQuiz ---

    "corrige contra la correcta enseñada, lo que falta va en blanco, y agrupa por capítulo con el libro al final" {
        val rig = BookQuizRig()
        rig.quizzes.seedQuiz()
        val outcome = rig.complete(
            "q1",
            listOf(
                BookQuizAnswer(orderIndex = 0, selectedIndex = 2, responseMillis = 4_000),
                // la correcta original era la 0 (optionOrder = 1, 2, 3, 0): enseñada, la 3
                BookQuizAnswer(orderIndex = 1, selectedIndex = 0, responseMillis = 3_000),
                BookQuizAnswer(orderIndex = 3, selectedIndex = null, responseMillis = 1_500),
            ),
        )
        outcome.recorded.shouldBeTrue()
        outcome.quiz.completedAt shouldBe rig.clock.instant()
        outcome.items.map { it.isCorrect } shouldContainExactly listOf(true, false, false, false)
        outcome.items.map { it.selectedIndex } shouldContainExactly listOf(2, 0, null, null)
        withClue("la que no llegó va en blanco con 0 ms; la dejada en blanco, con su tiempo") {
            outcome.items[2].responseMillis shouldBe 0L
            outcome.items[3].responseMillis shouldBe 1_500L
        }
        outcome.items.forAll { it.answeredAt shouldBe rig.clock.instant() }
        outcome.asked shouldBe 4
        outcome.correct shouldBe 1
        outcome.groups.map { Triple(it.chapterSegmentId, it.asked, it.correct) } shouldContainExactly
            listOf(Triple("c0", 2, 1), Triple("c1", 1, 0), Triple(null, 1, 0))
        outcome.groups.last().wholeBook.shouldBeTrue()
        outcome.groups.first().chapterLabel shouldBe "Cap 0"
        rig.quizzes.itemsOf("q1") shouldBe outcome.items
        withClue("lo congelado no cambia al entregar") {
            rig.quizzes.itemsOf("q1").map { it.options }.forAll { it shouldBe listOf("w", "x", "y", "z") }
        }
    }

    "la segunda entrega no corrige otra vez: devuelve lo guardado sin marcarlo como recién guardado" {
        val rig = BookQuizRig()
        rig.quizzes.seedQuiz()
        val first = rig.complete("q1", listOf(BookQuizAnswer(0, 2, 1_000)))
        rig.clock.advance(Duration.ofMinutes(5))
        val second = rig.complete("q1", listOf(BookQuizAnswer(0, 1, 9_000), BookQuizAnswer(1, 3, 9_000)))
        second.recorded.shouldBeFalse()
        second.items shouldBe first.items
        second.quiz.completedAt shouldBe first.quiz.completedAt
        second.correct shouldBe 1
    }

    "una respuesta ajena, repetida, a una opción que no existe o con tiempo negativo no guarda nada" {
        val rig = BookQuizRig()
        rig.quizzes.seedQuiz()
        listOf(
            listOf(BookQuizAnswer(9, 0, 100)),
            listOf(BookQuizAnswer(0, 0, 100), BookQuizAnswer(0, 1, 100)),
            listOf(BookQuizAnswer(0, 4, 100)),
            listOf(BookQuizAnswer(0, -1, 100)),
            listOf(BookQuizAnswer(0, 0, -1)),
        ).forAll { answers -> shouldThrow<IllegalArgumentException> { rig.complete("q1", answers) } }
        rig.quizzes.completeCalls shouldBe 0
        rig.quizzes.quiz("q1").shouldNotBeNull().completedAt.shouldBeNull()
    }

    "los grupos van por el orden del capítulo, el de sin capítulo primero y el libro al final, sin grupos vacíos" {
        fun item(
            index: Int,
            chapterOrder: Int?,
            level: SummaryLevel = SummaryLevel.CHUNK,
        ) = BookQuizItemRecord(
            quizId = "q", orderIndex = index, questionId = "p$index", questionSetId = "s", level = level,
            chapterSegmentId = chapterOrder?.let { "c$it" }, chapterOrder = chapterOrder, chapterLabel = "",
            evidenceSegmentId = null, type = QuestionType.CAUSAL, stem = "?", options = listOf("a", "b", "c", "d"),
            optionOrder = listOf(0, 1, 2, 3), correctIndex = 0, sourceCharStart = null, sourceCharEnd = null,
            isCorrect = index % 2 == 0,
        )
        val groups = BookQuizGroups.of(
            listOf(item(4, 5), item(0, 1), item(5, null, SummaryLevel.BOOK), item(2, null), item(3, 1)),
        )
        groups.map { it.chapterOrder to it.items.map { i -> i.orderIndex } } shouldContainExactly
            listOf(null to listOf(2), 1 to listOf(0, 3), 5 to listOf(4), null to listOf(5))
        groups.map { it.wholeBook } shouldContainExactly listOf(false, false, false, true)
        BookQuizGroups.of(emptyList()) shouldBe emptyList()
    }

    // --- ObserveBookQuizOffer ---

    "apagada y sin preguntas ni historia no se ve; con preguntas guardadas, sí, aunque esté apagada" {
        val rig = BookQuizRig(access = RemoteModelAccess.OFF)
        rig.read("k0")
        rig.offers("b").first().shouldNotBeNull().let {
            it.enabled.shouldBeFalse()
            it.visible.shouldBeFalse()
            it.unavailable shouldBe BookQuizUnavailable.DISABLED
        }
        rig.quizzes.putQuestions("b", stored)
        rig.offers("b").first().shouldNotBeNull().let {
            it.visible.shouldBeTrue()
            it.enabled.shouldBeFalse()
            it.unavailable.shouldBeNull()
        }
        rig.offers("nada").first().shouldBeNull()
    }

    "en un texto que no va al modelo no se ve nunca, ni con la función encendida" {
        val rig = BookQuizRig()
        val chunk = segment("ck0", "cur", SegmentKind.CHUNK, 0, 0, 100)
        rig.texts.put(text("cur", curated = true), "x".repeat(100), listOf(chunk))
        rig.offers("cur").first().shouldNotBeNull().let {
            it.enabled.shouldBeTrue()
            it.textEligible.shouldBeFalse()
            it.visible.shouldBeFalse()
        }
    }

    "cuenta solo lo leído, dice cuántas tendría un cuestionario y si lo pendiente espera a tu PC o a Ajustes" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0")
        rig.pending(chunks = 1)
        rig.offers("b").first().shouldNotBeNull().let {
            it.visible.shouldBeTrue()
            it.eligible shouldBe 2
            it.quizSize shouldBe 2
            it.chunksRead shouldBe 1
            it.chunkCount shouldBe 4
            it.bookFinished.shouldBeFalse()
            it.waitingForPc.shouldBeTrue()
        }
        rig.pending(chunks = 1, access = RemoteModelAccess.NOT_CONFIRMED)
        rig.offers("b").first().shouldNotBeNull().waitingForPc.shouldBeFalse()
        rig.quizzes.putQuestions("b", emptyList())
        rig.offers("b").first().shouldNotBeNull().unavailable shouldBe BookQuizUnavailable.NEEDS_SETTINGS
        rig.pending(chunks = 1)
        rig.offers("b").first().shouldNotBeNull().unavailable shouldBe BookQuizUnavailable.WAITING_FOR_PC
    }

    "R1: sin el modelo o con un servidor que no entiende la petición, lo pendiente no espera a tu PC y lo dice" {
        val rig = BookQuizRig()
        rig.read("k0")
        listOf(
            QueueProblem.MODEL_MISSING to BookQuizUnavailable.MODEL_MISSING,
            QueueProblem.SERVER_INCOMPATIBLE to BookQuizUnavailable.SERVER_INCOMPATIBLE,
        ).forAll { (problem, reason) ->
            rig.pending(chunks = 3, problem = problem)
            rig.offers("b").first().shouldNotBeNull().let {
                withClue("$problem: esperar no lo arregla") { it.waitingForPc.shouldBeFalse() }
                it.unavailable shouldBe reason
            }
            rig.start("b").shouldBeInstanceOf<BookQuizStart.Unavailable>().reason shouldBe reason
        }
        rig.pending(chunks = 3, problem = QueueProblem.SERVER_ERROR)
        withClue("un error del PC se reintenta solo: eso sí espera a tu PC") {
            rig.offers("b").first().shouldNotBeNull().waitingForPc.shouldBeTrue()
        }
    }

    "el empezado solo cuenta con el alcance de hoy, y el último entregado es el más reciente" {
        val rig = BookQuizRig()
        rig.quizzes.putQuestions("b", stored)
        rig.read("k0")
        val first = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        rig.offers("b").first().shouldNotBeNull().openQuiz shouldBe first.quiz
        rig.complete(first.quiz.id, emptyList())
        rig.read("k1")
        withClue("el entregado ya no está empezado") {
            rig.offers("b").first().shouldNotBeNull().openQuiz.shouldBeNull()
        }
        val second = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        rig.clock.advance(Duration.ofMinutes(3))
        rig.complete(second.quiz.id, second.items.map { BookQuizAnswer(it.orderIndex, it.correctIndex, 500) })
        rig.read("k2")
        rig.quizzes.putQuestions("b", stored)
        val third = rig.start("b").shouldBeInstanceOf<BookQuizStart.Ready>()
        rig.read("k3")
        rig.offers("b").first().shouldNotBeNull().let {
            withClue("se leyó más desde que se empezó el tercero: ya no es el que se retoma") {
                it.openQuiz.shouldBeNull()
            }
            it.lastCompleted.shouldNotBeNull().let { last ->
                last.quiz.id shouldBe second.quiz.id
                last.asked shouldBe second.items.size
                last.correct shouldBe second.items.size
            }
        }
        rig.quizzes.quiz(third.quiz.id).shouldNotBeNull().completedAt.shouldBeNull()
    }

    "vuelve a emitir cuando llega una pregunta o cambia lo pendiente" {
        runTest {
            val rig = BookQuizRig()
            rig.read("k0")
            val seen = mutableListOf<BookQuizOffer?>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { rig.offers("b").toList(seen) }
            rig.quizzes.putQuestions("b", stored.take(1))
            rig.pending(chunks = 3)
            testScheduler.advanceUntilIdle()
            job.cancel()
            seen.map { it.shouldNotBeNull().eligible } shouldContainExactly listOf(0, 1, 1)
            seen.last().shouldNotBeNull().generation.chunksPending shouldBe 3
        }
    }

    // --- no es una medida ---

    "ninguno de los tres casos de uso recibe un puerto que escriba sesiones, respuestas o el adaptativo" {
        val allowed: Set<Class<*>> = setOf(
            ObserveTextOverview::class.java,
            BookQuizRepository::class.java,
            BookGenerationStatus::class.java,
            IdSource::class.java,
            SeedSource::class.java,
            Clock::class.java,
        )
        listOf(StartBookQuiz::class.java, CompleteBookQuiz::class.java, ObserveBookQuizOffer::class.java)
            .flatMap { it.constructors.toList() }
            .flatMap { it.parameterTypes.toList() }
            .forAll { it shouldBeIn allowed }
    }
})

/**
 * Un libro propio de dos capítulos, «Uno» (`c0`: `k0` y `k1`) y «Dos» (`c1`: `k2` y `k3`), sin nada
 * leído, con los repositorios de mentira y los tres casos de uso sobre ellos.
 */
private class BookQuizRig(
    access: RemoteModelAccess = RemoteModelAccess.READY,
) {
    val sessions = FakeSessionRepository()
    val texts = FakeTextRepository(sessions)
    val quizzes = FakeBookQuizRepository()
    val generation = FakeBookGenerationStatus(BookGeneration.idle(access))
    val clock = MutableClock(Instant.parse("2026-09-30T10:00:00Z"))
    val seeds = CountingSeeds()
    val overview = ObserveTextOverview(texts, sessions)
    val start = StartBookQuiz(overview, quizzes, generation, CountingIds("quiz"), seeds, clock)
    val complete = CompleteBookQuiz(quizzes, clock)
    val offers = ObserveBookQuizOffer(overview, quizzes, generation)
    private var readings = 0

    init {
        val chapters = listOf(
            segment("c0", "b", SegmentKind.CHAPTER, 0, 0, 200, "Uno"),
            segment("c1", "b", SegmentKind.CHAPTER, 1, 200, 400, "Dos"),
        )
        val chunks = (0 until 4).map { segment("k$it", "b", SegmentKind.CHUNK, it, it * 100, (it + 1) * 100) }
        texts.put(text("b"), "x".repeat(400), chunks + chapters)
    }

    /** Lee enteros los trozos [chunkIds], cada uno en su sesión y un minuto después de la anterior. */
    suspend fun read(vararg chunkIds: String) {
        chunkIds.forEach {
            readings++
            sessions.create(session("s$readings", "b", it, 1_000L * readings, completed = true))
        }
        clock.advance(Duration.ofMinutes(1))
    }

    fun pending(
        chunks: Int,
        access: RemoteModelAccess = RemoteModelAccess.READY,
        problem: QueueProblem? = null,
        attempted: Boolean = problem != null,
    ) {
        generation.state.value = BookGeneration(
            chunksPending = chunks,
            chaptersPending = 0,
            bookPending = false,
            chunksWithoutBody = 0,
            lastProblem = problem,
            attempted = attempted,
            access = access,
        )
    }
}

/**
 * Uno del capítulo «Uno» (`c0`) sin entregar, creado en [at], con los recuentos que tiene el del libro tras
 * `read("k0", "k1")`: así lo único que lo distingue del del libro es su alcance.
 */
private suspend fun FakeBookQuizRepository.chapterQuiz(
    id: String,
    at: Instant,
): BookQuizRecord {
    val quiz = BookQuizRecord(
        id = id, textId = "b", seed = 9L, selectionId = "book_quiz_chapter_v1", createdAt = at,
        completedAt = null, bookFinished = false, chunksRead = 2, chunkCount = 4, chunksPending = 0,
        scope = BookQuizScope.CHAPTER, chapterSegmentId = "c0",
    )
    val item = BookQuizItemRecord(
        quizId = id, orderIndex = 0, questionId = "q-k0a", questionSetId = "set", level = SummaryLevel.CHUNK,
        chapterSegmentId = "c0", chapterOrder = 0, chapterLabel = "Uno", evidenceSegmentId = "k0",
        type = QuestionType.INFERENCE, stem = "¿Por qué?", options = listOf("w", "x", "y", "z"),
        optionOrder = listOf(0, 1, 2, 3), correctIndex = 0, sourceCharStart = null, sourceCharEnd = null,
    )
    create(quiz, listOf(item))
    return quiz
}

/** Un cuestionario de [quizId] ya creado, con cuatro preguntas de dos capítulos y del libro. */
private suspend fun FakeBookQuizRepository.seedQuiz(quizId: String = "q1"): BookQuizRecord {
    val quiz = BookQuizRecord(
        id = quizId, textId = "b", seed = 5L, selectionId = BookQuizSelection.ID,
        createdAt = Instant.parse("2026-09-30T09:00:00Z"), completedAt = null, bookFinished = true,
        chunksRead = 4, chunkCount = 4, chunksPending = 0,
    )

    fun item(
        index: Int,
        level: SummaryLevel,
        chapter: Int?,
        correct: Int,
    ) = BookQuizItemRecord(
        quizId = quizId, orderIndex = index, questionId = "p$index", questionSetId = "set", level = level,
        chapterSegmentId = chapter?.let { "c$it" }, chapterOrder = chapter,
        chapterLabel = chapter?.let { "Cap $it" }.orEmpty(), evidenceSegmentId = null,
        type = QuestionType.INFERENCE, stem = "¿$index?",
        options = listOf("w", "x", "y", "z"), optionOrder = listOf(1, 2, 3, 0), correctIndex = correct,
        sourceCharStart = null, sourceCharEnd = null,
    )
    create(
        quiz,
        listOf(
            item(0, SummaryLevel.CHUNK, 0, correct = 2),
            item(1, SummaryLevel.CHUNK, 0, correct = 3),
            item(2, SummaryLevel.CHAPTER, 1, correct = 0),
            item(3, SummaryLevel.BOOK, null, correct = 1),
        ),
    )
    return quiz
}
