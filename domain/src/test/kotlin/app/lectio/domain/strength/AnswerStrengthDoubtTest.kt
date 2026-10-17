package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Contestar una duda o corregir una serie (contrato de la capa D, §4.1 y §4.3): **la misma regla** (`AnswerRules`) en
 * el descanso, al terminar y después. Con la sesión en vivo —la de la grabación o la de la última parada— va por ella,
 * que tiene las lecturas de los discos en memoria; sin ella —el proceso murió—, contra lo escrito y sin lecturas.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AnswerStrengthDoubtTest : StringSpec({

    "grabando, va por la sesión en vivo, que tiene las lecturas: unas dominadas que eran sentadillas leen su carga" {
        runTest {
            val rig = liveRig()
            rig.pc(load(2_000_000), rep(4_000_000, StrengthExercise.PULL_UP, exerciseConfidence = 0.5))
            rig.pc(closing(6_400_000))
            runCurrent()
            val exercise = rig.doubts().single()
            exercise.detected shouldBe "PULL_UP"
            val applied = rig.world.answer(rig.sessionId, exercise.id, "SQUAT")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            applied.set.exercise shouldBe StrengthExercise.SQUAT
            applied.set.exerciseOrigin shouldBe FieldOrigin.CORRECTED
            applied.set.loadKg shouldBe 80.0
            applied.set.loadOrigin shouldBe LoadOrigin.DETECTED
            applied.opened.shouldBeEmpty()
            rig.world.liveStore.set(applied.set.id) shouldBe applied.set
        }
    }

    "después de parar, la sesión en vivo de la última parada contesta las del final con las lecturas en memoria" {
        runTest {
            val rig = liveRig()
            rig.pc(load(2_000_000), rep(4_000_000, StrengthExercise.PULL_UP, exerciseConfidence = 0.5))
            runCurrent()
            val stopped = rig.world.stop(rig.recording)
            rig.world.recorder.lastStopped.value shouldBe rig.live
            val exercise = stopped.pendingDoubts.single().doubt
            exercise.moment shouldBe DoubtMoment.END
            val applied = rig.world.answer(rig.sessionId, exercise.id, "BENCH_PRESS")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.set.loadKg shouldBe 80.0
            applied.set.loadOrigin shouldBe LoadOrigin.DETECTED
            applied.opened.shouldBeEmpty()
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.Ended>().pending.shouldBeEmpty()
        }
    }

    "sin sesión en vivo —el proceso murió—, contra lo escrito y sin lecturas: la carga queda sin nada que proponer" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(closedSession("muerta"))
            val set = pullUps("muerta")
            world.liveStore.seedSet(set)
            world.liveStore.seedDoubt(exerciseDoubt("d1", set))
            val applied = world.answer("muerta", "d1", "SQUAT").shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            applied.doubt.answeredAt shouldBe T0
            applied.set.exercise shouldBe StrengthExercise.SQUAT
            applied.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
            applied.set.loadKg.shouldBeNull()
            applied.set.detectedLoadKg.shouldBeNull()
            val opened = applied.opened.single()
            withClue("sin lecturas no hay nada que proponer, y ya no queda descanso: al final") {
                opened.kind shouldBe DoubtKind.LOAD
                opened.raisedBy shouldBe DoubtRaisedBy.DETECTOR
                opened.detected.shouldBeNull()
                opened.confidence.shouldBeNull()
                opened.moment shouldBe DoubtMoment.END
                opened.outcome shouldBe DoubtOutcome.PENDING
            }
            world.liveStore.set(set.id) shouldBe applied.set
            world.liveStore.doubt(opened.id) shouldBe opened
            withClue("dos dudas del detector con un tope de tres: todavía fiable") {
                world.sessions.row("muerta").unreliable.shouldBeFalse()
            }
            withClue("un segundo toque no hace nada") {
                world.answer("muerta", "d1", "BENCH_PRESS") shouldBe DoubtAnswer.NotPending
            }
        }
    }

    "sin sesión en vivo, la duda que abre una respuesta también cuenta para «poco fiable»" {
        runTest {
            val world = StrengthWorld()
            val dead = closedSession("muerta")
            world.sessions.put(dead.copy(config = dead.config.copy(maxRestDoubts = 1)))
            val set = pullUps("muerta")
            world.liveStore.seedSet(set)
            world.liveStore.seedDoubt(exerciseDoubt("d1", set))
            world.answer("muerta", "d1", "SQUAT").shouldBeInstanceOf<DoubtAnswer.Applied>()
            world.sessions.row("muerta").unreliable.shouldBeTrue()
            world.liveStore.writes shouldContain "setUnreliable"
        }
    }

    "corregir sin sesión en vivo abre la duda del usuario con lo que detectó el detector y la contesta en el acto" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(closedSession("muerta"))
            val set = pullUps("muerta").copy(
                exercise = StrengthExercise.SQUAT,
                exerciseOrigin = FieldOrigin.DETECTED,
                loadKg = 80.0,
                loadOrigin = LoadOrigin.DETECTED,
                detectedLoadKg = 80.0,
            )
            world.liveStore.seedSet(set)
            val applied = world.answer.correct("muerta", set.id, DoubtKind.REPS, "6")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.raisedBy shouldBe DoubtRaisedBy.USER
            applied.doubt.detected shouldBe "5"
            applied.doubt.answer shouldBe "6"
            applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            applied.doubt.confidence.shouldBeNull()
            applied.doubt.moment shouldBe DoubtMoment.END
            applied.set.repCount shouldBe 6
            applied.set.repCountOrigin shouldBe FieldOrigin.CORRECTED
            world.liveStore.doubt(applied.doubt.id) shouldBe applied.doubt
            withClue("la del usuario no cuenta: no dice nada del detector") {
                world.liveStore.writes shouldNotContain "setUnreliable"
            }
        }
    }

    "una respuesta que no es de su forma, o la carga de unas dominadas, es un fallo de quien llama: no escribe nada" {
        runTest {
            val (rig, pc) = scriptedRig(listOf(load(3_000_000), rep(4_000_000, confidence = 0.5)))
            play(rig, pc, seconds = 30)
            val reps = rig.doubts().single()
            reps.kind shouldBe DoubtKind.REPS
            val writes = rig.world.liveStore.writes.size
            shouldThrow<IllegalArgumentException> { rig.world.answer(rig.sessionId, reps.id, "cinco") }
            shouldThrow<IllegalArgumentException> {
                rig.world.answer.correct(rig.sessionId, rig.sets().single().id, DoubtKind.REPS, "05")
            }
            rig.world.liveStore.writes.size shouldBe writes
            rig.world.liveStore.doubt(reps.id) shouldBe reps
            withClue("una respuesta rechazada no deja nada a medias: el registro puede quedar definitivo igual") {
                rig.world.stop(rig.recording).definitive.shouldBeTrue()
            }
        }
    }

    "contestar la carga de unas dominadas, que es el peso corporal, se rechaza también sin sesión en vivo" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(closedSession("muerta"))
            val set = pullUps("muerta").copy(exerciseOrigin = FieldOrigin.DETECTED)
            world.liveStore.seedSet(set)
            shouldThrow<IllegalArgumentException> { world.answer.correct("muerta", set.id, DoubtKind.LOAD, "80") }
            world.liveStore.doubtsOfSession("muerta").shouldBeEmpty()
        }
    }

    "una duda o una serie que no son de la sesión, o una sesión que no existe, no hacen nada" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            val writes = rig.world.liveStore.writes.size
            rig.world.answer(rig.sessionId, "no-existe", "5") shouldBe DoubtAnswer.NotPending
            rig.world.answer.correct(rig.sessionId, "no-existe", DoubtKind.REPS, "5") shouldBe DoubtAnswer.NoSuchSet
            rig.world.answer("otra", rig.doubts().first().id, "5") shouldBe DoubtAnswer.NotPending
            rig.world.answer.correct("otra", rig.sets().single().id, DoubtKind.REPS, "5") shouldBe DoubtAnswer.NoSuchSet
            rig.world.liveStore.writes.size shouldBe writes
        }
    }
})

