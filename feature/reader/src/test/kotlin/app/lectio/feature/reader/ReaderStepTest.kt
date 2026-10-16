package app.lectio.feature.reader

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.asPaged
import app.lectio.core.model.coherent
import app.lectio.domain.PlannedStep
import app.lectio.domain.PlannedText
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.TextBodyMissingException
import app.lectio.domain.TrainingPlan
import app.lectio.domain.applyTo
import app.lectio.domain.conventionalPage
import app.lectio.domain.groupsWords
import app.lectio.domain.readerMode
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.scheduling.frameNanosOf
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.matchers.types.shouldNotBeSameInstanceAs
import java.time.Duration

/**
 * El lector leyendo un **paso** de una sesión con plan (`StepSession`, docs/07 §7.1 y docs/02 §4),
 * con el arnés de [ReaderRig]: la sesión la empieza `StartTrainingSession` como en «Entrenar», y el lector
 * se engancha a ella por `(sessionId, stepIndex)`. Cada caso nombra la decisión que fija.
 */
class ReaderStepTest : StringSpec({
    "un paso de principio a fin: lo congelado del paso, sus fragmentos, el paso cerrado y la sesión abierta" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_FIRST)

            val step = rig.step(plan.id, PAIR_FIRST)
            val m = vm.material.value.shouldNotBeNull()
            withClue("el trozo y la configuración del paso, no los ajustes de hoy") {
                m.segment?.id shouldBe step.segmentId
                m.snapshot shouldBe step.config
            }
            withClue("ninguna sesión nueva: el lector se engancha a la del plan") {
                rig.sessions.all.map { it.id } shouldContainExactly listOf(plan.id)
            }
            val reading = vm.reading()
            reading.wpm shouldBe PAIR_WPM
            reading.planned shouldBe true
            reading.phase shouldBe Phase.COUNTDOWN
            vm.guided.value shouldBe false

            rig.go(vm)
            rig.toEnd(vm)

            val words = m.tokens.count { it.isWord }
            val fragment = rig.sessions.blocks.single()
            fragment.stepIndex shouldBe PAIR_FIRST
            (fragment.kind to fragment.mode) shouldBe (BlockKind.RSVP to ReadingMode.RSVP)
            val done = rig.step(plan.id, PAIR_FIRST)
            done.status shouldBe StepStatus.DONE
            done.completed shouldBe true
            done.excludedFromAnalysis shouldBe false
            done.wordsPresented shouldBe words
            done.nominalWpm shouldBe PAIR_WPM
            done.startedAt.shouldNotBeNull()
            val session = rig.sessions.get(plan.id).shouldNotBeNull()
            session.isOpen shouldBe true
            session.wordsPresented shouldBe words
            withClue("ni resumen ni cuestionario ni trozo siguiente: «paso hecho», y nada sumado al perfil") {
                vm.uiState.value shouldBe ReaderUiState.StepDone
                rig.events shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
                rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalSessions shouldBe 0
            }
            withClue("lo del resumen no hace nada en un paso") {
                rig.send(vm, ReaderIntent.Measure, ReaderIntent.NextChunk, ReaderIntent.ReadAgain)
                rig.events shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
                vm.uiState.value shouldBe ReaderUiState.StepDone
            }
        }
    }

    "el punto de guardado de un paso guarda el fragmento con su stepIndex y suma al paso y a la sesión (G17)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val before = vm.reading()
            val item = before.runner.currentItem

            rig.send(vm, ReaderIntent.WentToBackground)

            val fragment = rig.sessions.blocks.single()
            fragment.stepIndex shouldBe GROUPS
            before.runner.closed shouldBe true
            val step = rig.step(plan.id, GROUPS)
            step.status shouldBe StepStatus.PENDING
            step.startedAt.shouldNotBeNull()
            step.wordsPresented shouldBe fragment.wordsPresented
            val session = rig.sessions.get(plan.id).shouldNotBeNull()
            session.isOpen shouldBe true
            session.wordsPresented shouldBe fragment.wordsPresented
            withClue("otro fragmento sigue en el mismo ítem y a la misma velocidad") {
                val after = vm.reading()
                after.runner shouldNotBeSameInstanceAs before.runner
                after.runner.firstItem shouldBe item
                after.wpm shouldBe before.wpm
                after.phase shouldBe Phase.PAUSED
            }
            rig.send(vm, ReaderIntent.CameToForeground)
            rig.go(vm)
            rig.toEnd(vm)
            rig.sessions.blocks.map { it.stepIndex } shouldContainExactly listOf(GROUPS, GROUPS)
            rig.sessions.blocks.map { it.orderIndex } shouldContainExactly listOf(0, 1)
            rig.step(plan.id, GROUPS).completed shouldBe true
        }
    }

    "retomar un paso tras matar el proceso sigue en su palabra con los fragmentos de ese paso y ningún otro" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            // el primero del par, interrumpido pronto; los grupos, más tarde y un paso más deprisa
            val first = rig.interruptedStep(plan.id, PAIR_FIRST, frames = FRAMES)
            val groups = rig.interruptedStep(plan.id, GROUPS, frames = 3 * FRAMES, faster = true)
            groups.endWordIndex shouldBeGreaterThan first.endWordIndex

            withClue("los grupos siguen tras su último fragmento, a la velocidad de su último tramo") {
                val vm = rig.viewModel()
                rig.openStep(vm, plan.id, GROUPS)
                vm.reading().resumed shouldBe true
                vm.reading().runner.currentWord shouldBe groups.endWordIndex + 1
                vm.reading().wpm shouldBe GROUPS_WPM + STEP
                rig.go(vm)
                rig.toEnd(vm)
                val done = rig.step(plan.id, GROUPS)
                done.completed shouldBe true
                done.wordsPresented shouldBe vm.material.value.shouldNotBeNull().tokens.count { it.isWord }
            }
            withClue("el par sigue tras el suyo, no tras el de los grupos, y al WPM del plan") {
                val vm = rig.viewModel()
                rig.openStep(vm, plan.id, PAIR_FIRST)
                vm.reading().runner.currentWord shouldBe first.endWordIndex + 1
                vm.reading().wpm shouldBe PAIR_WPM
            }
        }
    }

    "en los dos pasos del par la velocidad no se cambia; en los demás, sí" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_SECOND)
            vm.reading().speedLocked shouldBe true
            vm.reading().refuses(ReaderIntent.SpeedUp) shouldBe true
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.SpeedUp, ReaderIntent.SpeedUp, ReaderIntent.SpeedDown)
            vm.reading().wpm shouldBe PAIR_WPM
            vm.reading().runner.wpm shouldBe PAIR_WPM
            rig.send(vm, ReaderIntent.WentToBackground)
            withClue("ni un tramo ni un evento de velocidad: el par es la condición de docs/07 §7.1") {
                rig.sessions.segments.map { it.nominalWpm } shouldContainExactly listOf(PAIR_WPM)
                rig.sessions.events.map { it.type } shouldNotContain InteractionType.SPEED_UP
            }

            val other = rig.viewModel()
            rig.openStep(other, plan.id, GROUPS)
            other.reading().speedLocked shouldBe false
            rig.go(other)
            rig.send(other, ReaderIntent.SpeedUp)
            other.reading().wpm shouldBe GROUPS_WPM + STEP
        }
    }

    "en un bloque de un experimento el WPM no se ve y no se cambia; fuera de uno, igual que siempre" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            withClue("fuera de un experimento no cambia nada (docs/10 §179a)") {
                val before = rig.viewModel()
                rig.openStep(before, plan.id, GROUPS)
                before.reading().experiment shouldBe false
                before.reading().wpmVisible shouldBe true
                before.reading().refuses(ReaderIntent.SpeedUp) shouldBe false
            }

            // la sesión de un experimento es una sesión con plan como las demás: lo único que la
            // distingue es su origen (docs/08 §3.1), y de ahí sale el corte
            rig.markAsExperiment(plan.id)
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            vm.reading().experiment shouldBe true
            vm.reading().wpmVisible shouldBe false
            vm.reading().refuses(ReaderIntent.SpeedUp) shouldBe true
            vm.reading().refuses(ReaderIntent.SpeedDown) shouldBe true

            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.SpeedUp, ReaderIntent.SpeedUp, ReaderIntent.SpeedDown)
            withClue("la velocidad la fijó el preregistro: ni el estado ni la línea temporal se mueven") {
                vm.reading().wpm shouldBe GROUPS_WPM
                vm.reading().runner.wpm shouldBe GROUPS_WPM
            }
            rig.send(vm, ReaderIntent.WentToBackground)
            withClue("ni un tramo a otra velocidad ni un evento de velocidad en lo guardado") {
                rig.sessions.segments.map { it.nominalWpm } shouldContainExactly listOf(GROUPS_WPM)
                rig.sessions.events.map { it.type } shouldNotContain InteractionType.SPEED_UP
                rig.sessions.events.map { it.type } shouldNotContain InteractionType.SPEED_DOWN
            }
        }
    }

    "en un paso nada congelado cambia: ni el panel, ni los atajos, ni volver de Ajustes reabren nada" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            val material = vm.material.value.shouldNotBeNull()
            val config = rig.step(plan.id, GROUPS).config
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // Ajustes, abierto desde el panel, pasa por ON_PAUSE
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.settings.update {
                it.copy(readerTheme = ReaderTheme.LIGHT, orpEnabled = true, fontSizeSp = 40f, minWpm = RAISED_MIN)
            }
            val settings = rig.settings.current
            rig.send(vm, ReaderIntent.CameToForeground)
            withClue("volver de Ajustes: la misma sesión, el mismo material y la misma velocidad") {
                rig.sessions.all.map { it.id } shouldContainExactly listOf(plan.id)
                rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
                vm.material.value shouldBeSameInstanceAs material
                vm.reading().snapshot shouldBe config
                vm.reading().wpm shouldBe GROUPS_WPM
                vm.reading().phase shouldBe Phase.COUNTDOWN
            }

            rig.send(
                vm,
                ReaderIntent.OpenPanel,
                ReaderIntent.ToggleOrp,
                ReaderIntent.SetFontSize(config.fontSizeSp + 4f),
                ReaderIntent.SetWordsPerFixation(3),
                ReaderIntent.SetTheme(ReaderTheme.SEPIA),
                ReaderIntent.CycleGuideLevel,
            )
            withClue("el panel y los atajos: nada se atiende, nada se guarda en Ajustes") {
                vm.reading().phase shouldBe Phase.PANEL
                vm.reading().snapshot shouldBe config
                rig.settings.current shouldBe settings
                rig.sessions.all shouldHaveSize 1
                rig.events.shouldBeEmpty()
            }
            rig.send(vm, ReaderIntent.ClosePanel)
            rig.readsOnStep(vm)
        }
    }

    "salir de un paso cierra la sesión entera; lo leído del paso se guarda y el paso queda incompleto" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_FIRST)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            rig.send(vm, ReaderIntent.RequestExit)
            vm.reading().confirmExit shouldBe true
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            rig.send(vm, ReaderIntent.ConfirmExit)

            rig.sessions.blocks.single().stepIndex shouldBe PAIR_FIRST
            val step = rig.step(plan.id, PAIR_FIRST)
            (step.status to step.completed) shouldBe (StepStatus.DONE to false)
            step.excludedFromAnalysis shouldBe true
            val closed = rig.sessions.get(plan.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            closed.completed shouldBe false
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
            rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalSessions shouldBe 1
        }
    }

    "salir de un paso sin haber leído nada cierra la sesión y deja el paso como estaba" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_FIRST)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)

            rig.sessions.blocks.shouldBeEmpty()
            rig.step(plan.id, PAIR_FIRST).status shouldBe StepStatus.PENDING
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe false
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "los avisos salen en la primera lectura de la sesión y no en cada paso, y el ahorro de batería marca la sesión" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.device = rig.device.copy(powerSaveActive = true)
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_FIRST)
            vm.uiState.value shouldBe ReaderUiState.Warnings(powerSaveActive = true, animationsDisabled = false)
            rig.sessions.get(plan.id).shouldNotBeNull().powerSaveActive shouldBe true
            rig.send(vm, ReaderIntent.DismissWarnings)
            rig.go(vm)
            rig.toEnd(vm)

            val next = rig.viewModel()
            rig.openStep(next, plan.id, PAIR_SECOND)
            next.uiState.value.shouldBeInstanceOf<ReaderUiState.Reading>()
            withClue("con la sesión marcada, el paso que se cierra queda fuera del análisis") {
                rig.step(plan.id, PAIR_FIRST).excludedFromAnalysis shouldBe true
            }
        }
    }

    "los grupos del nivel 1 son de una palabra: el lector los presenta y los guarda palabra a palabra" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val step = rig.step(plan.id, GROUPS)
            (step.kind to step.mode) shouldBe (BlockKind.CHUNKED to ReadingMode.RSVP)
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            vm.guided.value shouldBe false
            vm.reading().snapshot.groupsWords shouldBe false
            rig.go(vm)
            rig.toEnd(vm)
            val fragment = rig.sessions.blocks.single()
            (fragment.kind to fragment.mode) shouldBe (BlockKind.CHUNKED to ReadingMode.RSVP)
        }
    }

    "un paso que no es de este lector lo dice; uno ya hecho sigue con la sesión, sin error ni escrituras" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.viewModel().let { vm ->
                vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = WARMUP)
                rig.settle()
                vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.STEP_UNAVAILABLE)
            }
            rig.viewModel().let { vm ->
                vm.start(textId = null, segmentId = null, sessionId = null, stepIndex = PAIR_FIRST)
                rig.settle()
                vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.STEP_UNAVAILABLE)
            }
            rig.viewModel().let { vm ->
                rig.openStep(vm, plan.id, PAIR_FIRST)
                rig.go(vm)
                rig.toEnd(vm)
            }
            // el proceso murió entre cerrar el paso y volver al anfitrión: la navegación lo vuelve a pedir
            withClue("un paso hecho no es un error: «paso hecho» y el anfitrión pregunta qué toca (docs/02 §4)") {
                val step = rig.step(plan.id, PAIR_FIRST)
                val session = rig.sessions.get(plan.id)
                val fragments = rig.sessions.blocks.size
                val before = rig.events.size
                val vm = rig.viewModel()
                vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = PAIR_FIRST)
                rig.settle()
                vm.uiState.value shouldBe ReaderUiState.StepDone
                vm.material.value.shouldBeNull()
                rig.events.drop(before) shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
                rig.step(plan.id, PAIR_FIRST) shouldBe step
                rig.sessions.get(plan.id) shouldBe session
                rig.sessions.blocks shouldHaveSize fragments
            }
        }
    }

    "un paso de una sesión ya cerrada sigue con la sesión: «paso hecho», y nada se escribe (docs/02 §4)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.viewModel().let { vm ->
                rig.openStep(vm, plan.id, PAIR_FIRST)
                rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            }
            val closed = rig.sessions.get(plan.id).shouldNotBeNull()
            closed.isOpen shouldBe false
            val step = rig.step(plan.id, GROUPS)
            val before = rig.events.size

            val vm = rig.viewModel()
            vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = GROUPS)
            rig.settle()

            vm.uiState.value shouldBe ReaderUiState.StepDone
            vm.material.value.shouldBeNull()
            rig.events.drop(before) shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
            rig.step(plan.id, GROUPS) shouldBe step
            rig.sessions.get(plan.id) shouldBe closed
            rig.sessions.blocks.shouldBeEmpty()
        }
    }

    "un paso cuyo texto no tiene cuerpo dice BODY_MISSING, no STEP_UNAVAILABLE, y la sesión sigue abierta" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val step = rig.step(plan.id, GROUPS)
            // restaurado desde la nube sin reimportar: la fila del texto está y su cuerpo no (docs/03 §5.1)
            rig.texts.missingBodies += step.textId.shouldNotBeNull()

            val vm = rig.viewModel()
            vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = GROUPS)
            rig.settle()

            withClue("decir que la sesión se cerró o que el paso está hecho sería falso (docs/00 P1)") {
                vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.BODY_MISSING)
            }
            vm.material.value.shouldBeNull()
            rig.step(plan.id, GROUPS) shouldBe step
            rig.sessions.blocks.shouldBeEmpty()
            rig.events.shouldBeEmpty()
            withClue("volver no cierra nada: la sesión espera a que el texto se reimporte") {
                rig.send(vm, ReaderIntent.Leave)
                rig.events shouldContainExactly listOf(ReaderEvent.Exit)
                rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            }
        }
    }

    "un texto sin cuerpo se reconoce también como causa de otro fallo; un fallo cualquiera, no (docs/03 §5.1)" {
        var told = 0
        // quien lee el cuerpo puede envolver la excepción: la pantalla tiene que decir lo mismo
        val wrapped = IllegalStateException("envuelto", TextBodyMissingException("t1"))
        tolerantly<String>(onBodyMissing = { told++ }) { throw wrapped }.shouldBeNull()
        told shouldBe 1
        wrapped.isBodyMissing() shouldBe true

        val other = IllegalStateException("otro fallo", IllegalArgumentException("sin cuerpo no"))
        tolerantly<String>(onBodyMissing = { told++ }) { throw other }.shouldBeNull()
        told shouldBe 1
        other.isBodyMissing() shouldBe false
    }

    "un fragmento de un paso que no se puede guardar deja SAVE_FAILED, sin llevarse el proceso (docs/07 §8)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.sessions.failing += MemorySessions.Write.SAVE_BLOCK

            rig.send(vm, ReaderIntent.WentToBackground)

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.SAVE_FAILED)
            rig.warnings.single().second.shouldBeInstanceOf<WriteFailure>()
            rig.sessions.blocks.shouldBeEmpty()
            rig.step(plan.id, GROUPS).status shouldBe StepStatus.PENDING
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            rig.events.shouldBeEmpty()
        }
    }

    "el ahorro de batería que se enciende a mitad de la sesión avisa en el paso que ya lo lleva (docs/10 §106d)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val first = rig.viewModel()
            rig.openStep(first, plan.id, PAIR_FIRST)
            first.uiState.value.shouldBeInstanceOf<ReaderUiState.Reading>()
            rig.go(first)
            rig.toEnd(first)
            rig.sessions.get(plan.id).shouldNotBeNull().powerSaveActive shouldBe false

            // lo enciende quien lee, o el sistema con poca batería, antes del paso siguiente
            rig.device = rig.device.copy(powerSaveActive = true)
            val next = rig.viewModel()
            rig.openStep(next, plan.id, PAIR_SECOND)
            withClue("no es la primera lectura, pero desde ahora los pasos quedan fuera del análisis: se avisa") {
                next.uiState.value shouldBe ReaderUiState.Warnings(powerSaveActive = true, animationsDisabled = false)
                rig.sessions.get(plan.id).shouldNotBeNull().powerSaveActive shouldBe true
            }
            rig.send(next, ReaderIntent.DismissWarnings)
            rig.readsOnStep(next)
        }
    }

    "un paso retomado no repite los avisos previos: salieron en su primera lectura" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.device = rig.device.copy(powerSaveActive = true)
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, PAIR_FIRST)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Warnings>()
            rig.send(vm, ReaderIntent.DismissWarnings)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            // el sistema mata la app en segundo plano: el fragmento queda guardado
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.sessions.blocks.single().stepIndex shouldBe PAIR_FIRST

            val again = rig.viewModel()
            rig.openStep(again, plan.id, PAIR_FIRST)
            again.reading().resumed shouldBe true
        }
    }

    "la primera lectura de la sesión le pone el refresco de la pantalla que presenta; las siguientes no lo tocan" {
        readerTest(CHUNKS) { rig ->
            // «Entrenar» empieza la sesión sin haber pedido el modo de más refresco
            val plan = rig.trainingSession()
            rig.sessions.get(plan.id).shouldNotBeNull().displayRefreshHz shouldBe 60f

            rig.device = rig.device.copy(displayRefreshHz = 120f)
            val first = rig.viewModel()
            rig.openStep(first, plan.id, PAIR_FIRST)
            first.reading().runner.frameNanos shouldBe frameNanosOf(120f)
            rig.sessions.get(plan.id).shouldNotBeNull().displayRefreshHz shouldBe 120f
            rig.go(first)
            rig.toEnd(first)

            rig.device = rig.device.copy(displayRefreshHz = 90f)
            val next = rig.viewModel()
            rig.openStep(next, plan.id, GROUPS)
            withClue("la fila describe las lecturas de la sesión desde la primera") {
                rig.sessions.get(plan.id).shouldNotBeNull().displayRefreshHz shouldBe 120f
            }
        }
    }

    "un salto hacia delante deja palabras del paso sin ver: se cierra incompleto y fuera del análisis (G18)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            rig.go(vm)
            rig.frames(vm, 2)
            rig.send(vm, ReaderIntent.ForwardSentence)
            rig.toEnd(vm)

            val step = rig.step(plan.id, GROUPS)
            (step.status to step.completed) shouldBe (StepStatus.DONE to false)
            step.excludedFromAnalysis shouldBe true
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            rig.events shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
        }
    }

    "un paso del modo 1 no se lee en el lector RSVP: va por su pantalla, y el lector dice que el paso no está" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val vm = rig.viewModel()
            vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = CONVENTIONAL)
            rig.settle()

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.STEP_UNAVAILABLE)
            vm.material.value.shouldBeNull()
            rig.sessions.blocks.shouldBeEmpty()
            rig.step(plan.id, CONVENTIONAL).status shouldBe StepStatus.PENDING
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
        }
    }

    "un paso de una sesión sin actividad desde hace más de 30 minutos: se cierra y «paso hecho» (docs/10 §103)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            val step = rig.step(plan.id, GROUPS)
            // el anfitrión restaurado encima del inicio vuelve a pedir el paso, sin pasar por `resumable`
            rig.clock.advance(Duration.ofMinutes(31))

            val vm = rig.viewModel()
            vm.start(textId = null, segmentId = null, sessionId = plan.id, stepIndex = GROUPS)
            rig.settle()

            withClue("pasados los 30 minutos la sesión no se retoma por ningún camino: se cierra incompleta") {
                val closed = rig.sessions.get(plan.id).shouldNotBeNull()
                closed.isOpen shouldBe false
                closed.completed shouldBe false
            }
            withClue("como un paso de una sesión cerrada: «paso hecho», sin material y sin ningún fragmento") {
                vm.uiState.value shouldBe ReaderUiState.StepDone
                vm.material.value.shouldBeNull()
                rig.events shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
                rig.sessions.blocks.shouldBeEmpty()
                rig.step(plan.id, GROUPS) shouldBe step
            }
        }
    }

    "un paso de una sesión con actividad hace menos de 30 minutos se lee como siempre (docs/10 §103)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.clock.advance(Duration.ofMinutes(29))

            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)

            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            vm.reading().planned shouldBe true
            rig.readsOnStep(vm)
        }
    }

    "un salto en un paso antes de matar el proceso deja el paso retomado incompleto y fuera del análisis (G18)" {
        readerTest(CHUNKS) { rig ->
            val plan = rig.trainingSession()
            rig.viewModel().let { vm ->
                rig.openStep(vm, plan.id, GROUPS)
                rig.go(vm)
                rig.frames(vm, 2)
                rig.send(vm, ReaderIntent.ForwardSentence)
                rig.frames(vm, FRAMES)
                // el sistema mata la app en segundo plano: el fragmento queda guardado con sus extremos
                rig.send(vm, ReaderIntent.WentToBackground)
            }
            val fragment = rig.sessions.blocks.single()
            fragment.wordsPresented shouldBeLessThan fragment.endWordIndex - fragment.startWordIndex + 1

            val vm = rig.viewModel()
            rig.openStep(vm, plan.id, GROUPS)
            vm.reading().resumed shouldBe true
            rig.go(vm)
            rig.toEnd(vm)

            withClue("en memoria habría salido incompleto: que el sistema matara el proceso no lo completa") {
                val step = rig.step(plan.id, GROUPS)
                (step.status to step.completed) shouldBe (StepStatus.DONE to false)
                step.excludedFromAnalysis shouldBe true
            }
            rig.sessions.get(plan.id).shouldNotBeNull().isOpen shouldBe true
            rig.events shouldContainExactly listOf(ReaderEvent.StepDone(plan.id))
        }
    }
})

