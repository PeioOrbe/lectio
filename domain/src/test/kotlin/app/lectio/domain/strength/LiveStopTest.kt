package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthUploadState
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * Parar con la sesión en vivo (contrato de la capa D, §4.3): lo último que manda el PC entra antes de cerrar —hasta su
 * `FinalAck`, o hasta que la conexión se acaba, y como mucho 10 s—, la serie abierta se cierra con sus dudas al final,
 * las del descanso que nadie contestó pasan al final, y el registro queda **definitivo solo con todas** las
 * condiciones: la subida no hace falta y hay fotogramas, un solo analizador que no es del modo de prueba, nada
 * malformado, ninguna violación ni conflicto, nada sin escribir, una sola conexión sin huecos, y el último `progress`
 * hasta la duración grabada.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveStopTest : StringSpec({

    "la parada espera lo último del PC: el FinalAck va detrás, y la serie que quedaba abierta sale entera" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(load(3_000_000), rep(4_000_000), rep(6_800_000), rep(9_600_000), PcEvent.Progress(12_400_000))
            (1..20).forEach { rig.frame(it * SECOND) }
            runCurrent()
            rig.phase.shouldBeInstanceOf<LivePhase.InSet>().reps.size shouldBe 3
            // Lo que el PC tenía a medio analizar al recibir stop, y su progress final: delante del ack final.
            rig.channel.beforeFinalAck = { it.pcSends(rep(12_400_000), rep(15_200_000), PcEvent.Progress(20 * SECOND)) }
            val stopped = world.stop(rig.recording)
            val set = stopped.sets.single()
            set.reps.map { it.startMicros } shouldContainExactly
                listOf(4_000_000L, 6_800_000L, 9_600_000L, 12_400_000L, 15_200_000L)
            set.set.repCount shouldBe 5
            set.set.loadKg shouldBe 80.0
            world.liveStore.repsOfSet(set.set.id).size shouldBe 5
            withClue("con el progress final hasta el último fotograma, nada del vídeo quedó sin analizar") {
                stopped.uploadState shouldBe StrengthUploadState.NOT_NEEDED
                stopped.definitive.shouldBeTrue()
            }
        }
    }

    "sin ack final, la conexión se cancela y entra lo que ya había llegado: la última serie tampoco se pierde" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(rep(4_000_000), rep(6_800_000))
            (1..12).forEach { rig.frame(it * SECOND) }
            runCurrent()
            rig.channel.finalAck = { null }
            rig.channel.beforeFinalAck = { it.pcSends(rep(9_600_000), PcEvent.Progress(12 * SECOND)) }
            val stopped = world.stop(rig.recording)
            stopped.sets.single().reps.map { it.startMicros } shouldContainExactly
                listOf(4_000_000L, 6_800_000L, 9_600_000L)
            rig.channel.cancelled.shouldBeTrue()
            withClue("sin ack final no se sabe si el PC lo tiene todo: hay que subirla, y no es definitivo") {
                stopped.uploadState shouldBe StrengthUploadState.PENDING
                stopped.definitive.shouldBeFalse()
            }
        }
    }

    "si lo último del PC no llega a la sesión en vivo, la parada no espera más de 10 s" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.channel.finalAckInEvents = false
            val stopping = async { world.stop(rig.recording) }
            runCurrent()
            // Lo que espera no se cancela: si algo de aquí falla, el plazo tiene que vencer igual, o el test se cuelga.
            try {
                stopping.isCompleted.shouldBeFalse()
                world.timer.elapse(EventRelay.DRAIN_WAIT_MILLIS - 1)
                runCurrent()
                stopping.isCompleted.shouldBeFalse()
                world.timer.elapse(1)
                runCurrent()
                withClue("a los 10 s justos ya ha parado") { stopping.isCompleted.shouldBeTrue() }
            } finally {
                world.timer.elapse(600_000)
                runCurrent()
            }
            world.timer.requested shouldContain EventRelay.DRAIN_WAIT_MILLIS
            stopping.await().endReason shouldBe StrengthEndReason.USER_STOPPED
            rig.row().endedAt shouldBe T0
        }
    }

    "con todo en orden, el registro queda definitivo, con su analizador y cuándo" {
        runTest {
            val (rig, stopped) = cleanSession(after = { it.world.clock.advance(Duration.ofMinutes(5)) })
            stopped.definitive.shouldBeTrue()
            stopped.analyzed.shouldBeTrue()
            stopped.sets.single().set.loadKg shouldBe 80.0
            val row = rig.row()
            row.registryState shouldBe StrengthRegistryState.DEFINITIVE
            row.definitiveAt shouldBe T0.plus(Duration.ofMinutes(5))
            row.analyzerId shouldBe ANALYZER.id
            row.analyzerThresholdsHash shouldBe ANALYZER.thresholdsHash
            rig.world.liveStore.writes shouldContain "markDefinitive"
        }
    }

    "una sesión definitiva sin series también dice qué análisis dijo que no había ninguna" {
        runTest {
            val (rig, stopped) = cleanSession(script = emptyList())
            stopped.sets.shouldBeEmpty()
            stopped.definitive.shouldBeTrue()
            rig.row().analyzerId shouldBe ANALYZER.id
        }
    }

    "si falta una sola condición, el registro sigue provisional: lo hará definitivo la pasada del fichero" {
        listOf(
            Spoiled("un PC que no analiza") { cleanSession(analyzer = null) },
            Spoiled("el analizador del modo de prueba") {
                cleanSession(analyzer = PcEvent.Analyzer("replay/0123456789ab", "replay"))
            },
            Spoiled("un detector sin calibrar, aunque todo lo demás esté bien (capa C1)") {
                cleanSession(analyzer = PcEvent.Analyzer("uncalibrated/fuerza-0.2+rtmpose-m", "h-umbrales-1"))
            },
            Spoiled("un mensaje malformado") { cleanSession(midway = { it.pc(PcEvent.Malformed("load")) }) },
            Spoiled("una rep que rompe la promesa") { cleanSession(midway = { it.pc(rep(1_000_000)) }) },
            Spoiled("una lectura que rompe la promesa") { cleanSession(midway = { it.pc(load(1_000_000)) }) },
            Spoiled("otro analizador, después del último progress") {
                cleanSession(atStop = listOf(PcEvent.Analyzer("fuerza-0.3+pose-y", "h-umbrales-2")))
            },
            Spoiled("el último progress, antes del último fotograma") { cleanSession(seenUpTo = 29) },
            Spoiled("una serie que no se pudo escribir") {
                cleanSession(prepare = { it.liveStore.failing = setOf("closeSet") })
            },
            Spoiled("un PC sin la copia exacta") {
                cleanSession(midway = { rig -> rig.channel.finalAck = { it.echoAck().copy(sha256 = "0".repeat(64)) } })
            },
            Spoiled("ningún fotograma grabado") { cleanSession(seconds = 0) },
        ).forEach { spoiled ->
            runTest {
                val (rig, stopped) = spoiled.play(this)
                withClue(spoiled.name) {
                    stopped.definitive.shouldBeFalse()
                    rig.row().registryState shouldBe StrengthRegistryState.PROVISIONAL
                    rig.row().definitiveAt.shouldBeNull()
                    rig.world.liveStore.writes shouldNotContain "markDefinitive"
                }
            }
        }
    }

    "las condiciones del registro definitivo, una a una: falta cada una sola y no lo es, y se dice cuál" {
        val recorded = RecordingOutcome(recordedDurationMicros = 30 * SECOND, records = 32, bytes = 4_096, sha256 = SHA)
        val link = LinkSummary(channel = null, connections = 1, gaps = 0, headerSent = true)
        val live = LiveOutcome(
            sets = emptyList(),
            pending = emptyList(),
            unreliable = false,
            analyzer = ANALYZER,
            malformed = 0,
            violations = 0,
            analyzerConflict = false,
            failures = 0,
            analyzedUpToMicros = 30 * SECOND,
        )
        val ok = StrengthUploadState.NOT_NEEDED
        notDefinitive(ok, recorded, link, live).shouldBeEmpty()
        withClue("«replay» sin la barra no es el modo de prueba") {
            notDefinitive(ok, recorded, link, live.copy(analyzer = ANALYZER.copy(id = "replayer-1"))).shouldBeEmpty()
        }
        withClue("poco fiable no impide nada: dice cuánto se preguntó, no si se analizó todo") {
            notDefinitive(ok, recorded, link, live.copy(unreliable = true)).shouldBeEmpty()
        }
        listOf(
            NotDefinitive.UPLOAD_NEEDED to notDefinitive(StrengthUploadState.PENDING, recorded, link, live),
            NotDefinitive.NOTHING_RECORDED to
                notDefinitive(ok, recorded.copy(recordedDurationMicros = null), link, live),
            NotDefinitive.NOT_ANALYZED to notDefinitive(ok, recorded, link, live.copy(analyzer = null)),
            NotDefinitive.REPLAY to
                notDefinitive(ok, recorded, link, live.copy(analyzer = PcEvent.Analyzer("replay/abc", "replay"))),
            NotDefinitive.UNCALIBRATED to
                notDefinitive(ok, recorded, link, live.copy(analyzer = PcEvent.Analyzer("uncalibrated/x", "h"))),
            NotDefinitive.MALFORMED to notDefinitive(ok, recorded, link, live.copy(malformed = 1)),
            NotDefinitive.PROMISE_BROKEN to notDefinitive(ok, recorded, link, live.copy(violations = 1)),
            NotDefinitive.ANALYZER_CONFLICT to notDefinitive(ok, recorded, link, live.copy(analyzerConflict = true)),
            NotDefinitive.NOT_WRITTEN to notDefinitive(ok, recorded, link, live.copy(failures = 1)),
            NotDefinitive.NOT_ONE_CONNECTION to notDefinitive(ok, recorded, link.copy(connections = 2), live),
            NotDefinitive.NOT_ONE_CONNECTION to notDefinitive(ok, recorded, link.copy(connections = 0), live),
            NotDefinitive.GAPS to notDefinitive(ok, recorded, link.copy(gaps = 1), live),
            NotDefinitive.NOT_ANALYZED_TO_END to
                notDefinitive(ok, recorded, link, live.copy(analyzedUpToMicros = 30 * SECOND - 1)),
            NotDefinitive.NOT_ANALYZED_TO_END to notDefinitive(
                ok,
                recorded,
                link,
                live.copy(analyzedUpToMicros = null),
            ),
        ).forEach { (expected, reasons) -> withClue("$expected") { reasons shouldBe setOf(expected) } }
    }

    "las del descanso que nadie contestó pasan al final al parar: pendientes, y con cuándo se enseñaron" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            rig.pc(rep(4_000_000, confidence = 0.5), closing(6_400_000))
            runCurrent()
            rig.doubts().map { it.moment } shouldContainExactly listOf(DoubtMoment.REST, DoubtMoment.REST)
            val reps = rig.doubts().first { it.kind == DoubtKind.REPS }
            rig.live.shown(reps.id)
            runCurrent()
            world.clock.advance(Duration.ofMinutes(1))
            val stopped = world.stop(rig.recording)
            rig.doubts().forEach { doubt ->
                withClue("${doubt.kind}") {
                    doubt.moment shouldBe DoubtMoment.END
                    doubt.outcome shouldBe DoubtOutcome.PENDING
                }
            }
            world.liveStore.doubt(reps.id).askedAt shouldBe T0
            stopped.pendingDoubts.map { it.doubt.kind } shouldContainExactly listOf(DoubtKind.REPS, DoubtKind.LOAD)
            stopped.pendingDoubts.forEach { it.restOrdinal.shouldBeNull() }
            stopped.pendingDoubts.map { it.doubt } shouldBe rig.doubts()
        }
    }

    "la serie que cierra la parada lleva sus dudas al final aunque quepan en el tope, y no suena" {
        runTest {
            val world = StrengthWorld()
            val rig = liveRig(world)
            val heard = signalsOf(rig.live)
            rig.pc(rep(4_000_000, confidence = 0.5))
            runCurrent()
            val stopped = world.stop(rig.recording)
            rig.doubts().map { it.moment } shouldContainExactly listOf(DoubtMoment.END, DoubtMoment.END)
            stopped.pendingDoubts.size shouldBe 2
            stopped.unreliable.shouldBeFalse()
            heard shouldContainExactly listOf(LiveSignal.RepCounted(6_400_000))
        }
    }

    "después de parar, la sesión en vivo sigue preguntando; al empezar otra, las suyas ya no tienen quien pregunte" {
        runTest {
            val world = StrengthWorld()
            val first = liveRig(world)
            first.pc(rep(4_000_000, confidence = 0.5))
            runCurrent()
            world.stop(first.recording)
            world.recorder.lastStopped.value shouldBe first.live
            world.recorder.active.value.shouldBeNull()
            world.liveChannel()
            val next = world.start(DEVICE, backgroundScope)
            runCurrent()
            next.sessionId shouldBe "s2"
            first.doubts().map { it.outcome }.distinct() shouldContainExactly listOf(DoubtOutcome.UNANSWERED)
            world.recorder.lastStopped.value.shouldBeNull()
        }
    }
}) {
    /** Una sesión que sería definitiva con una sola cosa estropeada: [name] dice cuál. */
    private class Spoiled(
        val name: String,
        val play: suspend TestScope.() -> Pair<LiveRig, StoppedStrengthSession>,
    )

    private companion object {
        const val SHA = "1bed46b7322bab3964b60b6c64337f3bbc7f9b56bf556c29e8f21607bacb8261"

        /** Una serie de tres sentadillas con su lectura de 80 kg, que se cierra por su progress a los 27 s. */
        val CLEAN_SCRIPT = listOf(load(3_000_000), rep(4_000_000), rep(6_800_000), rep(9_600_000))

        /**
         * Una sesión limpia con el PC de pega: [script] con [analyzer], un fotograma por segundo hasta [seconds], que
         * el PC ve hasta [seenUpTo], todo mandado y el ack final con la copia exacta; y la parada. Cada parámetro
         * cambia una sola cosa: [prepare], el mundo antes de empezar; [midway], lo que pasa a los 20 s; [atStop], lo
         * que el PC manda al recibir stop **detrás** de su progress final; [after], lo de justo antes de parar.
         */
        @Suppress("LongParameterList") // una sesión entera, y cada parámetro es lo que la estropea
        suspend fun TestScope.cleanSession(
            script: List<PcEvent> = CLEAN_SCRIPT,
            analyzer: PcEvent.Analyzer? = ANALYZER,
            seconds: Int = 30,
            seenUpTo: Int = seconds,
            prepare: (StrengthWorld) -> Unit = {},
            midway: (LiveRig) -> Unit = {},
            atStop: List<PcEvent> = emptyList(),
            after: (LiveRig) -> Unit = {},
        ): Pair<LiveRig, StoppedStrengthSession> {
            val world = StrengthWorld().also(prepare)
            val channel = world.liveChannel()
            val recording = world.start(DEVICE, backgroundScope)
            val rig = LiveRig(world, channel, recording)
            world.camera.config()
            val pc = analyzer?.let { ScriptedPc(script, it) }
            pc?.connect(channel)
            if (seconds > 0) {
                rig.frame(0, key = true)
                for (second in 1..seconds) {
                    rig.frame(second * SECOND)
                    if (second <= seenUpTo) pc?.saw(channel, second * SECOND)
                    if (second == MIDWAY) midway(rig)
                    runCurrent()
                }
            } else {
                midway(rig)
            }
            if (atStop.isNotEmpty()) {
                val progressFirst = channel.beforeFinalAck
                channel.beforeFinalAck = {
                    progressFirst(it)
                    it.pcSends(*atStop.toTypedArray())
                }
            }
            runCurrent()
            after(rig)
            return rig to world.stop(recording)
        }

        const val MIDWAY = 20
    }
}
