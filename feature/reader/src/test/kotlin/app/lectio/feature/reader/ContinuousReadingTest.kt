package app.lectio.feature.reader

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.BookContext
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookPlace
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.ChapterQuizSelection
import app.lectio.domain.RecordBlock
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SessionLifecycle
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.time.Instant

/**
 * Las decisiones puras de la lectura de corrido (fase 9): cuándo va de corrido, cuándo sale la tarjeta del
 * capítulo, qué suma el resumen de la tanda y con qué regla ofrece el cuestionario del libro; y, desde la fase
 * 11, el del último capítulo terminado (G609 y G632).
 */
class ContinuousReadingTest : StringSpec({
    val table = LevelTable()

    "va de corrido si se pide, sin nivel y sobre un texto propio; un curado o una lectura con nivel, nunca" {
        val own = text(curated = false)
        val curated = text(curated = true)
        // pedido, nivel, texto → de corrido
        val rows = listOf(
            Triple(true, null, own) to true,
            Triple(true, null, curated) to false,
            Triple(true, table[3], own) to false,
            Triple(false, null, own) to false,
            Triple(false, null, curated) to false,
        )
        rows.forEach { (input, expected) ->
            val (requested, level, text) = input
            withClue("pedido $requested, nivel ${level?.id}, curado ${text.isCurated}") {
                ContinuousReading.applies(requested, level, text) shouldBe expected
            }
        }
    }

    "la tarjeta del capítulo sale solo al empezar el primer trozo de un capítulo con título por su palabra 0" {
        val opening = book(label = "La memoria", first = true)
        ContinuousReading.chapterCard(opening, openingWord = 0) shouldBe "La memoria"
        // retomar a mitad del trozo no abre nada
        ContinuousReading.chapterCard(opening, openingWord = 37).shouldBeNull()
        // un trozo a mitad de capítulo
        ContinuousReading.chapterCard(book(label = "La memoria", first = false), openingWord = 0).shouldBeNull()
        // un capítulo sin título no se nombra: tampoco uno de blancos
        ContinuousReading.chapterCard(book(label = "", first = true), openingWord = 0).shouldBeNull()
        ContinuousReading.chapterCard(book(label = "  ", first = true), openingWord = 0).shouldBeNull()
        // sin lugar en el libro (el texto entero)
        ContinuousReading.chapterCard(null, openingWord = 0).shouldBeNull()
    }

    "el resumen suma las palabras y el tiempo de todas las sesiones, y el WPM sale de las sumas, no de la media" {
        // dos trozos enteros y uno parado muy pronto: la media de los WPM pesaría igual el parado
        val sessions = listOf(
            session("s1", words = 150, millis = 30_000, completed = true),
            session("s2", words = 150, millis = 45_000, continuedToEnd = true),
            session("s3", words = 10, millis = 1_000),
        )
        val summary = ContinuousReading.summary("t", sessions, place = null, bookFinished = false)

        summary.textId shouldBe "t"
        summary.wordsPresented shouldBe 310
        summary.activeMillis shouldBe 76_000L
        val wpm = summary.achievedWpm.shouldNotBeNull()
        wpm shouldBe (310 * 60_000.0 / 76_000 plusOrMinus 1e-9)
        val meanOfRates = sessions.map { RecordBlock.wpm(it.wordsPresented, it.activeMillis * 1_000_000) }.average()
        wpm shouldNotBe (meanOfRates plusOrMinus 1.0)
        // la completa y la continuación terminada dejan su trozo leído; la parada, no
        summary.chunksFinished shouldBe 2
        summary.place.shouldBeNull()
        summary.reachedBookEnd shouldBe false
        summary.chunksLeft shouldBe 0
        // la oferta del libro llega después, y solo al final
        summary.offerBookQuiz shouldBe false
        summary.bookQuizTurnedOff shouldBe false
    }

    "propiedad: el resumen es la suma de sus sesiones, y los trozos terminados, las que dejaron el suyo leído" {
        val rows = Arb.bind(Arb.int(0..2_000), Arb.long(0L..600_000L), Arb.int(0..2)) { words, millis, end ->
            Triple(words, millis, end)
        }
        checkAll(PropTestConfig(seed = SEED), Arb.list(rows, 0..30)) { parts ->
            val sessions = parts.mapIndexed { i, (words, millis, end) ->
                session("s$i", words, millis, completed = end == 1, continuedToEnd = end == 2)
            }
            val summary = ContinuousReading.summary("t", sessions, place = null, bookFinished = false)
            val words = parts.sumOf { it.first }
            val millis = parts.sumOf { it.second }
            summary.wordsPresented shouldBe words
            summary.activeMillis shouldBe millis
            // sin palabras o sin tiempo no hay WPM que dar (docs/00 P1): null, nunca un 0 que parezca medido
            val expected = if (words == 0 || millis <= 0L) {
                null
            } else {
                RecordBlock.wpm(words, millis * RecordBlock.NANOS_PER_MILLI)
            }
            summary.achievedWpm shouldBe expected
            summary.chunksFinished shouldBe parts.count { it.third != 0 }
        }
    }

    "una tanda que no presentó ninguna palabra no tiene WPM: null y no un 0 que se leería como medido (P1)" {
        // se paró en la cuenta atrás del primer trozo: la sesión se cerró sin palabras ni tiempo activo
        val stopped = ContinuousReading.summary("t", listOf(session("s1", words = 0, millis = 0)), null, false)
        stopped.wordsPresented shouldBe 0
        stopped.activeMillis shouldBe 0L
        stopped.achievedWpm.shouldBeNull()
        // ni sin sesiones
        ContinuousReading.summary("t", emptyList(), place = null, bookFinished = false).achievedWpm.shouldBeNull()
        // con palabras pero sin tiempo activo tampoco hay velocidad que dar
        ContinuousReading.summary("t", listOf(session("s1", words = 12, millis = 0)), null, false)
            .achievedWpm.shouldBeNull()
        // y con una sola palabra en un tiempo, sí
        ContinuousReading.summary("t", listOf(session("s1", words = 1, millis = 240)), null, false)
            .achievedWpm.shouldNotBeNull() shouldBe (250.0 plusOrMinus 1e-9)
    }

    "el lugar dice «terminado» solo con el libro terminado, y sin terminar nunca llega al 100 % (H13)" {
        // el final del último trozo: `placeAt` da terminado y 100 aunque falten trozos anteriores
        val end = BookPlace(chapterLabel = "El olvido", page = 300, pageCount = 300, percent = 100, finished = true)

        val finished = ContinuousReading.summary("t", emptyList(), end, bookFinished = true, reachedBookEnd = true)
        finished.place shouldBe BookPlaceLabel("El olvido", 300, 300, percent = 100, finished = true)
        finished.bookFinished shouldBe true
        finished.reachedBookEnd shouldBe true
        finished.chunksLeft shouldBe 0

        val gaps = ContinuousReading.summary(
            textId = "t",
            sessions = emptyList(),
            place = end,
            bookFinished = false,
            reachedBookEnd = true,
            chunksLeft = 2,
        )
        gaps.place shouldBe BookPlaceLabel("El olvido", 300, 300, percent = 99, finished = false)
        gaps.bookFinished shouldBe false
        gaps.reachedBookEnd shouldBe true
        gaps.chunksLeft shouldBe 2

        // parado a mitad: el lugar tal cual, y los trozos que faltan no se cuentan
        val middle = BookPlace(chapterLabel = "", page = null, pageCount = null, percent = 44, finished = false)
        val stopped = ContinuousReading.summary("t", emptyList(), middle, bookFinished = false, chunksLeft = 5)
        stopped.place shouldBe BookPlaceLabel("", null, null, percent = 44, finished = false)
        stopped.reachedBookEnd shouldBe false
        stopped.chunksLeft shouldBe 0
    }

    "el cuestionario del libro sigue la regla de la ficha: el botón si se ve, la línea de apagado si podría verse" {
        val base = ContinuousReading.summary("t", emptyList(), place = null, bookFinished = true, reachedBookEnd = true)
        // elegible, acceso, preguntas → botón, línea
        val rows = listOf(
            Triple(true, RemoteModelAccess.READY, 0) to (true to false),
            // encendida sin dejar enviar todavía: la ficha la enseña, y el cuestionario dice por qué espera
            Triple(true, RemoteModelAccess.NOT_CONFIRMED, 0) to (true to false),
            Triple(true, RemoteModelAccess.NO_SERVER, 0) to (true to false),
            // apagada y sin nada: la línea que dice dónde se enciende, no un botón que no lleva a nada (H10)
            Triple(true, RemoteModelAccess.OFF, 0) to (false to true),
            // apagada con preguntas de antes: son del libro y ya están
            Triple(true, RemoteModelAccess.OFF, 4) to (true to false),
            // un texto que no va al PC: nada, porque encenderla no cambiaría nada (H11)
            Triple(false, RemoteModelAccess.READY, 0) to (false to false),
            Triple(false, RemoteModelAccess.OFF, 0) to (false to false),
        )
        rows.forEach { (input, expected) ->
            val (eligible, access, questions) = input
            withClue("elegible $eligible, acceso $access, preguntas $questions") {
                val summary = ContinuousReading.withBookQuiz(base, offer(eligible, access, questions))
                (summary.offerBookQuiz to summary.bookQuizTurnedOff) shouldBe expected
            }
        }
        // sin oferta —la consulta falló—, el resumen como estaba
        ContinuousReading.withBookQuiz(base, null) shouldBe base
    }

    "el cuestionario del capítulo sale solo con sus preguntas listas: nunca por visible ni sin oferta (G632)" {
        val base = ContinuousReading.summary("t", emptyList(), place = null, bookFinished = false)
        // sin capítulo terminado, o con una oferta que no llegó: como estaba (null no es «listo», D1-d)
        ContinuousReading.withChapterQuiz(base, null) shouldBe base
        ContinuousReading.withChapterQuiz(base, FinishedChapter("c1", "La memoria", offer = null)) shouldBe base
        // acceso, preguntas del capítulo, trozos leídos del capítulo → se ofrece
        val rows = listOf(
            Triple(RemoteModelAccess.READY, 6, 2) to true,
            // con la función apagada y preguntas de antes: están, y `StartBookQuiz` las usa
            Triple(RemoteModelAccess.OFF, 6, 2) to true,
            // encendida y sin ninguna todavía: la ficha enseñaría la tarjeta (`visible`), y aquí no hay nada
            Triple(RemoteModelAccess.READY, 0, 2) to false,
            Triple(RemoteModelAccess.NOT_CONFIRMED, 0, 2) to false,
            Triple(RemoteModelAccess.NO_SERVER, 0, 2) to false,
            Triple(RemoteModelAccess.OFF, 0, 2) to false,
            // nada leído del capítulo
            Triple(RemoteModelAccess.READY, 0, 0) to false,
        )
        rows.forEach { (input, ready) ->
            val (access, questions, read) = input
            val offer = chapterOffer(access, questions, chunksRead = read)
            withClue("acceso $access, preguntas $questions, leídos $read, visible ${offer.visible}") {
                val summary = ContinuousReading.withChapterQuiz(base, FinishedChapter("c1", " La memoria ", offer))
                if (ready) {
                    summary shouldBe base.copy(chapterQuiz = SittingChapterQuiz("c1", "La memoria", offer.quizSize))
                } else {
                    summary shouldBe base
                }
            }
        }
        // el caso que G632 corta: la tarjeta de la ficha se vería, y el resumen no ofrece nada
        chapterOffer(RemoteModelAccess.READY, questions = 0, chunksRead = 2).visible shouldBe true
    }

    "el número del capítulo es el del cuestionario que se empezaría, y ninguno si se retoma uno empezado" {
        val base = ContinuousReading.summary("t", emptyList(), place = null, bookFinished = false)
        // nueve listas y un cuestionario de ocho como mucho (`ChapterQuizSelection.TARGET`): se promete el ocho
        val many = chapterOffer(RemoteModelAccess.READY, questions = 9, chunksRead = 2, quizSize = 8)
        ContinuousReading.withChapterQuiz(base, FinishedChapter("c1", "La memoria", many))
            .chapterQuiz shouldBe SittingChapterQuiz("c1", "La memoria", questions = 8)
        // uno empezado sobre lo leído de hoy: «Empezar» lo retoma con las suyas, que la oferta no cuenta
        val open = chapterOffer(RemoteModelAccess.READY, questions = 0, chunksRead = 2, open = true)
        open.unavailable.shouldBeNull()
        ContinuousReading.withChapterQuiz(base, FinishedChapter("c1", "La memoria", open))
            .chapterQuiz shouldBe SittingChapterQuiz("c1", "La memoria", questions = 0)
        // un capítulo sin título se queda sin título: la pantalla lo nombra como lo que va antes del primero
        ContinuousReading.withChapterQuiz(base, FinishedChapter("c0", "  ", many))
            .chapterQuiz shouldBe SittingChapterQuiz("c0", "", questions = 8)
    }
})