/** Lo que el test sabe de la sesión con plan que empezó. */
private class Plan(val id: String)

/**
 * Una sesión completa en pequeño, empezada como la empieza «Entrenar» (`StartTrainingSession`): el
 * calentamiento, el par sobre dos trozos seguidos de un texto propio con sus preguntas, los grupos del
 * nivel 1 —una palabra por fijación, así que palabra a palabra— sobre otro texto, y el texto del nivel en
 * el modo 5, y al final un paso del modo 1, que va por su pantalla. Con la configuración de cada paso como
 * la congela el plan (`StepConfigs`), y un WPM del plan distinto del de los ajustes, para ver de dónde sale.
 */
private suspend fun ReaderRig.trainingSession(): Plan {
    val pair = import(LONG)
    val groups = import(GROUPS_TEXT)
    val level = import(LEVEL_TEXT)
    val pairChunks = texts.segments(pair.id, SegmentKind.CHUNK)
    check(pairChunks.size >= 2) { "el par necesita dos trozos seguidos: ${pairChunks.size}" }
    suspend fun read(
        text: TextRecord,
        index: Int = 0,
    ) = PlannedText(text, texts.segments(text.id, SegmentKind.CHUNK)[index], chunkPosition = null)

    val levelOne = LevelTable()[1]
    val plain = SessionConfigSnapshot.of(settings.current.coherent(), "NONE", orpAbSeed = null)
    val rsvp = levelOne.presentation.applyTo(plain).copy(orpEnabled = false, wordsPerFixation = 1)
    val chunked = levelOne.presentation.applyTo(plain)
    val paged = levelOne.presentation.applyTo(plain.asPaged())
    val steps = listOf(
        PlannedStep(WARMUP, BlockKind.WARMUP, ReadingMode.PERIPHERAL_DRILL, MINUTE, paged),
        PlannedStep(
            PAIR_FIRST,
            BlockKind.RSVP,
            ReadingMode.RSVP,
            MINUTE,
            rsvp,
            reading = read(pair, 0),
            targetWpm = PAIR_WPM,
        ),
        questions(PAIR_FIRST + 1, about = PAIR_FIRST, paged),
        PlannedStep(
            PAIR_SECOND,
            BlockKind.RSVP_ORP,
            ReadingMode.RSVP_ORP,
            MINUTE,
            rsvp.copy(orpEnabled = true),
            reading = read(pair, 1),
            targetWpm = PAIR_WPM,
        ),
        questions(PAIR_SECOND + 1, about = PAIR_SECOND, paged),
        PlannedStep(
            GROUPS,
            BlockKind.CHUNKED,
            chunked.readerMode(paged = false),
            MINUTE,
            chunked,
            reading = read(groups),
            targetWpm = GROUPS_WPM,
        ),
        PlannedStep(
            LEVEL,
            BlockKind.REAL_TEXT,
            ReadingMode.GUIDED_FIXATIONS,
            MINUTE,
            paged,
            forLevel = true,
            reading = read(level),
            targetWpm = LEVEL_WPM,
        ),
        questions(LEVEL + 1, about = LEVEL, paged),
        modeOne(CONVENTIONAL, read(level), plain),
    )
    return Plan(startTraining(TrainingPlan.Ready(SessionPlanKind.FULL, levelOne, steps), device))
}

