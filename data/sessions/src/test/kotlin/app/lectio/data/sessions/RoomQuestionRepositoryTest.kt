package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.domain.ScoringAnswer
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo único con criterio del repositorio: [RoomQuestionRepository.persist] es idempotente y **no
 * reescribe un conjunto que ya tiene respuestas**. Si eso fallara, recargar el corpus con una
 * revisión nueva le cambiaría las preguntas a una sesión ya respondida y convertiría una medida
 * en otra cosa sin decirlo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomQuestionRepositoryTest {

    private lateinit var db: LectioDatabase
    private lateinit var repository: RoomQuestionRepository

    private val clock = Clock.fixed(Instant.parse("2026-09-20T10:00:00Z"), ZoneOffset.UTC)

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).build()
        repository = RoomQuestionRepository(db.questionDao(), db.answerDao(), clock)
    }

    @After
    fun tearDown() = db.close()

    private fun set(
        variant: String = "A",
        stems: List<String> = listOf("¿Qué le pasa a la tubería con los años?", "¿Y al terreno de alrededor?"),
    ) = GeneratedQuestionSet(
        segmentHash = "hash-1",
        generatorId = GeneratorIds.CURATED,
        generatorVersion = "1.2",
        qualityTier = QualityTier.A,
        language = "es",
        variant = variant,
        questions = stems.map { stem ->
            GeneratedQuestion(
                type = QuestionType.LITERAL,
                stem = stem,
                options = listOf("Sobresale más", "Se hunde", "Se inclina", "Se oxida"),
                correctIndex = 0,
            )
        },
    )

    @Test
    fun `guardar dos veces el mismo conjunto no lo duplica`() = runTest {
        val primero = repository.persist(set(), segmentId = "seg-1")
        val segundo = repository.persist(set(), segmentId = "seg-1")

        segundo.set.id shouldBe primero.set.id
        repository.setsFor("hash-1") shouldHaveSize 1
        segundo.questions.map { it.id } shouldBe primero.questions.map { it.id }
    }

    @Test
    fun `un conjunto ya respondido no se reescribe aunque cambien las preguntas`() = runTest {
        val guardado = repository.persist(set(), segmentId = "seg-1")
        repository.saveAnswers(
            listOf(
                AnswerRecord(
                    sessionId = "ses-1",
                    blockId = "blk-1",
                    questionId = guardado.questions.first().id,
                    selectedIndex = 0,
                    isCorrect = true,
                    responseMillis = 4_200,
                    confidence = 3,
                    delayBucket = DelayBucket.IMMEDIATE,
                ),
            ),
        )

        val revisado = set(stems = listOf("Un enunciado distinto del de antes", "Y otro más"))
        val despues = repository.persist(revisado, segmentId = "seg-1")

        despues.questions.first().stem shouldBe guardado.questions.first().stem
    }

    @Test
    fun `un conjunto sin respuestas si se actualiza al recargar el corpus`() = runTest {
        repository.persist(set(), segmentId = "seg-1")

        val revisado = set(stems = listOf("Un enunciado corregido en la revisión", "Y otro más"))
        val despues = repository.persist(revisado, segmentId = "seg-1")

        despues.questions.first().stem shouldBe "Un enunciado corregido en la revisión"
    }

    @Test
    fun `una variante con una sola respuesta deja de estar sin usar`() = runTest {
        // La regla de oro de docs/06 1: el lector recuerda la pregunta, no el texto.
        val a = repository.persist(set(variant = "A"), segmentId = "seg-1")
        repository.persist(set(variant = "B"), segmentId = "seg-1")

        repository.unusedSetsFor("hash-1") shouldHaveSize 2

        repository.saveAnswers(
            listOf(
                AnswerRecord(
                    sessionId = "ses-1",
                    blockId = null,
                    questionId = a.questions.first().id,
                    selectedIndex = 1,
                    isCorrect = false,
                    responseMillis = 3_000,
                    confidence = null,
                    delayBucket = DelayBucket.IMMEDIATE,
                ),
            ),
        )

        repository.unusedSetsFor("hash-1").map { it.set.variant } shouldBe listOf("B")
    }

    @Test
    fun `las respuestas se recuperan por sesion y por bloque`() = runTest {
        val guardado = repository.persist(set(), segmentId = "seg-1")
        val answer = AnswerRecord(
            sessionId = "ses-1",
            blockId = "blk-1",
            questionId = guardado.questions.first().id,
            selectedIndex = null,
            isCorrect = false,
            responseMillis = 0,
            confidence = null,
            delayBucket = DelayBucket.HOURS_24,
        )
        repository.saveAnswers(listOf(answer))

        // sin answeredAt, la fecha de guardarla (v7): ninguna fila nueva queda sin ella
        val saved = answer.copy(answeredAt = clock.instant())
        repository.answersOf("ses-1") shouldBe listOf(saved)
        repository.answersOfBlock("blk-1") shouldBe listOf(saved)
        repository.answersOfBlock("blk-2").shouldBeEmpty()
    }

    @Test
    fun `una respuesta guarda el paso de lectura del que pregunta y cuando se respondio`() = runTest {
        val guardado = repository.persist(set(), segmentId = "seg-1")
        val answeredAt = Instant.parse("2026-09-20T09:58:30Z")
        val answer = AnswerRecord(
            sessionId = "ses-1",
            blockId = null,
            questionId = guardado.questions.first().id,
            selectedIndex = 2,
            isCorrect = false,
            responseMillis = 5_100,
            confidence = 2,
            delayBucket = DelayBucket.MIN_10,
            stepIndex = 3,
            answeredAt = answeredAt,
        )
        repository.saveAnswers(listOf(answer))
        // el instante que trae se respeta: solo se pone el de guardar cuando no trae ninguno
        repository.answersOf("ses-1") shouldBe listOf(answer)
        // por defecto, el paso 0: el único de una sesión de un texto
        AnswerRecord("s", null, "q", 0, true, 1_000, null, DelayBucket.IMMEDIATE).stepIndex shouldBe 0
    }

    @Test
    fun `las respuestas que puntuan son las inmediatas de la sesion sin la trampa`() = runTest {
        // tres ítems y una trampa (docs/06 §3.1): el peso de la observación son los que puntúan
        val conTrampa = set().copy(
            questions = set(stems = listOf("Uno", "Dos", "Tres")).questions +
                GeneratedQuestion(
                    type = QuestionType.LITERAL,
                    stem = "¿Qué decía el texto sobre el puente?",
                    options = listOf("No lo mencionaba", "Que era de hierro", "Que era nuevo", "Que se cayó"),
                    correctIndex = 0,
                    isTrap = true,
                ),
        )
        val guardado = repository.persist(conTrampa, segmentId = "seg-1")
        fun answer(
            question: Int,
            session: String = "ses-1",
            bucket: DelayBucket = DelayBucket.IMMEDIATE,
        ) = AnswerRecord(
            sessionId = session,
            blockId = null,
            questionId = guardado.questions[question].id,
            selectedIndex = 0,
            isCorrect = true,
            responseMillis = 1_000,
            confidence = null,
            delayBucket = bucket,
        )
        repository.saveAnswers(
            listOf(
                answer(0),
                answer(1),
                answer(2),
                answer(3), // la trampa no puntúa
                answer(0, bucket = DelayBucket.HOURS_24), // una sonda de retención no dice cómo se leyó
                answer(0, session = "ses-2"), // otra sesión
            ),
        )

        repository.scoringAnswerCount("ses-1") shouldBe 3
        repository.scoringAnswerCount("ses-2") shouldBe 1
        repository.scoringAnswerCount("ses-3") shouldBe 0
    }

    @Test
    fun `las respuestas que puntuan de un paso son las inmediatas que cuelgan de el, con su tipo y su k`() = runTest {
        // dos lecturas de una sesión con plan, cada una con su conjunto (docs/fase-6-diseno.md §5)
        fun twoTypes(hash: String) = set().copy(
            segmentHash = hash,
            questions = listOf(
                GeneratedQuestion(QuestionType.MAIN_IDEA, "¿De qué trata?", listOf("a", "b", "c"), 0),
                GeneratedQuestion(QuestionType.DETAIL, "¿Cuántos eran?", listOf("a", "b", "c", "d"), 1),
                GeneratedQuestion(
                    QuestionType.LITERAL,
                    "¿Qué decía del puente?",
                    listOf("a", "b", "c", "d"),
                    0,
                    isTrap = true,
                ),
            ),
        )
        val first = repository.persist(twoTypes("hash-paso-3"), segmentId = "seg-3")
        val second = repository.persist(twoTypes("hash-paso-5"), segmentId = "seg-5")
        fun answer(
            question: String,
            step: Int?,
            correct: Boolean = true,
            bucket: DelayBucket = DelayBucket.IMMEDIATE,
            session: String = "plan",
        ) = AnswerRecord(session, null, question, 0, correct, 1_000, null, bucket, stepIndex = step)
        repository.saveAnswers(
            listOf(
                // guardadas al revés de su orden, para ver que salen en el de sus preguntas
                answer(first.questions[1].id, step = 3, correct = false),
                answer(first.questions[0].id, step = 3),
                answer(first.questions[2].id, step = 3), // la trampa no puntúa
                answer(first.questions[0].id, step = 3, bucket = DelayBucket.MIN_10), // la retención tampoco
                answer(second.questions[0].id, step = 5),
                answer(second.questions[1].id, step = 5),
                answer(second.questions[0].id, step = 3, session = "otra"), // otra sesión
            ),
        )

        repository.scoringAnswersOf("plan", 3) shouldBe listOf(
            ScoringAnswer(QuestionType.MAIN_IDEA, isCorrect = true, optionCount = 3),
            ScoringAnswer(QuestionType.DETAIL, isCorrect = false, optionCount = 4),
        )
        repository.scoringAnswersOf("plan", 5) shouldHaveSize 2
        repository.scoringAnswersOf("plan", 4).shouldBeEmpty()
        repository.scoringAnswersOf("otra", 3) shouldHaveSize 1
        withClue("una sesión de un texto: todas del paso 0, las mismas que cuenta scoringAnswerCount") {
            repository.saveAnswers(listOf(answer(first.questions[0].id, step = 0, session = "texto")))
            repository.scoringAnswersOf("texto", 0).size shouldBe repository.scoringAnswerCount("texto")
        }
    }
}