private const val SEED = 20_260_930L

/** Un texto propio o curado, con lo justo para decidir. */
private fun text(curated: Boolean) = TextRecord(
    id = "t", title = "La memoria", author = null, source = TextSource.PASTED, originalUri = null,
    contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER, wordCount = 450, charCount = 0, syllableCount = 0, sentenceCount = 45,
    paragraphCount = 9, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
    meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
    ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
    isCurated = curated,
)

/** El contexto de un trozo en su libro: solo importan la etiqueta y si abre el capítulo. */
private fun book(
    label: String,
    first: Boolean,
) = BookContext(
    chapterId = "c",
    chapterLabel = label,
    firstChunkOfChapter = first,
    wordsBefore = if (first) 0 else 150,
    chunkWords = 150,
    totalWords = 450,
    pageMap = null,
    pageCount = null,
)

/** La oferta de la ficha con lo que decide si se ve: el texto, el acceso y cuántas preguntas hay. */
private fun offer(
    eligible: Boolean,
    access: RemoteModelAccess,
    questions: Int,
) = BookQuizOffer(
    textId = "t",
    textEligible = eligible,
    eligible = questions,
    quizSize = questions,
    chunksRead = 3,
    chunkCount = 3,
    bookFinished = true,
    generation = BookGeneration.idle(access),
    openQuiz = null,
    lastCompleted = null,
)