/** Cinco dominadas dudosas de una sesión que ya no tiene sesión en vivo: sin confirmar, con su peso corporal. */
private fun pullUps(sessionId: String): StrengthSetRecord = StrengthSetRecord(
    id = "serie-de-$sessionId",
    sessionId = sessionId,
    orderIndex = 0,
    exercise = StrengthExercise.PULL_UP,
    exerciseOrigin = FieldOrigin.UNCONFIRMED,
    exerciseConfidence = 0.5,
    startMicros = 4_000_000,
    endMicros = 17_600_000,
    detectedRepCount = 5,
    repCount = 5,
    repCountOrigin = FieldOrigin.DETECTED,
    repCountConfidence = 0.95,
    loadKg = null,
    loadOrigin = LoadOrigin.BODY_WEIGHT,
    detectedLoadKg = null,
    loadConfidence = null,
    discsRead = null,
    clipName = null,
    clipSha256 = null,
)

/** La duda del ejercicio de [set], pendiente al final, como la deja una parada. */
private fun exerciseDoubt(
    id: String,
    set: StrengthSetRecord,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = set.sessionId,
    setId = set.id,
    setStartMicros = set.startMicros,
    kind = DoubtKind.EXERCISE,
    raisedBy = DoubtRaisedBy.DETECTOR,
    moment = DoubtMoment.END,
    confidence = 0.5,
    detected = "PULL_UP",
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)
