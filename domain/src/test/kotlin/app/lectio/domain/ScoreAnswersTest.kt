package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe

/**
 * [ScoreAnswers] pondera los tipos con los pesos que congeló la sesión (docs/06 §6, docs/10 §81d), los
 * mismos con que el adaptativo junta las respuestas del par: con otros, un paso solo y un par del mismo
 * bucket quedarían en escalas distintas dentro de la misma curva.
 *
 * Y guarda las respuestas de una sesión **una sola vez** (docs/06 §6, docs/03 §2.5): `answer` no tiene clave
 * natural, así que un segundo cuestionario sobre la misma sesión —el que se restaura tras la muerte del
 * proceso, o un segundo ViewModel— duplicaba la tanda y contaba dos veces cada ítem. [ScoreAnswers.previous]
 * es lo que deja al cuestionario libre enseñar la corrección guardada en vez de volver a preguntar.
 */
class ScoreAnswersTest : StringSpec({

    "la comprensión pondera cada tipo con los pesos que se le pasan, los de la sesión" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        val selections = selectionsOf(stored, 0, 1)
        val score = ScoreAnswers(questions)

        // por defecto el literal pesa 1 y la idea principal 1,5: 1 de 2,5
        score(stored, selections, "s1", null, DEFAULT_WEIGHTS).comprehension.shouldNotBeNull().raw shouldBe
            (0.4 plusOrMinus 1e-12)
        // con el literal a 3 en esta sesión: 3 de 4,5
        val frozen = DEFAULT_WEIGHTS + (QuestionType.LITERAL to 3.0)
        score(stored, selections, "s2", null, frozen).comprehension.shouldNotBeNull().raw shouldBe
            (3.0 / 4.5 plusOrMinus 1e-12)
    }

    "corregir dos veces la misma sesión deja una sola tanda, y la segunda devuelve la primera sin guardar" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        val score = ScoreAnswers(questions)

        val first = score(stored, selectionsOf(stored, 0, 1), "s1", null, DEFAULT_WEIGHTS)
        // el segundo cuestionario responde otra cosa: acierta las dos
        val second = score(stored, selectionsOf(stored, 0, 0), "s1", null, DEFAULT_WEIGHTS)

        first.recorded shouldBe true
        withClue("una fila por pregunta: guardarlas dos veces contaría dos veces cada ítem (docs/06 §6)") {
            questions.answersOf("s1") shouldHaveSize 2
        }
        withClue("la segunda no guardó nada y dice lo que ya estaba guardado, no lo que acaba de responder") {
            second.recorded shouldBe false
            second.comprehension shouldBe first.comprehension
            second.answers shouldBe first.answers
        }
    }

    "una retención de la misma sesión no se confunde con la corrección inmediata" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        val score = ScoreAnswers(questions)

        score(stored, selectionsOf(stored, 0, 1), "s1", null, DEFAULT_WEIGHTS).recorded shouldBe true
        val retention =
            score(stored, selectionsOf(stored, 0, 0), "s1", null, DEFAULT_WEIGHTS, DelayBucket.HOURS_24)

        withClue("otra ventana es otra tanda: se guarda") {
            retention.recorded shouldBe true
            questions.answersOf("s1") shouldHaveSize 4
        }
    }

    "la tanda es por conjunto: otro conjunto de la misma sesión y ventana se guarda" {
        val questions = FakeQuestionRepository()
        val first = twoQuestions(questions)
        val other = twoQuestions(questions, segmentHash = "otro-hash")
        val score = ScoreAnswers(questions)
        first.set.id shouldNotBe other.set.id

        score(first, selectionsOf(first, 0, 1), "s1", null, DEFAULT_WEIGHTS).recorded shouldBe true
        val second = score(other, selectionsOf(other, 0, 0), "s1", null, DEFAULT_WEIGHTS)

        withClue("las respuestas de otro conjunto no bloquean este: se guardan las suyas (docs/06 §6)") {
            second.recorded shouldBe true
            questions.answersOf("s1") shouldHaveSize 4
        }
    }

    "previous enseña el conjunto de la primera respuesta, solo con sus filas" {
        val questions = FakeQuestionRepository()
        val first = twoQuestions(questions)
        val other = twoQuestions(questions, segmentHash = "otro-hash")
        val score = ScoreAnswers(questions)
        val immediate = score(first, selectionsOf(first, 0, 1), "s1", null, DEFAULT_WEIGHTS)
        score(other, selectionsOf(other, 0, 0), "s1", null, DEFAULT_WEIGHTS)

        val (set, previous) = score.previous("s1", DEFAULT_WEIGHTS).shouldNotBeNull()
        set shouldBe first
        withClue("las filas de otro conjunto no se mezclan en la corrección") {
            previous.answers shouldBe immediate.answers
            previous.comprehension shouldBe immediate.comprehension
        }
    }

    "previous es null sin respuestas inmediatas, y las de retención no cuentan" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        val score = ScoreAnswers(questions)

        score.previous("s1", DEFAULT_WEIGHTS).shouldBeNull()
        score.hasImmediateAnswers("s1") shouldBe false

        score(stored, selectionsOf(stored, 0, 0), "s1", null, DEFAULT_WEIGHTS, DelayBucket.HOURS_24)
        withClue("una sonda pregunta por la misma lectura otro día: no es la corrección de la sesión") {
            score.previous("s1", DEFAULT_WEIGHTS).shouldBeNull()
            score.hasImmediateAnswers("s1") shouldBe false
        }

        val immediate = score(stored, selectionsOf(stored, 0, 1), "s1", null, DEFAULT_WEIGHTS)
        val (set, previous) = score.previous("s1", DEFAULT_WEIGHTS).shouldNotBeNull()
        set shouldBe stored
        previous.recorded shouldBe false
        previous.comprehension shouldBe immediate.comprehension
        previous.answers shouldBe immediate.answers
        score.hasImmediateAnswers("s1") shouldBe true
    }

    "previous recalcula con los pesos que se le pasan, los que congeló la sesión" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        val score = ScoreAnswers(questions)
        score(stored, selectionsOf(stored, 0, 1), "s1", null, DEFAULT_WEIGHTS)

        val frozen = DEFAULT_WEIGHTS + (QuestionType.LITERAL to 3.0)
        score.previous("s1", frozen).shouldNotBeNull().second.comprehension.shouldNotBeNull().raw shouldBe
            (3.0 / 4.5 plusOrMinus 1e-12)
    }

    "si el conjunto de las respuestas ya no se carga, previous es null pero la sesión sigue respondida" {
        val questions = FakeQuestionRepository()
        val stored = twoQuestions(questions)
        ScoreAnswers(questions)(stored, selectionsOf(stored, 0, 1), "s1", null, DEFAULT_WEIGHTS)

        val withoutSets = object : QuestionRepository by questions {
            override suspend fun load(setId: String): StoredQuestionSet? = null
        }
        val score = ScoreAnswers(withoutSets)
        score.previous("s1", DEFAULT_WEIGHTS).shouldBeNull()
        withClue("no hay qué enseñar, pero tampoco se puede volver a preguntar") {
            score.hasImmediateAnswers("s1") shouldBe true
        }
    }
})

