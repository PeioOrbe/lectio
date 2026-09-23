package app.lectio.domain

import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/**
 * Lo que el cierre de una sesión escribe fuera del adaptativo (docs/03 §2.8, docs/07 §6): lo mejor
 * de cada nivel, el nivel siguiente con el vigente en una sola escritura, y el perfil por columnas,
 * sin pisar lo que otros escriben mientras tanto (revisión de cierre de la fase 5). Y desde la v7, el
 * paso 0 de una sesión de un texto, que se cierra con ella (docs/fase-6-diseno.md §2).
 */
class ClosingWritesTest : StringSpec({

    val bucket = AdaptiveHarness.BUCKET

    "lo mejor del nivel es de sus sesiones: una incompleta en un nivel recién abierto no da la sostenible de antes" {
        runTest {
            val h = AdaptiveHarness()
            val program = SessionOrigin.LEVEL_PROGRAM
            // la curva activa: un ajuste sin medir arrastra la sostenible del bucket, ganada fuera del nivel
            repeat(8) { h.train(0.92) }
            h.levels.update(h.levels.get(2)!!.copy(unlockedAt = h.clock.instant()))
            val abandoned = h.apply(h.closed(0.9, excluded = true, origin = program, levelId = 2).id)
            abandoned.adjustment!!.sustainable.shouldNotBeNull()
            abandoned.level!!.progress.let {
                it.sessionsCompleted shouldBe 0
                it.bestSustainableWpm.shouldBeNull()
            }
            withClue("un sondeo del programa tampoco: lee por encima del techo y no mide el nivel") {
                val probe = h.closed(0.5, role = SessionRole.PROBE, nominal = 500, origin = program, levelId = 2)
                val out = h.apply(probe.id)
                out.adjustment!!.sustainable.shouldNotBeNull()
                out.level!!.progress.bestSustainableWpm.shouldBeNull()
            }
            withClue("la primera que cuenta sí deja la suya") {
                val counted = h.apply(h.closed(0.9, origin = program, levelId = 2).id)
                val progress = counted.level.shouldNotBeNull().progress
                progress.sessionsCompleted shouldBe 1
                progress.bestSustainableWpm shouldBe counted.adjustment!!.sustainable!!.wpm
            }
        }
    }

    "si el cierre muere antes de contar la sesión en su nivel, repetirlo abre el siguiente y sube el vigente" {
        runTest {
            val h = AdaptiveHarness()
            repeat(2) { h.apply(h.closed(0.86, origin = SessionOrigin.LEVEL_PROGRAM, levelId = 1).id) }
            val third = h.closed(0.86, origin = SessionOrigin.LEVEL_PROGRAM, levelId = 1)
            // el proceso muere justo al escribir el nivel: con la transacción no queda nada a medias
            val dying = object : LevelRepository by h.levels {
                override suspend fun commitProgress(
                    progress: LevelProgressRecord,
                    unlock: LevelUnlock?,
                ): Boolean = error("el proceso muere")
            }
            val crashing = ApplySessionOutcome(
                h.sessions, h.questions, h.adaptive, h.fatigue, dying, h.profiles, h.settings, h.clock, h.ids,
            )
            shouldThrow<IllegalStateException> { crashing(third.id) }
            h.adaptive.updateOf(third.id, bucket).shouldNotBeNull()
            h.levels.get(2)!!.unlockedAt.shouldBeNull()
            h.profiles.local().currentLevel shouldBe 1

            // antes eran tres escrituras: con el 2 ya abierto, la repetición no subía el vigente nunca
            val again = h.apply(third.id)
            again.level!!.unlockedLevelId shouldBe 2
            h.levels.get(2)!!.unlockedAt.shouldNotBeNull()
            again.profile.currentLevel shouldBe 2
            h.profiles.local().currentLevel shouldBe 2
        }
    }

    "el perfil se escribe por columnas: lo que otros escriben mientras se aplica una sesión no se pierde" {
        runTest {
            val h = AdaptiveHarness()
            h.levels.update(h.levels.get(2)!!.copy(unlockedAt = Instant.EPOCH))
            val open = TestRecords.session("abierta", "t1", null, 1_000, completed = false, open = true)
                .copy(activeMillis = 30_000, wordsPresented = 120)
            h.sessions.create(open)
            val session = h.closed(0.9, fatigue = 8 to 8)
            // mientras el cierre de `session` corre —el barrido del inicio, fuera de su cerrojo—, el
            // lector baja de nivel a mano y otra sesión se cierra: los dos escriben la misma fila
            val meanwhile = object : AdaptiveRepository by h.adaptive {
                override suspend fun commit(
                    state: AdaptiveStateRecord,
                    update: AdaptiveUpdateRecord,
                ) {
                    h.adaptive.commit(state, update)
                    h.changeLevel(2)
                    SessionLifecycle(h.sessions, h.clock, CountingIds("l")).finish(open, completed = false)
                }
            }
            val applying = ApplySessionOutcome(
                h.sessions, h.questions, meanwhile, h.fatigue, h.levels, h.profiles, h.settings, h.clock, h.ids,
            )
            val out = applying(session.id)
            h.profiles.local().let {
                withClue("lo de los otros") {
                    it.currentLevel shouldBe 2
                    it.totalSessions shouldBe 1
                    it.totalActiveMillis shouldBe 30_000
                    it.totalWordsProcessed shouldBe 120
                }
                withClue("y lo suyo") {
                    it.fatigueStreak shouldBe 1
                    it.maxWpmEverRecorded shouldBe 310
                    it.bestComprehension shouldBe 0.9
                }
                withClue("el resumen enseña el perfil que quedó") { out.profile shouldBe it }
            }
        }
    }

    // docs/fase-6-diseno.md §2: el cierre (`SessionRepository.close`) es una escritura de la sesión más,
    // y en una de un texto su paso 0 se cierra con ella. Lo que lee los pasos —los trozos leídos, la
    // biblioteca, la ventana de retomar— tiene que ver el cierre que suma al perfil.
    "cerrar una sesión de un texto cierra su paso 0 con ella, también la que caduca en la ventana de retomar" {
        runTest {
            val profiles = FakeProfileRepository()
            val sessions = FakeSessionRepository(profiles = profiles)
            val read = TestRecords.session("leida", "t1", "c0", 0, completed = false, open = true)
                .copy(activeMillis = 60_000, wordsPresented = 450)
            sessions.create(read)
            sessions.step(read.id, 0) shouldBe SessionStepRecord.mirrorOf(read)

            val lifecycle = SessionLifecycle(sessions, fixedClock(120_000), CountingIds("l"))
            val closed = lifecycle.finish(read, completed = true)
            sessions.step(read.id, 0).shouldNotBeNull().let {
                it shouldBe SessionStepRecord.mirrorOf(closed)
                it.status shouldBe StepStatus.DONE
                it.completedAt shouldBe Instant.ofEpochMilli(120_000)
            }
            sessions.observeCompletedSegmentIds("t1").first() shouldBe setOf("c0")
            sessions.observeReadingSummaries().first().getValue("t1").completedChunks shouldBe 1
            profiles.local().totalSessions shouldBe 1

            // la que pasó los 30 minutos sin actividad se cierra al buscar qué retomar: por close también
            val stale = TestRecords.session("caducada", "t2", "c9", 0, completed = false, open = true)
            sessions.create(stale)
            SessionLifecycle(sessions, fixedClock(40 * 60_000L), CountingIds("x")).resumable().shouldBeNull()
            sessions.step(stale.id, 0).shouldNotBeNull().let {
                it.status shouldBe StepStatus.DONE
                it.completed shouldBe false
                it.completedAt shouldBe Instant.ofEpochMilli(40 * 60_000L)
            }
            sessions.observeCompletedSegmentIds("t2").first().shouldBeEmpty()
            profiles.local().totalSessions shouldBe 2
        }
    }

    "sin la fila del perfil el cierre no escribe ni la sesión ni su paso 0" {
        runTest {
            val sessions = FakeSessionRepository(profiles = FakeProfileRepository(seeded = false))
            val open = TestRecords.session("s", "t1", "c0", 0, completed = false, open = true)
            sessions.create(open)
            shouldThrow<IllegalStateException> {
                SessionLifecycle(sessions, fixedClock(120_000), CountingIds("l")).finish(open, completed = true)
            }
            sessions.get(open.id) shouldBe open
            sessions.step(open.id, 0) shouldBe SessionStepRecord.mirrorOf(open)
            sessions.observeCompletedSegmentIds("t1").first().shouldBeEmpty()
        }
    }
})
