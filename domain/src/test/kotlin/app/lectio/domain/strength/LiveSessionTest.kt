package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.engine.strength.LoadAlternative
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.PreviousReading
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.IOException
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * La sesión en vivo (contrato de la capa D, §4.1 y §4.2; G759): un actor por sesión que lee, en orden, lo que manda
 * el PC por cada conexión adoptada y lo que hace el usuario, y es el único que escribe series, reps y dudas. Todo pasa
 * por la grabación de verdad (`StartStrengthSession`), con el canal de pega del directo y el almacén en memoria: lo
 * que se mira es lo que queda escrito, lo que enseña la vista y lo que suena. Aquí, el guion, cuándo se cierra una
 * serie, las conexiones y su analizador, la promesa y la vista; las dudas y sus respuestas, en [LiveDoubtsTest].
 *
 * Los plazos pasan con [TestTimer.elapse] y las corrutinas corren con `runCurrent()`: nada espera tiempo de verdad.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveSessionTest : StringSpec({

    "el guion de dos series por el PC de pega: dos de sentadilla de 5, a 80 y 90 kg, y una duda de reps en la segunda" {
        runTest {
            val run = twoSets(ANALYZER)
            val sets = run.rig.sets()
            sets shouldHaveSize 2
            val (first, second) = sets
            first.orderIndex shouldBe 0
            first.exercise shouldBe StrengthExercise.SQUAT
            first.exerciseOrigin shouldBe FieldOrigin.DETECTED
            first.exerciseConfidence.shouldNotBeNull() shouldBe (0.97 plusOrMinus 1e-9)
            first.startMicros shouldBe 4_000_000
            first.endMicros shouldBe 17_600_000
            first.detectedRepCount shouldBe 5
            first.repCount shouldBe 5
            first.repCountOrigin shouldBe FieldOrigin.DETECTED
            first.loadKg shouldBe 80.0
            first.loadOrigin shouldBe LoadOrigin.DETECTED
            first.detectedLoadKg shouldBe 80.0
            first.loadConfidence shouldBe 0.93
            first.discsRead shouldBe "20+10|20+10"
            first.clipName.shouldBeNull()

            second.orderIndex shouldBe 1
            second.startMicros shouldBe 45_000_000
            second.endMicros shouldBe 58_600_000
            second.repCount shouldBe 5
            withClue("la tercera rep, con 0,55: el número de reps de esa serie es dudoso") {
                second.repCountOrigin shouldBe FieldOrigin.UNCONFIRMED
                second.repCountConfidence shouldBe 0.55
            }
            second.loadKg shouldBe 90.0
            second.loadOrigin shouldBe LoadOrigin.DETECTED
            second.discsRead shouldBe "20+15|20+15"

            withClue("las reps, cada una con su índice y sus instantes") {
                val reps = run.rig.world.liveStore.repsOfSet(first.id)
                reps.map { it.repIndex } shouldContainExactly listOf(0, 1, 2, 3, 4)
                reps.map { it.startMicros } shouldContainExactly (0..4).map { 4_000_000L + 2_800_000L * it }
                reps.map { it.endMicros } shouldContainExactly (0..4).map { 6_400_000L + 2_800_000L * it }
                reps.all { it.setId == first.id && it.confidence == 0.95 }.shouldBeTrue()
            }

            val doubt = run.rig.doubts().single()
            doubt.kind shouldBe DoubtKind.REPS
            doubt.setId shouldBe second.id
            doubt.setStartMicros shouldBe 45_000_000
            doubt.raisedBy shouldBe DoubtRaisedBy.DETECTOR
            doubt.confidence shouldBe 0.55
            doubt.detected shouldBe "5"
            doubt.answer.shouldBeNull()
            doubt.outcome shouldBe DoubtOutcome.PENDING
            doubt.askedAt.shouldBeNull()
            doubt.reaskOf.shouldBeNull()
            withClue("se cerró por su pausa grabando, así que se preguntaba en su descanso; al parar, al final") {
                val rest = run.beforeStop.phase.shouldBeInstanceOf<LivePhase.Rest>()
                rest.set.set.id shouldBe second.id
                rest.restStartMicros shouldBe 58_600_000
                rest.doubt.shouldNotBeNull().doubt.id shouldBe doubt.id
                rest.doubt.shouldNotBeNull().restOrdinal shouldBe 1
                doubt.moment shouldBe DoubtMoment.END
            }

            withClue("el analizador se escribió con la primera serie") {
                run.rig.row().analyzerId shouldBe "fuerza-0.2+pose-x"
                run.rig.row().analyzerThresholdsHash shouldBe "h-umbrales-1"
            }
            val ends = (0..4).map { 6_400_000L + 2_800_000L * it } + (0..4).map { 47_400_000L + 2_800_000L * it }
            withClue("un pitido por rep y otro por serie, con los instantes del vídeo: el fin y el fin más la pausa") {
                run.heard shouldContainExactly ends.take(5).map { LiveSignal.RepCounted(it) } +
                    LiveSignal.SetClosed(32_600_000) +
                    ends.drop(5).map { LiveSignal.RepCounted(it) } +
                    LiveSignal.SetClosed(73_600_000)
            }

            run.stopped.sets.map { it.set } shouldBe sets
            run.stopped.pendingDoubts.map { it.doubt } shouldContainExactly listOf(doubt)
            run.stopped.analyzed.shouldBeTrue()
            run.stopped.unreliable.shouldBeFalse()
            withClue("una conexión limpia, el PC con la copia exacta y el análisis hasta el último fotograma") {
                run.stopped.definitive.shouldBeTrue()
                run.rig.row().registryState shouldBe StrengthRegistryState.DEFINITIVE
                run.rig.row().definitiveAt shouldBe T0
            }
        }
    }

    "el guion de dos series en una sesión de ahora: sus lecturas de 0,93 y 0,91 ya no son seguras (capa C2a)" {
        runTest {
            // Con el umbral de fábrica de la carga, 0,95, y no el 0,80 de antes: la tarjeta está a la vista, así que
            // lo único que las vuelve dudosas es la confianza.
            val run = twoSets(ANALYZER, world = StrengthWorld())
            run.rig.sets().map { it.loadOrigin } shouldContainExactly
                listOf(LoadOrigin.UNMEASURED, LoadOrigin.UNMEASURED)
            run.rig.sets().map { it.detectedLoadKg } shouldContainExactly listOf(80.0, 90.0)
            val loads = run.stopped.pendingDoubts.filter { it.doubt.kind == DoubtKind.LOAD }
            loads.map { it.loadReasons } shouldContainExactly
                listOf(setOf(LoadDoubt.LOW_CONFIDENCE), setOf(LoadDoubt.LOW_CONFIDENCE))
        }
    }

    "el guion de la carga por el grosor: leída, arrastrada sin preguntar y preguntada con sus pistas (capa C2a)" {
        runTest {
            // Sus series están a 17,4 s unas de otras: con la pausa de fábrica (15 s) son tres, y la tercera se cierra
            // a los 94,6 s (su última rep acaba a los 79,6).
            val world = StrengthWorld()
            val (rig, pc) = scriptedRig(guion("guion-grosor.jsonl"), ANALYZER, world)
            play(rig, pc, seconds = 100)
            val (first, second, third) = rig.sets()

            withClue("la 1: 80 kg leídos con 0,97, por encima del umbral de 0,95") {
                first.loadOrigin shouldBe LoadOrigin.DETECTED
                first.loadKg shouldBe 80.0
                first.loadConfidence shouldBe 0.97
            }
            withClue("la 2: dudosa (0,70), pero los mismos discos con 0,99 desde antes de la 1, y 80 es posible") {
                second.loadOrigin shouldBe LoadOrigin.CARRIED
                second.loadKg shouldBe 80.0
                second.detectedLoadKg shouldBe 80.0
                withClue("la confianza del arrastre: la de la carga de la 1, leída con 0,97, por el camino") {
                    second.loadConfidence.shouldNotBeNull() shouldBe (0.97 * 0.99 plusOrMinus 1e-9)
                }
                rig.doubts().none { it.setId == second.id }.shouldBeTrue()
            }
            withClue("la 3: un toque desde la anterior, así que no se arrastra; se pregunta, con lo que vio el PC") {
                third.loadOrigin shouldBe LoadOrigin.UNMEASURED
                third.detectedLoadKg shouldBe 60.0
                val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
                val asked = rest.doubt.shouldNotBeNull()
                asked.doubt.setId shouldBe third.id
                asked.doubt.detected shouldBe "60"
                asked.loadReasons shouldBe setOf(LoadDoubt.LOW_CONFIDENCE)
                asked.loadHints shouldBe
                    LoadHints(alternativesKg = listOf(50.0, 70.0), previousSetKg = 80.0, previousSetNumber = 2)
            }
            rig.doubts().single().kind shouldBe DoubtKind.LOAD
        }
    }

    "load-grosor.json se lee con sus tres campos nuevos, como la lectura escrita a mano" {
        exampleEvent("load-grosor.json") shouldBe load(
            at = 55_000_000,
            left = listOf(20.0),
            confidence = 0.55,
            cardVisible = false,
            method = LoadReading.METHOD_THICKNESS_V1,
            alternatives = listOf(
                LoadAlternative(listOf(10.0, 5.0), listOf(10.0, 5.0), 0.41),
                LoadAlternative(listOf(20.0, 5.0), listOf(20.0, 5.0), 0.02),
            ),
            previous = PreviousReading(atMicros = 22_000_000, sameConfidence = 0.4),
        )
    }

    "el mismo guion con el analizador del modo de prueba da lo mismo, y no queda definitivo nunca" {
        runTest {
            val analyzer = replayAnalyzer("guion-dos-series.jsonl")
            analyzer.id.length shouldBe "replay/".length + 12
            val run = twoSets(analyzer)
            run.rig.sets().map { it.loadKg } shouldContainExactly listOf(80.0, 90.0)
            run.rig.doubts().single().kind shouldBe DoubtKind.REPS
            run.stopped.definitive.shouldBeFalse()
            run.rig.row().registryState shouldBe StrengthRegistryState.PROVISIONAL
            run.rig.row().definitiveAt.shouldBeNull()
            run.rig.row().analyzerId shouldBe analyzer.id
            run.rig.world.liveStore.writes shouldNotContain "markDefinitive"
        }
    }

    "una serie se cierra con el progress que deja la pausa atrás, y no un microsegundo antes" {
        runTest {
            val rig = liveRig()
            val heard = signalsOf(rig.live)
            rig.pc(rep(4_000_000))
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps shouldHaveSize 1
            rig.pc(PcEvent.Progress(6_400_000 + PAUSE - 1))
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>()
            rig.sets().shouldBeEmpty()
            rig.pc(closing(6_400_000))
            runCurrent()
            val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
            rest.set.set.orderIndex shouldBe 0
            rest.set.reps shouldHaveSize 1
            rest.restStartMicros shouldBe 6_400_000
            rig.sets() shouldHaveSize 1
            heard shouldContainExactly listOf(LiveSignal.RepCounted(6_400_000), LiveSignal.SetClosed(21_400_000))
        }
    }

    "una rep que llega a la pausa de la última cierra la serie y abre otra; una a un microsegundo menos, no" {
        runTest {
            val rig = liveRig()
            val heard = signalsOf(rig.live)
            rig.pc(rep(4_000_000), rep(6_400_000 + PAUSE - 1))
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps shouldHaveSize 2
            rig.sets().shouldBeEmpty()
            val secondEnd = 6_400_000 + PAUSE - 1 + REP_LENGTH
            rig.pc(rep(secondEnd + PAUSE))
            runCurrent()
            val open = rig.phase.shouldBeInstanceOf<LivePhase.InSet>()
            open.orderIndex shouldBe 1
            open.reps shouldHaveSize 1
            val closed = rig.sets().single()
            closed.repCount shouldBe 2
            closed.endMicros shouldBe secondEnd
            withClue("su descanso ya acabó, pero lo que no se contestó sigue pendiente para el final") {
                rig.doubts().single().moment shouldBe DoubtMoment.REST
            }
            heard shouldContainExactly listOf(
                LiveSignal.RepCounted(6_400_000),
                LiveSignal.RepCounted(secondEnd),
                LiveSignal.SetClosed(secondEnd + PAUSE),
                LiveSignal.RepCounted(secondEnd + PAUSE + REP_LENGTH),
            )
        }
    }

    "una reconexión con el mismo analizador sigue con la serie abierta: la promesa es de la sesión, no de la conexión" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000))
            runCurrent()
            val second = rig.world.liveChannel()
            rig.channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            runCurrent()
            rig.view.linkDown.shouldBeTrue()
            rig.world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
            runCurrent()
            second.pcSends(ANALYZER, rep(8_000_000))
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps.map { it.startMicros } shouldContainExactly
                listOf(4_000_000L, 8_000_000L)
            rig.view.detectorChanged.shouldBeFalse()
            val stopped = rig.world.stop(rig.recording)
            stopped.sets.single().set.repCount shouldBe 2
            withClue("dos conexiones: el PC no tiene la grabación entera") { stopped.definitive.shouldBeFalse() }
        }
    }

    "todo lo de una conexión llega antes que lo de la siguiente, aunque la primera tarde en vaciarse" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000))
            runCurrent()
            rig.channel.eventsEndWithConnection = false
            val second = rig.world.liveChannel()
            rig.channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            runCurrent()
            rig.world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
            runCurrent()
            second.pcSends(ANALYZER, rep(8_000_000))
            runCurrent()
            withClue("la segunda espera a que se acabe la primera") {
                rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps shouldHaveSize 1
            }
            rig.pc(rep(6_000_000))
            rig.channel.endEvents()
            runCurrent()
            withClue("la rep de la primera que llegó tarde va antes que la de la segunda, y no rompe la promesa") {
                rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps.map { it.startMicros } shouldContainExactly
                    listOf(4_000_000L, 6_000_000L, 8_000_000L)
            }
        }
    }

    "una reconexión con otro analizador: desde ahí no se usa nada, y lo que había se queda como estaba" {
        runTest {
            val rig = liveRig()
            rig.pc(rep(4_000_000))
            runCurrent()
            val second = rig.world.liveChannel()
            rig.channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            runCurrent()
            rig.world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
            runCurrent()
            second.pcSends(PcEvent.Analyzer("fuerza-0.3+pose-y", "h-umbrales-2"), rep(8_000_000), closing(10_400_000))
            runCurrent()
            rig.view.detectorChanged.shouldBeTrue()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps shouldHaveSize 1
            rig.sets().shouldBeEmpty()
            val stopped = rig.world.stop(rig.recording)
            stopped.sets.single().reps shouldHaveSize 1
            stopped.definitive.shouldBeFalse()
            withClue("el analizador de la sesión es el primero, que es el que dio la serie") {
                rig.row().analyzerId shouldBe ANALYZER.id
            }
        }
    }

    "el analizador se apunta en cuanto llega, sin ninguna serie todavía; uno en conflicto no lo cambia (L2-9)" {
        runTest {
            val rig = liveRig()
            withClue("sin ninguna serie, la fila ya dice qué análisis la tiene: no es una sesión sin analizar") {
                rig.sets().shouldBeEmpty()
                rig.row().analyzerId shouldBe ANALYZER.id
                rig.row().analyzerThresholdsHash shouldBe ANALYZER.thresholdsHash
            }
            rig.pc(PcEvent.Analyzer("fuerza-0.3+pose-y", "h-umbrales-2"))
            runCurrent()
            rig.view.detectorChanged.shouldBeTrue()
            withClue("el primero se queda (G762)") { rig.row().analyzerId shouldBe ANALYZER.id }
            val stopped = rig.world.stop(rig.recording)
            stopped.sets.shouldBeEmpty()
            stopped.analyzed.shouldBeTrue()
            rig.row().analyzerId shouldBe ANALYZER.id
        }
    }

    "una sesión del modo de prueba sin ninguna serie se sabe que lo es: su analizador ya está en la fila (L2-9)" {
        runTest {
            val analyzer = replayAnalyzer("guion-dos-series.jsonl")
            val rig = liveRig(analyzer = analyzer)
            val stopped = rig.world.stop(rig.recording)
            stopped.sets.shouldBeEmpty()
            stopped.definitive.shouldBeFalse()
            rig.row().analyzerId shouldBe analyzer.id
            rig.row().registryState shouldBe StrengthRegistryState.PROVISIONAL
        }
    }

    "lo de una conexión sin su analizador es malformado y no se usa, como un mensaje que no se entiende" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world, analyzer = null)
            rig.pc(rep(4_000_000), PcEvent.Malformed("rep"))
            runCurrent()
            rig.phase shouldBe LivePhase.NoDetection
            rig.pc(ANALYZER)
            runCurrent()
            withClue("la rep de antes del analizador no entró en nada") { rig.phase shouldBe LivePhase.Waiting }
            val stopped = world.stop(rig.recording)
            stopped.sets.shouldBeEmpty()
            stopped.analyzed.shouldBeTrue()
            stopped.definitive.shouldBeFalse()
        }
    }

    "una rep que rompe la promesa no entra en nada ni suena" {
        runTest {
            val rig = liveRig()
            val heard = signalsOf(rig.live)
            rig.pc(PcEvent.Progress(10_000_000), rep(9_999_999))
            runCurrent()
            rig.phase shouldBe LivePhase.Waiting
            heard.shouldBeEmpty()
            rig.pc(rep(10_000_000))
            runCurrent()
            withClue("una que empieza justo en el progress sí la cumple") {
                rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps shouldHaveSize 1
            }
            heard shouldContainExactly listOf(LiveSignal.RepCounted(12_400_000))
        }
    }

    "una lectura de antes del último progress también rompe la promesa: no se usa; una justo en él, sí" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(PcEvent.Progress(10_000_000), load(9_999_999), rep(12_000_000))
            runCurrent()
            withClue("la serie no la ve: su carga sigue sin lectura") {
                val inSet = rig.phase.shouldBeInstanceOf<LivePhase.InSet>()
                inSet.provisional.loadOrigin shouldBe LoadOrigin.UNMEASURED
                inSet.loadReasons shouldBe setOf(LoadDoubt.NO_READING)
            }
            withClue("y lo de en vivo ya no puede quedar definitivo") {
                world.stop(rig.recording).definitive.shouldBeFalse()
            }

            val other = liveRig()
            other.pc(PcEvent.Progress(10_000_000), load(10_000_000), rep(12_000_000))
            runCurrent()
            other.phase.shouldBeInstanceOf<LivePhase.InSet>().provisional.loadKg shouldBe 80.0
        }
    }

    "la vista: sin análisis, esperando, en serie con lo provisional, en el descanso y terminada" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world, analyzer = null)
            rig.phase shouldBe LivePhase.NoDetection
            rig.view.config shouldBe rig.row().config
            rig.pc(ANALYZER)
            runCurrent()
            rig.phase shouldBe LivePhase.Waiting
            rig.pc(load(3_000_000, cardVisible = false), rep(4_000_000))
            runCurrent()
            val inSet = rig.phase.shouldBeInstanceOf<LivePhase.InSet>()
            inSet.orderIndex shouldBe 0
            inSet.reps.single().startMicros shouldBe 4_000_000
            withClue("una carga dudosa provisional es «por confirmar», con lo que se propone: nunca «leída»") {
                inSet.provisional.exercise shouldBe StrengthExercise.SQUAT
                inSet.provisional.loadOrigin shouldBe LoadOrigin.UNMEASURED
                inSet.provisional.loadKg.shouldBeNull()
                inSet.provisional.detectedLoadKg shouldBe 80.0
                inSet.loadReasons shouldBe setOf(LoadDoubt.CARD_NOT_VISIBLE)
            }
            withClue("lo provisional no se escribe") { rig.sets().shouldBeEmpty() }
            rig.pc(closing(6_400_000))
            runCurrent()
            val rest = rig.phase.shouldBeInstanceOf<LivePhase.Rest>()
            rest.doubt.shouldNotBeNull().loadReasons shouldBe setOf(LoadDoubt.CARD_NOT_VISIBLE)
            world.stop(rig.recording)
            val ended = rig.phase.shouldBeInstanceOf<LivePhase.Ended>()
            ended.analyzed.shouldBeTrue()
            ended.sets.single().set.id shouldBe rig.sets().single().id
            ended.pending.single().doubt.moment shouldBe DoubtMoment.END
        }
    }

    "sin PC no hay análisis: la vista lo dice al grabar y al terminar, y no hay series que enseñar" {
        runTest {
            val world = StrengthWorld(pairing = null)
            val recording = world.start(DEVICE, backgroundScope)
            world.camera.config()
            world.camera.frame(0, key = true)
            runCurrent()
            recording.live.view.value.phase shouldBe LivePhase.NoDetection
            recording.live.view.value.linkDown.shouldBeTrue()
            val stopped = world.stop(recording)
            stopped.analyzed.shouldBeFalse()
            stopped.sets.shouldBeEmpty()
            stopped.definitive.shouldBeFalse()
            recording.live.view.value.phase shouldBe LivePhase.Ended(emptyList(), emptyList(), analyzed = false)
        }
    }

    "el peso corporal vigente se lee una vez al empezar: el más cercano en el plazo, o ninguno si no se puede leer" {
        runTest {
            val world = StrengthWorld()
            val near = BodyWeightRecord("b", T0.minus(Duration.ofDays(3)), 82.5)
            world.bodyWeights.weights = listOf(
                BodyWeightRecord("a", T0.minus(Duration.ofDays(10)), 79.0),
                near,
                BodyWeightRecord("c", T0.plus(Duration.ofDays(5)), 81.0),
            )
            val rig = liveRig(world)
            rig.view.bodyWeight shouldBe near
            rig.pc(rep(4_000_000))
            runCurrent()
            world.bodyWeights.reads shouldBe 1

            val broken = StrengthWorld()
            broken.bodyWeights.failure = IOException("la base no se deja")
            val other = liveRig(broken)
            other.view.bodyWeight.shouldBeNull()
        }
    }

    "el enlace cortado se ve en la vista, y vuelve a estar bien cuando el directo manda otra vez" {
        runTest {
            val rig = liveRig()
            rig.view.linkDown.shouldBeFalse()
            val second = rig.world.liveChannel()
            rig.channel.state.value = LiveState.Closed(1006, "la Wi-Fi")
            runCurrent()
            rig.view.linkDown.shouldBeTrue()
            rig.world.timer.elapse(LiveRecording.RECONNECT_INTERVAL_MILLIS)
            runCurrent()
            rig.frame(1_000_000, key = true)
            runCurrent()
            second.sent shouldHaveSize 3
            rig.view.linkDown.shouldBeFalse()
        }
    }
}) {
    /** Lo que dejó el guion de dos series: la grabación, lo que sonó, la vista antes de parar y cómo quedó al parar. */
    private class TwoSets(
        val rig: LiveRig,
        val heard: List<LiveSignal>,
        val beforeStop: LiveView,
        val stopped: StoppedStrengthSession,
    )

    private companion object {
        /**
         * El guion de dos series por el PC de pega con [analyzer]: fotogramas cada segundo hasta los 75 s, que el PC ve
         * todos, y la parada. La primera serie se cierra por su `progress` a los 33 s y la segunda a los 74 s. De
         * fábrica, en una sesión **de antes de la capa C2a** ([C1_PREFERENCES]), que es la del guion: con el umbral de
         * ahora, sus lecturas por color de 0,93 y 0,91 se preguntarían.
         */
        suspend fun TestScope.twoSets(
            analyzer: PcEvent.Analyzer,
            world: StrengthWorld = StrengthWorld(preferences = C1_PREFERENCES),
        ): TwoSets {
            val (rig, pc) = scriptedRig(guion("guion-dos-series.jsonl"), analyzer, world)
            val heard = signalsOf(rig.live)
            play(rig, pc, seconds = 75)
            val beforeStop = rig.view
            val stopped = rig.world.stop(rig.recording)
            return TwoSets(rig, heard, beforeStop, stopped)
        }
    }
}
