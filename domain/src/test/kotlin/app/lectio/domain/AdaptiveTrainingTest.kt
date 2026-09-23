package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.Lever
import app.lectio.engine.adaptive.PlateauAdvice
import app.lectio.engine.metrics.corrected
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.test.runTest

/**
 * El cableado del adaptativo en el dominio (docs/04 §6, docs/07 §6): lo que `ApplySessionOutcome`
 * guarda al cerrar cada sesión, de dónde parte, qué es idempotente, el sondeo, la fatiga, los
 * niveles, los totales del perfil y que un estado guardado se reconstruye desde el historial.
 */
class AdaptiveTrainingTest : StringSpec({

    val bucket = AdaptiveBucket(SessionLifecycle.LOCAL_PROFILE, ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

    /** Los ítems que puntúan de cada sesión medida del arnés; el peso de su observación. */
    val scoringItems = 6

    /** Todo en memoria, con un reloj que avanza dos minutos por sesión. */
    class Harness(
        prefs: UserPreferences = UserPreferences(),
        baselineWpm: Int? = null,
    ) {
        val clock = MutableClock(Instant.ofEpochMilli(1_000_000_000))
        val adaptive = FakeAdaptiveRepository()
        val sessions = FakeSessionRepository(adaptive)
        val questions = FakeQuestionRepository()
        val fatigue = FakeFatigueRepository()
        val levels = FakeLevelRepository()
        val profiles = FakeProfileRepository(baselineWpm = baselineWpm)
        val settings = FakeSettingsRepository(prefs)
        val ids = CountingIds("u")
        val apply = ApplySessionOutcome(sessions, questions, adaptive, fatigue, levels, profiles, settings, clock, ids)
        val suggest = SuggestedStart(adaptive, settings, ApplyPendingOutcomes(sessions, apply))
        val reconstruct = ReconstructAdaptiveState(sessions, questions, adaptive, fatigue, profiles, settings)
        val changeLevel = ChangeCurrentLevel(levels, profiles)
        private var count = 0
        private var questionSet: StoredQuestionSet? = null

        /**
         * Seis ítems que puntúan y una trampa (docs/06 §3.1), guardados una vez: las respuestas del
         * arnés apuntan a preguntas de verdad, y así el peso de una observación —los ítems que
         * puntúan— se distingue de «cuántas respuestas hay».
         */
        private suspend fun questionSet(): StoredQuestionSet = questionSet ?: questions.persist(
            GeneratedQuestionSet(
                segmentHash = "hash-t1",
                generatorId = GeneratorIds.LOCAL_HEURISTIC,
                generatorVersion = "LOCAL_1",
                qualityTier = QualityTier.C,
                language = "es",
                questions = List(scoringItems) { question("Ítem ${it + 1}") } + question("Trampa", trap = true),
            ),
            segmentId = null,
        ).also { questionSet = it }

        private fun question(
            stem: String,
            trap: Boolean = false,
        ) = GeneratedQuestion(QuestionType.LITERAL, stem, listOf("a", "b", "c", "d"), correctIndex = 0, isTrap = trap)

        /**
         * Una sesión cerrada y guardada, con [items] respuestas que puntúan si se midió —más una a la
         * trampa y una sonda de retención, que no puntúan— y su informe de fatiga si lo hay; el reloj
         * avanza después, para que la siguiente cierre más tarde.
         */
        @Suppress("LongParameterList") // cada hecho de la sesión con su nombre; el test pone solo los suyos
        suspend fun closed(
            raw: Double?,
            mode: ReadingMode = ReadingMode.RSVP,
            genre: TextGenre = TextGenre.DIVULGACION,
            nominal: Int = 300,
            achieved: Double = 310.0,
            excluded: Boolean = false,
            role: SessionRole = SessionRole.STANDARD,
            origin: SessionOrigin = SessionOrigin.FREE,
            levelId: Int? = null,
            fatigue: Pair<Int, Int>? = null,
            items: Int = scoringItems,
        ): SessionRecord {
            val id = "s${++count}"
            val startedAt = clock.instant()
            val record = TestRecords.session(id, "t1", null, startedAt.toEpochMilli(), completed = true).copy(
                mode = mode, textGenre = genre, nominalWpm = nominal, achievedWpm = achieved,
                comprehension = raw, comprehensionCorrected = raw?.let { corrected(it, 4) },
                excludedFromAnalysis = excluded, role = role.name, plannedBy = origin, levelId = levelId,
                wordsPresented = 500, activeMillis = 90_000,
            )
            sessions.create(record)
            if (raw != null) {
                val set = questionSet()
                val scoring = set.scoring.take(items)
                fun answer(
                    question: QuestionRecord,
                    delay: DelayBucket = DelayBucket.IMMEDIATE,
                ) = AnswerRecord(id, null, question.id, 0, true, 1_000, null, delay)
                // la trampa y la sonda de retención se responden y no puntúan (docs/06 §3.1): el peso
                // de la observación son los ítems que puntúan, no las respuestas que hay
                questions.saveAnswers(
                    scoring.map { answer(it) } + answer(set.trap!!) + answer(scoring.first(), DelayBucket.HOURS_24),
                )
            }
            fatigue?.let { (visual, mental) ->
                this.fatigue.save(
                    FatigueReportRecord(id, visual, mental, null, null, null, null, startedAt.plusSeconds(70), 10),
                )
            }
            clock.advance(Duration.ofMinutes(2))
            return record
        }

        /** Lee a la velocidad que el adaptativo propone, cierra la sesión y la pasa por él. */
        suspend fun train(
            raw: Double?,
            fatigue: Pair<Int, Int>? = null,
            role: SessionRole = SessionRole.STANDARD,
            nominal: Int? = null,
        ): SessionOutcome {
            val wpm = nominal ?: suggest(TextGenre.DIVULGACION, ReadingMode.RSVP).wpm
            return apply(closed(raw, nominal = wpm, role = role, fatigue = fatigue).id)
        }
    }

    "diez sesiones medidas: siete por reglas, la octava ya por curva, y un ajuste por sesión con la serie en orden" {
        runTest {
            val h = Harness()
            // sin línea base se parte del WPM por defecto de los ajustes, 250. docs/04 §6.3 con un 92 % en
            // cada una: mantener, mantener, subir un 5 % (que consume la racha), mantener, mantener,
            // subir, mantener; a la octava observación gobierna la curva (§87b)
            val rules = listOf(
                AdjustmentReason.RULE_HOLD to 250,
                AdjustmentReason.RULE_HOLD to 250,
                AdjustmentReason.RULE_INCREASE to 263,
                AdjustmentReason.RULE_HOLD to 263,
                AdjustmentReason.RULE_HOLD to 263,
                AdjustmentReason.RULE_INCREASE to 276,
                AdjustmentReason.RULE_HOLD to 276,
            )
            rules.forEachIndexed { i, (reason, target) ->
                val adjustment = h.train(0.92).adjustment.shouldNotBeNull()
                withClue("sesión ${i + 1}") {
                    adjustment.reason shouldBe reason
                    adjustment.targetAfter shouldBe target
                    adjustment.curveActive.shouldBeFalse()
                    adjustment.sustainable.shouldBeNull()
                }
            }
            val byCurve = (8..10).map { h.train(0.92).adjustment!! }
            byCurve.forEachIndexed { i, adjustment ->
                withClue("sesión ${i + 8}") {
                    adjustment.curveActive.shouldBeTrue()
                    adjustment.reason shouldNotBe AdjustmentReason.RULE_HOLD
                    adjustment.reason shouldNotBe AdjustmentReason.RULE_INCREASE
                    adjustment.sustainable.shouldNotBeNull()
                }
            }

            val state = h.adaptive.get(bucket)!!
            state.observationCount shouldBe 10
            state.lastComprehension shouldBe 0.92
            withClue("el prior guardado es el de la configuración: no hay línea base") {
                state.priorAsymptote shouldBe 0.92
                state.priorW50 shouldBe 450.0
                state.priorSlope shouldBe 90.0
            }
            // un ajuste por sesión, con lo observado y en orden; la serie de sostenibles sale de los de curva
            val updates = h.adaptive.updatesOf(bucket, 20).asReversed()
            updates.map { it.sessionId } shouldContainExactly (1..10).map { "s$it" }
            updates.map { it.observedWpm } shouldContainExactly
                listOf(250.0, 250.0, 250.0, 263.0, 263.0, 263.0, 276.0) + byCurve.map { it.targetBefore.toDouble() }
            withClue("el peso son los seis ítems que puntúan, no la trampa ni la sonda de retención") {
                updates.map { it.observationWeight }.distinct() shouldContainExactly listOf(6.0)
            }
            updates.map { it.curveActive } shouldContainExactly List(7) { false } + List(3) { true }
            updates.takeLast(3).map { it.sustainableWpm } shouldContainExactly byCurve.map { it.sustainable!!.wpm }
            updates.take(7).map { it.sustainableWpm }.distinct() shouldContainExactly listOf(null)
            updates.map { it.targetBefore to it.targetAfter }.zipWithNext().forEach { (a, b) ->
                withClue("cada ajuste parte de donde dejó el anterior") { b.first shouldBe a.second }
            }
            // el perfil: máximos de las sesiones medidas y dentro del análisis
            h.profiles.local().maxWpmEverRecorded shouldBe 310
            h.profiles.local().bestComprehension shouldBe 0.92
        }
    }

    "cerrar dos veces la misma sesión devuelve lo guardado: un solo ajuste y el mismo resultado" {
        runTest {
            val h = Harness()
            repeat(8) { h.train(0.9) }
            val session = h.closed(0.88)
            val first = h.apply(session.id)
            val stateAfter = h.adaptive.get(bucket)
            val second = h.apply(session.id)
            second shouldBe first
            h.adaptive.allUpdates().count { it.sessionId == session.id } shouldBe 1
            h.adaptive.get(bucket) shouldBe stateAfter
            withClue("el ajuste guardado vuelve con su estimación, que es la que se enseña") {
                val replayed = second.adjustment.shouldNotBeNull()
                replayed.curveActive.shouldBeTrue()
                replayed.sustainable shouldBe first.adjustment?.sustainable
            }
        }
    }

    "una sesión abierta o inexistente no pasa por el adaptativo" {
        runTest {
            val h = Harness()
            val open = TestRecords.session("abierta", "t1", null, 5_000, completed = false, open = true)
            h.sessions.create(open)
            shouldThrow<IllegalStateException> { h.apply("abierta") }
            shouldThrow<IllegalArgumentException> { h.apply("no-existe") }
        }
    }

    "sin comprensión medida: NOT_MEASURED, el objetivo no se mueve y el perfil no sube sus máximos" {
        runTest {
            val h = Harness()
            val out = h.train(null)
            val adjustment = out.adjustment.shouldNotBeNull()
            adjustment.reason shouldBe AdjustmentReason.NOT_MEASURED
            adjustment.targetAfter shouldBe 250
            val update = h.adaptive.allUpdates().single()
            update.observedWpm.shouldBeNull()
            update.observedComprehensionRaw.shouldBeNull()
            update.observationWeight shouldBe 0.0
            h.profiles.local().maxWpmEverRecorded shouldBe 0
            h.profiles.local().bestComprehension.shouldBeNull()
            h.adaptive.get(bucket)!!.observationCount shouldBe 0
        }
    }

    "una sesión excluida del análisis no es observación, ni ahora ni en el historial de la siguiente" {
        runTest {
            val h = Harness()
            val excluded = h.apply(h.closed(0.9, excluded = true).id)
            excluded.adjustment!!.reason shouldBe AdjustmentReason.NOT_MEASURED
            h.adaptive.allUpdates().single().observedWpm.shouldBeNull()
            h.profiles.local().maxWpmEverRecorded shouldBe 0
            h.train(0.9)
            h.adaptive.get(bucket)!!.observationCount shouldBe 1
        }
    }

    "el eje de la observación es el de la familia: nominal con ritmo impuesto, real en la página libre" {
        runTest {
            val h = Harness()
            h.apply(h.closed(0.9, mode = ReadingMode.RSVP, nominal = 300, achieved = 287.5).id)
            h.apply(h.closed(0.9, mode = ReadingMode.CONVENTIONAL, nominal = 0, achieved = 212.4).id)
            h.apply(h.closed(0.9, mode = ReadingMode.CONVENTIONAL_PACED, nominal = 260, achieved = 251.0).id)
            h.adaptive.allUpdates().map { it.bucket.modeFamily to it.observedWpm } shouldContainExactly listOf(
                ModeFamily.WORD_BY_WORD to 300.0,
                ModeFamily.FREE_PAGE to 212.4,
                ModeFamily.PACED_PAGE to 260.0,
            )
        }
    }

    "solo las libres y las del programa alimentan la curva; línea base, experimento y transferencia, no (G98)" {
        runTest {
            SessionOrigin.entries.forEach { origin ->
                val h = Harness()
                val feeds = origin == SessionOrigin.FREE || origin == SessionOrigin.LEVEL_PROGRAM
                val levelId = 1.takeIf { origin == SessionOrigin.LEVEL_PROGRAM }
                val session = h.closed(0.9, origin = origin, levelId = levelId, fatigue = 8 to 8)
                val out = h.apply(session.id)
                withClue("$origin, medida y dentro del análisis") {
                    SessionObservations(h.questions).of(session, ModeFamily.WORD_BY_WORD)?.wpm shouldBe
                        300.0.takeIf { feeds }
                    val update = h.adaptive.updateOf(session.id, bucket).shouldNotBeNull()
                    update.observedWpm shouldBe 300.0.takeIf { feeds }
                    h.adaptive.get(bucket)!!.observationCount shouldBe (if (feeds) 1 else 0)
                    if (!feeds) {
                        out.adjustment!!.reason shouldBe AdjustmentReason.NOT_MEASURED
                        h.adaptive.get(bucket)!!.lastComprehension.shouldBeNull()
                    }
                    withClue("la fatiga es de la persona: cuenta venga de donde venga la sesión (G111)") {
                        out.profile.fatigueStreak shouldBe 1
                    }
                    withClue("y deja su fila, así que el barrido no vuelve a por ella") {
                        h.sessions.closedWithoutOutcome().shouldBeEmpty()
                    }
                }
            }
        }
    }

    "la página libre no admite sondeos: con meseta y el contador a punto, ni el ajuste ni su fila anuncian uno" {
        runTest {
            val h = Harness()
            val free = bucket.copy(modeFamily = ModeFamily.FREE_PAGE)
            // el modo 1 sin marcapasos no pide sugerencia (G137): un sondeo anunciado no llegaría nunca
            repeat(48) { h.apply(h.closed(0.92, mode = ReadingMode.CONVENTIONAL, nominal = 0, achieved = 300.0).id) }
            val state = h.adaptive.get(free)!!
            state.plateauDetected.shouldBeTrue()
            withClue("con sondeos, el contador ya lo pediría") {
                state.toEngine(fatigueStreak = 0).probeDue(AdaptiveConfig()).shouldBeTrue()
            }
            val updates = h.adaptive.allUpdates().filter { it.bucket == free }
            updates.none { it.probeNext }.shouldBeTrue()
            updates.all { it.probeWpm == null }.shouldBeTrue()
            val last = updates.last()
            last.plateauAdvice shouldNotContain PlateauAdviceNames.PROBE
            last.plateauAdvice shouldContain PlateauAdviceNames.CHANGE_GENRE
            withClue("el resumen, que lee el ajuste guardado, tampoco lo promete") {
                h.apply(updates.last().sessionId).adjustment!!.probeNext.shouldBeFalse()
            }
            withClue("la reconstrucción decide con la misma configuración") {
                h.reconstruct(free).toRecord(free, state.updatedAt) shouldBe state
            }
        }
    }

    "un modo sin familia no tiene bucket: sin ajuste, y la sesión cuenta igual para el perfil" {
        runTest {
            val h = Harness()
            val out = h.apply(h.closed(0.9, mode = ReadingMode.PERIPHERAL_DRILL).id)
            out.adjustment.shouldBeNull()
            h.adaptive.allUpdates().shouldBeEmpty()
            out.profile.bestComprehension shouldBe 0.9
            h.suggest(TextGenre.DIVULGACION, ReadingMode.PERIPHERAL_DRILL) shouldBe
                StartSuggestion(250, SessionRole.STANDARD, fromAdaptive = false)
        }
    }

    "con línea base en el perfil, el bucket parte de ella y el prior guardado es el suyo" {
        runTest {
            val h = Harness(baselineWpm = 240)
            val out = h.train(0.9)
            out.adjustment!!.targetBefore shouldBe 240
            val state = h.adaptive.get(bucket)!!
            // docs/04 §6.2 con la conjetura de AdaptiveState.fromBaseline: el codo a baselineWpm + 2·s
            state.priorW50 shouldBe 240.0 + 2 * 90.0
            state.priorAsymptote shouldBe 0.92
            state.priorSlope shouldBe 90.0
        }
    }

    "el WPM de partida: el de los ajustes sin estado, el objetivo del bucket con él, y el de sondeo cuando toca" {
        runTest {
            val h = Harness()
            h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP) shouldBe
                StartSuggestion(250, SessionRole.STANDARD, fromAdaptive = false)
            repeat(8) { h.train(0.92) }
            val state = h.adaptive.get(bucket)!!
            h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP_ORP) shouldBe
                StartSuggestion(state.currentTargetWpm, SessionRole.STANDARD, fromAdaptive = true)
            withClue("otro género es otro bucket, sin estado todavía") {
                h.suggest(TextGenre.LITERATURA, ReadingMode.RSVP).fromAdaptive.shouldBeFalse()
            }

            // meseta detectada y el contador a punto (docs/04 §6.5, docs/10 §89b): el último ajuste
            // anunció el sondeo con su velocidad
            h.adaptive.upsert(state.copy(plateauDetected = true, sessionsSinceProbe = 4))
            val last = h.adaptive.updatesOf(bucket, 1).single()
            h.clock.advance(Duration.ofMinutes(1))
            h.adaptive.recordUpdate(
                last.copy(
                    id = "anuncio",
                    sessionId = "anuncio",
                    probeNext = true,
                    probeWpm = 500,
                    recordedAt = h.clock.instant(),
                ),
            )
            h.suggest(TextGenre.NOTICIAS, ReadingMode.RSVP) shouldBe
                StartSuggestion(500, SessionRole.PROBE, fromAdaptive = true)

            // el sondeo entra en la curva, vuelve el objetivo a la sostenible y no toca las rachas
            val before = h.adaptive.get(bucket)!!
            val probeSession = h.closed(0.5, role = SessionRole.PROBE, nominal = 500)
            val probe = h.apply(probeSession.id)
            probe.adjustment!!.reason shouldBe AdjustmentReason.PROBE_RESULT
            val after = h.adaptive.get(bucket)!!
            after.consecutiveHighComprehension shouldBe before.consecutiveHighComprehension
            after.consecutiveLowComprehension shouldBe before.consecutiveLowComprehension
            after.lastComprehension shouldBe before.lastComprehension
            after.sessionsSinceProbe shouldBe 0
            after.observationCount shouldBe before.observationCount + 1
            h.adaptive.updateOf(probeSession.id, bucket)!!.observedWpm shouldBe 500.0
            withClue("ya no toca sondear: el turno pasó") {
                h.suggest(TextGenre.DIVULGACION, ReadingMode.RSVP).role shouldBe SessionRole.STANDARD
            }
        }
    }

    "fatiga visual por encima de 7 tres sesiones seguidas: frenar, acortar la sesión y la racha en el perfil" {
        runTest {
            val h = Harness()
            // docs/04 §6.4: con la media ≥ 7 se frena al 90 % de la actual, desde los 250 de partida:
            // 225, 203 y, con la subida de la regla ya recortada, 183; docs/10 §137c: a la tercera, acortar
            val expected = listOf(
                Triple(225, FatigueAdvice.NONE, 1),
                Triple(203, FatigueAdvice.NONE, 2),
                Triple(183, FatigueAdvice.SHORTEN_SESSION, 3),
            )
            expected.forEachIndexed { i, (target, advice, streak) ->
                val out = h.train(0.92, fatigue = 8 to 8)
                val adjustment = out.adjustment.shouldNotBeNull()
                withClue("sesión ${i + 1}") {
                    adjustment.reason shouldBe AdjustmentReason.FATIGUE_BRAKE
                    adjustment.targetAfter shouldBe target
                    adjustment.fatigueAdvice shouldBe advice
                    out.profile.fatigueStreak shouldBe streak
                    h.adaptive.get(bucket)!!.fatigueCap shouldBe target
                }
            }
            h.adaptive.allUpdates().last().fatigueAdvice shouldContainExactly listOf("SHORTEN_SESSION")
            withClue("una sesión sin informe corta la racha: tres seguidas tienen que estar medidas") {
                h.train(0.92).profile.fatigueStreak shouldBe 0
            }
        }
    }

    "una sesión aplicada tarde no toma la fatiga de las posteriores, y la reconstrucción dice lo mismo" {
        runTest {
            val h = Harness()
            // la primera se cierra sin informe —se salió de su fatiga sin guardar— y queda pendiente;
            // la segunda sí lo guarda, alto, antes de que nadie barra
            val late = h.closed(0.9)
            val next = h.closed(0.9, fatigue = 8 to 8)
            val first = h.apply(late.id).adjustment.shouldNotBeNull()
            withClue("con el informe de después entre los recientes, la fatiga frenaba a 225") {
                first.reason shouldBe AdjustmentReason.RULE_HOLD
                first.targetAfter shouldBe 250
                h.adaptive.get(bucket)!!.fatigueCap.shouldBeNull()
            }
            withClue("la de después sí frena con el suyo: el corte no se lo come") {
                // un minuto después, para que los dos ajustes no empaten en `recordedAt`, que ordena el historial
                h.clock.advance(Duration.ofMinutes(1))
                h.apply(next.id).adjustment!!.reason shouldBe AdjustmentReason.FATIGUE_BRAKE
            }
            val stored = h.adaptive.get(bucket)!!
            h.reconstruct(bucket).toRecord(bucket, stored.updatedAt) shouldBe stored
        }
    }

    "niveles: tres al 0,86 bruto en el 1 abren el 2 y suben el vigente; la libre y la de 0,84 no cuentan; bajar dura" {
        runTest {
            val h = Harness()

            // el umbral se compara en escala bruta (docs/07 §6, docs/10 §175a, CLAUDE.md): 0,86 bruto
            // cuenta aunque su corregida con k = 4 sea 0,813 < 0,85; 0,84 no llega en ninguna escala
            suspend fun program(
                level: Int,
                raw: Double = 0.86,
            ) = h.closed(raw, origin = SessionOrigin.LEVEL_PROGRAM, levelId = level)

            h.apply(h.closed(0.86, origin = SessionOrigin.FREE, levelId = 1).id).level.shouldBeNull()
            h.apply(program(1).id).level!!.let {
                it.verdict.qualifying shouldBe 1
                it.progress.sessionsCompleted shouldBe 1
                it.unlockedLevelId.shouldBeNull()
            }
            h.apply(program(1, raw = 0.84).id).level!!.let {
                it.verdict.qualifying shouldBe 1
                it.progress.sessionsCompleted shouldBe 2
            }
            h.apply(program(1).id).level!!.verdict.unlockNext.shouldBeFalse()
            val thirdSession = program(1)
            val unlockedAt = h.clock.instant()
            val third = h.apply(thirdSession.id)
            val level = third.level.shouldNotBeNull()
            level.verdict.unlockNext.shouldBeTrue()
            level.unlockedLevelId shouldBe 2
            level.progress.sessionsCompleted shouldBe 4
            level.progress.bestComprehension shouldBe 0.86
            level.progress.completedAt shouldBe unlockedAt
            h.levels.get(2)!!.unlockedAt shouldBe unlockedAt
            h.levels.get(3)!!.unlockedAt.shouldBeNull()
            third.profile.currentLevel shouldBe 2
            withClue("pedirlo otra vez dice lo mismo y no lo desbloquea otra vez") {
                h.apply(thirdSession.id) shouldBe third
                h.levels.get(1)!!.completedAt shouldBe unlockedAt
            }

            // docs/07 §6, docs/10 §91b: tres seguidas por debajo del 70 % proponen bajar; no bajan
            repeat(2) { h.apply(program(2, raw = 0.5).id) }
            val demotion = h.apply(program(2, raw = 0.5).id)
            demotion.level!!.verdict.proposeDemotion.shouldBeTrue()
            demotion.profile.currentLevel shouldBe 2
            h.profiles.local().currentLevel shouldBe 2

            shouldThrow<IllegalArgumentException> { h.changeLevel(3) }
            shouldThrow<IllegalArgumentException> { h.changeLevel(10) }
            h.changeLevel(1).currentLevel shouldBe 1
            h.profiles.local().currentLevel shouldBe 1

            // y bajar se sostiene: el 1 sigue superado y su criterio, alcanzado para siempre, pero
            // ninguna sesión en él —mala o buena— vuelve a subir el vigente sola. Se sube a mano.
            listOf(0.5, 0.86).forEach { raw ->
                val back = h.apply(program(1, raw).id)
                withClue("sesión al $raw en un nivel ya superado") {
                    val outcome = back.level.shouldNotBeNull()
                    outcome.verdict.unlockNext.shouldBeTrue()
                    outcome.unlockedLevelId.shouldBeNull()
                    back.profile.currentLevel shouldBe 1
                    h.profiles.local().currentLevel shouldBe 1
                }
            }
            h.changeLevel(2).currentLevel shouldBe 2
        }
    }

    "cerrar el criterio de un nivel que no es el vigente lo completa y abre el siguiente sin mover el vigente" {
        runTest {
            val h = Harness()
            // el 3 abierto a mano y vigente; el 2 sigue cerrado, para que la tercera del 1 lo abra por primera vez
            h.levels.update(h.levels.get(3)!!.copy(unlockedAt = Instant.EPOCH))
            h.changeLevel(3)
            val last = List(3) { h.apply(h.closed(0.86, origin = SessionOrigin.LEVEL_PROGRAM, levelId = 1).id) }.last()
            last.level!!.unlockedLevelId shouldBe 2
            h.levels.get(1)!!.completedAt.shouldNotBeNull()
            h.levels.get(2)!!.unlockedAt.shouldNotBeNull()
            last.profile.currentLevel shouldBe 3
            h.profiles.local().currentLevel shouldBe 3
        }
    }

    "el nivel 7 no se abre sin la prueba de transferencia, y el veredicto lo dice" {
        runTest {
            val h = Harness()
            h.levels.update(h.levels.get(7)!!.copy(unlockedAt = Instant.EPOCH))
            h.changeLevel(7)
            // 0,81 bruto llega al 0,80 del nivel 7; su corregida, 0,747, no: el umbral es bruto
            val out = List(5) { h.apply(h.closed(0.81, origin = SessionOrigin.LEVEL_PROGRAM, levelId = 7).id) }.last()
            val verdict = out.level.shouldNotBeNull().verdict
            verdict.qualifying shouldBe 5
            verdict.needed shouldBe 5
            verdict.transferMissing.shouldBeTrue()
            verdict.unlockNext.shouldBeFalse()
            h.levels.get(8)!!.unlockedAt.shouldBeNull()
            out.profile.currentLevel shouldBe 7
        }
    }

    "una sesión del programa nace con su nivel, y sin él no nace" {
        runTest {
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, FakeProfileRepository(), fixedClock(60_000), CountingIds("s"))
            val texts = FakeTextRepository(sessions)
            texts.put(TestRecords.text("t1"), "Uno dos tres.")
            val material = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())("t1")
            val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
            val program = SessionOrigin.LEVEL_PROGRAM
            val planned = lifecycle.start(material, ReadingMode.RSVP, device, 300, origin = program, levelId = 2)
            planned.levelId shouldBe 2
            sessions.ofLevel(2).map { it.id } shouldContainExactly listOf(planned.id)
            lifecycle.start(material, ReadingMode.RSVP, device, 300).levelId.shouldBeNull()
            // una del programa sin nivel contaría para el perfil y ningún ofLevel la devolvería
            shouldThrow<IllegalArgumentException> {
                lifecycle.start(material, ReadingMode.RSVP, device, 300, origin = program)
            }
        }
    }

    "un sondeo no cuenta para el nivel: lee por encima del techo a propósito" {
        runTest {
            val h = Harness()
            h.apply(h.closed(0.3, origin = SessionOrigin.LEVEL_PROGRAM, levelId = 1, role = SessionRole.PROBE).id)
                .level!!.progress.sessionsCompleted shouldBe 0
        }
    }

    "al cerrar, el perfil suma sesiones, tiempo activo y palabras; sin fila del perfil, falla" {
        runTest {
            val profiles = FakeProfileRepository()
            val sessions = FakeSessionRepository()
            val lifecycle = SessionLifecycle(sessions, profiles, fixedClock(60_000), CountingIds("s"))
            val texts = FakeTextRepository(sessions)
            texts.put(TestRecords.text("t1"), "Uno dos tres.")
            val material = PrepareReading(texts, FakeSettingsRepository(), SpanishProfile(), CountingSeeds())("t1")
            val device = DeviceContext("test", 1, 60f, powerSaveActive = false)
            val started = lifecycle.start(material, ReadingMode.RSVP, device, 300)
            val read = started.copy(activeMillis = 90_000, wordsPresented = 500)
            val closed = lifecycle.finish(read, completed = true)
            profiles.local().let {
                it.totalSessions shouldBe 1
                it.totalActiveMillis shouldBe 90_000
                it.totalWordsProcessed shouldBe 500
            }
            withClue("una incompleta cuenta igual: son sesiones cerradas, completas o no") {
                lifecycle.finish(lifecycle.start(material, ReadingMode.RSVP, device, 300), completed = false)
                profiles.local().totalSessions shouldBe 2
            }
            withClue("cerrar otra vez una ya cerrada no suma") {
                lifecycle.finish(closed, completed = true)
                profiles.local().totalSessions shouldBe 2
            }
            val unseeded =
                SessionLifecycle(sessions, FakeProfileRepository(seeded = false), fixedClock(0), CountingIds("x"))
            val orphan = unseeded.start(material, ReadingMode.RSVP, device, 300)
            shouldThrow<IllegalStateException> { unseeded.finish(orphan, completed = true) }
        }
    }

    "los consejos de meseta van y vuelven por su nombre: los tres objetos como filas, la palanca con cualquier dato" {
        listOf(
            PlateauAdvice.Probe to "PROBE",
            PlateauAdvice.ChangeGenre to "CHANGE_GENRE",
            PlateauAdvice.Rest to "REST",
        ).forEach { (advice, name) ->
            PlateauAdviceNames.encode(advice) shouldBe name
            PlateauAdviceNames.decode(name) shouldBe advice
        }
        PlateauAdviceNames.encode(PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, from = 1, to = 2)) shouldBe
            "CHANGE_LEVER:WORDS_PER_FIXATION:1:2"
        // la ida y vuelta es un invariante: cualquier palanca y cualquier par, negativos y de varios dígitos incluidos
        checkAll(Arb.enum<Lever>(), Arb.int(), Arb.int()) { lever, from, to ->
            val advice = PlateauAdvice.ChangeLever(lever, from, to)
            PlateauAdviceNames.decode(PlateauAdviceNames.encode(advice)) shouldBe advice
        }
        shouldThrow<IllegalArgumentException> { PlateauAdviceNames.decode("CHANGE_LEVER:GUIDE_LEVEL") }
        shouldThrow<IllegalArgumentException> { PlateauAdviceNames.decode("OTRA_COSA") }
        PlateauAdviceNames.decodeOrNull("CHANGE_LEVER:GUIDE_LEVEL:2:x").shouldBeNull()
        PlateauAdviceNames.decodeOrNull("OTRA_COSA").shouldBeNull()
    }

    "releer un ajuste guardado con nombres que esta versión no conoce no lanza: el par de objetivos sí se entiende" {
        runTest {
            val h = Harness()
            h.train(0.9)
            val template = h.adaptive.updatesOf(bucket, 1).single()
            // una fila de otra fase, con nombres que estos enums no tienen y una palanca a medias; es
            // el camino idempotente, el de volver a abrir un resumen, y no puede reventar por ella
            val session = h.closed(0.9)
            h.adaptive.recordUpdate(
                template.copy(
                    id = "de-otra-fase",
                    sessionId = session.id,
                    reason = "MOTIVO_DE_OTRA_FASE",
                    targetBefore = 250,
                    targetAfter = 263,
                    fatigueAdvice = listOf("CONSEJO_DE_OTRA_FASE"),
                    plateauAdvice = listOf("CONSEJO_DE_OTRA_FASE", "CHANGE_LEVER:GUIDE_LEVEL:2", "PROBE"),
                    recordedAt = h.clock.instant(),
                ),
            )
            val replayed = h.apply(session.id).adjustment.shouldNotBeNull()
            replayed.reason shouldBe AdjustmentReason.UNKNOWN
            replayed.targetBefore shouldBe 250
            replayed.targetAfter shouldBe 263
            replayed.fatigueAdvice shouldBe FatigueAdvice.NONE
            replayed.plateauAdvice shouldContainExactly listOf(PlateauAdvice.Probe)
        }
    }

    "las sesiones medidas que el controlador no vio no son su historial: la curva cuenta desde el primer cierre" {
        runTest {
            val h = Harness()
            // nueve medidas del bucket cerradas sin pasar por el adaptativo: las de antes de la v6
            repeat(9) { h.closed(0.92) }
            // a la velocidad de partida sin pedirla: SuggestedStart las barrería antes de sugerir, y
            // aquí se prueba el historial de ApplySessionOutcome, no el barrido
            val first = h.train(0.92, nominal = 250).adjustment.shouldNotBeNull()
            withClue("con ellas en el historial la curva gobernaba con una sola observación contada") {
                first.curveActive.shouldBeFalse()
                first.reason shouldBe AdjustmentReason.RULE_HOLD
            }
            h.adaptive.get(bucket)!!.observationCount shouldBe 1
            withClue("la siguiente, sin medir, dice lo mismo: reglas, no curva") {
                h.train(null, nominal = 250).adjustment!!.curveActive.shouldBeFalse()
            }
            withClue("y la reconstrucción tampoco las cuenta") {
                val stored = h.adaptive.get(bucket)!!
                h.reconstruct(bucket).toRecord(bucket, stored.updatedAt) shouldBe stored
            }
        }
    }

    "la ventana de la meseta son ocho sesiones con sostenible: dos sin medir entre las últimas no la apagan" {
        runTest {
            val h = Harness()
            // a la misma velocidad y con la misma comprensión, en cuanto la ventana de 40 observaciones
            // se llena la curva reajustada es la misma sesión tras sesión: la serie de sostenibles es plana
            repeat(48) { h.train(0.92, nominal = 300) }
            h.adaptive.get(bucket)!!.plateauDetected.shouldBeTrue()
            // docs/04 §6.5: la regresión va sobre la sostenible de las últimas ocho sesiones, y una sin
            // medir no tiene sostenible ni ocupa sitio. Con las ocho últimas filas y el filtro después,
            // dos sin medir dejaban siete puntos y la meseta se apagaba en silencio
            h.train(null)
            h.train(0.92, nominal = 300)
            h.train(null)
            h.train(0.92, nominal = 300).adjustment!!.plateauAdvice.isEmpty().shouldBeFalse()
            h.adaptive.get(bucket)!!.plateauDetected.shouldBeTrue()
            withClue("la serie que se lee no lleva las sesiones sin medir") {
                val series = h.adaptive.sustainableUpdatesOf(bucket, 8)
                series.map { it.observedWpm }.distinct() shouldContainExactly listOf(300.0)
            }
        }
    }

    "el estado de un bucket se reconstruye desde el historial y coincide campo a campo con el guardado" {
        runTest {
            val h = Harness()
            // una sin medir en medio, con fatiga alta: en el cierre movió el tope y aquí lo mueve igual
            val raws = listOf(0.92, 0.88, 0.95, 0.7, null, 0.9, 0.92, 0.85, 0.93, 0.6, 0.9, 0.92, 0.88)
            val fatigues = listOf(
                null, 3 to 2, 8 to 4, 8 to 5, 9 to 9, null, 2 to 2, 6 to 6, 8 to 8, 8 to 8, 8 to 8, 4 to 4, 5 to 5,
            )
            raws.zip(fatigues).forEachIndexed { i, (raw, fatigue) ->
                val role = if (i == 9) SessionRole.PROBE else SessionRole.STANDARD
                h.train(raw, fatigue = fatigue, role = role, nominal = if (i == 9) 420 else 300)
            }
            // otra sesión de otro bucket, que no debe estorbar
            h.apply(h.closed(0.9, genre = TextGenre.LITERATURA).id)
            val stored = h.adaptive.get(bucket)!!
            stored.observationCount shouldBe 12
            stored.updatedAt shouldBe h.adaptive.allUpdates().filter { it.bucket == bucket }.last().recordedAt

            val rebuilt = h.reconstruct(bucket)
            rebuilt.toRecord(bucket, stored.updatedAt) shouldBe stored
            withClue("la racha de fatiga reconstruida es la del bucket; la del perfil cuenta todas las sesiones") {
                rebuilt.fatigueStreak shouldBe 0
                h.profiles.local().fatigueStreak shouldBe 0
            }
        }
    }

    "la reconstrucción parte del prior guardado, no del perfil de hoy: una línea base medida después no la mueve" {
        runTest {
            val h = Harness()
            repeat(3) { h.train(0.9) }
            val stored = h.adaptive.get(bucket)!!
            stored.priorW50 shouldBe 450.0
            // la línea base llega después de abrir el bucket: el entrenamiento no espera a A5 (CLAUDE.md)
            val measuredAt = h.clock.instant()
            h.profiles.update(
                h.profiles.local()
                    .copy(baselineWpm = 240, baselineComprehension = 0.9, baselineMeasuredAt = measuredAt),
            )
            h.reconstruct(bucket).toRecord(bucket, stored.updatedAt) shouldBe stored
            withClue("un bucket sin estado sí parte del perfil, línea base incluida") {
                h.reconstruct(bucket.copy(genreFamily = GenreFamily.NARRATIVE)).currentTargetWpm shouldBe 240
            }
        }
    }

    "un bucket sin sesiones se reconstruye como el estado de partida" {
        runTest {
            val h = Harness(baselineWpm = 200)
            val rebuilt = h.reconstruct(bucket)
            rebuilt.currentTargetWpm shouldBe 200
            rebuilt.observationCount shouldBe 0
            h.adaptive.allUpdates() shouldHaveSize 0
        }
    }
})
