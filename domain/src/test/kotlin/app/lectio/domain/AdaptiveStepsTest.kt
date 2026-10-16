package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.ScoredItem
import app.lectio.engine.metrics.corrected
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * El adaptativo y los niveles por pasos (docs/04 §6.6, docs/04 §6): con una sesión con plan
 * construida en los dobles —sus pasos con su comprensión y sus respuestas por paso—, la observación es
 * el paso de lectura con preguntas inmediatas, el par es una sola, todos los buckets de la sesión van en
 * una escritura, la racha avanza una vez, el nivel cuenta el paso `forLevel` con su género, y el
 * historial y la reconstrucción dicen lo mismo que el cierre. Las sesiones de un texto, que son su paso
 * 0, las prueban igual que antes `AdaptiveTrainingTest`, `ClosingWritesTest` y el resto.
 */
class AdaptiveStepsTest : StringSpec({

    val wordByWord = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)
    val paced = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.PACED_PAGE, GenreFamily.NARRATIVE)
    val chunked = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.CHUNKED, GenreFamily.INFORMATIVE)

    // los tipos pesan distinto (docs/06 §6): 2,5 de 3,3 en el primero del par y 2,8 de 3,8 en el segundo
    val firstOfPair = listOf(QuestionType.LITERAL to true, QuestionType.INFERENCE to true, QuestionType.DETAIL to false)
    val secondOfPair =
        listOf(QuestionType.MAIN_IDEA to true, QuestionType.LITERAL to false, QuestionType.CAUSAL to true)

    "el par entra como una observación, con el peso sumado y la comprensión de sus respuestas juntas" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            val session = plans.full(
                // el paso 1: fijaciones, sin preguntas
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.ENSAYO, 250, items = null),
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350, items = firstOfPair),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 350, items = secondOfPair),
                PlanReading(ReadingMode.CHUNKED, TextGenre.NOTICIAS, 300, items = null), // el paso 7: sin preguntas
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
            )
            val out = h.apply(session.id)

            withClue("dos buckets, en el orden de sus pasos: las lecturas sin preguntas no observan ni tocan el suyo") {
                out.adjustments.map { it.bucket } shouldContainExactly listOf(wordByWord, paced)
                h.adaptive.allUpdates().map { it.bucket } shouldContainExactly listOf(wordByWord, paced)
            }
            val joined = 5.3 / 7.1
            h.adaptive.updateOf(session.id, wordByWord).shouldNotBeNull().let {
                it.observedWpm shouldBe 350.0
                it.observationWeight shouldBe 6.0
                withClue(
                    "sus respuestas juntas, ponderadas por tipo: ni la media de 2,5/3,3 y 2,8/3,8 ni un recuento",
                ) {
                    it.observedComprehensionRaw.shouldNotBeNull() shouldBe (joined plusOrMinus 1e-12)
                    it.observedComprehensionCorrected.shouldNotBeNull() shouldBe
                        (corrected(joined, 4) plusOrMinus 1e-12)
                }
            }
            h.adaptive.get(wordByWord).shouldNotBeNull().let {
                withClue("una observación, no dos: el par es la condición de docs/07 §7.1, no dos sesiones") {
                    it.observationCount shouldBe 1
                }
                it.lastComprehension.shouldNotBeNull() shouldBe (joined plusOrMinus 1e-12)
            }
            h.adaptive.updateOf(session.id, paced).shouldNotBeNull().let {
                it.observedWpm shouldBe 280.0
                it.observationWeight shouldBe 3.0
                it.observedComprehensionRaw shouldBe 1.0
            }
            h.adaptive.get(paced)!!.observationCount shouldBe 1
        }
    }

    "el par se junta con los pesos por tipo que congelaron sus pasos, no con los de por defecto (docs/10 §81d)" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            val defaults = TestRecords.session("x", "t", null, 0, completed = true).config
            // el literal pesa 3 en esta sesión: sus seis respuestas juntas son 7,3 de 11,1;
            // con los pesos de por defecto serían 5,3 de 7,1
            val frozen = defaults.copy(
                questionTypeWeights = defaults.questionTypeWeights + (QuestionType.LITERAL to 3.0),
            )
            val session = plans.full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350, items = firstOfPair, config = frozen),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 350, items = secondOfPair, config = frozen),
                origin = SessionOrigin.FREE,
            )
            h.apply(session.id)
            val joined = 7.3 / 11.1
            h.adaptive.updateOf(session.id, wordByWord).shouldNotBeNull().let {
                it.observedComprehensionRaw.shouldNotBeNull() shouldBe (joined plusOrMinus 1e-12)
                it.observedComprehensionCorrected.shouldNotBeNull() shouldBe (corrected(joined, 4) plusOrMinus 1e-12)
            }
            withClue("y la reconstrucción, que junta el par por el mismo camino, dice lo mismo") {
                val stored = h.adaptive.get(wordByWord)!!
                stored.lastComprehension.shouldNotBeNull() shouldBe (joined plusOrMinus 1e-12)
                h.reconstruct(wordByWord).toRecord(wordByWord, stored.updatedAt) shouldBe stored
            }
        }
    }

    "dos pasos del mismo bucket a WPM distintos son dos observaciones de una sola actualización (G113)" {
        runTest {
            val h = AdaptiveHarness()
            val session = Plans(h).full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 300),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.NOTICIAS, 330),
                origin = SessionOrigin.FREE,
            )
            val out = h.apply(session.id)
            out.adjustments.map { it.bucket } shouldContainExactly listOf(wordByWord)
            h.adaptive.get(wordByWord)!!.observationCount shouldBe 2
            h.adaptive.allUpdates().single().let {
                withClue("la fila resume: la media ponderada de los dos WPM y el peso de los dos") {
                    it.observedWpm shouldBe 315.0
                    it.observationWeight shouldBe 6.0
                }
            }
            withClue("y la reconstrucción las saca otra vez de los pasos, las dos") {
                val stored = h.adaptive.get(wordByWord)!!
                h.reconstruct(wordByWord).toRecord(wordByWord, stored.updatedAt) shouldBe stored
            }
        }
    }

    "tres buckets dejan tres ajustes en una sola escritura; si falla a mitad no queda ninguno y el barrido la repite" {
        runTest {
            val h = AdaptiveHarness()
            val session = Plans(h).full(*threeBuckets(), fatigue = 8 to 8)
            // el tercer ajuste de la sesión llevará el id «u3»: ocupado, la escritura falla en él
            h.adaptive.recordUpdate(
                AdaptiveUpdateRecordSample.copy(id = "u3", sessionId = "otra", recordedAt = h.clock.instant()),
            )
            shouldThrow<IllegalStateException> { h.apply(session.id) }
            withClue("ni el primer bucket ni el segundo ni la racha: todo o nada") {
                h.adaptive.allUpdates().map { it.sessionId } shouldContainExactly listOf("otra")
                h.adaptive.get(wordByWord).shouldBeNull()
                h.adaptive.get(chunked).shouldBeNull()
                h.profiles.local().fatigueStreak shouldBe 0
                h.adaptive.sessionCommits shouldBe 0
            }
            withClue("sigue pendiente: el barrido la ve por sus pasos, aunque la fila de la sesión no tenga familia") {
                h.sessions.closedWithoutOutcome().map { it.id } shouldContainExactly listOf(session.id)
                ApplyPendingOutcomes(h.sessions, h.apply)() shouldContainExactly listOf(session.id)
            }
            h.adaptive.sessionCommits shouldBe 1
            h.adaptive.allUpdates().filter { it.sessionId == session.id }.map { it.bucket } shouldContainExactly
                listOf(wordByWord, chunked, paced)
            h.sessions.closedWithoutOutcome().shouldBeEmpty()
            withClue("repetirla devuelve lo guardado de los tres, sin escribir nada") {
                h.apply(session.id).adjustments.map { it.bucket } shouldContainExactly
                    listOf(wordByWord, chunked, paced)
                h.adaptive.sessionCommits shouldBe 1
            }
        }
    }

    "la racha de fatiga avanza una vez por sesión, toque los buckets que toque" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            listOf(1 to FatigueAdvice.NONE, 2 to FatigueAdvice.NONE, 3 to FatigueAdvice.SHORTEN_SESSION)
                .forEach { (streak, advice) ->
                    val out = h.apply(plans.full(*threeBuckets(), fatigue = 8 to 8).id)
                    withClue("sesión $streak, con tres buckets") {
                        out.profile.fatigueStreak shouldBe streak
                        out.adjustments.map { it.adjustment.fatigueAdvice }.distinct() shouldContainExactly
                            listOf(advice)
                    }
                }
            withClue("una sesión sin informe la corta, también con varios buckets") {
                h.apply(plans.full(*threeBuckets()).id).profile.fatigueStreak shouldBe 0
            }
        }
    }

    "el nivel cuenta el paso forLevel, con su comprensión y el género de su texto" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)

            // el par, flojo; la lectura del nivel, perfecta; la fila de la sesión, sin comprensión
            fun program() = arrayOf(
                PlanReading(
                    ReadingMode.RSVP,
                    TextGenre.DIVULGACION,
                    350,
                    items = List(3) {
                        QuestionType.LITERAL to
                            false
                    },
                ),
                PlanReading(
                    ReadingMode.RSVP_ORP,
                    TextGenre.DIVULGACION,
                    350,
                    items = List(3) {
                        QuestionType.LITERAL to
                            false
                    },
                ),
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
            )
            repeat(2) { h.apply(plans.full(*program()).id).level!!.unlockedLevelId.shouldBeNull() }
            val third = h.apply(plans.full(*program()).id).level.shouldNotBeNull()
            third.verdict.qualifying shouldBe 3
            third.unlockedLevelId shouldBe 2
            third.progress.sessionsCompleted shouldBe 3
            third.progress.bestComprehension shouldBe 1.0

            // nivel 6: dos géneros distintos. Cuenta el del texto del paso del nivel, no el del par ni el de la sesión
            h.levels.update(h.levels.get(6)!!.copy(unlockedAt = Instant.EPOCH))
            h.changeLevel(6)
            val texts = FakeTextRepository(h.sessions)
            listOf("div" to TextGenre.DIVULGACION, "nar" to TextGenre.NARRATIVA_SENCILLA).forEach { (id, genre) ->
                val only = TestRecords.segment("${id}k0", id, SegmentKind.CHUNK, 0, 0, 600)
                    .copy(wordCount = 700)
                texts.put(TestRecords.text(id, genre = genre).copy(wordCount = 700), "x".repeat(600), listOf(only))
            }
            // la narrativa, leída a medias hace poco: sin géneros contados, la propone «Seguir leyendo»
            h.sessions.create(TestRecords.session("leyendo", "nar", "nark0", 1_000, completed = false))
            // sin experimentos: lo que se mide aquí es la preferencia por género, no la reserva de plazas
            val plan = PlanProgramSession(texts, h.sessions, h.profiles, experiments = null)
            (plan(6) as ProgramPlan.Ready).textId shouldBe "nar"

            val sixth = h.apply(plans.full(*program(), levelId = 6).id).level.shouldNotBeNull()
            sixth.verdict.qualifying shouldBe 1
            sixth.verdict.distinctGenres shouldBe 1
            withClue("la narrativa ya cuenta: va antes la divulgación, que es la del par y no cuenta") {
                (plan(6) as ProgramPlan.Ready).textId shouldBe "div"
            }
            withClue("la pantalla de niveles cuenta lo mismo que el cierre") {
                val levels = ObserveLevelStatus(h.sessions, h.levels, h.profiles)().first().shouldNotBeNull().levels
                levels[0].verdict.qualifying shouldBe 3
                levels[5].verdict.qualifying shouldBe 1
                levels[5].verdict.distinctGenres shouldBe 1
            }
        }
    }

    "los géneros del nivel son los de los textos de sus pasos forLevel, no el de la sesión ni el del par" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            h.levels.update(h.levels.get(6)!!.copy(unlockedAt = Instant.EPOCH))
            h.changeLevel(6)
            // la fila de las dos sesiones dice ENSAYO y los dos pares leen noticias: solo el paso del nivel cambia
            val outcomes = listOf(TextGenre.NARRATIVA_SENCILLA, TextGenre.DIVULGACION).map { genre ->
                h.apply(
                    plans.full(
                        PlanReading(ReadingMode.RSVP, TextGenre.NOTICIAS, 350),
                        PlanReading(ReadingMode.RSVP_ORP, TextGenre.NOTICIAS, 350),
                        PlanReading(ReadingMode.GUIDED_FIXATIONS, genre, 280, forLevel = true),
                        levelId = 6,
                    ).id,
                ).level.shouldNotBeNull()
            }
            outcomes.map { it.verdict.distinctGenres } shouldContainExactly listOf(1, 2)
            withClue("la pantalla de niveles cuenta los mismos") {
                val levels = ObserveLevelStatus(h.sessions, h.levels, h.profiles)().first().shouldNotBeNull().levels
                levels[5].verdict.qualifying shouldBe 2
                levels[5].verdict.distinctGenres shouldBe 2
            }
        }
    }

    "la mejor sostenible del nivel es la del bucket de su paso forLevel, no la del par" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            // nueve sesiones: la curva se activa con ocho observaciones en los dos buckets, y el par es una
            val outcomes = List(9) {
                h.apply(
                    plans.full(
                        PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 450),
                        PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 450),
                        PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
                    ).id,
                )
            }

            fun best(bucket: AdaptiveBucket) = outcomes
                .mapNotNull { out -> out.adjustments.single { it.bucket == bucket }.adjustment.sustainable?.wpm }
                .maxOrNull()
                .shouldNotBeNull()
            withClue("los dos buckets tienen curva, con sostenibles distintas: si no, el test no distingue nada") {
                best(paced) shouldNotBe best(wordByWord)
            }
            outcomes.last().level.shouldNotBeNull().progress.bestSustainableWpm shouldBe best(paced)
            h.levels.get(1)!!.bestSustainableWpm shouldBe best(paced)
        }
    }

    "un paso forLevel medido de una sesión aún abierta no cuenta para el nivel hasta que se cierra" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            h.levels.update(h.levels.get(6)!!.copy(unlockedAt = Instant.EPOCH))
            h.changeLevel(6)
            val texts = FakeTextRepository(h.sessions)
            listOf("div" to TextGenre.DIVULGACION, "nar" to TextGenre.NARRATIVA_SENCILLA).forEach { (id, genre) ->
                val only = TestRecords.segment("${id}k0", id, SegmentKind.CHUNK, 0, 0, 600).copy(wordCount = 700)
                texts.put(TestRecords.text(id, genre = genre).copy(wordCount = 700), "x".repeat(600), listOf(only))
            }
            // «Seguir leyendo» propone la narrativa mientras ningún género cuente
            h.sessions.create(TestRecords.session("leyendo", "nar", "nark0", 1_000, completed = false))
            // sin experimentos: lo que se mide aquí es la preferencia por género, no la reserva de plazas
            val plan = PlanProgramSession(texts, h.sessions, h.profiles, experiments = null)

            // tras el paso 9 de la completa: el paso del nivel ya tiene su comprensión, falta la retención
            val open = plans.full(
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
                levelId = 6,
                open = true,
            )
            h.sessions.stepsOf(open.id).single { it.forLevel }.let {
                it.comprehension shouldBe 1.0
                it.excludedFromAnalysis shouldBe false
            }
            withClue("ni la pantalla de niveles ni «Entrenar» la cuentan") {
                val levels = ObserveLevelStatus(h.sessions, h.levels, h.profiles)().first().shouldNotBeNull().levels
                levels[5].verdict.qualifying shouldBe 0
                (plan(6) as ProgramPlan.Ready).textId shouldBe "nar"
            }
            withClue("ni el cierre de otra sesión del mismo nivel mientras tanto") {
                val other = plans.full(
                    PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.DIVULGACION, 280, forLevel = true),
                    levelId = 6,
                )
                h.apply(other.id).level.shouldNotBeNull().let {
                    it.verdict.qualifying shouldBe 1
                    it.progress.sessionsCompleted shouldBe 1
                }
            }

            h.sessions.close(open.copy(endedAt = h.clock.instant()), addToTotals = true)
            h.apply(open.id).level.shouldNotBeNull().let {
                it.verdict.qualifying shouldBe 2
                it.verdict.distinctGenres shouldBe 2
                it.progress.sessionsCompleted shouldBe 2
            }
        }
    }

    "el bucket decide con la configuración que congeló su primer paso, no con la de la fila de la sesión" {
        runTest {
            val h = AdaptiveHarness()
            val defaults = TestRecords.session("x", "t", null, 0, completed = true).config
            // la sesión sube con 0,90 bruto; la lectura del nivel se leyó con 0,75
            val level = defaults.copy(comprehensionIncreaseThreshold = 0.75, comprehensionDecreaseThreshold = 0.70)
            val session = Plans(h).full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 350),
                PlanReading(
                    ReadingMode.GUIDED_FIXATIONS,
                    TextGenre.NARRATIVA_SENCILLA,
                    280,
                    items = listOf(true, true, true, true, false).map { QuestionType.LITERAL to it },
                    forLevel = true,
                    config = level,
                ),
            )
            h.apply(session.id)
            withClue("0,8 bruto es alta con el umbral del paso (0,75) y no lo sería con el de la sesión (0,90)") {
                h.adaptive.get(paced).shouldNotBeNull().let {
                    it.lastComprehension.shouldNotBeNull() shouldBe (0.8 plusOrMinus 1e-12)
                    it.consecutiveHighComprehension shouldBe 1
                }
            }
            h.adaptive.get(wordByWord)!!.consecutiveHighComprehension shouldBe 1
        }
    }

    "un paso excluido no observa, no cuenta para el nivel ni sube los máximos; los demás de la sesión, sí" {
        runTest {
            val h = AdaptiveHarness()
            val session = Plans(h).full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350, items = firstOfPair, achieved = 360.0),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 350, excluded = true, achieved = 900.0),
                PlanReading(
                    ReadingMode.GUIDED_FIXATIONS,
                    TextGenre.NARRATIVA_SENCILLA,
                    280,
                    forLevel = true,
                    excluded = true,
                ),
            )
            val out = h.apply(session.id)
            h.adaptive.updateOf(session.id, wordByWord).shouldNotBeNull().let {
                withClue("del par queda el primero, solo, con su comprensión guardada") {
                    it.observationWeight shouldBe 3.0
                    it.observedComprehensionRaw.shouldNotBeNull() shouldBe (2.5 / 3.3 plusOrMinus 1e-12)
                }
            }
            withClue("el bucket del paso excluido pasa por el controlador sin observación, por su fatiga") {
                out.adjustments.single { it.bucket == paced }.adjustment.reason shouldBe AdjustmentReason.NOT_MEASURED
                h.adaptive.updateOf(session.id, paced)!!.observedWpm.shouldBeNull()
            }
            out.level.shouldNotBeNull().progress.sessionsCompleted shouldBe 0
            out.profile.maxWpmEverRecorded shouldBe 360
            out.profile.bestComprehension.shouldNotBeNull() shouldBe (2.5 / 3.3 plusOrMinus 1e-12)
        }
    }

    "la mejor comprensión del perfil es la del par junto, no la del mejor de sus dos pasos de tres ítems" {
        runTest {
            val h = AdaptiveHarness()
            val session = Plans(h).full(
                // por defecto, tres literales acertados
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350),
                PlanReading(
                    ReadingMode.RSVP_ORP,
                    TextGenre.DIVULGACION,
                    350,
                    items = listOf(true, false, false).map { QuestionType.LITERAL to it },
                ),
                origin = SessionOrigin.FREE,
            )
            val out = h.apply(session.id)
            withClue("3 de 3 y 1 de 3 son una lectura de 4 de 6, no un 100 %") {
                out.profile.bestComprehension.shouldNotBeNull() shouldBe (4.0 / 6.0 plusOrMinus 1e-12)
            }
            h.adaptive.get(wordByWord)!!.lastComprehension.shouldNotBeNull() shouldBe (4.0 / 6.0 plusOrMinus 1e-12)
        }
    }

    "los dos máximos del perfil van cada uno por su lado: el WPM del paso más rápido, la comprensión de la mejor" {
        runTest {
            val h = AdaptiveHarness()
            val poor = listOf(true, false, false).map { QuestionType.LITERAL to it }
            val session = Plans(h).full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 450, items = poor, achieved = 460.0),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 450, items = poor, achieved = 455.0),
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
            )
            h.apply(session.id).profile.let {
                it.maxWpmEverRecorded shouldBe 460
                it.bestComprehension shouldBe 1.0
            }
        }
    }

    "el sondeo es del paso: el par que sondea no toca las rachas, el resto de la sesión sí, y no cuenta para el nivel" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            val probing = plans.full(
                PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 400, role = SessionRole.PROBE),
                PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 400, role = SessionRole.PROBE),
                PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
            )
            val out = h.apply(probing.id)
            out.adjustments.single { it.bucket == wordByWord }.adjustment.reason shouldBe AdjustmentReason.PROBE_RESULT
            h.adaptive.get(wordByWord)!!.let {
                it.lastComprehension.shouldBeNull()
                it.consecutiveHighComprehension shouldBe 0
                it.sessionsSinceProbe shouldBe 0
                it.observationCount shouldBe 1
            }
            h.adaptive.get(paced)!!.let {
                it.lastComprehension shouldBe 1.0
                it.consecutiveHighComprehension shouldBe 1
                it.sessionsSinceProbe shouldBe 1
            }
            withClue("un paso del nivel que sondea no mide el nivel") {
                val probeForLevel = plans.full(
                    PlanReading(
                        ReadingMode.GUIDED_FIXATIONS,
                        TextGenre.NARRATIVA_SENCILLA,
                        330,
                        forLevel = true,
                        role = SessionRole.PROBE,
                    ),
                )
                h.apply(probeForLevel.id).level!!.progress.sessionsCompleted shouldBe 1
            }
            withClue("con el par a medias —un paso sondea y otro no—, el bucket entra como sondeo y no revienta") {
                val mixed = plans.full(
                    PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 400, role = SessionRole.PROBE),
                    PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 400),
                    origin = SessionOrigin.FREE,
                )
                h.apply(mixed.id).adjustments.single().adjustment.reason shouldBe AdjustmentReason.PROBE_RESULT
            }
        }
    }

    "el historial del cierre y la reconstrucción dicen lo mismo, bucket a bucket, con sesiones de pasos y de un texto" {
        runTest {
            val h = AdaptiveHarness()
            val plans = Plans(h)
            val raws = listOf(true, true, false, true, true, true, false, true, true, true, true, false)
            raws.forEachIndexed { i, good ->
                val items = listOf(
                    QuestionType.LITERAL to true,
                    QuestionType.MAIN_IDEA to good,
                    QuestionType.DETAIL to (i % 3 != 0),
                )
                val fatigue = listOf(null, 3 to 2, 8 to 4, 8 to 8, null, 6 to 6)[i % 6]
                val role = if (i == 9) SessionRole.PROBE else SessionRole.STANDARD
                val wpm = if (i == 9) 420 else 300 + 5 * i
                plans.full(
                    PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, wpm, items = items, role = role),
                    PlanReading(
                        ReadingMode.RSVP_ORP,
                        TextGenre.NOTICIAS,
                        wpm,
                        items = secondOfPair,
                        role = role,
                        excluded =
                        i == 4,
                    ),
                    // dos lecturas de grupos a WPM distintos: dos observaciones del mismo bucket por sesión
                    PlanReading(ReadingMode.CHUNKED, TextGenre.DIVULGACION, 280 + i, items = items),
                    PlanReading(ReadingMode.CHUNKED, TextGenre.NOTICIAS, 330 + i, items = secondOfPair),
                    PlanReading(
                        ReadingMode.GUIDED_FIXATIONS,
                        TextGenre.LITERATURA,
                        260,
                        forLevel = true,
                        items = items,
                    ),
                    fatigue = fatigue,
                )
                // una sesión de un texto en medio, del mismo bucket que el par
                if (i % 4 == 1) h.closed(0.9, nominal = 310, fatigue = 8 to 8)
            }
            ApplyPendingOutcomes(h.sessions, h.apply)()
            h.adaptive.get(wordByWord)!!.observationCount shouldBe 12 + 3
            h.adaptive.get(chunked)!!.observationCount shouldBe 2 * 12
            listOf(wordByWord, chunked, paced).forEach { bucket ->
                withClue("$bucket") {
                    val stored = h.adaptive.get(bucket).shouldNotBeNull()
                    h.reconstruct(bucket).toRecord(bucket, stored.updatedAt) shouldBe stored
                }
            }
        }
    }
})