/**
 * La oferta del cuestionario del capítulo `c1` (G631): sus preguntas, sus trozos leídos de dos y, con [open],
 * uno empezado sobre lo leído de hoy. [quizSize] es el de un cuestionario empezado ahora, como mucho
 * `ChapterQuizSelection.TARGET`; por defecto, todas.
 */
private fun chapterOffer(
    access: RemoteModelAccess,
    questions: Int,
    chunksRead: Int,
    quizSize: Int = questions,
    open: Boolean = false,
) = BookQuizOffer(
    textId = "t",
    textEligible = true,
    eligible = questions,
    quizSize = quizSize,
    chunksRead = chunksRead,
    chunkCount = 2,
    bookFinished = false,
    generation = BookGeneration.idle(access),
    openQuiz = if (open) openChapterQuiz(chunksRead) else null,
    lastCompleted = null,
)

/** Un cuestionario del capítulo `c1` empezado y sin entregar, sobre [chunksRead] trozos leídos de dos. */
private fun openChapterQuiz(chunksRead: Int) = BookQuizRecord(
    id = "q1",
    textId = "t",
    seed = SEED,
    selectionId = ChapterQuizSelection.ID,
    createdAt = Instant.EPOCH,
    completedAt = null,
    bookFinished = false,
    chunksRead = chunksRead,
    chunkCount = 2,
    chunksPending = 0,
    scope = BookQuizScope.CHAPTER,
    chapterSegmentId = "c1",
)

