package app.lectio.feature.drills.run

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import app.lectio.domain.DeviceContext
import app.lectio.domain.IdSource
import app.lectio.domain.RecordDrillRun
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.WordPoolSource
import app.lectio.engine.drills.StopReason
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.engine.drills.trial.TrialFlag
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.feature.drills.DrillFixtures
import app.lectio.feature.drills.FakeDrills
import app.lectio.feature.drills.FakeSessions
import app.lectio.feature.drills.FakeSettings
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeGreaterThanOrEqual
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout

/**
 * Una pasada entera con el motor de verdad y un reloj de fotogramas simulado (docs/04 §8.1, docs/07 §4–§5):
 * cada ensayo se presenta llamando a su [TrialRun] fotograma a fotograma, como hace el bucle de `:core:ui`,
 * y la respuesta llega con su marca de `nanoTime`. Se guarda una sola vez al final, con su paso si lo
 * tiene; lo que se abandona no deja nada.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DrillRunViewModelTest : StringSpec({
    beforeTest { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    afterTest { Dispatchers.resetMain() }

    val config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    fun step(
        type: DrillType,
        status: StepStatus = StepStatus.PENDING,
        plannedMillis: Long = 3 * 60_000L,
    ) = SessionStepRecord(
        sessionId = "s",
        stepIndex = 2,
        kind = if (type == DrillType.VISUAL_FIELD) BlockKind.VISUAL_FIELD else BlockKind.DRILL,
        mode = ReadingMode.PERIPHERAL_DRILL,
        status = status,
        plannedMillis = plannedMillis,
        drillType = type,
        config = config,
    )

    class Harness(
        val drills: FakeDrills,
        val sessions: FakeSessions,
        val settings: FakeSettings,
    ) {
        val vm = DrillRunViewModel(
            drills = drills,
            sessions = sessions,
            lifecycle = SessionLifecycle(sessions, DrillFixtures.CLOCK, IdSource { "cierre" }, DrillFixtures.VERSION),
            settings = settings,
            wordPools = WordPoolSource { DrillFixtures.WORDS },
            record = RecordDrillRun(drills, sessions, IdSource { "pasada" }, DrillFixtures.CLOCK),
            seeds = SeedSource { SEED },
            clock = DrillFixtures.CLOCK,
        )

        /** El reloj de pared de la pasada, en `nanoTime`: los fotogramas y las respuestas lo hacen avanzar. */
        var now = DrillFixtures.START

        val state: DrillRunUiState get() = vm.uiState.value

        fun begin(device: DeviceContext = DrillFixtures.DEVICE) {
            vm.onIntent(DrillRunIntent.Begin(device), now)
        }

        /** Presenta el ensayo en pantalla fotograma a fotograma, a [frameNanos], hasta el final de la máscara. */
        fun present(frameNanos: Long = DrillFixtures.FRAME_NANOS) {
            val s = state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
            while (s.run.onFrame(now) >= 0) now += frameNanos
            vm.onIntent(DrillRunIntent.TrialEnded(s.trial.index), now)
        }

        /** Responde al ensayo en pantalla [answerMillis] después del final de la máscara. */
        fun answer(
            answerMillis: Long = 600,
            choose: (DrillRunUiState.Responding) -> String = { it.trial.answer.expected },
        ) {
            val s = state.shouldBeInstanceOf<DrillRunUiState.Responding>()
            now += answerMillis * NANOS_PER_MILLI
            vm.onIntent(DrillRunIntent.Answer(choose(s)), now)
        }

        /** Ensayos hasta que la pasada termina, con [each] antes de cada respuesta. */
        fun runToEnd(
            maxTrials: Int = 400,
            frameNanos: Long = DrillFixtures.FRAME_NANOS,
            each: () -> Unit = {},
        ) {
            repeat(maxTrials) {
                when (state) {
                    is DrillRunUiState.Target -> vm.onIntent(DrillRunIntent.TargetSeen, now)
                    is DrillRunUiState.Presenting -> present(frameNanos)
                    is DrillRunUiState.Responding -> {
                        each()
                        answer()
                    }
                    else -> return
                }
            }
            error("la pasada no terminó en $maxTrials pasos")
        }
    }

    fun harness(
        steps: List<SessionStepRecord> = emptyList(),
        prefs: UserPreferences = UserPreferences(),
    ): Harness {
        val sessions = FakeSessions(steps)
        return Harness(FakeDrills(sessions), sessions, FakeSettings(prefs))
    }

    "una pasada libre se presenta, se responde y se guarda entera al final, sin sesión" {
        val h = harness()
        h.vm.start(DrillType.NUMBER_FLASH)
        val intro = h.state.shouldBeInstanceOf<DrillRunUiState.Intro>()
        intro.levelName shouldBe "1"
        intro.timeLimitMinutes.shouldBeNull()
        intro.canStart.shouldBeTrue()

        h.begin()
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().trialNumber shouldBe 1
        h.drills.all.shouldBeEmpty() // nada se guarda antes de terminar
        h.runToEnd()

        val summary = h.state.shouldBeInstanceOf<DrillRunUiState.Summary>()
        val saved = h.drills.all.single()
        saved.sessionId.shouldBeNull()
        saved.drillType shouldBe DrillType.NUMBER_FLASH
        saved.seed shouldBe SEED
        saved.wordPoolId shouldBe DrillFixtures.WORDS.id
        saved.frameNanos shouldBe 16_666_666L
        saved.flaggedCount shouldBe 0
        h.drills.trials shouldHaveSize saved.trialCount
        // el tiempo de respuesta se mide desde el final de la máscara: 600 ms en cada ensayo
        h.drills.trials.map { it.responseMillis }.distinct() shouldBe listOf(600L)
        summary.meanResponseMillis shouldBe 600
        // acertarlo todo lleva las cifras al tope: un límite, y el nivel sube
        summary.level shouldBe LevelNews.Up("2")
        summary.inSession.shouldBeFalse()
        summary.series shouldHaveSize 1

        h.vm.onIntent(DrillRunIntent.Done)
        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.Exit
    }

    "«Otra pasada» vuelve a la introducción en el nivel que toca" {
        val h = harness()
        h.vm.start(DrillType.NUMBER_FLASH)
        h.begin()
        h.runToEnd()
        h.vm.onIntent(DrillRunIntent.Again)
        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>().levelName shouldBe "2"
    }

    "en la palabra objetivo se enseña la objetivo antes de cada ensayo" {
        val h = harness()
        h.vm.start(DrillType.TARGET_DETECTION)
        h.begin()
        val target = h.state.shouldBeInstanceOf<DrillRunUiState.Target>()
        target.target shouldBe (target.trial.stimulus as WordRowStimulus).target
        h.vm.onIntent(DrillRunIntent.TargetSeen)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().trial shouldBe target.trial
    }

    "el campo visual pide la distancia, la guarda en Ajustes y dice cuántos grados caben" {
        val h = harness()
        h.vm.start(DrillType.VISUAL_FIELD)
        h.vm.onIntent(DrillRunIntent.Measured(PHONE_SURFACE))
        val asking = h.state.shouldBeInstanceOf<DrillRunUiState.Intro>()
        asking.asksDistance.shouldBeTrue()
        asking.canStart.shouldBeFalse()
        h.vm.onIntent(DrillRunIntent.SaveDistance(10)) // fuera de 20–80: no se guarda
        h.settings.current.eyeDistanceCm shouldBe 0

        h.vm.onIntent(DrillRunIntent.SaveDistance(35))
        h.settings.current.eyeDistanceCm shouldBe 35
        val ready = h.state.shouldBeInstanceOf<DrillRunUiState.Intro>()
        ready.asksDistance.shouldBeFalse()
        ready.eyeDistanceCm shouldBe 35
        ready.fieldMaxDeg.shouldNotBeNull() shouldBeGreaterThanOrEqual 3.0
        ready.canStart.shouldBeTrue()

        h.vm.onIntent(DrillRunIntent.EditDistance)
        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>().asksDistance.shouldBeTrue()
    }

    "en una sesión el campo visual guarda su paso hecho y avisa al anfitrión, que sigue" {
        val h = harness(listOf(step(DrillType.VISUAL_FIELD)), UserPreferences(eyeDistanceCm = 35))
        h.vm.start(DrillType.VISUAL_FIELD, sessionId = "s", stepIndex = 2)
        h.vm.onIntent(DrillRunIntent.Measured(PHONE_SURFACE))
        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>().let {
            it.timeLimitMinutes shouldBe 3
            it.inSession.shouldBeTrue()
        }
        h.begin()
        h.runToEnd()

        val summary = h.state.shouldBeInstanceOf<DrillRunUiState.Summary>()
        summary.inSession.shouldBeTrue()
        summary.leftCounted shouldBeGreaterThan 0
        val saved = h.drills.all.single()
        saved.sessionId shouldBe "s"
        saved.stepIndex shouldBe 2
        saved.eyeDistanceCm shouldBe 35.0
        h.sessions.steps.getValue("s" to 2).status shouldBe StepStatus.DONE
        h.drills.blocks.single().stepIndex shouldBe 2

        h.vm.onIntent(DrillRunIntent.Done)
        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.StepDone("s")
    }

    "en una sesión, pasados 3 minutos la pasada se cierra con lo hecho al responder" {
        val h = harness(listOf(step(DrillType.ODD_ONE_OUT)))
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)
        h.begin()
        h.present()
        h.answer() // el primero, dentro del tiempo
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        h.present()
        h.answer(answerMillis = 181_000) // el segundo, ya fuera: la pasada se cierra
        val summary = h.state.shouldBeInstanceOf<DrillRunUiState.Summary>()
        summary.stoppedByTime.shouldBeTrue()
        summary.counted shouldBe 2
        h.drills.all.single().stopReason shouldBe StopReason.STOPPED_EARLY.name
    }

    "el tope sale de los minutos del paso, y cuenta desde «Empezar», no desde la respuesta anterior" {
        // El tope del paso rotatorio de la corta son 2 min, no los 3 del campo visual de la completa: con
        // una constante fija, el ejercicio anunciaba y daba tres donde el plan había dicho dos (D2 del
        // emulador). Ensayos de unos 20 s: ninguno por sí solo llega al tope, y la suma lo cruza.
        val minutes = 2
        val h = harness(listOf(step(DrillType.ODD_ONE_OUT, plannedMillis = minutes * 60_000L)))
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)
        val limit = DrillRunViewModel.limitNanosOf(minutes)
        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>().timeLimitMinutes shouldBe minutes
        val begun = h.now
        h.begin()
        var answered = 0
        while (h.state !is DrillRunUiState.Summary) {
            check(answered < MAX_CAPPED_TRIALS) { "la pasada no se cerró por tiempo en $answered ensayos" }
            // mientras la suma no llega al tope, la pasada sigue
            (h.now - begun) shouldBeLessThan limit
            h.present()
            h.answer(answerMillis = 20_000)
            answered++
        }
        (h.now - begun) shouldBeGreaterThanOrEqual limit
        answered shouldBeGreaterThan 1
        val summary = h.state.shouldBeInstanceOf<DrillRunUiState.Summary>()
        summary.stoppedByTime.shouldBeTrue()
        summary.counted shouldBe answered
        h.drills.all.single().stopReason shouldBe StopReason.STOPPED_EARLY.name
    }

    "el rato detenido no cuenta ni en el tope de 3 minutos ni en el tiempo activo del paso" {
        // dos minutos con el diálogo abierto sobre la pregunta: son de reloj, no de ejercicio
        val h = harness(listOf(step(DrillType.ODD_ONE_OUT)))
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)
        val begun = h.now
        h.begin()
        h.present()
        h.now += 1_000 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.RequestExit, h.now)
        h.now += 200_000 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.CancelExit, h.now)
        h.answer(answerMillis = 500)

        withClue("con el rato parado dentro, el reloj ya habría pasado los 3 minutos y la pasada estaría cerrada") {
            val limit = DrillRunViewModel.limitNanosOf(DrillRunViewModel.DEFAULT_LIMIT_MINUTES)
            (h.now - begun) shouldBeGreaterThanOrEqual limit
            h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        }
        h.runToEnd()
        val summary = h.state.shouldBeInstanceOf<DrillRunUiState.Summary>()
        summary.stoppedByTime.shouldBeFalse()
        withClue("y el paso no apunta como ejercicio los dos minutos del diálogo") {
            val active = h.sessions.steps.getValue("s" to 2).activeMillis
            active shouldBeLessThan 120_000L
        }
    }

    "el tiempo con el diálogo de salir abierto no cuenta en el tiempo de respuesta" {
        val h = harness()
        h.vm.start(DrillType.COUNTING)
        h.begin()
        h.present()
        h.now += 400 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.RequestExit, h.now)
        // el diálogo es otra ventana: la del ejercicio pierde el foco mientras está abierto
        h.vm.onIntent(DrillRunIntent.FocusChanged(false), h.now + NANOS_PER_MILLI)
        h.now += 8_000 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.CancelExit, h.now)
        h.vm.onIntent(DrillRunIntent.FocusChanged(true), h.now + NANOS_PER_MILLI)
        h.state.shouldBeInstanceOf<DrillRunUiState.Responding>().confirmingExit.shouldBeFalse()
        h.answer(answerMillis = 200)
        h.runToEnd()
        val first = h.drills.trials.first()
        first.flagged.shouldBeFalse()
        // 400 ms antes del diálogo y 200 después: los 8 s con el diálogo abierto no son de quien responde
        first.responseMillis shouldBe 600L
        h.state.shouldBeInstanceOf<DrillRunUiState.Summary>().meanResponseMillis shouldBe 600
    }

    "perder el foco con el ensayo en pantalla (la cortina de notificaciones) lo detiene, y al volver se repite" {
        val h = harness()
        h.vm.start(DrillType.WORD_GROUP_FLASH)
        h.begin()
        val first = h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        first.run.onFrame(h.now) // un fotograma de la fijación
        h.vm.onIntent(DrillRunIntent.FocusChanged(false), h.now)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().let {
            it.held.shouldBeTrue()
            it.trial shouldBe first.trial
        }
        h.vm.onIntent(DrillRunIntent.FocusChanged(true), h.now)
        val second = h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        second.held.shouldBeFalse()
        second.trial.index shouldBe 1
        second.trial.parameterValue shouldBe first.trial.parameterValue
        h.runToEnd()
        h.drills.trials.first().let {
            it.flagged.shouldBeTrue()
            it.flagReason.shouldNotBeNull() shouldContain TrialFlag.PAUSED.name
        }
        h.drills.trials.drop(1).none { it.flagged }.shouldBeTrue()
    }

    "sin foco en la pregunta, ese rato tampoco cuenta como respuesta" {
        val h = harness()
        h.vm.start(DrillType.LETTER_FLASH)
        h.begin()
        h.present()
        h.now += 300 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.FocusChanged(false), h.now)
        h.now += 5_000 * NANOS_PER_MILLI
        h.vm.onIntent(DrillRunIntent.FocusChanged(true), h.now)
        h.answer(answerMillis = 300)
        h.runToEnd()
        h.drills.trials.first().responseMillis shouldBe 600L
    }

    "con el diálogo de salir abierto, recuperar el foco no repite el ensayo: lo decide el diálogo" {
        val h = harness()
        h.vm.start(DrillType.ODD_ONE_OUT)
        h.begin()
        val first = h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        first.run.onFrame(h.now)
        h.vm.onIntent(DrillRunIntent.RequestExit, h.now)
        h.vm.onIntent(DrillRunIntent.FocusChanged(false), h.now)
        h.vm.onIntent(DrillRunIntent.FocusChanged(true), h.now)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().let {
            it.trial shouldBe first.trial
            it.confirmingExit.shouldBeTrue()
        }
        h.vm.onIntent(DrillRunIntent.CancelExit, h.now)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().trial.index shouldBe 1
    }

    "a 120 Hz los fotogramas son de 8,3 ms: la pasada se mide y se guarda con el periodo de la pantalla" {
        val h = harness()
        h.vm.start(DrillType.ODD_ONE_OUT)
        h.begin(DrillFixtures.DEVICE.copy(displayRefreshHz = 120f))
        h.runToEnd(frameNanos = FRAME_NANOS_120_HZ)
        val saved = h.drills.all.single()
        saved.displayRefreshHz shouldBe 120f
        saved.frameNanos shouldBe FRAME_NANOS_120_HZ
        // 500 ms de fijación son 60 fotogramas de 8,3 ms, no 30 de 16,7
        saved.fixationFrames shouldBe 60
        saved.timingValid.shouldBeTrue()
        saved.flaggedCount shouldBe 0
    }

    "en la práctica libre no hay tope de tiempo: la pasada sigue" {
        val h = harness()
        h.vm.start(DrillType.ODD_ONE_OUT)
        h.begin()
        h.present()
        h.answer(answerMillis = 600_000)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
    }

    "pasar a segundo plano abandona la pasada, no guarda nada y lo dice" {
        val h = harness()
        h.vm.start(DrillType.LETTER_FLASH)
        h.begin()
        h.present()
        h.answer()
        h.vm.onIntent(DrillRunIntent.WentToBackground)
        h.state shouldBe DrillRunUiState.Abandoned(inSession = false)
        h.drills.all.shouldBeEmpty()
        // empezar de nuevo es otra pasada entera
        h.vm.onIntent(DrillRunIntent.Again)
        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>()
    }

    "pedir salir detiene el ensayo; si se sigue, ese ensayo queda marcado por la pausa y se repite" {
        val h = harness()
        h.vm.start(DrillType.WORD_GROUP_FLASH)
        h.begin()
        val first = h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        first.run.onFrame(h.now) // un fotograma de la fijación
        h.vm.onIntent(DrillRunIntent.RequestExit)
        h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>().confirmingExit.shouldBeTrue()
        h.vm.onIntent(DrillRunIntent.CancelExit)
        val second = h.state.shouldBeInstanceOf<DrillRunUiState.Presenting>()
        second.trial.index shouldBe 1
        second.trial.parameterValue shouldBe first.trial.parameterValue
        h.runToEnd()
        val saved = h.drills.all.single()
        saved.flaggedCount shouldBe 1
        h.drills.trials.first().flagReason.shouldNotBeNull()
        // y el resumen no se lo achaca a la pantalla
        h.state.shouldBeInstanceOf<DrillRunUiState.Summary>().let {
            it.flaggedByPause shouldBe 1
            it.flaggedByTiming shouldBe 0
        }
    }

    "confirmar la salida no guarda nada y sale" {
        val h = harness()
        h.vm.start(DrillType.COUNTING)
        h.begin()
        h.present()
        h.vm.onIntent(DrillRunIntent.RequestExit)
        h.state.shouldBeInstanceOf<DrillRunUiState.Responding>().confirmingExit.shouldBeTrue()
        // mientras se pregunta, responder no cuenta
        h.vm.onIntent(DrillRunIntent.Answer("x"), h.now)
        h.state.shouldBeInstanceOf<DrillRunUiState.Responding>()
        h.vm.onIntent(DrillRunIntent.ConfirmExit)
        h.vm.onIntent(DrillRunIntent.ConfirmExit)
        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.Exit
        h.drills.all.shouldBeEmpty()
    }

    "lo tecleado se escribe, se borra y se responde entero" {
        val h = harness()
        h.vm.start(DrillType.NUMBER_FLASH)
        h.begin()
        h.present()
        h.vm.onIntent(DrillRunIntent.Type('4'))
        h.vm.onIntent(DrillRunIntent.Type('7'))
        h.vm.onIntent(DrillRunIntent.DeleteTyped)
        h.state.shouldBeInstanceOf<DrillRunUiState.Responding>().typed shouldBe "4"
        h.vm.onIntent(DrillRunIntent.Toggle("casa"))
        h.state.shouldBeInstanceOf<DrillRunUiState.Responding>().selected shouldBe setOf("casa")
    }

    "un paso que ya no está pendiente no se repite: se avisa de que está hecho" {
        val h = harness(listOf(step(DrillType.ODD_ONE_OUT, StepStatus.DONE)))
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)
        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.StepDone("s")
        h.state shouldBe DrillRunUiState.Loading
    }

    "un ejercicio de una sesión caducada no se hace: la cierra incompleta y sale como un paso hecho, sin guardar" {
        // docs/10 §103 b+d: pasados 30 minutos sin actividad la sesión no se retoma por ningún camino, y una
        // pantalla restaurada tras matar el proceso no pasa por el inicio, que es donde se miraba
        val lastActivity = DrillFixtures.CLOCK.instant().minus(Duration.ofMinutes(31))
        val sessions = FakeSessions(
            steps = listOf(step(DrillType.ODD_ONE_OUT)),
            sessions = listOf(DrillFixtures.session("s", startedAt = lastActivity)),
        )
        val h = Harness(FakeDrills(sessions), sessions, FakeSettings())
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)

        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.StepDone("s")
        withClue("no enseña la introducción: no hay pasada que empezar") { h.state shouldBe DrillRunUiState.Loading }
        h.drills.all.shouldBeEmpty()
        h.drills.trials.shouldBeEmpty()
        sessions.closes shouldBe 1
        sessions.sessions.getValue("s").let {
            it.isOpen.shouldBeFalse()
            withClue("con un paso pendiente, caducar es quedar incompleta") { it.completed.shouldBeFalse() }
        }
        sessions.steps.getValue("s" to 2).status shouldBe StepStatus.PENDING
    }

    "con actividad de hace menos de 30 minutos (el final de otro paso), el ejercicio de la sesión se abre" {
        // la ventana cuenta desde la última actividad guardada, no desde el comienzo de la sesión
        val now = DrillFixtures.CLOCK.instant()
        val earlier = step(DrillType.VISUAL_FIELD).copy(
            stepIndex = 1,
            status = StepStatus.DONE,
            completed = true,
            completedAt = now.minus(Duration.ofMinutes(29)),
        )
        val sessions = FakeSessions(
            steps = listOf(earlier, step(DrillType.ODD_ONE_OUT)),
            sessions = listOf(DrillFixtures.session("s", startedAt = now.minus(Duration.ofMinutes(45)))),
        )
        val h = Harness(FakeDrills(sessions), sessions, FakeSettings())
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)

        h.state.shouldBeInstanceOf<DrillRunUiState.Intro>().inSession.shouldBeTrue()
        sessions.sessions.getValue("s").isOpen.shouldBeTrue()
        sessions.closes shouldBe 0
    }

    "un paso de una sesión que ya se cerró no se hace: sale como un paso hecho, sin guardar ni volver a cerrar" {
        val now = DrillFixtures.CLOCK.instant()
        val sessions = FakeSessions(
            steps = listOf(step(DrillType.ODD_ONE_OUT)),
            sessions = listOf(DrillFixtures.session("s", startedAt = now.minusSeconds(600), endedAt = now)),
        )
        val h = Harness(FakeDrills(sessions), sessions, FakeSettings())
        h.vm.start(DrillType.ODD_ONE_OUT, sessionId = "s", stepIndex = 2)

        withTimeout(1_000) { h.vm.events.first() } shouldBe DrillRunEvent.StepDone("s")
        h.state shouldBe DrillRunUiState.Loading
        h.drills.all.shouldBeEmpty()
        sessions.closes shouldBe 0
    }

    "si no se pueden leer las palabras, se dice" {
        val sessions = FakeSessions()
        val drills = FakeDrills(sessions)
        val vm = DrillRunViewModel(
            drills = drills,
            sessions = sessions,
            lifecycle = SessionLifecycle(sessions, DrillFixtures.CLOCK, IdSource { "cierre" }, DrillFixtures.VERSION),
            settings = FakeSettings(),
            wordPools = WordPoolSource { error("sin lista") },
            record = RecordDrillRun(drills, sessions, IdSource { "x" }, DrillFixtures.CLOCK),
            seeds = SeedSource { SEED },
            clock = DrillFixtures.CLOCK,
        )
        vm.start(DrillType.ODD_ONE_OUT)
        vm.uiState.value shouldBe DrillRunUiState.Failed(FailureReason.LOAD)
    }
}) {
    private companion object {
        const val SEED = 20_260_923L
        const val NANOS_PER_MILLI = 1_000_000L
        const val FRAME_NANOS_120_HZ = 8_333_333L

        /** Más ensayos de 20 s de los que caben en 3 minutos. */
        const val MAX_CAPPED_TRIALS = 30

        /** La pantalla del móvil de los tests del motor: 1080 px a 420 ppp. */
        val PHONE_SURFACE = SurfaceMetrics(
            widthPx = DrillFixtures.PHONE.widthPx,
            pxPerMm = DrillFixtures.PHONE.pxPerMm,
            marginPx = DrillFixtures.PHONE.marginPx,
            charWidthPx = DrillFixtures.PHONE.charWidthPx,
        )
    }
}
