package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.engine.metrics.ScoredItem
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.time.Duration
import kotlin.random.Random
import kotlinx.coroutines.test.runTest

/** Un ítem que puntúa en la posición [i] de un conjunto «s», para repartir. */
private fun item(i: Int) = QuestionRecord(
    id = "s#$i",
    questionSetId = "s",
    orderIndex = i,
    type = QuestionType.LITERAL,
    stem = "¿Pregunta $i?",
    options = listOf("a", "b"),
    correctIndex = 0,
    optionCount = 2,
    sourceCharStart = null,
    sourceCharEnd = null,
    isTrap = false,
)

private fun StepWorld.prepareStepQuestions() = PrepareStepQuestions(sessions, texts, questions, prepareQuestions, clock)

private fun StepWorld.scoreStepQuestions() = ScoreStepQuestions(sessions, questions, settings, clock)

/**
 * Las preguntas de los pasos `TEST` (docs/fase-6-diseno.md §3.4, docs/06 §7): se preparan al llegar,
 * con el reparto 3 + 3 del par y su retención en la misma escritura; se puntúan con el paso en una
 * transacción; y las dos cosas son idempotentes.
 */
class StepQuestionsTest : StringSpec({

    val setA1 = stableIdOf(StepPlans.questionSet("hash-a1", 6))

    fun ids(
        set: String,
        vararg positions: Int,
    ) = positions.map { stableQuestionIdOf(set, it) }

    fun generatedSet(
        segment: String,
        scoring: Int,
    ) = stableIdOf(StepPlans.questionSet("hash-$segment", scoring))

    suspend fun StepWorld.ask(index: Int): StepQuestions = prepareStepQuestions()(StepPlans.SESSION, index)

    suspend fun StepWorld.ready(index: Int): StepQuestions.Ready = ask(index).shouldBeInstanceOf<StepQuestions.Ready>()

    /** Responde las [chosen] (id → opción) y deja el resto sin responder. */
    fun selections(chosen: Map<String, Int>) =
        chosen.map { (id, option) -> Selection(id, option, responseMillis = 1_500) }

    // --- el reparto -----------------------------------------------------------------------------

    "el par pide seis y reparte: inmediatas 0, 2 y 4 con la trampa, la retención 1, 3 y 5, en una escritura" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP)

            val ready = world.ready(StepPlans.TEST_RSVP)
            ready.questions.map { it.id } shouldContainExactly ids(setA1, 0, 2, 4, 6)
            ready.questions.last().isTrap.shouldBeTrue()
            withClue("tomar las tres primeras daría a la inmediata los literales y a la retención la idea principal") {
                ready.questions.filterNot { it.isTrap }.map { it.type } shouldContainExactly
                    listOf(QuestionType.LITERAL, QuestionType.CAUSAL, QuestionType.DETAIL)
            }
            world.step(StepPlans.TEST_RSVP).let {
                it.questionIds shouldContainExactly ids(setA1, 0, 2, 4, 6)
                it.questionSetId shouldBe setA1
                it.questionCount shouldBe 3
                it.status shouldBe StepStatus.PENDING
                it.startedAt shouldBe world.clock.instant()
            }
            world.step(StepPlans.RETENTION).let {
                it.questionIds shouldContainExactly ids(setA1, 1, 3, 5)
                it.questionCount shouldBe 3
                it.status shouldBe StepStatus.PENDING
            }
            world.local.specs.single().count shouldBe 6
            world.local.specs.single().seed shouldBe "hash-a1".hashCode().toLong()
        }
    }

    "con cinco ítems, 3 + 2" {
        runTest {
            val world = StepWorld(local = ScriptedLocalGenerator(mapOf("a1" to 5)))
            world.plan()
            world.finishReading(StepPlans.RSVP)
            val set = generatedSet("a1", 5)
            world.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(set, 0, 2, 4, 5)
            world.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(set, 1, 3)
            world.step(StepPlans.RETENTION).questionCount shouldBe 2
        }
    }

    "con cuatro, 3 + 1 y sin retención: un ítem no mide nada" {
        runTest {
            val world = StepWorld(local = ScriptedLocalGenerator(mapOf("a1" to 4)))
            world.plan()
            world.finishReading(StepPlans.RSVP)
            val set = generatedSet("a1", 4)
            world.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(set, 0, 1, 2, 4)
            world.step(StepPlans.RETENTION).let {
                it.status shouldBe StepStatus.SKIPPED
                it.skipReason shouldBe StepSkipReason.NOT_ENOUGH_ITEMS
                it.questionIds.shouldBeEmpty()
            }
            world.ask(StepPlans.RETENTION).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.NOT_ENOUGH_ITEMS
        }
    }

    "un conjunto curado de seis y trampa se reparte igual, sin llamar al generador" {
        runTest {
            val curated = StepPlans.questionSet("hash-a1", 6, GeneratorIds.CURATED, variant = "A")
            val world = StepWorld(curated = ScriptedCurated(mapOf("a1" to curated)))
            world.plan()
            world.finishReading(StepPlans.RSVP)
            val set = stableIdOf(curated)
            world.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(set, 0, 2, 4, 6)
            world.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(set, 1, 3, 5)
            world.local.specs.shouldBeEmpty()
        }
    }

    "el segundo del par enseña tres de seis, también de un conjunto curado: se compara lo mismo con lo mismo" {
        runTest {
            val curated = StepPlans.questionSet("hash-a2", 6, GeneratorIds.CURATED, variant = "A")
            listOf(StepWorld(), StepWorld(curated = ScriptedCurated(mapOf("a2" to curated)))).forEach { world ->
                world.plan()
                world.finishReading(StepPlans.RSVP_ORP)
                val ready = world.ready(StepPlans.TEST_RSVP_ORP)
                ready.questions.filterNot { it.isTrap }.map { it.orderIndex } shouldContainExactly listOf(0, 2, 4)
                ready.step.questionCount shouldBe 3
            }
        }
    }

    "fuera del par y sin retención, una variante curada se enseña entera; uno generado, los que pide el paso" {
        runTest {
            // la corta pide cuatro (docs/07 §7.2): de una variante curada, las seis (medio conjunto se perdería)
            val curated = StepPlans.questionSet("hash-b1", 6, GeneratorIds.CURATED, variant = "A")
            val withCorpus = StepWorld(curated = ScriptedCurated(mapOf("b1" to curated)))
            withCorpus.plan(steps = StepPlans.steps(levelTestCount = 4))
            withCorpus.finishReading(StepPlans.LEVEL)
            withCorpus.ready(StepPlans.TEST_LEVEL).let {
                it.questions.map { q -> q.id } shouldContainExactly ids(stableIdOf(curated), 0, 1, 2, 3, 4, 5, 6)
                it.step.questionCount shouldBe 6
            }

            val generated = StepWorld()
            generated.plan(steps = StepPlans.steps(levelTestCount = 4))
            generated.finishReading(StepPlans.LEVEL)
            generated.ready(StepPlans.TEST_LEVEL).let {
                it.questions.map { q -> q.id } shouldContainExactly ids(generatedSet("b1", 6), 0, 1, 2, 4, 6)
                it.step.questionCount shouldBe 4
            }
            withClue("se piden seis igual: el generador local no baja de cuatro y la caché sirve a cualquier paso") {
                generated.local.specs.single().count shouldBe 6
            }
        }
    }

    "un trozo generado antes pidiendo cuatro no da cuatro al par, salvo que ya se respondiera" {
        runTest {
            // StoredQuestionSetCache devuelve el primer conjunto del trozo sin mirar cuántos se pidieron
            val world = StepWorld()
            world.questions.persist(StepPlans.questionSet("hash-a1", 4), "a1")
            world.plan()
            world.finishReading(StepPlans.RSVP)
            world.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(setA1, 0, 2, 4, 6)
            world.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(setA1, 1, 3, 5)

            // uno ya respondido no se reescribe (docs/06 §2.2): el par se queda con sus cuatro, 3 + 1
            val answered = StepWorld()
            val four = answered.questions.persist(StepPlans.questionSet("hash-a1", 4), "a1")
            answered.questions.saveAnswers(
                listOf(
                    AnswerRecord("antes", null, four.questions.first().id, 0, true, 1_000, null, DelayBucket.IMMEDIATE),
                ),
            )
            answered.plan()
            answered.finishReading(StepPlans.RSVP)
            answered.ready(StepPlans.TEST_RSVP).step.questionCount shouldBe 3
            answered.step(StepPlans.RETENTION).skipReason shouldBe StepSkipReason.NOT_ENOUGH_ITEMS
        }
    }

    "sin cuántas en el plan, el par enseña tres y guarda tres: no los ítems por bloque de la lectura" {
        runTest {
            // questionCount es nulable (docs/fase-6-diseno.md §2.1); la tabla de §3.1 da tres a los pasos del par
            val world = StepWorld()
            val unsized = StepPlans.steps().map { if (it.kind == BlockKind.TEST) it.copy(questionCount = null) else it }
            world.plan(steps = unsized)
            world.finishReading(StepPlans.RSVP)
            world.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(setA1, 0, 2, 4, 6)
            world.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(setA1, 1, 3, 5)
            world.local.specs.single().count shouldBe 6

            world.finishReading(StepPlans.RSVP_ORP)
            val second = world.ready(StepPlans.TEST_RSVP_ORP).questions.filterNot { it.isTrap }
            second.map { it.orderIndex } shouldContainExactly listOf(0, 2, 4)
            withClue("fuera del par y sin retención, los ítems por bloque congelados en la lectura") {
                world.finishReading(StepPlans.LEVEL)
                world.ready(StepPlans.TEST_LEVEL).step.questionCount shouldBe StepPlans.config().questionsPerBlock
            }
        }
    }

    "una retención a la que se llega sin sus preguntas se queda las guardadas, sin la trampa ni las ya enseñadas" {
        runTest {
            // el paso inmediato se saltó sin prepararse: nadie escribió las de la retención
            val skipped = StepWorld()
            skipped.plan()
            skipped.finishReading(StepPlans.RSVP)
            skipped.sessions.updateStep(
                skipped.step(StepPlans.TEST_RSVP).copy(
                    status = StepStatus.SKIPPED,
                    skipReason = StepSkipReason.SKIPPED_BY_READER,
                    completedAt = skipped.clock.instant(),
                ),
            )
            val retention = skipped.ready(StepPlans.RETENTION)
            retention.questions.map { it.id } shouldContainExactly ids(setA1, 1, 3, 5)
            retention.questions.none { it.isTrap }.shouldBeTrue()
            retention.step.questionCount shouldBe 3
            skipped.step(StepPlans.TEST_RSVP).questionIds.shouldBeEmpty()

            // y si la retención se preparó antes, el inmediato no repite ninguna de las suyas
            val early = StepWorld()
            early.plan()
            early.finishReading(StepPlans.RSVP)
            early.ready(StepPlans.RETENTION).questions.map { it.id } shouldContainExactly ids(setA1, 1, 3, 5)
            early.ready(StepPlans.TEST_RSVP).questions.map { it.id } shouldContainExactly ids(setA1, 0, 2, 4, 6)
            early.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(setA1, 1, 3, 5)
        }
    }

    // --- sin medir ------------------------------------------------------------------------------

    "una lectura incompleta deja su paso de preguntas SKIPPED, y su retención con él" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP, completed = false)
            world.ask(StepPlans.TEST_RSVP).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.SOURCE_INCOMPLETE
            listOf(StepPlans.TEST_RSVP, StepPlans.RETENTION).forEach { index ->
                world.step(index).status shouldBe StepStatus.SKIPPED
                world.step(index).skipReason shouldBe StepSkipReason.SOURCE_NOT_DONE
                world.step(index).completedAt shouldBe world.clock.instant()
            }
            world.ask(StepPlans.RETENTION).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.SOURCE_INCOMPLETE
            withClue("no se gastan preguntas en una lectura que no es una medida") {
                world.local.specs.shouldBeEmpty()
            }

            // la que no ha terminado tampoco se pregunta
            val pending = StepWorld()
            pending.plan()
            pending.ask(StepPlans.TEST_RSVP_ORP).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.SOURCE_INCOMPLETE
        }
    }

    "una lectura completa pero fuera del análisis se pregunta igual, y su exclusión sigue en ella" {
        runTest {
            // timing no válido, texto mal extraído o ahorro de batería (docs/fase-6-diseno.md §5): se leyó
            // entera, así que no es «no completada»; la exclusión la deja fuera del adaptativo, no sin medir
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP, completed = true, excluded = true)
            val ready = world.ready(StepPlans.TEST_RSVP)
            ready.questions.map { it.id } shouldContainExactly ids(setA1, 0, 2, 4, 6)
            world.step(StepPlans.RETENTION).questionIds shouldContainExactly ids(setA1, 1, 3, 5)

            val (q0, q2, q4) = ids(setA1, 0, 2, 4)
            world.scoreStepQuestions()(
                StepPlans.SESSION,
                StepPlans.TEST_RSVP,
                selections(mapOf(q0 to 0, q2 to 2, q4 to 0)),
            ).recorded.shouldBeTrue()
            world.step(StepPlans.RSVP).let {
                it.comprehension shouldBe 1.0
                it.excludedFromAnalysis.shouldBeTrue()
            }
        }
    }

    "sin preguntas, el paso lo dice: un texto reservado, un trozo que no da o una línea base sin curado" {
        runTest {
            val reserved = StepWorld()
            reserved.texts.put(
                TestRecords.text("a").copy(reservedFor = CorpusReservation.BASELINE.name),
                StepPlans.CONTENT_A,
                listOf(StepPlans.a1, StepPlans.a2),
            )
            reserved.plan()
            reserved.finishReading(StepPlans.RSVP)
            reserved.ask(StepPlans.TEST_RSVP).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.RESERVED_TEXT
            reserved.step(StepPlans.TEST_RSVP).skipReason shouldBe StepSkipReason.NO_QUESTIONS
            reserved.step(StepPlans.RETENTION).skipReason shouldBe StepSkipReason.NO_QUESTIONS

            val barren = StepWorld(local = ScriptedLocalGenerator(failing = setOf("b1")))
            barren.plan()
            barren.finishReading(StepPlans.LEVEL)
            barren.ask(StepPlans.TEST_LEVEL).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.NO_QUESTIONS

            // la línea base pide Purpose.BASELINE: solo corpus curado sin usar (regla 8), nunca el generador
            val baseline = StepWorld()
            baseline.plan(StepPlans.session(planKind = SessionPlanKind.BASELINE))
            baseline.finishReading(StepPlans.LEVEL)
            baseline.ask(StepPlans.TEST_LEVEL).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.NO_UNUSED_CURATED
            baseline.local.specs.shouldBeEmpty()
        }
    }

    "con el corpus del texto sin firmar (A5) el motivo es la revisión que falta, no que no queden variantes" {
        runTest {
            // Como viaja el corpus del MVP: curado y de calidad B, porque A5 no lo ha revisado. Las dos
            // variantes están ahí sin gastar, y la regla de oro no las admite; decir «no quedan» sería falso.
            val curated =
                StepPlans.questionSet("hash-b1", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "A")
            curated.qualityTier shouldBe QualityTier.B
            val world = StepWorld(curated = ScriptedCurated(unusedBySegment = mapOf("b1" to emptyList())))
            world.questions.persist(curated, StepPlans.b1.id)
            world.plan(StepPlans.session(planKind = SessionPlanKind.BASELINE))
            world.finishReading(StepPlans.LEVEL)

            world.ask(StepPlans.TEST_LEVEL).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.CURATED_UNSIGNED
            withClue("el motivo se vuelve a deducir al volver al paso ya saltado, y sigue siendo el mismo") {
                world.ask(StepPlans.TEST_LEVEL).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                    StepUnmeasuredReason.CURATED_UNSIGNED
            }
            withClue("sin corpus del texto no es «sin firmar», es que falta material") {
                val empty = StepWorld()
                empty.plan(StepPlans.session(planKind = SessionPlanKind.BASELINE))
                empty.finishReading(StepPlans.LEVEL)
                empty.ask(StepPlans.TEST_LEVEL).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                    StepUnmeasuredReason.NO_UNUSED_CURATED
            }
        }
    }

    "un paso de línea base pregunta las dos variantes curadas a la vez, sin reparto y con una sola trampa" {
        runTest {
            val a = StepPlans.questionSet("hash-b1", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "A")
            val b = StepPlans.questionSet("hash-b1", scoring = 6, generatorId = GeneratorIds.CURATED, variant = "B")
            val world = StepWorld(curated = ScriptedCurated(unusedBySegment = mapOf("b1" to listOf(a, b))))
            world.plan(StepPlans.session(planKind = SessionPlanKind.BASELINE))
            world.finishReading(StepPlans.LEVEL)

            val ready = world.ready(StepPlans.TEST_LEVEL)
            withClue("10–12 ítems: las dos variantes del mismo texto (docs/06 §2.4 y §7, docs/10 §84b)") {
                ready.questions.count { !it.isTrap } shouldBe 12
            }
            withClue("dos trampas medirían lo mismo dos veces (docs/06 §3.1, G61)") {
                ready.questions.count { it.isTrap } shouldBe 1
            }
            withClue("variante a variante, cada una en su orden: el orderIndex se repite entre conjuntos") {
                ready.questions.map { it.questionSetId } shouldContainExactly
                    List(7) { stableIdOf(a) } + List(6) { stableIdOf(b) }
                withClue("y dentro de cada bloque, por su orderIndex: los siete de la A y los seis de la B") {
                    ready.questions.take(7).map { it.orderIndex } shouldContainExactly (0..6).toList()
                    ready.questions.drop(7).map { it.orderIndex } shouldContainExactly (0..5).toList()
                }
            }
            world.step(StepPlans.TEST_LEVEL).let {
                it.questionCount shouldBe 12
                it.questionIds shouldHaveSize 13
                withClue("la referencia es el conjunto de la primera (docs/fase-6-diseno.md §2.1)") {
                    it.questionSetId shouldBe stableIdOf(a)
                }
            }
            withClue("regla 8: una medida no pasa por el generador local ni por descuido") {
                world.local.specs.shouldBeEmpty()
            }
        }
    }

    // --- idempotencia ---------------------------------------------------------------------------

    "preparar dos veces enseña las mismas, también tras morir la app, sin volver a pedirlas" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP)
            val first = world.ready(StepPlans.TEST_RSVP)
            val retention = world.step(StepPlans.RETENTION)
            world.clock.advance(Duration.ofMinutes(3))
            // otra instancia del caso de uso: lo que haría el cuestionario al volver a crearse
            world.ready(StepPlans.TEST_RSVP) shouldBe first
            world.step(StepPlans.RETENTION) shouldBe retention
            world.ready(StepPlans.RETENTION).questions.map { it.id } shouldContainExactly ids(setA1, 1, 3, 5)
            world.local.specs shouldHaveSize 1
        }
    }

    // --- puntuar --------------------------------------------------------------------------------

    "puntuar las inmediatas escribe sus respuestas colgadas de la lectura, el paso hecho y la comprensión" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP, achievedWpm = 320.0)
            world.ready(StepPlans.TEST_RSVP)
            world.clock.advance(Duration.ofSeconds(40))
            val (q0, q2, q4) = ids(setA1, 0, 2, 4)
            val trap = stableQuestionIdOf(setA1, 6)
            // la 0 bien, la 2 mal, la 4 sin responder (no llega), la trampa bien
            val score = world.scoreStepQuestions()(
                StepPlans.SESSION,
                StepPlans.TEST_RSVP,
                selections(mapOf(q0 to 0, q2 to 1, trap to 3)),
            )

            val expected = Comprehension.of(
                listOf(
                    ScoredItem(QuestionType.LITERAL, isCorrect = true),
                    ScoredItem(QuestionType.CAUSAL, isCorrect = false),
                    ScoredItem(QuestionType.DETAIL, isCorrect = false),
                    ScoredItem(QuestionType.DETAIL, isCorrect = true, isTrap = true),
                ),
                optionCount = 4,
            )!!
            score.recorded.shouldBeTrue()
            score.comprehension shouldBe expected
            score.scoringItems shouldBe 3
            withClue("tres ítems se guardan, pero no son una medida por sí solos (G51)") {
                score.measuresAlone.shouldBeFalse()
            }
            score.delay shouldBe Duration.ofSeconds(40)

            val answers = world.questions.answersOf(StepPlans.SESSION)
            answers.map { it.questionId } shouldContainExactly listOf(q0, q2, q4, trap)
            answers.all { it.stepIndex == StepPlans.RSVP && it.delayBucket == DelayBucket.IMMEDIATE }.shouldBeTrue()
            answers.all { it.answeredAt == world.clock.instant() }.shouldBeTrue()
            answers.single { it.questionId == q4 }.selectedIndex.shouldBeNull()

            world.step(StepPlans.TEST_RSVP).let {
                it.status shouldBe StepStatus.DONE
                it.completed.shouldBeTrue()
                it.completedAt shouldBe world.clock.instant()
                it.comprehension shouldBe expected.raw
                it.comprehensionCorrected shouldBe expected.corrected
                it.effectiveWpm.shouldBeNull()
                it.scoreFormulaId shouldBe ScoreFormula.NONE
                withClue("el paso de preguntas no es una observación: la observación es la lectura (§5)") {
                    it.excludedFromAnalysis.shouldBeTrue()
                }
                withClue("su tiempo activo es lo que se tardó en responder: tres de 1,5 s y una en blanco") {
                    it.activeMillis shouldBe 4_500L
                }
            }
            world.step(StepPlans.RSVP).let {
                it.comprehension shouldBe expected.raw
                it.comprehensionCorrected shouldBe expected.corrected
                it.effectiveWpm shouldBe ScoreFormula.ChanceCorrected.effectiveWpm(320.0, expected.raw, 4)
                it.scoreFormulaId shouldBe ScoreFormula.CHANCE_CORRECTED
            }
            score.effectiveWpm shouldBe world.step(StepPlans.RSVP).effectiveWpm
        }
    }

    "puntuar dos veces el mismo paso no duplica respuestas y devuelve lo guardado" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP)
            world.ready(StepPlans.TEST_RSVP)
            val (q0, q2, q4) = ids(setA1, 0, 2, 4)
            val first = world.scoreStepQuestions()(
                StepPlans.SESSION,
                StepPlans.TEST_RSVP,
                selections(mapOf(q0 to 0, q2 to 2, q4 to 0)),
            )
            val reading = world.step(StepPlans.RSVP)
            world.clock.advance(Duration.ofMinutes(1))
            val again = world.scoreStepQuestions()(StepPlans.SESSION, StepPlans.TEST_RSVP, selections(mapOf(q0 to 3)))
            again.recorded.shouldBeFalse()
            again.comprehension shouldBe first.comprehension
            again.effectiveWpm shouldBe first.effectiveWpm
            world.questions.answersOf(StepPlans.SESSION) shouldHaveSize 4
            world.step(StepPlans.RSVP) shouldBe reading
            world.ask(StepPlans.TEST_RSVP).shouldBeInstanceOf<StepQuestions.Answered>()
        }
    }

    "la retención a los diez minutos tiene su resultado en su paso y no toca la comprensión inmediata" {
        runTest {
            val world = StepWorld()
            world.plan()
            world.finishReading(StepPlans.RSVP)
            world.ready(StepPlans.TEST_RSVP)
            val (q0, q2, q4) = ids(setA1, 0, 2, 4)
            world.scoreStepQuestions()(
                StepPlans.SESSION,
                StepPlans.TEST_RSVP,
                selections(mapOf(q0 to 0, q2 to 2, q4 to 0)),
            )
            val immediate = world.step(StepPlans.RSVP)
            immediate.comprehension shouldBe 1.0

            world.clock.advance(Duration.ofMinutes(10))
            val (q1, q3, q5) = ids(setA1, 1, 3, 5)
            world.ready(StepPlans.RETENTION).questions.map { it.id } shouldContainExactly listOf(q1, q3, q5)
            withClue("sus preguntas se escribieron con las inmediatas, pero el paso empieza al llegar a él") {
                world.step(StepPlans.RETENTION).startedAt shouldBe world.clock.instant()
            }
            world.clock.advance(Duration.ofSeconds(30))
            val retention = world.scoreStepQuestions()(
                StepPlans.SESSION,
                StepPlans.RETENTION,
                selections(mapOf(q1 to 1, q3 to 0, q5 to 0)),
            )
            withClue("la 1 bien (correcta la 1), la 3 mal (correcta la 3), la 5 mal (correcta la 1)") {
                retention.comprehension!!.scoredItems shouldBe 3
                (retention.comprehension!!.raw < 1.0).shouldBeTrue()
            }
            world.step(StepPlans.RSVP) shouldBe immediate
            world.step(StepPlans.RETENTION).comprehension shouldBe retention.comprehension!!.raw
            retention.effectiveWpm.shouldBeNull()
            retention.delay shouldBe Duration.ofMinutes(10).plusSeconds(30)
            world.step(StepPlans.RETENTION).startedAt shouldBe world.clock.instant().minusSeconds(30)
            val late = world.questions.answersOf(StepPlans.SESSION).filter { it.delayBucket == DelayBucket.MIN_10 }
            late.map { it.questionId } shouldContainExactly listOf(q1, q3, q5)
            withClue("cuelgan de la lectura, como las inmediatas; las distingue el retraso") {
                late.all { it.stepIndex == StepPlans.RSVP }.shouldBeTrue()
            }
            world.questions.scoringAnswerCount(StepPlans.SESSION) shouldBe 3
            withClue("una retención no es la comprensión de ninguna lectura: no está entre los pasos medidos") {
                world.step(StepPlans.RETENTION).excludedFromAnalysis.shouldBeTrue()
                world.sessions.stepsOf(StepPlans.SESSION)
                    .filter { it.comprehension != null && !it.excludedFromAnalysis }
                    .map { it.stepIndex } shouldContainExactly listOf(StepPlans.RSVP)
            }
        }
    }

    // --- el reparto, como propiedad -------------------------------------------------------------

    "el reparto no repite ni pierde: tamaños, partes disjuntas y cada una en el orden del conjunto" {
        checkAll(Arb.int(0..12), Arb.int(0..8), Arb.int(0..8)) { n, shown, kept ->
            val split = StepQuestionSplit.split(List(n, ::item).shuffled(Random(n.toLong())), shown, kept)
            split.shown.size shouldBe minOf(shown, n)
            split.kept.size shouldBe minOf(kept, n - split.shown.size)
            split.shown.map { it.id }.intersect(split.kept.map { it.id }.toSet()).shouldBeEmpty()
            split.shown.map { it.orderIndex } shouldBe split.shown.map { it.orderIndex }.sorted()
            split.kept.map { it.orderIndex } shouldBe split.kept.map { it.orderIndex }.sorted()
            if (shown == 3 && n >= 5) split.shown.map { it.orderIndex } shouldContainExactly listOf(0, 2, 4)
        }
    }

    "el reparto de docs/fase-6-diseno.md §3.4, fila a fila" {
        fun positions(
            n: Int,
            shown: Int,
            kept: Int,
        ): Pair<List<Int>, List<Int>> {
            val split = StepQuestionSplit.split(List(n, ::item), shown, kept)
            return split.shown.map { it.orderIndex } to split.kept.map { it.orderIndex }
        }
        positions(6, 3, 3) shouldBe (listOf(0, 2, 4) to listOf(1, 3, 5))
        positions(5, 3, 3) shouldBe (listOf(0, 2, 4) to listOf(1, 3))
        positions(4, 3, 3) shouldBe (listOf(0, 1, 2) to listOf(3))
        positions(6, 4, 0) shouldBe (listOf(0, 1, 2, 4) to emptyList())
        StepQuestionSplit.measuresAlone(3).shouldBeFalse()
        StepQuestionSplit.measuresAlone(6).shouldBeTrue()
    }
})