/** Una lectura de una sesión con plan y sus preguntas inmediatas (docs/07 §7.1). */
private data class PlanReading(
    val mode: ReadingMode,
    val genre: TextGenre,
    /** El WPM nominal, que es también el del plan (`targetWpm`): el lector no deja cambiarlo en el par. */
    val nominal: Int,
    /** Cada ítem que puntúa con su tipo y si se acertó; null, una lectura sin preguntas. */
    val items: List<Pair<QuestionType, Boolean>>? = List(3) { QuestionType.LITERAL to true },
    val role: SessionRole = SessionRole.STANDARD,
    val forLevel: Boolean = false,
    val excluded: Boolean = false,
    val achieved: Double = nominal + 10.0,
    /** La configuración congelada del paso; null, la de la sesión. */
    val config: SessionConfigSnapshot? = null,
)

/** Las tres lecturas con preguntas de tres buckets: el par, un bloque de grupos con preguntas y la del nivel. */
private fun threeBuckets(): Array<PlanReading> = arrayOf(
    PlanReading(ReadingMode.RSVP, TextGenre.DIVULGACION, 350),
    PlanReading(ReadingMode.RSVP_ORP, TextGenre.DIVULGACION, 350),
    PlanReading(ReadingMode.CHUNKED, TextGenre.NOTICIAS, 300),
    PlanReading(ReadingMode.GUIDED_FIXATIONS, TextGenre.NARRATIVA_SENCILLA, 280, forLevel = true),
)

