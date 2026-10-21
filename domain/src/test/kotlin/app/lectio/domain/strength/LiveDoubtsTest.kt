package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthPreferences
import app.lectio.engine.strength.LoadDoubt
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Las dudas de la sesión en vivo (contrato de la capa D, §4.1 y §4.2; G759): dónde se pregunta cada una —en el
 * descanso mientras quepan en el tope, y al final las demás—, «poco fiable», enseñar y contestar —también a la vez que
 * llega la serie siguiente—, «no era una serie», corregir una serie y lo que queda al salir de «Sesión terminada». Como
 * en [LiveSessionTest], todo pasa por la grabación de verdad, con el canal de pega del directo y el almacén en memoria.
 *
 * Los plazos pasan con [TestTimer.elapse] y las corrutinas corren con `runCurrent()`: nada espera tiempo de verdad.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveDoubtsTest : StringSpec({

    "el tope: las del detector, al descanso mientras quepan y al final las demás; pasado el tope, poco fiable una vez" {
        runTest {
            val rig = liveRig()
            // Cada serie, de una rep poco segura y sin lectura: una duda de las reps y otra de la carga.
            listOf(4_000_000L, 30_000_000L, 50_000_000L).forEachIndexed { index, start ->
                rig.pc(rep(start, confidence = 0.5), closing(start + REP_LENGTH))
                runCurrent()
                withClue("tras la serie ${index + 1}") {
                    rig.view.unreliable shouldBe (index >= 1)
                    rig.row().unreliable shouldBe (index >= 1)
                }
            }
            val sets = rig.sets()
            val moments = sets.map { set ->
                listOf(DoubtKind.REPS, DoubtKind.LOAD).map { rig.doubts().of(set.id, it).moment }
            }
            moments shouldContainExactly listOf(
                listOf(DoubtMoment.REST, DoubtMoment.REST),
                listOf(DoubtMoment.REST, DoubtMoment.END),
                listOf(DoubtMoment.END, DoubtMoment.END),
            )
            rig.world.liveStore.writes.count { it == "setUnreliable" } shouldBe 1
            withClue("en el descanso de la tercera ya no cabe ninguna: las suyas se preguntan al terminar") {
                val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
                rest.set.set.id shouldBe sets[2].id
                rest.doubt.shouldBeNull()
            }
        }
    }

    "el puesto de cada pregunta en el tope: «la k-ésima de tres», y las del final no tienen puesto" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            val first = rig.phase.shouldBeInstanceOf<LivePhase.Rest>().doubt.shouldNotBeNull()
            first.doubt.kind shouldBe DoubtKind.REPS
            first.restOrdinal shouldBe 1
            rig.live.shown(first.doubt.id)
            rig.world.answer(rig.sessionId, first.doubt.id, "1")
            runCurrent()
            val second = rig.phase.shouldBeInstanceOf<LivePhase.Rest>().doubt.shouldNotBeNull()
            second.doubt.kind shouldBe DoubtKind.LOAD
            second.restOrdinal shouldBe 2
            second.loadReasons shouldBe setOf(LoadDoubt.NO_READING)
        }
    }

    "las del final también cuentan para «poco fiable»: la serie que cierra la parada" {
        runTest {
            val world = StrengthWorld()
            world.settings.state.value = StrengthPreferences(maxRestDoubts = 1)
            val rig = liveRig(world)
            rig.pc(load(3_000_000), rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            rig.doubts().single().moment shouldBe DoubtMoment.REST
            rig.view.unreliable.shouldBeFalse()
            rig.pc(load(25_000_000), rep(30_000_000, confidence = 0.5))
            runCurrent()
            val stopped = world.stop(rig.recording)
            rig.doubts().map { it.moment } shouldContainExactly listOf(DoubtMoment.END, DoubtMoment.END)
            stopped.unreliable.shouldBeTrue()
            rig.row().unreliable.shouldBeTrue()
        }
    }

    "las que nacen de una respuesta también cuentan, y van al final si el tope está lleno" {
        runTest {
            val world = StrengthWorld()
            world.settings.state.value = StrengthPreferences(maxRestDoubts = 1)
            val rig = liveRig(world)
            rig.pc(rep(4_000_000, StrengthExercise.PULL_UP, exerciseConfidence = 0.5), closing(6_400_000))
            runCurrent()
            val exercise = rig.doubts().single()
            exercise.kind shouldBe DoubtKind.EXERCISE
            exercise.moment shouldBe DoubtMoment.REST
            val applied = world.answer(rig.sessionId, exercise.id, "SQUAT").shouldBeInstanceOf<DoubtAnswer.Applied>()
            val opened = applied.opened.single()
            opened.kind shouldBe DoubtKind.LOAD
            opened.raisedBy shouldBe DoubtRaisedBy.DETECTOR
            opened.moment shouldBe DoubtMoment.END
            runCurrent()
            rig.view.unreliable.shouldBeTrue()
            rig.row().unreliable.shouldBeTrue()
        }
    }

    "las que abre el usuario al corregir no cuentan en el tope ni en «poco fiable»" {
        runTest {
            val world = StrengthWorld()
            world.settings.state.value = StrengthPreferences(maxRestDoubts = 1)
            val rig = liveRig(world)
            rig.pc(load(3_000_000), rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            val set = rig.sets().single()
            val applied = world.answer.correct(rig.sessionId, set.id, DoubtKind.EXERCISE, "BENCH_PRESS")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.raisedBy shouldBe DoubtRaisedBy.USER
            applied.doubt.moment shouldBe DoubtMoment.REST
            applied.doubt.confidence.shouldBeNull()
            applied.doubt.detected shouldBe "SQUAT"
            applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            withClue("entre dos barras la carga no cambia") {
                applied.set.loadKg shouldBe 80.0
                applied.opened.shouldBeEmpty()
            }
            runCurrent()
            rig.view.unreliable.shouldBeFalse()
            withClue("la del detector sigue siendo la primera de una") {
                rig.phase.shouldBeInstanceOf<LivePhase.Rest>().doubt.shouldNotBeNull().restOrdinal shouldBe 1
            }
        }
    }

    "corregir y volver a lo que dijo el PC es confirmarlo: lo detectado del ejercicio no se pierde al corregir (L2-4)" {
        runTest {
            val rig = liveRig()
            rig.pc(load(3_000_000), rep(4_000_000, StrengthExercise.BENCH_PRESS), closing(6_400_000))
            runCurrent()
            val set = rig.sets().single()
            set.exercise shouldBe StrengthExercise.BENCH_PRESS
            set.exerciseOrigin shouldBe FieldOrigin.DETECTED
            rig.doubts().shouldBeEmpty()

            val toSquat = rig.world.answer.correct(rig.sessionId, set.id, DoubtKind.EXERCISE, "SQUAT")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            toSquat.doubt.detected shouldBe "BENCH_PRESS"
            toSquat.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            toSquat.set.exerciseOrigin shouldBe FieldOrigin.CORRECTED

            val back = rig.world.answer.correct(rig.sessionId, set.id, DoubtKind.EXERCISE, "BENCH_PRESS")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            withClue("lo detectado sale de la primera corrección, no de la fila, que ya es del usuario") {
                back.doubt.detected shouldBe "BENCH_PRESS"
                back.doubt.outcome shouldBe DoubtOutcome.CONFIRMED
            }
            back.set.exercise shouldBe StrengthExercise.BENCH_PRESS
            back.set.exerciseOrigin shouldBe FieldOrigin.CONFIRMED
            rig.world.liveStore.set(set.id).exerciseOrigin shouldBe FieldOrigin.CONFIRMED
        }
    }

    "una respuesta que llega antes que la primera rep de la serie siguiente abre su duda en el descanso de su serie" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000, StrengthExercise.PULL_UP, exerciseConfidence = 0.5), closing(6_400_000))
            runCurrent()
            val exercise = rig.doubts().single()
            val answered = async(start = CoroutineStart.UNDISPATCHED) {
                rig.world.answer(rig.sessionId, exercise.id, "SQUAT")
            }
            rig.pc(rep(30_000_000))
            runCurrent()
            val opened = answered.await().shouldBeInstanceOf<DoubtAnswer.Applied>().opened.single()
            withClue("el canal dice quién va antes: la respuesta, y su serie todavía descansaba") {
                opened.moment shouldBe DoubtMoment.REST
            }
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().orderIndex shouldBe 1
        }
    }

    "una respuesta que llega detrás de la primera rep de la serie siguiente abre su duda al final: el descanso acabó" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000, StrengthExercise.PULL_UP, exerciseConfidence = 0.5), closing(6_400_000))
            runCurrent()
            val exercise = rig.doubts().single()
            rig.pc(rep(30_000_000))
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>()
            val applied = rig.world.answer(rig.sessionId, exercise.id, "SQUAT")
            val opened = applied.shouldBeInstanceOf<DoubtAnswer.Applied>().opened.single()
            opened.moment shouldBe DoubtMoment.END
        }
    }

    "«no era una serie»: el ejercicio a ninguno, las reps y la carga a MOOT, y no corta el descanso de la anterior" {
        runTest {
            val rig = liveRig()
            rig.pc(load(3_000_000), rep(4_000_000), closing(6_400_000))
            runCurrent()
            rig.pc(rep(30_000_000, confidence = 0.5, exerciseConfidence = 0.5), closing(32_400_000))
            runCurrent()
            val (first, second) = rig.sets()
            val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
            rest.set.set.id shouldBe second.id
            val exercise = rest.doubt.shouldNotBeNull().doubt
            exercise.kind shouldBe DoubtKind.EXERCISE
            exercise.detected shouldBe "SQUAT"
            rig.doubts().filter { it.setId == second.id }.map { it.kind } shouldContainExactly
                listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)

            val applied = rig.world.answer(rig.sessionId, exercise.id, "NONE").shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
            applied.set.exercise.shouldBeNull()
            applied.set.exerciseOrigin shouldBe FieldOrigin.CORRECTED
            applied.moot.map { it.kind } shouldContainExactly listOf(DoubtKind.REPS, DoubtKind.LOAD)
            listOf(DoubtKind.REPS, DoubtKind.LOAD).forEach { kind ->
                val moot = rig.doubts().of(second.id, kind)
                withClue("$kind") {
                    moot.outcome shouldBe DoubtOutcome.MOOT
                    moot.answer.shouldBeNull()
                    moot.answeredAt.shouldBeNull()
                }
            }
            rig.world.liveStore.set(second.id) shouldBe applied.set
            runCurrent()
            withClue(
                "lo que no era una serie no corta ningún descanso: vuelve el de la primera, que no pregunta nada",
            ) {
                val back = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
                back.set.set.id shouldBe first.id
                back.restStartMicros shouldBe 6_400_000
                back.doubt.shouldBeNull()
            }
        }
    }

    "dominadas corregidas a sentadilla: sin lectura, la carga queda sin medir y abre su duda sin nada que proponer" {
        runTest {
            // El guion de las dominadas es de la capa C1: corre como una sesión de entonces.
            val rig = liveRig(StrengthWorld(preferences = C1_PREFERENCES))
            rig.pc(*guion("guion-dominadas.jsonl").toTypedArray(), closing(22_600_000))
            runCurrent()
            val set = rig.sets().single()
            set.exercise shouldBe StrengthExercise.PULL_UP
            set.exerciseOrigin shouldBe FieldOrigin.DETECTED
            set.repCount shouldBe 6
            set.loadOrigin shouldBe LoadOrigin.BODY_WEIGHT
            listOf(set.loadKg, set.detectedLoadKg, set.loadConfidence).forEach { it.shouldBeNull() }
            set.discsRead.shouldBeNull()
            rig.doubts().shouldBeEmpty()

            val applied = rig.world.answer.correct(rig.sessionId, set.id, DoubtKind.EXERCISE, "SQUAT")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            withClue("la del usuario: con lo que detectó el detector, contestada en el acto") {
                applied.doubt.raisedBy shouldBe DoubtRaisedBy.USER
                applied.doubt.detected shouldBe "PULL_UP"
                applied.doubt.answer shouldBe "SQUAT"
                applied.doubt.outcome shouldBe DoubtOutcome.CORRECTED
                applied.doubt.answeredAt shouldBe T0
            }
            applied.set.exercise shouldBe StrengthExercise.SQUAT
            applied.set.loadOrigin shouldBe LoadOrigin.UNMEASURED
            applied.set.loadKg.shouldBeNull()
            applied.set.detectedLoadKg.shouldBeNull()
            val opened = applied.opened.single()
            opened.kind shouldBe DoubtKind.LOAD
            opened.raisedBy shouldBe DoubtRaisedBy.DETECTOR
            opened.detected.shouldBeNull()
            opened.confidence.shouldBeNull()
            opened.moment shouldBe DoubtMoment.REST
            runCurrent()
            val asked = rig.phase.shouldBeInstanceOf<LivePhase.Rest>().doubt.shouldNotBeNull()
            asked.doubt.id shouldBe opened.id
            asked.loadReasons shouldBe setOf(LoadDoubt.NO_READING)
            asked.restOrdinal shouldBe 1
            rig.doubts().map { it.id } shouldContainExactly listOf(applied.doubt.id, opened.id)
        }
    }

    "unas dominadas corregidas a sentadilla con una lectura en su ventana: la carga se lee de lo que ya llegó" {
        runTest {
            val rig = liveRig(StrengthWorld(preferences = C1_PREFERENCES))
            rig.pc(load(2_000_000), *guion("guion-dominadas.jsonl").toTypedArray(), closing(22_600_000))
            runCurrent()
            val set = rig.sets().single()
            set.loadOrigin shouldBe LoadOrigin.BODY_WEIGHT
            val applied = rig.world.answer.correct(rig.sessionId, set.id, DoubtKind.EXERCISE, "SQUAT")
                .shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.set.loadKg shouldBe 80.0
            applied.set.loadOrigin shouldBe LoadOrigin.DETECTED
            applied.set.loadConfidence shouldBe 0.97
            applied.set.discsRead shouldBe "20+10|20+10"
            applied.opened.shouldBeEmpty()
        }
    }

    "una arrastrada sin carga vuelve a enseñar en su descanso la duda de su raíz, sin gastar tope (capa C2a)" {
        runTest {
            val rig = liveRig()
            // La 1, dudosa, se pregunta en su descanso; nadie la contesta. La 2 lleva sus mismos discos, según el PC.
            rig.pc(thick(3_000_000, confidence = 0.5), rep(4_000_000), closing(6_400_000))
            runCurrent()
            rig.pc(thick(25_000_000, confidence = 0.5, sameAs = 3_000_000), rep(30_000_000), closing(32_400_000))
            runCurrent()
            val (root, carried) = rig.sets()
            carried.loadOrigin shouldBe LoadOrigin.CARRIED
            carried.loadKg.shouldBeNull()
            withClue("la 2 no abre ninguna duda: lo que falta se sabe contestando la de la 1") {
                rig.doubts().map { it.setId } shouldContainExactly listOf(root.id)
            }

            val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
            rest.set.set.id shouldBe carried.id
            val asked = rest.doubt.shouldNotBeNull()
            asked.doubt.setId shouldBe root.id
            withClue("la misma fila, con su puesto de entonces, y la serie que tomará la respuesta") {
                asked.restOrdinal shouldBe 1
                asked.alsoForSetNumbers shouldContainExactly listOf(2)
            }
            rig.view.unreliable.shouldBeFalse()

            rig.world.answer(rig.sessionId, asked.doubt.id, "80").shouldBeInstanceOf<DoubtAnswer.Applied>()
            withClue("la serie y su tramo, en una sola escritura") {
                rig.world.liveStore.writes.count { it == "updateSets" } shouldBe 1
                rig.world.liveStore.writes.count { it == "updateSet" } shouldBe 0
            }
            rig.world.liveStore.set(root.id).loadOrigin shouldBe LoadOrigin.CONFIRMED
            val after = rig.world.liveStore.set(carried.id)
            after.loadOrigin shouldBe LoadOrigin.CARRIED
            after.loadKg shouldBe 80.0
        }
    }

    "«Están bien»: una duda del usuario confirmada por serie, la arrastrada sigue arrastrada, y dos toques, una fila" {
        runTest {
            val rig = liveRig()
            rig.pc(thick(3_000_000, confidence = 0.97), rep(4_000_000), closing(6_400_000))
            runCurrent()
            rig.pc(thick(25_000_000, confidence = 0.5, sameAs = 3_000_000), rep(30_000_000), closing(32_400_000))
            runCurrent()
            val (read, carried) = rig.sets()
            read.loadOrigin shouldBe LoadOrigin.DETECTED
            carried.loadOrigin shouldBe LoadOrigin.CARRIED
            rig.world.stop(rig.recording)

            val confirmed = rig.world.answer.confirmLoads(rig.sessionId, listOf(read.id, carried.id))
            confirmed.map { it.shouldBeInstanceOf<DoubtAnswer.Applied>().doubt.setId } shouldContainExactly
                listOf(read.id, carried.id)
            rig.doubts().forEach { doubt ->
                doubt.raisedBy shouldBe DoubtRaisedBy.USER
                doubt.kind shouldBe DoubtKind.LOAD
                doubt.outcome shouldBe DoubtOutcome.CONFIRMED
                doubt.answer shouldBe "80"
            }
            rig.world.liveStore.set(read.id).loadOrigin shouldBe LoadOrigin.CONFIRMED
            withClue("confirmar una arrastrada no le cambia el origen: si no, su tramo se cortaría") {
                rig.world.liveStore.set(carried.id).loadOrigin shouldBe LoadOrigin.CARRIED
            }
            withClue("dos toques no dejan dos filas, y nada de esto dice nada del detector") {
                rig.world.answer.confirmLoads(rig.sessionId, listOf(read.id, carried.id)).shouldBeEmpty()
                rig.doubts().size shouldBe 2
                rig.row().unreliable.shouldBeFalse()
                rig.world.liveStore.writes shouldNotContain "setUnreliable"
            }
        }
    }

    "enseñar una duda apunta cuándo, una vez; contestarla lo conserva; y un segundo toque no hace nada" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            val doubt = rig.doubts().first { it.kind == DoubtKind.REPS }
            rig.live.shown(doubt.id)
            runCurrent()
            rig.world.liveStore.doubt(doubt.id).askedAt shouldBe T0
            rig.world.clock.advance(Duration.ofSeconds(30))
            rig.live.shown(doubt.id)
            runCurrent()
            rig.world.liveStore.doubt(doubt.id).askedAt shouldBe T0
            val applied = rig.world.answer(rig.sessionId, doubt.id, "1").shouldBeInstanceOf<DoubtAnswer.Applied>()
            applied.doubt.outcome shouldBe DoubtOutcome.CONFIRMED
            applied.doubt.askedAt shouldBe T0
            applied.doubt.answeredAt shouldBe T0.plusSeconds(30)
            applied.set.repCountOrigin shouldBe FieldOrigin.CONFIRMED
            val writes = rig.world.liveStore.writes.size
            rig.world.answer(rig.sessionId, doubt.id, "2") shouldBe DoubtAnswer.NotPending
            rig.world.liveStore.writes.size shouldBe writes
            rig.world.liveStore.doubt(doubt.id) shouldBe applied.doubt
        }
    }

    "salir de «Sesión terminada» cierra las que quedan como UNANSWERED; grabando no cierra nada" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            rig.live.endQuestions() shouldBe 0
            rig.doubts().map { it.outcome }.distinct() shouldContainExactly listOf(DoubtOutcome.PENDING)

            val stopped = world.stop(rig.recording)
            world.recorder.lastStopped.value shouldBe rig.live
            stopped.pendingDoubts.map { it.doubt.kind } shouldContainExactly listOf(DoubtKind.REPS, DoubtKind.LOAD)
            val reps = stopped.pendingDoubts.first { it.doubt.kind == DoubtKind.REPS }.doubt
            val load = stopped.pendingDoubts.first { it.doubt.kind == DoubtKind.LOAD }.doubt
            world.answer(rig.sessionId, reps.id, "2").shouldBeInstanceOf<DoubtAnswer.Applied>()

            rig.live.endQuestions() shouldBe 1
            runCurrent()
            world.recorder.lastStopped.value.shouldBeNull()
            world.liveStore.doubt(reps.id).outcome shouldBe DoubtOutcome.CORRECTED
            world.liveStore.doubt(load.id).outcome shouldBe DoubtOutcome.UNANSWERED
            world.liveStore.doubt(load.id).answeredAt.shouldBeNull()
            rig.phase.shouldBeInstanceOf<LivePhase.Ended>().pending.shouldBeEmpty()
            withClue("después ya no contesta la sesión en vivo, sino lo escrito, donde ya no queda nada pendiente") {
                world.answer(rig.sessionId, load.id, "80") shouldBe DoubtAnswer.NotPending
                rig.live.endQuestions() shouldBe 0
            }
        }
    }
})
