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

    // Cambia con la revisión de la fase (L2-3): la duda que abre esta respuesta era del detector. Sin la sesión en vivo
    // no hay lecturas —solo viven en memoria—, así que esa duda no la abrió el detector sino la corrección: es del
    // usuario, y el registro no la cuenta entre las del PC ni la toma por una de las del final.
    "sin sesión en vivo —el proceso murió—, contra lo escrito y sin lecturas: la carga sin medir, duda del usuario" {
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
            withClue("sin lecturas no hay nada que proponer, ni descanso, y la abrió la corrección: del usuario") {
                opened.kind shouldBe DoubtKind.LOAD
                opened.raisedBy shouldBe DoubtRaisedBy.USER
                opened.detected.shouldBeNull()
                opened.confidence.shouldBeNull()
                opened.moment shouldBe DoubtMoment.END
                opened.outcome shouldBe DoubtOutcome.PENDING
            }
            world.liveStore.set(set.id) shouldBe applied.set
            world.liveStore.doubt(opened.id) shouldBe opened
            withClue("una sola duda del detector con un tope de tres: fiable") {
                world.sessions.row("muerta").unreliable.shouldBeFalse()
            }
            withClue("un segundo toque no hace nada") {
                world.answer("muerta", "d1", "BENCH_PRESS") shouldBe DoubtAnswer.NotPending
            }
            withClue("la que abrió se contesta después desde el registro, y sigue siendo del usuario") {
                val load = world.answer.correct("muerta", set.id, DoubtKind.LOAD, "80")
                    .shouldBeInstanceOf<DoubtAnswer.Applied>()
                load.doubt.id shouldBe opened.id
                load.doubt.raisedBy shouldBe DoubtRaisedBy.USER
                load.doubt.outcome shouldBe DoubtOutcome.CORRECTED
                load.set.loadKg shouldBe 80.0
            }
        }
    }

    // Cambia de sentido con la revisión de la fase (L2-3): la duda que abre una respuesta sin la sesión en vivo contaba
    // para «poco fiable», y con un tope de una dejaba la sesión «poco fiable» por una duda que el detector no abrió.
    "sin sesión en vivo, la duda que abre una respuesta no cuenta para «poco fiable»: no la abrió el detector" {
        runTest {
            val world = StrengthWorld()
            val dead = closedSession("muerta")
            world.sessions.put(dead.copy(config = dead.config.copy(maxRestDoubts = 1)))
            val set = pullUps("muerta")
            world.liveStore.seedSet(set)
            world.liveStore.seedDoubt(exerciseDoubt("d1", set))
            world.answer("muerta", "d1", "SQUAT").shouldBeInstanceOf<DoubtAnswer.Applied>()
            world.sessions.row("muerta").unreliable.shouldBeFalse()
            world.liveStore.writes shouldNotContain "setUnreliable"
            withClue("las del detector de la sesión siguen siendo una") {
                world.liveStore.doubtsOfSession("muerta").count { it.raisedBy == DoubtRaisedBy.DETECTOR } shouldBe 1
            }
        }
    }

    "contestar por la sesión aparcada después de guardar el clip de la serie no lo borra (L1-1)" {
        runTest {
            val rig = liveRig()
            rig.pc(load(3_000_000), rep(4_000_000, confidence = 0.5))
            runCurrent()
            val stopped = rig.world.stop(rig.recording)
            rig.world.recorder.lastStopped.value shouldBe rig.live
            val reps = stopped.pendingDoubts.single().doubt
            reps.kind shouldBe DoubtKind.REPS
            val setId = checkNotNull(reps.setId)
            // Lo que hace la pasada de las definitivas en cuanto la parada vuelve definitiva, con «Sesión terminada»
            // todavía preguntando: el clip de la serie, y después, quizá, el borrado de las dos grabaciones.
            rig.world.history.setClip(setId, "20261016_200000-serie-01.mp4", "ab".repeat(32))

            rig.world.answer(rig.sessionId, reps.id, "2").shouldBeInstanceOf<DoubtAnswer.Applied>()

            val answered = rig.world.liveStore.set(setId)
            answered.repCount shouldBe 2
            answered.repCountOrigin shouldBe FieldOrigin.CORRECTED
            withClue("la serie de la sesión en vivo nació sin clip, y contestar no escribe la fila entera") {
                answered.clipName shouldBe "20261016_200000-serie-01.mp4"
                answered.clipSha256 shouldBe "ab".repeat(32)
            }
        }
    }

    "corregir el ejercicio que el PC propuso sin que nadie lo contestara es confirmarlo, no «sin reconocer» (L2-4)" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(closedSession("muerta"))
            // Banca con 0,6: la duda proponía banca, y se salió de «Sesión terminada» sin contestarla.
            val set = pullUps("muerta").copy(
                exercise = StrengthExercise.BENCH_PRESS,
                exerciseConfidence = 0.6,
                loadKg = 80.0,
                loadOrigin = LoadOrigin.DETECTED,
                detectedLoadKg = 80.0,
            )
            world.liveStore.seedSet(set)
            world.liveStore.seedDoubt(
                exerciseDoubt("d1", set).copy(detected = "BENCH_PRESS", outcome = DoubtOutcome.UNANSWERED),
            )

            val applied = world.answer.correct("muerta", set.id, DoubtKind.EXERCISE, "BENCH_PRESS")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()

            withClue("lo detectado es lo que propuso el PC, aunque la fila diga «sin confirmar»") {
                applied.doubt.raisedBy shouldBe DoubtRaisedBy.USER
                applied.doubt.detected shouldBe "BENCH_PRESS"
                applied.doubt.outcome shouldBe DoubtOutcome.CONFIRMED
            }
            applied.set.exerciseOrigin shouldBe FieldOrigin.CONFIRMED

            withClue("y sin ninguna duda que lo diga, el ganador del voto de la fila, aunque esté sin confirmar") {
                world.sessions.put(closedSession("otra"))
                val unconfirmed = set.copy(id = "serie-de-otra", sessionId = "otra")
                world.liveStore.seedSet(unconfirmed)
                val again = world.answer.correct("otra", unconfirmed.id, DoubtKind.EXERCISE, "SQUAT")
                    .shouldBeInstanceOf<DoubtAnswer.Applied>()
                again.doubt.detected shouldBe "BENCH_PRESS"
                again.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            }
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

    "«Las cargas de esta sesión» en el registro, sin sesión en vivo: confirmar y corregir la raíz pasa a su tramo" {
        runTest {
            val world = StrengthWorld()
            world.sessions.put(closedSession("pasada"))
            val read = loaded("pasada", 0, LoadOrigin.DETECTED, 80.0)
            val carried = loaded("pasada", 1, LoadOrigin.CARRIED, 80.0)
            val doubtful = loaded("pasada", 2, LoadOrigin.UNMEASURED, null)
            listOf(read, carried, doubtful).forEach { world.liveStore.seedSet(it) }
            world.liveStore.seedDoubt(exerciseDoubt("d1", doubtful).copy(kind = DoubtKind.LOAD, detected = "90"))

            val confirmed = world.answer.confirmLoads("pasada", listOf(read.id, carried.id, doubtful.id))
            withClue("la que tiene una pregunta pendiente se contesta, no se confirma por encima") {
                confirmed.map { it.shouldBeInstanceOf<DoubtAnswer.Applied>().set.id } shouldBe
                    listOf(read.id, carried.id)
            }
            world.liveStore.set(read.id).loadOrigin shouldBe LoadOrigin.CONFIRMED
            world.liveStore.set(carried.id).loadOrigin shouldBe LoadOrigin.CARRIED
            world.answer.confirmLoads("pasada", listOf(read.id, carried.id)).shouldBeEmpty()

            val corrected = world.answer.correct("pasada", read.id, DoubtKind.LOAD, "90")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            corrected.set.loadKg shouldBe 90.0
            withClue("la arrastrada confirmada toma la corrección de su raíz, y sigue arrastrada") {
                world.liveStore.set(carried.id).loadKg shouldBe 90.0
                world.liveStore.set(carried.id).loadOrigin shouldBe LoadOrigin.CARRIED
            }
            world.answer.confirmLoads("no-existe", listOf(read.id)).shouldBeEmpty()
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

/** La serie [orderIndex] de [sessionId], de sentadillas, con la carga de [origin], como la deja la pasada. */
private fun loaded(
    sessionId: String,
    orderIndex: Int,
    origin: LoadOrigin,
    kg: Double?,
): StrengthSetRecord = pullUps(sessionId).copy(
    id = "$sessionId-$orderIndex",
    orderIndex = orderIndex,
    exercise = StrengthExercise.SQUAT,
    exerciseOrigin = FieldOrigin.DETECTED,
    startMicros = 4_000_000L + orderIndex * 60_000_000L,
    endMicros = 17_600_000L + orderIndex * 60_000_000L,
    loadKg = kg,
    loadOrigin = origin,
    detectedLoadKg = 80.0,
    loadConfidence = 0.97,
    discsRead = "20+10|20+10",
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