/** Un paso del modo 1, como los de la línea base: no es de este lector, va por su pantalla. */
private fun modeOne(
    index: Int,
    reading: PlannedText,
    plain: SessionConfigSnapshot,
) = PlannedStep(
    index = index,
    kind = BlockKind.REAL_TEXT,
    mode = ReadingMode.CONVENTIONAL,
    plannedMillis = MINUTE,
    config = plain.conventionalPage(pacerWpm = null),
    reading = reading,
)

private fun questions(
    index: Int,
    about: Int,
    config: SessionConfigSnapshot,
) = PlannedStep(
    index = index,
    kind = BlockKind.TEST,
    mode = ReadingMode.COMPREHENSION_TEST,
    plannedMillis = MINUTE,
    config = config,
    aboutStepIndex = about,
    delayBucket = DelayBucket.IMMEDIATE,
    questionCount = 3,
)

private suspend fun ReaderRig.step(
    sessionId: String,
    index: Int,
): SessionStepRecord = sessions.step(sessionId, index).shouldNotBeNull()

/**
 * Convierte la sesión en la de un experimento (docs/08 §3.1). Se hace sobre la fila y no con un plan
 * porque **nadie escribe todavía una sesión de experimento**: `StartTrainingSession` fija el origen
 * entre la línea base y el programa, y quién escribe esta sesión sigue sin resolverse (el informe de la
 * capa B lo dice). Lo que el lector mira es la fila, así que esto es exactamente lo que verá.
 */