/** Una sesión de trozo cerrada de una tanda, con sus palabras y su tiempo. */
private fun session(
    id: String,
    words: Int,
    millis: Long,
    completed: Boolean = false,
    continuedToEnd: Boolean = false,
) = SessionRecord(
    id = id, profileId = SessionLifecycle.LOCAL_PROFILE, startedAt = Instant.EPOCH, endedAt = Instant.EPOCH,
    mode = ReadingMode.RSVP, textId = "t", segmentId = "k-$id", levelId = null, plannedBy = SessionOrigin.FREE,
    role = SessionRole.STANDARD.name, experimentRunId = null, experimentArm = null,
    textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.5, difficultyFormulaId = "DIFFICULTY_1",
    wordsPresented = words, charsPresented = words * 5, syllablesPresented = words * 2, activeMillis = millis,
    nominalWpm = 300, nominalMillis = millis, achievedWpm = RecordBlock.wpm(words, millis * 1_000_000),
    comprehension = null, comprehensionCorrected = null, effectiveWpm = null,
    scoreFormulaId = SessionLifecycle.NO_SCORE, retentionImmediate = null, backtrackCount = 0, pauseCount = 0,
    speedAdjustCount = 0, completed = completed, timingValid = true, extractionQualityLow = false,
    powerSaveActive = false, excludedFromAnalysis = !completed, timingJitterP95Nanos = 0,
    displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
    config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
    continuedToEnd = continuedToEnd, sittingId = "tanda",
)
