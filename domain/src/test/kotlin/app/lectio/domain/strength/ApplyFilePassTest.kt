package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.engine.strength.LoadAlternative
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.PreviousReading
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/**
 * La pasada del fichero en la tableta (capa C, contrato de la capa C1 §3.3): con lo que el PC vio en la grabación
 * entera, **las reglas del directo**. Lo contestado de una serie que vuelve a encontrarse en el mismo instante se
 * conserva y se aplica, y no se vuelve a preguntar; lo de una que no, se vuelve a preguntar al terminar, enlazando la
 * anterior; definitiva solo con el análisis completo; repetirla no cambia nada; y nada con el modo de prueba. Y, antes
 * que todo, que con los mismos eventos da lo mismo que el directo.
 *
 * El PC de mentira contesta a `GET …/analysis` lo que se le pone en `link.analyses`, y la base es la misma por todos
 * los puertos, como en Room.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ApplyFilePassTest : StringSpec({

    "con los mismos eventos, las mismas series, reps y dudas que el directo: la misma pieza, las mismas reglas" {
        val events = arrayOf(
            load(3 * SECOND),
            rep(4 * SECOND),
            rep(6_800_000),
            rep(9_600_000, confidence = 0.55),
            PcEvent.Progress(30 * SECOND),
            load(40 * SECOND, left = listOf(20.0, 15.0)),
            rep(45 * SECOND),
            rep(47_800_000),
            PcEvent.Progress(DURATION),
        )
        runTest {
            val rig = liveRig()
            rig.pc(*events)
            runCurrent()
            rig.world.stop(rig.recording)
            val world = uploadedWorld()
            world.analyzed(*events)

            world.filePass()

            val live = rig.sets()
            val file = world.liveStore.setsOfSession("s1")
            withClue("las filas, salvo su id") { file.map { it.copy(id = "") } shouldBe live.map { it.copy(id = "") } }
            withClue("las reps de cada una") {
                file.map { set -> world.liveStore.repsOfSet(set.id).map { it.copy(setId = "") } } shouldBe
                    live.map { set -> rig.world.liveStore.repsOfSet(set.id).map { it.copy(setId = "") } }
            }
            withClue("las dudas, de la misma serie y lo mismo; solo cambia que en la pasada ya no hay descanso") {
                fun List<StrengthDoubtRecord>.shape(sets: List<StrengthSetRecord>) = map { doubt ->
                    val orderIndex = sets.single { it.id == doubt.setId }.orderIndex
                    listOf(orderIndex, doubt.kind, doubt.detected, doubt.confidence)
                }
                val fileDoubts = world.liveStore.doubtsOfSession("s1")
                fileDoubts.shape(file) shouldBe rig.doubts().shape(live)
                fileDoubts.map { it.moment }.distinct() shouldBe listOf(DoubtMoment.END)
            }
        }
    }

    "lo contestado de una serie que se vuelve a encontrar se conserva y se aplica con la regla del descanso" {
        val world = uploadedWorld()
        // En vivo se perdió la primera rep: la serie empezaba medio segundo tarde, con dos, y el usuario dijo «3».
        world.liveStore.seedSet(liveSet(start = 4_500_000, detected = 2).copy(repCount = 3, repCountOrigin = CORRECTED))
        world.liveStore.seedDoubt(answered("respondida", DoubtKind.REPS, detected = "2", answer = "3"))
        world.liveStore.seedDoubt(pending("pendiente", DoubtKind.EXERCISE))
        world.analyzed(load(3 * SECOND), rep(4 * SECOND, confidence = 0.5), rep(6_800_000), rep(9_600_000), END)

        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.DEFINITIVE))

        val set = world.liveStore.setsOfSession("s1").single()
        withClue("la serie nueva casa con la de antes, a medio segundo, y hereda su id: sus dudas siguen con ella") {
            set.id shouldBe "viva"
            set.startMicros shouldBe 4 * SECOND
            world.liveStore.repsOfSet("viva") shouldHaveSize 3
        }
        withClue("el «3» se compara con lo que vio la pasada, que contó 3: ahora es una confirmación") {
            set.detectedRepCount shouldBe 3
            set.repCount shouldBe 3
            set.repCountOrigin shouldBe FieldOrigin.CONFIRMED
            set.loadKg shouldBe 80.0
        }
        withClue("lo contestado no se toca ni se vuelve a preguntar, aunque la pasada dudara de las reps") {
            world.liveStore.doubt("respondida") shouldBe answered("respondida", DoubtKind.REPS, "2", "3")
            world.liveStore.doubtsOfSession("s1").map { it.id } shouldContainExactly listOf("respondida", "pendiente")
        }
        withClue("lo que quedaba pendiente preguntaba por lo que dijo otra pasada: ya no tiene sentido") {
            world.liveStore.doubt("pendiente").outcome shouldBe DoubtOutcome.MOOT
        }
        val row = world.sessions.row("s1")
        row.registryState shouldBe StrengthRegistryState.DEFINITIVE
        row.definitiveAt shouldBe world.clock.instant()
        withClue("el analizador es el de la pasada, aunque el directo tuviera otro") {
            row.analyzerId shouldBe ANALYZER.id
            row.analyzerThresholdsHash shouldBe ANALYZER.thresholdsHash
        }
    }

    "lo contestado de una serie que no casa se vuelve a preguntar al terminar, enlazando la anterior, y sobrevive" {
        val world = uploadedWorld()
        // En vivo se perdió el principio de la serie: empezaba 6 s tarde, más que la tolerancia de 2 s.
        world.liveStore.seedSet(liveSet(start = 10 * SECOND, detected = 1))
        world.liveStore.seedDoubt(answered("respondida", DoubtKind.REPS, detected = "1", answer = "3"))
        world.analyzed(load(3 * SECOND), rep(4 * SECOND), rep(6_800_000), rep(9_600_000), END)

        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.DEFINITIVE))

        val set = world.liveStore.setsOfSession("s1").single()
        set.id shouldNotBe "viva"
        set.repCountOrigin shouldBe FieldOrigin.DETECTED
        val again = world.liveStore.doubtsOfSession("s1").single { it.id != "respondida" }
        again.reaskOf shouldBe "respondida"
        again.setId shouldBe set.id
        again.setStartMicros shouldBe set.startMicros
        again.kind shouldBe DoubtKind.REPS
        again.moment shouldBe DoubtMoment.END
        again.outcome shouldBe DoubtOutcome.PENDING
        again.detected shouldBe "3"
        again.raisedBy shouldBe DoubtRaisedBy.DETECTOR
        withClue("la anterior no se reescribe: es lo que se contestó, y lo que mide el criterio") {
            world.liveStore.doubt("respondida") shouldBe answered("respondida", DoubtKind.REPS, "1", "3")
        }
        withClue("una sesión ya subida es de la pasada del fichero: sus preguntas se contestan en el registro") {
            world.closeInterrupted()
            world.liveStore.doubt(again.id).outcome shouldBe DoubtOutcome.PENDING
        }
    }

    "definitiva solo si la pasada está completa; si no, sus series igual, provisional, y repetirla no cambia nada" {
        val reps = arrayOf(load(3 * SECOND), rep(4 * SECOND), rep(6_800_000), rep(9_600_000))
        listOf(
            "completa" to (listOf(*reps, END) to SessionFilePass.DEFINITIVE),
            "sin llegar al final" to (listOf(*reps, PcEvent.Progress(30 * SECOND)) to SessionFilePass.PROVISIONAL),
            "con un evento malformado" to (listOf(*reps, PcEvent.Malformed("rep"), END) to SessionFilePass.PROVISIONAL),
            "con una rep que rompe la promesa" to
                (listOf(*reps, PcEvent.Progress(20 * SECOND), rep(15 * SECOND), END) to SessionFilePass.PROVISIONAL),
        ).forEach { (what, case) ->
            withClue(what) {
                val (events, expected) = case
                val world = uploadedWorld()
                world.analyzed(*events.toTypedArray())

                world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to expected))

                val definitive = expected == SessionFilePass.DEFINITIVE
                world.sessions.row("s1").registryState shouldBe
                    if (definitive) StrengthRegistryState.DEFINITIVE else StrengthRegistryState.PROVISIONAL
                world.liveStore.setsOfSession("s1").single().repCount shouldBe 3
                if (!definitive) {
                    val before = world.liveStore.setsOfSession("s1")
                    val writes = world.liveStore.writes.size
                    world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.UNCHANGED))
                    world.liveStore.setsOfSession("s1") shouldBe before
                    world.liveStore.writes.size shouldBe writes
                }
            }
        }
    }

    "un detector sin calibrar: se aplica y se queda provisional, y el análisis de otro analizador la vuelve a pasar" {
        val world = uploadedWorld()
        // El id del detector de la capa C1, que no está calibrado.
        val uncalibrated = PcEvent.Analyzer(
            id = "uncalibrated/fuerza-0.1.0+rtmpose-m-body7-256x192-e48f03d0",
            thresholdsHash = "h-sin-calibrar",
        )
        val threeReps = listOf(load(3 * SECOND), rep(4 * SECOND), rep(6_800_000), rep(9_600_000), END)
        world.link.analyses["s1"] = FilePassResult.Done(uncalibrated, threeReps)

        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.PROVISIONAL))
        withClue("sus series son las del detector, aunque sin calibrar: se escriben, y la sesión no es definitiva") {
            world.liveStore.setsOfSession("s1").single().repCount shouldBe 3
            world.sessions.row("s1").analyzerId shouldBe uncalibrated.id
            world.sessions.row("s1").registryState shouldBe StrengthRegistryState.PROVISIONAL
        }
        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.UNCHANGED))

        world.analyzed(load(3 * SECOND), rep(4 * SECOND), rep(6_800_000), END)
        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.DEFINITIVE))
        world.liveStore.setsOfSession("s1").single().repCount shouldBe 2
        world.sessions.row("s1").analyzerId shouldBe ANALYZER.id
    }

    "reproduce las arrastradas: cada serie se juzga con las de antes ya contestadas, como en el directo (capa C2a)" {
        val world = uploadedWorld()
        // En vivo, la carga de la 1 era dudosa y el usuario dijo 80 en su descanso.
        world.liveStore.seedSet(
            liveSet(start = 4 * SECOND, detected = 3).copy(loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED),
        )
        world.liveStore.seedDoubt(answered("carga", DoubtKind.LOAD, detected = "80", answer = "80"))
        world.analyzed(
            thick(3 * SECOND, confidence = 0.5),
            rep(4 * SECOND),
            rep(6_800_000),
            rep(9_600_000),
            PcEvent.Progress(30 * SECOND),
            thick(35 * SECOND, confidence = 0.5, sameAs = 3 * SECOND),
            rep(40 * SECOND),
            rep(42_800_000),
            END,
        )

        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.DEFINITIVE))

        val (first, second) = world.liveStore.setsOfSession("s1")
        first.id shouldBe "viva"
        first.loadOrigin shouldBe LoadOrigin.CONFIRMED
        first.loadKg shouldBe 80.0
        withClue("la 2 lleva los discos de la 1, ya contestada: arrastrada con su carga, sin preguntar") {
            second.loadOrigin shouldBe LoadOrigin.CARRIED
            second.loadKg shouldBe 80.0
            second.loadConfidence shouldBe 0.99
            world.liveStore.doubtsOfSession("s1").map { it.id } shouldContainExactly listOf("carga")
        }
    }

    "«Están bien» y después «Corregir» la raíz se repiten en ese orden: la arrastrada sigue a su raíz (capa C2a)" {
        val world = uploadedWorld()
        // En vivo, la 1 leída con 80 y la 2 arrastrada de ella. Al terminar, «Están bien» confirmó las dos, y después
        // el usuario corrigió la 1 a 70, que pasó a la 2: el directo las dejó así.
        world.liveStore.seedSet(
            liveSet(start = 4 * SECOND, detected = 3).copy(loadKg = 70.0, loadOrigin = LoadOrigin.CORRECTED),
        )
        world.liveStore.seedSet(
            liveSet(start = 40 * SECOND, detected = 2)
                .copy(id = "arrastrada", orderIndex = 1, loadKg = 70.0, loadOrigin = LoadOrigin.CARRIED),
        )

        fun byUser(
            id: String,
            setId: String,
            answer: String,
            second: Long,
        ): StrengthDoubtRecord = answered(id, DoubtKind.LOAD, detected = "80", answer = answer).copy(
            setId = setId,
            raisedBy = DoubtRaisedBy.USER,
            moment = DoubtMoment.END,
            confidence = null,
            askedAt = T0.plusSeconds(second),
            answeredAt = T0.plusSeconds(second),
        )
        world.liveStore.seedDoubt(byUser("bien-1", "viva", "80", 60))
        world.liveStore.seedDoubt(byUser("bien-2", "arrastrada", "80", 61))
        world.liveStore.seedDoubt(byUser("corrige-1", "viva", "70", 62))
        val thickness = LoadReading.METHOD_THICKNESS_V1
        world.analyzed(
            load(3 * SECOND, cardVisible = false, method = thickness),
            rep(4 * SECOND),
            rep(6_800_000),
            rep(9_600_000),
            PcEvent.Progress(30 * SECOND),
            // Dudosa, con 70 de alternativa, y los mismos discos que en la 1.
            load(
                35 * SECOND,
                confidence = 0.7,
                cardVisible = false,
                method = thickness,
                alternatives = listOf(LoadAlternative(listOf(20.0, 5.0), listOf(20.0, 5.0), 0.25)),
                previous = PreviousReading(atMicros = 3 * SECOND, sameConfidence = 0.99),
            ),
            rep(40 * SECOND),
            rep(42_800_000),
            END,
        )

        world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.DEFINITIVE))

        val (first, second) = world.liveStore.setsOfSession("s1")
        first.loadOrigin shouldBe LoadOrigin.CORRECTED
        first.loadKg shouldBe 70.0
        withClue("su «Están bien» era de antes de la corrección: sigue arrastrada, con los 70, como en el directo") {
            second.id shouldBe "arrastrada"
            second.loadOrigin shouldBe LoadOrigin.CARRIED
            second.loadKg shouldBe 70.0
        }
        withClue("y no hay nada que preguntar") {
            world.liveStore.doubtsOfSession("s1").map { it.id } shouldContainExactly
                listOf("bien-1", "bien-2", "corrige-1")
        }
    }

    "nada con el modo de prueba: ni sesiones suyas, ni su PC, ni un análisis suyo" {
        withClue("una sesión del modo de prueba no espera ninguna pasada, y no se le pregunta al PC") {
            val world = uploadedWorld(analyzerId = "replay/16592c4a17e2")
            world.analyzed(rep(4 * SECOND), END)
            world.filePass() shouldBe FilePassOutcome.NotRun(FilePassSkip.NOTHING_TO_DO)
            world.link.analysisRequests.shouldBeEmpty()
        }
        withClue("con el PC de pega delante no se pregunta nada") {
            val world = uploadedWorld()
            world.link.helloAnswer = REPLAY_PC_HELLO
            world.analyzed(rep(4 * SECOND), END)
            world.filePass() shouldBe FilePassOutcome.NotRun(FilePassSkip.REPLAY)
            world.link.analysisRequests.shouldBeEmpty()
        }
        withClue("un análisis del modo de prueba no sustituye nada") {
            val world = uploadedWorld()
            world.link.analyses["s1"] = FilePassResult.Done(replayAnalyzer, listOf(rep(4 * SECOND), END))
            world.filePass() shouldBe FilePassOutcome.Ran(mapOf("s1" to SessionFilePass.REPLAY))
            world.liveStore.setsOfSession("s1").shouldBeEmpty()
            world.sessions.row("s1").analyzerId shouldBe "fuerza-0.1+antes"
            world.sessions.row("s1").registryState shouldBe StrengthRegistryState.PROVISIONAL
        }
    }
}) {
    private companion object {
        val CORRECTED = FieldOrigin.CORRECTED

        /** Lo que dura la grabación de las sesiones de estas pruebas: un minuto. */
        const val DURATION = 60 * SECOND

        /** El `progress` final de un análisis que llega hasta el final de la grabación. */
        val END = PcEvent.Progress(DURATION)

        val replayAnalyzer = PcEvent.Analyzer(id = "replay/16592c4a17e2", thresholdsHash = "replay")

        /**
         * Una tableta con la sesión `s1` cerrada, subida entera (`DONE`) y provisional: el directo tuvo un corte, y la
         * pasada del fichero es la que dará su registro. Con [analyzerId], la que dejó el directo.
         */
        fun uploadedWorld(analyzerId: String? = "fuerza-0.1+antes"): StrengthWorld = StrengthWorld().apply {
            sessions.put(uploaded(analyzerId))
        }

        fun uploaded(analyzerId: String?): StrengthSessionRecord = closedSession("s1").copy(
            recordedDurationMicros = DURATION,
            linkMode = StrengthLinkMode.LIVE,
            liveGapCount = 1,
            analyzerId = analyzerId,
            analyzerThresholdsHash = analyzerId?.let { "h-antes" },
            uploadState = StrengthUploadState.DONE,
        )

        /** Lo que contesta el PC: el análisis acabado de `s1`, con [events] en su orden. */
        fun StrengthWorld.analyzed(vararg events: PcEvent) {
            link.analyses["s1"] = FilePassResult.Done(ANALYZER, events.toList())
        }

        /** La serie que dejó el directo, `viva`, de sentadillas con 80 kg: empieza en [start], con [detected] reps. */
        fun liveSet(
            start: Long,
            detected: Int,
        ): StrengthSetRecord = strengthSet("s1", 0).copy(
            id = "viva",
            startMicros = start,
            endMicros = start + detected * 2_800_000L,
            detectedRepCount = detected,
            repCount = detected,
        )

        /** Una duda del detector sobre la serie `viva`, contestada en su descanso. */
        fun answered(
            id: String,
            kind: DoubtKind,
            detected: String,
            answer: String,
        ): StrengthDoubtRecord = pending(id, kind).copy(
            detected = detected,
            answer = answer,
            outcome = if (detected == answer) DoubtOutcome.CONFIRMED else DoubtOutcome.CORRECTED,
            askedAt = T0.plusSeconds(20),
            answeredAt = T0.plusSeconds(25),
        )

        /** Una duda del detector sobre la serie `viva`, pendiente, como la deja un proceso que murió preguntando. */
        fun pending(
            id: String,
            kind: DoubtKind,
        ): StrengthDoubtRecord = StrengthDoubtRecord(
            id = id,
            sessionId = "s1",
            setId = "viva",
            setStartMicros = 0,
            kind = kind,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.REST,
            confidence = 0.5,
            detected = null,
            answer = null,
            outcome = DoubtOutcome.PENDING,
            askedAt = null,
            answeredAt = null,
            reaskOf = null,
        )
    }
}