/**
 * Sesiones con plan ya cerradas, como las dejarían el anfitrión y sus pasos: el calentamiento, y por
 * cada lectura su paso y, si tiene preguntas, el de sus preguntas inmediatas; las respuestas cuelgan de
 * la lectura (su `stepIndex`), con la trampa y una de retención que no puntúan. La comprensión de cada
 * lectura es la de sus respuestas, puntuada como `ScoreAnswers`. La fila de la sesión no tiene modo con
 * familia ni comprensión: todo lo que cuenta está en sus pasos.
 */
private class Plans(private val h: AdaptiveHarness) {
    private var n = 0

    suspend fun full(
        vararg readings: PlanReading,
        origin: SessionOrigin = SessionOrigin.LEVEL_PROGRAM,
        levelId: Int = 1,
        fatigue: Pair<Int, Int>? = null,
        open: Boolean = false,
    ): SessionRecord {
        val id = "plan${++n}"
        val startedAt = h.clock.instant()
        val session = TestRecords.session(id, "t-plan", null, startedAt.toEpochMilli(), completed = true, open = open)
            .copy(
                planKind = SessionPlanKind.FULL,
                mode = ReadingMode.ADAPTIVE,
                plannedBy = origin,
                levelId = levelId.takeIf { origin == SessionOrigin.LEVEL_PROGRAM },
                textGenre = TextGenre.ENSAYO,
            )
        val steps = mutableListOf(
            SessionStepRecord(
                id,
                0,
                BlockKind.WARMUP,
                ReadingMode.PERIPHERAL_DRILL,
                StepStatus.DONE,
                config = session.config,
            ),
        )
        val answers = mutableListOf<AnswerRecord>()
        readings.forEach { reading ->
            val index = steps.size
            steps += reading.step(session, index)
            val items = reading.items ?: return@forEach
            val set = persist("$id-$index", items)
            steps += SessionStepRecord(
                sessionId = id, stepIndex = index + 1, kind = BlockKind.TEST, mode = ReadingMode.COMPREHENSION_TEST,
                status = StepStatus.DONE, config = session.config, aboutStepIndex = index,
                delayBucket = DelayBucket.IMMEDIATE, questionCount = items.size, questionSetId = set.set.id,
                questionIds = set.questions.map { it.id },
            )
            answers += set.scoring.zip(items).map { (question, item) ->
                val selected = if (item.second) 0 else 1
                AnswerRecord(id, null, question.id, selected, item.second, 1_000, null, DelayBucket.IMMEDIATE, index)
            }
            // la trampa se responde y no puntúa; una de retención tampoco dice cómo se leyó
            answers += AnswerRecord(id, null, set.trap!!.id, 1, false, 1_000, null, DelayBucket.IMMEDIATE, index)
            answers += AnswerRecord(id, null, set.scoring.first().id, 0, true, 1_000, null, DelayBucket.MIN_10, index)
        }
        h.sessions.createWithSteps(session, steps)
        h.questions.saveAnswers(answers)
        fatigue?.let { (visual, mental) ->
            h.fatigue.save(
                FatigueReportRecord(id, visual, mental, null, null, null, null, startedAt.plusSeconds(70), 10),
            )
        }
        h.clock.advance(Duration.ofMinutes(2))
        return session
    }

