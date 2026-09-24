package app.lectio.domain

import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe

/**
 * [ScoreAnswers] pondera los tipos con los pesos que congeló la sesión (docs/06 §6, docs/10 §81d), los
 * mismos con que el adaptativo junta las respuestas del par: con otros, un paso solo y un par del mismo
 * bucket quedarían en escalas distintas dentro de la misma curva.
 */
class ScoreAnswersTest : StringSpec({

    "la comprensión pondera cada tipo con los pesos que se le pasan, los de la sesión" {
        val options = listOf("a", "b", "c", "d")
        val questions = FakeQuestionRepository()
        val stored = questions.persist(
            GeneratedQuestionSet(
                segmentHash = "hash",
                generatorId = GeneratorIds.LOCAL_HEURISTIC,
                generatorVersion = "LOCAL_1",
                qualityTier = QualityTier.C,
                language = "es",
                questions = listOf(
                    GeneratedQuestion(QuestionType.LITERAL, "¿Quién llegó?", options, 0),
                    GeneratedQuestion(QuestionType.MAIN_IDEA, "¿De qué trata?", options, 0),
                ),
            ),
            segmentId = null,
        )
        val selections = listOf(
            Selection(stored.questions[0].id, selectedIndex = 0, responseMillis = 900),
            Selection(stored.questions[1].id, selectedIndex = 1, responseMillis = 900),
        )
        val defaults = QuestionType.entries.associateWith { it.defaultWeight }
        val score = ScoreAnswers(questions)

        // por defecto el literal pesa 1 y la idea principal 1,5: 1 de 2,5
        score(stored, selections, "s1", null, defaults).comprehension.shouldNotBeNull().raw shouldBe
            (0.4 plusOrMinus 1e-12)
        // con el literal a 3 en esta sesión: 3 de 4,5
        val frozen = defaults + (QuestionType.LITERAL to 3.0)
        score(stored, selections, "s2", null, frozen).comprehension.shouldNotBeNull().raw shouldBe
            (3.0 / 4.5 plusOrMinus 1e-12)
    }
})