private suspend fun ReaderRig.markAsExperiment(sessionId: String) {
    val session = sessions.get(sessionId).shouldNotBeNull()
    sessions.update(session.copy(plannedBy = SessionOrigin.EXPERIMENT))
}

/**
 * Un paso leído a medias y dejado ahí, como cuando el sistema mata la app en segundo plano: presenta
 * [frames] fotogramas —subiendo un paso la velocidad antes si [faster]— y pasa a segundo plano, que guarda
 * el fragmento. Devuelve ese fragmento.
 */
private fun ReaderRig.interruptedStep(
    sessionId: String,
    index: Int,
    frames: Int,
    faster: Boolean = false,
) = viewModel().let { vm ->
    openStep(vm, sessionId, index)
    go(vm)
    if (faster) send(vm, ReaderIntent.SpeedUp)
    frames(vm, frames)
    send(vm, ReaderIntent.WentToBackground)
    sessions.blocks.last().also { it.stepIndex shouldBe index }
}

/** La lectura sigue tras cerrar el panel: la cuenta atrás acaba, presenta y los fotogramas la mueven. */
private fun ReaderRig.readsOnStep(vm: ReaderViewModel) {
    val from = vm.reading().runner.currentWord
    go(vm)
    vm.reading().phase shouldBe Phase.PRESENTING
    frames(vm, FRAMES)
    vm.reading().runner.currentWord shouldNotBe from
}

