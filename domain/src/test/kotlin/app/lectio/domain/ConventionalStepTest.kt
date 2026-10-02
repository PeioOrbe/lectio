package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PagedText
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepSkipReason
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * El modo 1 dentro de una sesión con plan (la línea base, docs/07 §6.2): la lectura se
 * guarda como el fragmento de su paso, el paso la hereda y la sesión la suma, y el modo que se presenta
 * sale de lo congelado ([readerMode], [conventionalPage]).
 */
class ConventionalStepTest : StringSpec({

    /** Una línea base mínima: el texto 1 en el modo 1 y sus preguntas, sobre los dobles de [StepWorld]. */
    suspend fun StepWorld.baseline(powerSave: Boolean = false) = plan(
        session = StepPlans.session(powerSave = powerSave, planKind = SessionPlanKind.BASELINE),
        steps = listOf(
            SessionStepRecord(
                sessionId = StepPlans.SESSION,
                stepIndex = 0,
                kind = BlockKind.REAL_TEXT,
                mode = ReadingMode.CONVENTIONAL,
                textId = "a",
                segmentId = "a1",
                config = StepPlans.config().conventionalPage(pacerWpm = null),
            ),
            SessionStepRecord(
                sessionId = StepPlans.SESSION,
                stepIndex = 1,
                kind = BlockKind.TEST,
                mode = ReadingMode.COMPREHENSION_TEST,
                aboutStepIndex = 0,
                delayBucket = DelayBucket.IMMEDIATE,
                questionCount = 10,
                config = StepPlans.config(),
            ),
        ),
    )

    fun reading(words: Int) = ConventionalReading(
        startedAt = Instant.ofEpochMilli(40_000),
        elapsedNanos = 60_000_000_000L,
        words = words,
        chars = 30,
        syllables = 12,
        marks = listOf(RereadMark(atOffsetNanos = 5_000_000_000L, firstWordOfPage = 0)),
        pacer = null,
    )

    "el modo 1 de un paso: el fragmento con su stepIndex, el paso lo hereda y la sesión lo suma sin su velocidad" {
        runTest {
            val world = StepWorld()
            world.baseline()
            val before = checkNotNull(world.sessions.get(StepPlans.SESSION))
            val record = RecordConventionalStep(world.sessions, world.texts, CountingIds("b"), world.clock)

            val saved = record(StepPlans.SESSION, 0, reading(words = 6))

            val block = world.sessions.blocks.single()
            block.stepIndex shouldBe 0
            block.orderIndex shouldBe 0
            block.mode shouldBe ReadingMode.CONVENTIONAL
            block.kind shouldBe BlockKind.REAL_TEXT
            withClue("sin marcapasos no hay velocidad pedida ni timing que pudiera salir mal") {
                block.nominalWpm shouldBe 0
                block.timingValid shouldBe true
            }
            block.achievedWpm shouldBe 6.0
            world.sessions.events.map { it.type } shouldContainExactly listOf(InteractionType.REREAD_MARK)

            val step = world.step(0)
            withClue("«he terminado» cierra el paso con su fragmento, en la misma escritura") {
                (step.status to step.completed) shouldBe (StepStatus.DONE to true)
                step.completedAt shouldBe block.endedAt
                step.excludedFromAnalysis shouldBe false
            }
            step.startedAt shouldBe Instant.ofEpochMilli(40_000)
            step.wordsPresented shouldBe 6
            step.activeMillis shouldBe 60_000L
            step.achievedWpm shouldBe 6.0
            saved.step shouldBe step

            val session = checkNotNull(world.sessions.get(StepPlans.SESSION))
            session.wordsPresented shouldBe before.wordsPresented + 6
            session.activeMillis shouldBe before.activeMillis + 60_000L
            withClue("las marcas de relectura no son pausas; la velocidad de la sesión no se toca (G90)") {
                session.pauseCount shouldBe before.pauseCount
                session.nominalWpm shouldBe before.nominalWpm
                session.achievedWpm shouldBe before.achievedWpm
            }
            session.isOpen shouldBe true

            withClue("ya cerrado, no admite otro fragmento: una relectura no sustituye a la lectura guardada") {
                shouldThrow<IllegalStateException> { record(StepPlans.SESSION, 0, reading(words = 6)) }
                world.sessions.blocks shouldHaveSize 1
            }
        }
    }

    "el paso del modo 1 se cierra con su exclusión, como el del lector: el ahorro de batería lo deja fuera" {
        runTest {
            val world = StepWorld()
            world.baseline(powerSave = true)
            val record = RecordConventionalStep(world.sessions, world.texts, CountingIds("b"), world.clock)

            record(StepPlans.SESSION, 0, reading(words = 6))

            val step = world.step(0)
            (step.status to step.completed) shouldBe (StepStatus.DONE to true)
            step.excludedFromAnalysis shouldBe true
        }
    }

    // Un paso del modo 1 interrumpido se vuelve a leer desde el principio (docs/07 §2.4), pero el texto ya
    // se vio: media lectura lo contamina (docs/10 §84b), y darla por limpia sería afirmar lo que no se midió
    // (docs/00 P1). Decidido en la auditoría (C6a): la relectura se guarda y queda fuera de la medida.
    "una relectura cierra el paso DONE incompleto y fuera del análisis, y sus preguntas se saltan" {
        runTest {
            val world = StepWorld()
            world.baseline()
            val record = RecordConventionalStep(world.sessions, world.texts, CountingIds("b"), world.clock)

            record(StepPlans.SESSION, 0, reading(words = 6), completed = false)

            val step = world.step(0)
            withClue("cerrado, para no leerlo una tercera vez, y sin hacerse pasar por una lectura completa") {
                (step.status to step.completed) shouldBe (StepStatus.DONE to false)
                step.excludedFromAnalysis shouldBe true
            }
            withClue("lo que pasó se guarda igual: el fragmento con sus palabras, su tiempo y sus marcas") {
                world.sessions.blocks shouldHaveSize 1
                step.wordsPresented shouldBe 6
                world.sessions.events.map { it.type } shouldContainExactly listOf(InteractionType.REREAD_MARK)
            }
            checkNotNull(world.sessions.get(StepPlans.SESSION)).isOpen shouldBe true

            val ask = PrepareStepQuestions(
                world.sessions,
                world.texts,
                world.questions,
                world.prepareQuestions,
                world.clock,
            )
            ask(StepPlans.SESSION, 1).shouldBeInstanceOf<StepQuestions.Unmeasured>().reason shouldBe
                StepUnmeasuredReason.SOURCE_INCOMPLETE
            val testStep = world.step(1)
            (testStep.status to testStep.skipReason) shouldBe (StepStatus.SKIPPED to StepSkipReason.SOURCE_NOT_DONE)
            withClue("no se gastan preguntas en una lectura que no es una medida") {
                world.local.specs.shouldBeEmpty()
            }
        }
    }

    "el texto continuo en columnas no alimenta la curva del adaptativo, como la transferencia (G98)" {
        val free = TestRecords.session("s", "a", null, startedAtMillis = 0, completed = true)
            .copy(mode = ReadingMode.CONVENTIONAL)
        free.copy(config = free.config.conventionalPage(pacerWpm = null)).feedsCurve shouldBe true
        free.copy(config = free.config.conventionalPage(pacerWpm = null, columns = 2)).feedsCurve shouldBe false
        withClue("solo el modo 1 maqueta columnas: lo que otro modo congele de los ajustes no dice nada") {
            free.copy(mode = ReadingMode.GUIDED_FIXATIONS, config = free.config.copy(columnCount = 2))
                .feedsCurve shouldBe true
        }
    }

    "solo guarda en un paso del modo 1 de una sesión con plan" {
        runTest {
            val world = StepWorld()
            world.plan()
            val record = RecordConventionalStep(world.sessions, world.texts, CountingIds("b"), world.clock)
            shouldThrow<IllegalArgumentException> { record(StepPlans.SESSION, StepPlans.RSVP, reading(words = 6)) }
            shouldThrow<IllegalArgumentException> { record(StepPlans.SESSION, StepPlans.WARMUP, reading(words = 6)) }
            world.sessions.blocks shouldHaveSize 0
        }
    }

    "el modo de una lectura sale de lo congelado: página, grupos, ORP o palabra a palabra" {
        val plain = StepPlans.config()
        plain.readerMode(paged = true) shouldBe ReadingMode.GUIDED_FIXATIONS
        plain.readerMode(paged = false) shouldBe ReadingMode.RSVP
        plain.copy(orpEnabled = true).readerMode(paged = false) shouldBe ReadingMode.RSVP_ORP
        withClue("con grupos es el modo 4, lleve ORP o no (experimento D)") {
            plain.copy(wordsPerFixation = 2, orpEnabled = true).readerMode(paged = false) shouldBe ReadingMode.CHUNKED
        }
    }

    "el modo 1 congela lo que aplica: una fijación, guía 0 o el renglón con marcapasos, la página y sus columnas" {
        val prefs = UserPreferences(guideLevel = 3, fixationsPerLine = 3, wordsPerFixation = 3, fontSizeSp = 40f)
        val base = SessionConfigSnapshot.of(prefs, "NONE", orpAbSeed = null)
        val one = base.conventionalPage(pacerWpm = null)
        one.fixationsPerLine shouldBe FixationLimits.MIN_FIXATIONS_PER_LINE
        one.wordsPerFixation shouldBe FixationLimits.MIN_WORDS_PER_FIXATION
        one.guideLevel shouldBe GuideLevel.NONE.level
        one.pacerEnabled shouldBe false
        one.pacerWpm shouldBe null
        one.fontSizeSp shouldBe PagedText.FONT_SP.toFloat()
        one.columnCount shouldBe 1
        withClue("dos columnas estrechas: lo mismo, con columnCount = 2 (docs/10 §119c)") {
            base.conventionalPage(pacerWpm = null, columns = 2) shouldBe one.copy(columnCount = 2)
        }
        withClue("con marcapasos, el renglón resaltado y su velocidad") {
            val paced = base.conventionalPage(pacerWpm = 280)
            paced.guideLevel shouldBe GuideLevel.ZONE.level
            (paced.pacerEnabled to paced.pacerWpm) shouldBe (true to 280)
        }
        withClue("más columnas de las que el modo sabe maquetar no se congelan") {
            base.conventionalPage(pacerWpm = null, columns = 5).columnCount shouldBe 2
        }
    }
})
