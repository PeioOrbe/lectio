package app.lectio.feature.reader

import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.UserPreferences
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.ChapterEntry
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.StoredBookQuestion
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Las preguntas del capítulo en el resumen de una tanda de corrido (fase 11, G609, G632 y G633), de punta a punta
 * con el arnés de [ReaderRig]: un libro de dos capítulos de dos trozos cada uno, «La memoria» y «El olvido», con
 * las preguntas que el modelo del PC ya dejó listas.
 *
 * - El resumen ofrece el cuestionario del **último capítulo que la tanda dejó leído entero**, buscado por los
 *   trozos que la tanda dejó leídos, del último al primero (G633), y no el del último trozo, que puede estar a
 *   medias; con el número de preguntas del cuestionario que se empezaría.
 * - Solo si sus preguntas están listas (G632): con la función encendida y ninguna todavía, nada.
 * - Su botón abre el cuestionario de ese capítulo por la navegación, una sola vez y uno solo de los dos.
 * - Un texto sin capítulos no tiene cuestionario de capítulo, y una tanda que no dejó ningún trozo leído no
 *   ofrece ninguno, aunque haya un capítulo leído de antes con sus preguntas.
 */
class ReaderChapterQuizTest : StringSpec({
    "al parar, el resumen ofrece el último capítulo terminado y no el del último trozo, y su botón lo abre (G633)" {
        readerTest(CHAPTER_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.importBook(TWO_CHAPTERS)
            val (memory, oblivion) = rig.chaptersOf(text.id)
            rig.bookQuizzes = ReadyQuestions(questionsOf(memory, atChapter = 4) + questionsOf(oblivion, atChapter = 4))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            // los dos trozos de «La memoria» y el primero de «El olvido», y se para a mitad del segundo
            repeat(3) { rig.readThrough(vm) }
            rig.stopAfterAWhile(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.chunksFinished shouldBe 3
            // «El olvido» tiene lista la pregunta de su primer trozo, pero no está leído entero: se ofrece «La
            // memoria», con cuatro de capítulo (tope de 3) y una de cada uno de sus dos trozos
            summary.chapterQuiz shouldBe SittingChapterQuiz(memory.id(), "La memoria", questions = 5)

            // un doble toque, y el del libro durante el fundido: un solo cuestionario, el del capítulo (R6)
            rig.send(vm, ReaderIntent.OpenChapterQuiz, ReaderIntent.OpenChapterQuiz, ReaderIntent.OpenBookQuiz)
            rig.quizEvents() shouldContainExactly listOf(ReaderEvent.OpenBookQuiz(text.id, memory.id()))
        }
    }

    "sin las preguntas del capítulo listas no se ofrece, aunque la función esté encendida (G632)" {
        readerTest(CHAPTER_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.importBook(TWO_CHAPTERS)
            val (_, oblivion) = rig.chaptersOf(text.id)
            // las de «La memoria» esperan todavía al PC; las de «El olvido» están, pero no se ha terminado
            rig.bookQuizzes = ReadyQuestions(questionsOf(oblivion, atChapter = 4))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            repeat(3) { rig.readThrough(vm) }
            rig.stopAfterAWhile(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.chunksFinished shouldBe 3
            summary.chapterQuiz.shouldBeNull()
            // sin oferta, el botón no existe, y si llegara la intención no pide nada
            rig.send(vm, ReaderIntent.OpenChapterQuiz)
            rig.quizEvents().shouldBeEmpty()
        }
    }

    "al final del libro se ofrecen el del libro y el del último capítulo, y solo se abre uno de los dos" {
        readerTest(CHAPTER_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.importBook(TWO_CHAPTERS)
            val (memory, oblivion) = rig.chaptersOf(text.id)
            rig.bookQuizzes = ReadyQuestions(questionsOf(memory, atChapter = 4) + questionsOf(oblivion, atChapter = 4))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            repeat(3) { rig.readThrough(vm) }
            rig.go(vm)
            rig.toEnd(vm)

            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary
            summary.bookFinished shouldBe true
            summary.offerBookQuiz shouldBe true
            summary.chapterQuiz shouldBe SittingChapterQuiz(oblivion.id(), "El olvido", questions = 5)

            rig.send(vm, ReaderIntent.OpenBookQuiz, ReaderIntent.OpenChapterQuiz)
            rig.quizEvents() shouldContainExactly listOf(ReaderEvent.OpenBookQuiz(text.id, chapterSegmentId = null))
        }
    }

    "un texto sin capítulos no tiene cuestionario de capítulo: ni al parar ni al final del libro" {
        readerTest(CHAPTER_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.import(NO_CHAPTERS)
            val whole = rig.progressOf(text.id).shouldNotBeNull().overview.chapters.single()
            whole.chapter.shouldBeNull()
            whole.chunks shouldHaveSize 2
            // las preguntas de sus trozos están listas: son del libro, no de ningún capítulo
            rig.bookQuizzes = ReadyQuestions(whole.chunks.map { onChunk(it.segment.id) })
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)
            rig.readThrough(vm)
            rig.stopAfterAWhile(vm)
            vm.sittingSummary().chunksFinished shouldBe 1
            vm.sittingSummary().chapterQuiz.shouldBeNull()

            // «Seguir leyendo» termina el segundo trozo, que es el último: el final del libro, terminado
            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            rig.go(vm)
            rig.toEnd(vm)
            val end = vm.sittingSummary()
            end.bookFinished shouldBe true
            end.chapterQuiz.shouldBeNull()
        }
    }

    "cuenta lo que la tanda dejó leído: con un trozo de antes sí, y sin ningún trozo terminado en la tanda, no" {
        readerTest(CHAPTER_PREFS) { rig ->
            rig.remoteAccess = RemoteModelAccess.READY
            val text = rig.importBook(TWO_CHAPTERS)
            val (memory, _) = rig.chaptersOf(text.id)
            rig.bookQuizzes = ReadyQuestions(questionsOf(memory, atChapter = 4))
            val vm = rig.viewModel()
            rig.open(vm, text.id, continuous = true)

            // primera tanda: el primer trozo de «La memoria», y parada a mitad del segundo
            rig.readThrough(vm)
            rig.stopAfterAWhile(vm)
            vm.sittingSummary().chapterQuiz.shouldBeNull()

            // segunda: termina el segundo como continuación y se para en «El olvido». «La memoria» queda leído
            // entero con un trozo de la tanda anterior, y es el último que esta tanda dejó terminado
            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            rig.readThrough(vm)
            rig.stopAfterAWhile(vm)
            vm.sittingSummary().chapterQuiz shouldBe SittingChapterQuiz(memory.id(), "La memoria", questions = 5)

            // tercera: no termina ningún trozo, y no ofrece nada aunque «La memoria» siga leído y con preguntas
            rig.send(vm, ReaderIntent.ContinueReading)
            rig.compile(vm)
            rig.stopAfterAWhile(vm)
            val third = vm.sittingSummary()
            third.chunksFinished shouldBe 0
            third.chapterQuiz.shouldBeNull()
            rig.quizEvents().shouldBeEmpty()
        }
    }
})

/**
 * Las preguntas del libro que el modelo del PC ya dejó listas, [stored], y ningún cuestionario empezado ni
 * entregado: lo que la oferta del lector lee de este puerto (`ObserveBookQuizOffer`).
 */
private class ReadyQuestions(
    private val stored: List<StoredBookQuestion>,
) : BookQuizRepository by untouched<BookQuizRepository>() {
    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> = flowOf(stored)

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> = flowOf(emptyList())
}

/** Los dos capítulos del libro de prueba en la ficha, cada uno con sus dos trozos. */
private suspend fun ReaderRig.chaptersOf(textId: String): List<ChapterEntry> {
    val chapters = progressOf(textId).shouldNotBeNull().overview.chapters
    chapters shouldHaveSize 2
    chapters.forEach { it.chunks shouldHaveSize 2 }
    return chapters
}

/** El segmento CHAPTER de un capítulo de la ficha. */
private fun ChapterEntry.id(): String = chapter.shouldNotBeNull().id

/** Lee el trozo que está en la cuenta atrás hasta el final, y mide el siguiente, que la tanda ya preparó. */
private fun ReaderRig.readThrough(vm: ReaderViewModel) {
    go(vm)
    toEnd(vm)
    compile(vm)
}

/** Empieza el trozo de la cuenta atrás, presenta un rato y para la tanda («¿Parar aquí?» confirmado). */
private fun ReaderRig.stopAfterAWhile(vm: ReaderViewModel) {
    go(vm)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
}

/** Los cuestionarios que el lector pidió a la navegación, sin los demás eventos. */
private fun ReaderRig.quizEvents(): List<ReaderEvent.OpenBookQuiz> = events.filterIsInstance<ReaderEvent.OpenBookQuiz>()

private fun ReaderViewModel.sittingSummary(): SittingSummary =
    uiState.value.shouldBeInstanceOf<ReaderUiState.SittingEnded>().summary

/**
 * Las preguntas listas de [chapter]: [atChapter] sobre el capítulo entero, que solo se preguntan con todos sus
 * trozos leídos, y una de cada uno de sus trozos.
 */
private fun questionsOf(
    chapter: ChapterEntry,
    atChapter: Int,
): List<StoredBookQuestion> {
    val chapterId = chapter.id()
    val wholeChapter = List(atChapter) { n ->
        StoredBookQuestion(question("$chapterId-$n"), chapterId, SegmentKind.CHAPTER)
    }
    return wholeChapter + chapter.chunks.map { onChunk(it.segment.id) }
}

/** Una pregunta lista sobre el trozo [chunkId]. */
private fun onChunk(chunkId: String) = StoredBookQuestion(question(chunkId), chunkId, SegmentKind.CHUNK)

/** Una pregunta que se puede preguntar (`BookQuizSelection.isAskable`): de inferencia, con cuatro opciones. */
private fun question(id: String) = QuestionRecord(
    id = "q-$id",
    questionSetId = "set-$id",
    orderIndex = 0,
    type = QuestionType.INFERENCE,
    stem = "¿Pregunta $id?",
    options = listOf("A $id", "B $id", "C $id", "D $id"),
    correctIndex = 1,
    optionCount = 4,
    sourceCharStart = null,
    sourceCharEnd = null,
    isTrap = false,
)

private const val FRAMES = 30

/** Trozos de 100 a 200 palabras: un capítulo de seis párrafos de 50 sale en dos de 150. */
private val CHAPTER_PREFS = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

/** Dos capítulos con título de seis párrafos cada uno: cuatro trozos, dos por capítulo. */
private val TWO_CHAPTERS = listOf("La memoria" to 6, "El olvido" to 6)

/** Un libro propio sin capítulos: seis párrafos, dos trozos y ningún segmento CHAPTER. */
private val NO_CHAPTERS = (0 until 6).joinToString("\n") { ReaderRig.bookParagraph(it) }