private const val WARMUP = 0
private const val PAIR_FIRST = 1
private const val PAIR_SECOND = 3
private const val GROUPS = 5
private const val LEVEL = 6
private const val CONVENTIONAL = 8

/** El WPM del plan en el par: distinto del de los ajustes (250), para ver que manda el plan. */
private const val PAIR_WPM = 300

/**
 * El de los grupos: distinto del par, del nivel y de los ajustes, también tras subirlo un paso (350). Si
 * coincidiera con el del par, retomar el par a la velocidad del último tramo de la sesión —el de los
 * grupos— no se distinguiría de retomarlo al WPM del plan.
 */
private const val GROUPS_WPM = 325
private const val LEVEL_WPM = 260
private const val STEP = 25
private const val RAISED_MIN = 400
private const val FRAMES = 30
private const val MINUTE = 60_000L

/** Trozos de 100 a 200 palabras: el texto largo sale en varios, y el par lee dos seguidos. */
private val CHUNKS = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

private const val GROUPS_TEXT =
    "Leer por grupos no es leer más deprisa por sí solo. Es cambiar la unidad que se presenta, y medir " +
        "qué pasa con la comprensión cuando se cambia."

private const val LEVEL_TEXT =
    "El texto del nivel se lee sobre la página. La zona avanza por el renglón al ritmo que fija el plan, " +
        "y lo que se mide es lo mismo que en los demás pasos."