    private suspend fun persist(
        hash: String,
        items: List<Pair<QuestionType, Boolean>>,
    ): StoredQuestionSet = h.questions.persist(
        GeneratedQuestionSet(
            segmentHash = hash,
            generatorId = GeneratorIds.LOCAL_HEURISTIC,
            generatorVersion = "LOCAL_1",
            qualityTier = QualityTier.C,
            language = "es",
            questions = items.mapIndexed { i, (type, _) -> GeneratedQuestion(type, "Ítem ${i + 1}", OPTIONS, 0) } +
                GeneratedQuestion(QuestionType.LITERAL, "Trampa", OPTIONS, 0, isTrap = true),
        ),
        segmentId = null,
    )

    private fun PlanReading.step(
        session: SessionRecord,
        index: Int,
    ): SessionStepRecord {
        val frozen = config ?: session.config
        // como la escribiría ScoreAnswers: con los pesos por tipo que congeló el paso
        val measured = items?.let { list ->
            Comprehension.of(list.map { ScoredItem(it.first, it.second) }, OPTIONS.size, frozen.questionTypeWeights)
        }
        return SessionStepRecord(
            sessionId = session.id,
            stepIndex = index,
            kind = SessionStepRecord.kindFor(mode),
            mode = mode,
            status = StepStatus.DONE,
            forLevel = forLevel,
            role = role.name,
            textId = "t-${genre.name}",
            segmentId = "${session.id}-seg$index",
            textGenre = genre,
            textDifficultyScore = 0.5,
            difficultyFormulaId = "DIFFICULTY_1",
            targetWpm = nominal,
            config = frozen,
            startedAt = session.startedAt,
            completedAt = session.startedAt.plusSeconds(index.toLong()),
            completed = true,
            wordsPresented = 500,
            activeMillis = 90_000,
            nominalWpm = nominal,
            achievedWpm = achieved,
            excludedFromAnalysis = excluded,
            comprehension = measured?.raw,
            comprehensionCorrected = measured?.corrected,
        )
    }

    private companion object {
        val OPTIONS = listOf("a", "b", "c", "d")
    }
}

/** Una fila cualquiera de `adaptive_update`, para ocupar un id. */
private val AdaptiveUpdateRecordSample = AdaptiveUpdateRecord(
    id = "muestra", sessionId = "muestra", bucket = AdaptiveHarness.BUCKET, observedWpm = null,
    observedComprehensionRaw = null, observedComprehensionCorrected = null, observationWeight = 0.0,
    reason = AdjustmentReason.NOT_MEASURED.name, targetBefore = 250, targetAfter = 250, sustainableWpm = null,
    sustainableWpmError = null, fitConfidence = 0.0, observationCount = 0, curveActive = false,
    plateauDetected = false, probeNext = false, probeWpm = null, fatigueAdvice = emptyList(),
    plateauAdvice = emptyList(), recordedAt = Instant.EPOCH,
)