private val DEFAULT_WEIGHTS: Map<QuestionType, Double> = QuestionType.entries.associateWith { it.defaultWeight }

private val OPTIONS = listOf("a", "b", "c", "d")

/**
 * Un literal y una idea principal, los dos con la respuesta buena en la primera opción. Otro [segmentHash] da
 * otro conjunto, con otro identificador.
 */
private suspend fun twoQuestions(
    questions: QuestionRepository,
    segmentHash: String = "hash",
): StoredQuestionSet = questions.persist(
    GeneratedQuestionSet(
        segmentHash = segmentHash,
        generatorId = GeneratorIds.LOCAL_HEURISTIC,
        generatorVersion = "LOCAL_1",
        qualityTier = QualityTier.C,
        language = "es",
        questions = listOf(
            GeneratedQuestion(QuestionType.LITERAL, "¿Quién llegó?", OPTIONS, 0),
            GeneratedQuestion(QuestionType.MAIN_IDEA, "¿De qué trata?", OPTIONS, 0),
        ),
    ),
    segmentId = null,
)

/** Lo elegido en cada pregunta de [stored], en orden. */
private fun selectionsOf(
    stored: StoredQuestionSet,
    vararg chosen: Int,
): List<Selection> = stored.questions.zip(chosen.toList()) { question, option ->
    Selection(question.id, selectedIndex = option, responseMillis = 900)
}
