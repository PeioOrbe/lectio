package app.lectio.feature.reader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SessionLifecycle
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
import kotlinx.coroutines.CompletableDeferred

/**
 * El lector de los modos 2 a 5 (`ReaderViewModel`) de punta a punta, con el arnés de [ReaderRig]: lo
 * que hoy hace con la sesión, el fragmento y la navegación, fijado antes de partirlo (fase 6). Cada
 * caso nombra la decisión que fija.
 */
// El lector de punta a punta sobre un mismo arnés —abrir, guardar, retomar, cerrar y lo que falla al
// escribir—: partirlo separaría casos que se leen uno detrás de otro.
@Suppress("LargeClass")
class ReaderViewModelTest : StringSpec({
    "la sesión nace al medir el texto, no al arrancar ni al preparar" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val chunk = rig.texts.segments(text.id, SegmentKind.CHUNK).single()
            val vm = rig.viewModel()
            vm.start(text.id, segmentId = null, sessionId = null)
            rig.settle()

            rig.sessions.all.shouldBeEmpty()
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldNotBeNull().segment?.id shouldBe chunk.id

            // una lectura por instancia: la ruta relanza su efecto con otras claves y no pasa nada
            vm.start("otro", null, null)
            rig.settle()
            vm.material.value.shouldNotBeNull().text.id shouldBe text.id

            rig.compile(vm)
            val session = rig.sessions.all.single()
            session.isOpen shouldBe true
            session.textId shouldBe text.id
            session.segmentId shouldBe chunk.id
            session.mode shouldBe ReadingMode.RSVP
            session.plannedBy shouldBe SessionOrigin.FREE
            session.nominalWpm shouldBe DEFAULT_WPM
            val reading = vm.reading()
            reading.phase shouldBe Phase.COUNTDOWN
            reading.wpm shouldBe DEFAULT_WPM
            reading.runner.firstItem shouldBe 0
            reading.started shouldBe false
            reading.resumed shouldBe false
            rig.sessions.blocks.shouldBeEmpty()
        }
    }

    "con el ahorro de batería avisa antes de la cuenta atrás, con la sesión ya abierta y marcada" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.device = rig.device.copy(powerSaveActive = true)
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe ReaderUiState.Warnings(powerSaveActive = true, animationsDisabled = false)
            rig.sessions.all.single().powerSaveActive shouldBe true
            rig.send(vm, ReaderIntent.DismissWarnings)
            vm.reading().phase shouldBe Phase.COUNTDOWN
        }
    }

    "con un lector de pantalla activo avisa antes de la cuenta atrás, y al aceptar empieza (docs/07 §10)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.screenReaderActive = true
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe ReaderUiState.Warnings(
                powerSaveActive = false,
                animationsDisabled = false,
                screenReaderActive = true,
            )
            rig.send(vm, ReaderIntent.DismissWarnings)
            vm.reading().phase shouldBe Phase.COUNTDOWN
        }
    }

    "sin ahorro de batería, sin animaciones apagadas y sin lector de pantalla no hay avisos: directo a la lectura" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.reading().phase shouldBe Phase.COUNTDOWN
        }
    }

    "sin foco —la cortina bajada, sin ON_PAUSE— se pausa sin guardar nada, y al volver el foco hay 3·2·1 (§104b)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val runner = vm.reading().runner
            val item = runner.currentItem
            item shouldBeGreaterThan 0

            rig.send(vm, ReaderIntent.FocusChanged(false))

            vm.reading().phase shouldBe Phase.PAUSED
            runner.clock.pauseCount shouldBe 1
            runner.interactions.count { it.type == InteractionType.PAUSE } shouldBe 1
            // nadie ve la pantalla: los fotogramas siguientes no presentan ninguna palabra
            rig.frames(vm, FRAMES)
            vm.reading().runner.currentItem shouldBe item
            // sin punto de guardado: la actividad sigue viva, y el fragmento sigue en curso
            rig.sessions.blocks.shouldBeEmpty()
            vm.reading().runner shouldBeSameInstanceAs runner
            rig.sessions.all.single().isOpen shouldBe true

            rig.send(vm, ReaderIntent.FocusChanged(true))
            vm.reading().phase shouldBe Phase.COUNTDOWN
            runner.interactions.count { it.type == InteractionType.RESUME } shouldBe 1
        }
    }

    "con un diálogo del lector o el panel encima, perder y recuperar el foco no cambia nada (docs/07 §2.7)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // el diálogo de salir es una ventana: quita el foco al abrirse y lo devuelve al cerrarse
            rig.send(vm, ReaderIntent.RequestExit)
            vm.reading().confirmExit shouldBe true
            rig.send(vm, ReaderIntent.FocusChanged(false))
            vm.reading().phase shouldBe Phase.PRESENTING
            rig.send(vm, ReaderIntent.FocusChanged(true))
            vm.reading().phase shouldBe Phase.PRESENTING
            vm.reading().runner.interactions.none { it.type == InteractionType.PAUSE } shouldBe true
            rig.send(vm, ReaderIntent.CancelExit)
            vm.reading().confirmExit shouldBe false
            vm.reading().phase shouldBe Phase.COUNTDOWN

            // la hoja del panel, también: al cerrarlo, la cuenta atrás de siempre
            rig.go(vm)
            rig.send(vm, ReaderIntent.OpenPanel)
            rig.send(vm, ReaderIntent.FocusChanged(false))
            vm.reading().phase shouldBe Phase.PANEL
            rig.send(vm, ReaderIntent.ClosePanel, ReaderIntent.FocusChanged(true))
            vm.reading().phase shouldBe Phase.COUNTDOWN
            rig.sessions.blocks.shouldBeEmpty()
        }
    }

    "perder el foco y después pasar a segundo plano: una sola pausa, un solo punto de guardado y una cuenta atrás" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // al salir de la app el foco se pierde antes de ON_PAUSE
            rig.send(vm, ReaderIntent.FocusChanged(false), ReaderIntent.WentToBackground)

            rig.sessions.blocks shouldHaveSize 1
            rig.sessions.events.count { it.type == InteractionType.PAUSE } shouldBe 1
            vm.reading().phase shouldBe Phase.PAUSED

            // al volver llegan ON_RESUME y el foco: la segunda ya no encuentra nada que reanudar
            rig.send(vm, ReaderIntent.CameToForeground)
            vm.reading().phase shouldBe Phase.COUNTDOWN
            rig.send(vm, ReaderIntent.FocusChanged(true))
            vm.reading().phase shouldBe Phase.COUNTDOWN
            vm.reading().runner.interactions.count { it.type == InteractionType.RESUME } shouldBe 1
            rig.sessions.blocks shouldHaveSize 1
        }
    }

    "pasar a segundo plano guarda un fragmento con la sesión abierta y sigue en el mismo ítem (G17)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val before = vm.reading()
            val item = before.runner.currentItem
            item shouldBeGreaterThan 0

            rig.send(vm, ReaderIntent.WentToBackground)

            val session = rig.sessions.all.single()
            session.isOpen shouldBe true
            val block = rig.sessions.blocks.single()
            block.sessionId shouldBe session.id
            block.startWordIndex shouldBe 0
            session.wordsPresented shouldBe block.wordsPresented
            before.runner.closed shouldBe true
            val after = vm.reading()
            after.phase shouldBe Phase.PAUSED
            after.runner shouldNotBeSameInstanceAs before.runner
            after.runner.firstItem shouldBe item
            after.wpm shouldBe before.wpm

            // al volver, 3·2·1; y otro segundo plano sin haber presentado nada no deja otro fragmento
            rig.send(vm, ReaderIntent.CameToForeground)
            vm.reading().phase shouldBe Phase.COUNTDOWN
            rig.send(vm, ReaderIntent.WentToBackground)
            vm.reading().phase shouldBe Phase.PAUSED
            rig.sessions.blocks shouldHaveSize 1

            // ni salir: lo guardado ya está guardado, y nunca dos veces
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            rig.sessions.blocks shouldHaveSize 1
            rig.sessions.all.single().isOpen shouldBe false
            rig.sessions.all.single().completed shouldBe false
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "una pausa por un toque sigue en pausa al volver de segundo plano, y se reanuda con el punto de fijación" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.TogglePause)
            vm.reading().phase shouldBe Phase.PAUSED

            rig.send(vm, ReaderIntent.WentToBackground)
            rig.sessions.blocks shouldHaveSize 1
            rig.send(vm, ReaderIntent.CameToForeground)
            vm.reading().phase shouldBe Phase.PAUSED

            rig.send(vm, ReaderIntent.TogglePause)
            vm.reading().phase shouldBe Phase.FIXATION
            rig.go(vm)
            vm.reading().phase shouldBe Phase.PRESENTING
        }
    }

    "un ajuste congelado cierra la sesión incompleta y abre otra en la misma palabra y al mismo WPM (G12)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.SpeedUp)
            rig.frames(vm, FRAMES)
            val word = vm.reading().runner.currentWord
            word shouldBeGreaterThan 0
            rig.send(vm, ReaderIntent.OpenPanel)
            vm.reading().phase shouldBe Phase.PANEL

            // el tamaño de letra que ya tiene no reabre nada
            rig.send(vm, ReaderIntent.SetFontSize(vm.reading().snapshot.fontSizeSp))
            rig.sessions.all.single().isOpen shouldBe true

            vm.onIntent(ReaderIntent.ToggleOrp)
            // en el acto: nada sigue presentando mientras se guarda
            vm.uiState.value shouldBe ReaderUiState.Loading
            vm.material.value.shouldBeNull()
            rig.settle()

            val first = rig.sessions.all.single()
            first.isOpen shouldBe false
            first.completed shouldBe false
            rig.sessions.blocks.single().sessionId shouldBe first.id
            rig.settings.current.orpEnabled shouldBe true
            vm.material.value.shouldNotBeNull().snapshot.orpEnabled shouldBe true

            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            val second = rig.sessions.all.last()
            second.isOpen shouldBe true
            second.mode shouldBe ReadingMode.RSVP_ORP
            second.nominalWpm shouldBe DEFAULT_WPM + STEP
            second.segmentId shouldBe first.segmentId
            val reading = vm.reading()
            reading.wpm shouldBe DEFAULT_WPM + STEP
            reading.runner.currentWord shouldBe word
            reading.resumed shouldBe true
            // la cuenta atrás de después ya no dice qué trozo es: cae a mitad de la lectura
            reading.started shouldBe true
            reading.phase shouldBe Phase.COUNTDOWN

            // y la lectura sigue: la cuenta atrás acaba y los fotogramas la mueven desde esa palabra
            rig.readsOn(vm, from = word)
        }
    }

    "al volver de Ajustes, un ajuste congelado cambiado reabre la sesión y uno que no congela solo se aplica (G12)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            // Ajustes, abierto desde el panel, pasa por ON_PAUSE: es un punto de guardado
            rig.send(vm, ReaderIntent.WentToBackground)
            val word = vm.reading().runner.currentWord

            // el mínimo no se congela: se aplica, y la velocidad se recorta a él sin cambiar de sesión
            rig.settings.update { it.copy(minWpm = RAISED_MIN_WPM) }
            rig.send(vm, ReaderIntent.CameToForeground)
            vm.reading().minWpm shouldBe RAISED_MIN_WPM
            vm.reading().wpm shouldBe RAISED_MIN_WPM
            rig.sessions.all.single().isOpen shouldBe true

            // el tema sí: sesión nueva en la misma palabra y a la velocidad que llevaba
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.settings.update { it.copy(readerTheme = ReaderTheme.LIGHT) }
            rig.send(vm, ReaderIntent.CameToForeground)
            rig.sessions.all.single().isOpen shouldBe false
            rig.sessions.all.single().completed shouldBe false
            vm.material.value.shouldNotBeNull().snapshot.readerTheme shouldBe ReaderTheme.LIGHT

            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().isOpen shouldBe true
            vm.reading().runner.currentWord shouldBe word
            vm.reading().wpm shouldBe RAISED_MIN_WPM
            rig.readsOn(vm, from = word)
        }
    }

    "al final del texto la sesión se cierra completa si se vio todo, y el resumen ofrece el trozo siguiente" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            chunks.size shouldBeGreaterThan 1
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            val words = vm.material.value.shouldNotBeNull().tokens.count { it.isWord }
            rig.go(vm)
            rig.toEnd(vm)

            val session = rig.sessions.all.single()
            session.isOpen shouldBe false
            session.completed shouldBe true
            session.excludedFromAnalysis shouldBe false
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
            summary.completed shouldBe true
            summary.canMeasure shouldBe true
            summary.chunkRead shouldBe true
            summary.hasNextChunk shouldBe true
            summary.sessionId shouldBe session.id
            summary.wordsPresented shouldBe words
            rig.events.shouldBeEmpty()

            rig.send(vm, ReaderIntent.NextChunk, ReaderIntent.Measure, ReaderIntent.Leave)
            rig.events shouldContainExactly listOf(
                ReaderEvent.ReadChunk(text.id, chunks[1].id, guided = false),
                ReaderEvent.Measure(session.id),
                ReaderEvent.Exit,
            )
        }
    }

    "un salto hacia delante deja palabras sin ver: la sesión se cierra incompleta y no se ofrece preguntar" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, 2)
            rig.send(vm, ReaderIntent.ForwardSentence)
            rig.toEnd(vm)

            rig.sessions.all.single().completed shouldBe false
            val summary = vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
            summary.completed shouldBe false
            summary.canMeasure shouldBe false
            // seguir sería el mismo trozo, y repetirlo ya tiene su propia acción (§70d)
            summary.hasNextChunk shouldBe false
            rig.events.shouldBeEmpty()
        }
    }

    "salir pregunta con el reloj parado, y al confirmar guarda lo leído y cierra la sesión incompleta" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            rig.send(vm, ReaderIntent.RequestExit)
            vm.reading().confirmExit shouldBe true
            vm.reading().presenting shouldBe false
            vm.reading().runner.clock.pauseCount shouldBe 1
            rig.send(vm, ReaderIntent.CancelExit)
            vm.reading().confirmExit shouldBe false
            vm.reading().phase shouldBe Phase.COUNTDOWN
            rig.sessions.blocks.shouldBeEmpty()

            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            rig.sessions.blocks shouldHaveSize 1
            val session = rig.sessions.all.single()
            session.isOpen shouldBe false
            session.completed shouldBe false
            session.wordsPresented shouldBe rig.sessions.blocks.single().wordsPresented
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "retomar sigue la misma sesión en la palabra siguiente a la última vista y al WPM del último tramo" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val saved = rig.interrupted(text.id)
            val session = rig.sessions.all.single()

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = session.id)
            rig.sessions.all.single().id shouldBe session.id
            rig.sessions.all.single().isOpen shouldBe true
            val reading = vm.reading()
            reading.resumed shouldBe true
            reading.wpm shouldBe DEFAULT_WPM + STEP
            reading.runner.currentWord shouldBe saved.endWordIndex + 1

            rig.go(vm)
            rig.toEnd(vm)
            val closed = rig.sessions.all.single()
            closed.completed shouldBe true
            closed.wordsPresented shouldBe vm.material.value.shouldNotBeNull().tokens.count { it.isWord }
            rig.sessions.blocks shouldHaveSize 2
        }
    }

    "si la sesión que se retoma no se puede leer, se empieza otra: ni error ni proceso caído (docs/07 §8)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.interrupted(text.id)
            val old = rig.sessions.all.single()
            rig.sessions.unreadable += old.id

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            // preparar es tolerante con todas sus consultas (FreeSession.prepare): no poder leer la sesión pedida
            // se lee como no tener sesión que retomar, igual que un marcador o unos trozos que no se pueden leer
            val reading = vm.reading()
            reading.resumed shouldBe false
            reading.runner.currentWord shouldBe 0
            rig.sessions.all shouldHaveSize 2
            withClue("la que no se pudo leer no se toca: conserva su fragmento, sigue abierta y caducará sola") {
                rig.sessions.all.single { it.id == old.id } shouldBe old
            }
            rig.sessions.all.single { it.id != old.id }.isOpen shouldBe true
            rig.warnings.shouldBeEmpty()
        }
    }

    "retomar con otro refresco cierra aquella sesión y abre otra en la misma palabra y al mismo WPM" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val saved = rig.interrupted(text.id)
            val first = rig.sessions.all.single()

            rig.device = rig.device.copy(displayRefreshHz = 120f)
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = first.id)

            rig.sessions.all shouldHaveSize 2
            rig.sessions.get(first.id).shouldNotBeNull().isOpen shouldBe false
            rig.sessions.get(first.id).shouldNotBeNull().completed shouldBe false
            val second = rig.sessions.all.last()
            second.isOpen shouldBe true
            second.displayRefreshHz shouldBe 120f
            second.nominalWpm shouldBe DEFAULT_WPM + STEP
            vm.reading().runner.currentWord shouldBe saved.endWordIndex + 1
            vm.reading().runner.frameNanos shouldBe FRAME_120HZ
        }
    }

    "la sesión del programa lee con la presentación de su nivel, que no deja cambiar, y acaba en el cuestionario" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, levelId = LEVEL)

            vm.guided.value shouldBe true
            val snapshot = vm.material.value.shouldNotBeNull().snapshot
            snapshot.guideLevel shouldBe LEVEL_GUIDE
            snapshot.wordsPerFixation shouldBe LEVEL_WORDS
            val session = rig.sessions.all.single()
            session.mode shouldBe ReadingMode.GUIDED_FIXATIONS
            session.plannedBy shouldBe SessionOrigin.LEVEL_PROGRAM
            session.levelId shouldBe LEVEL
            vm.reading().programLevel shouldBe LEVEL

            // la guía y las palabras por fijación son del nivel: ni se atienden ni reabren la sesión
            rig.send(
                vm,
                ReaderIntent.SetGuideLevel(0),
                ReaderIntent.CycleGuideLevel,
                ReaderIntent.SetWordsPerFixation(LEVEL_WORDS + 1),
            )
            rig.sessions.all.single().isOpen shouldBe true
            rig.settings.current shouldBe UserPreferences()
            vm.reading().snapshot.guideLevel shouldBe LEVEL_GUIDE

            rig.go(vm)
            rig.toEnd(vm)
            rig.sessions.all.single().completed shouldBe true
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>()
            // sin quedarse en el resumen: el cuestionario es parte de la sesión (docs/07 §7.1)
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))
        }
    }

    "una sesión del programa reabierta por un ajuste sigue siendo del programa, y sin terminar no va al cuestionario" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, levelId = LEVEL)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // las fijaciones por renglón no son palanca del nivel: pasan por G12
            rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.SetFixationsPerLine(2))
            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            val second = rig.sessions.all.last()
            second.plannedBy shouldBe SessionOrigin.LEVEL_PROGRAM
            second.levelId shouldBe LEVEL
            second.mode shouldBe ReadingMode.GUIDED_FIXATIONS
            vm.material.value.shouldNotBeNull().snapshot.guideLevel shouldBe LEVEL_GUIDE

            // la lectura sigue hasta el final del texto, que cierra la sesión: si no fuera al cuestionario
            // porque se hubiera quedado parada, no se llegaría al resumen
            rig.readsOn(vm, from = vm.reading().runner.currentWord)
            rig.send(vm, ReaderIntent.ForwardSentence)
            rig.toEnd(vm)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary.completed shouldBe false
            rig.sessions.all.last().isOpen shouldBe false
            rig.sessions.all.last().completed shouldBe false
            rig.events.shouldBeEmpty()
        }
    }

    "los saltos, la velocidad y las pausas quedan en el fragmento: cambiar el WPM abre un tramo, no otro fragmento" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.BackSentence)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.SpeedDown)
            vm.reading().wpm shouldBe DEFAULT_WPM - STEP
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)

            val block = rig.sessions.blocks.single()
            rig.sessions.segments.filter { it.blockId == block.id }.map { it.nominalWpm } shouldContainExactly
                listOf(DEFAULT_WPM, DEFAULT_WPM - STEP)
            rig.sessions.events.map { it.type } shouldContainExactly
                listOf(InteractionType.BACK, InteractionType.SPEED_DOWN, InteractionType.PAUSE)
            rig.sessions.all.single().backtrackCount shouldBe 1
        }
    }

    "mientras guarda un fragmento no atiende órdenes, y después sí" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            vm.onIntent(ReaderIntent.WentToBackground)
            vm.onIntent(ReaderIntent.SpeedUp) // llega con el fragmento guardándose
            rig.settle()
            vm.reading().wpm shouldBe DEFAULT_WPM
            rig.send(vm, ReaderIntent.SpeedUp)
            vm.reading().wpm shouldBe DEFAULT_WPM + STEP
        }
    }

    "un diálogo encima para el reloj, y al cerrarlo la lectura sigue tras una cuenta atrás" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            rig.send(vm, ReaderIntent.ToggleShortcuts)
            vm.reading().showShortcuts shouldBe true
            vm.reading().presenting shouldBe false
            vm.reading().runner.clock.pauseCount shouldBe 1
            rig.send(vm, ReaderIntent.ToggleShortcuts)
            vm.reading().showShortcuts shouldBe false
            vm.reading().phase shouldBe Phase.COUNTDOWN
        }
    }

    "repetir el trozo abre otra sesión desde la primera palabra, con la cuenta atrás de principio" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.toEnd(vm)
            val first = rig.sessions.all.single()

            vm.onIntent(ReaderIntent.RepeatChunk)
            vm.uiState.value shouldBe ReaderUiState.Loading
            rig.settle()
            vm.material.value.shouldNotBeNull().segment?.id shouldBe first.segmentId
            rig.compile(vm)

            rig.sessions.all shouldHaveSize 2
            val second = rig.sessions.all.last()
            second.isOpen shouldBe true
            second.segmentId shouldBe first.segmentId
            val reading = vm.reading()
            reading.runner.firstItem shouldBe 0
            reading.resumed shouldBe false
            reading.started shouldBe false
            reading.wpm shouldBe DEFAULT_WPM
        }
    }

    "el fragmento que sigue a un punto de guardado va a la velocidad que se leía, no a la del principio (G17)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.SpeedUp)
            rig.frames(vm, FRAMES)

            rig.send(vm, ReaderIntent.WentToBackground)
            val after = vm.reading()
            after.wpm shouldBe DEFAULT_WPM + STEP
            after.runner.wpm shouldBe DEFAULT_WPM + STEP
            after.resultingWpm shouldBe after.runner.resultingWpm

            // lo que se lea después se guarda a esa velocidad
            rig.send(vm, ReaderIntent.CameToForeground)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.sessions.blocks shouldHaveSize 2
            val second = rig.sessions.blocks.last()
            rig.sessions.segments.filter { it.blockId == second.id }.map { it.nominalWpm } shouldContainExactly
                listOf(DEFAULT_WPM + STEP)
        }
    }

    "al llegar al final deja de atender órdenes mientras guarda: salir a la vez no cierra incompleto lo leído" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.toEnd(vm, settle = false)
            // atrás justo al terminar, con el último fragmento guardándose
            vm.onIntent(ReaderIntent.RequestExit)
            vm.onIntent(ReaderIntent.ConfirmExit)
            rig.settle()

            val session = rig.sessions.all.single()
            session.isOpen shouldBe false
            session.completed shouldBe true
            rig.sessions.blocks shouldHaveSize 1
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary.completed shouldBe true
            rig.events.shouldBeEmpty()
        }
    }

    "al confirmar la salida deja de atender órdenes: nada toca el fragmento que se guarda" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.RequestExit)

            vm.onIntent(ReaderIntent.ConfirmExit)
            vm.onIntent(ReaderIntent.SpeedUp) // llega con el fragmento guardándose
            rig.settle()

            val block = rig.sessions.blocks.single()
            rig.sessions.segments.filter { it.blockId == block.id }.map { it.nominalWpm } shouldContainExactly
                listOf(DEFAULT_WPM)
            rig.sessions.events.map { it.type } shouldNotContain InteractionType.SPEED_UP
            vm.reading().wpm shouldBe DEFAULT_WPM
            rig.sessions.all.single().completed shouldBe false
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "en una sesión del programa, cambiar en Ajustes la guía que impone el nivel no la reabre (G12)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, levelId = LEVEL)
            rig.go(vm)
            rig.frames(vm, FRAMES)

            // Ajustes, abierto desde el panel, pasa por ON_PAUSE; al volver, la guía guardada es otra
            rig.send(vm, ReaderIntent.WentToBackground)
            rig.settings.update { it.copy(guideLevel = 0) }
            rig.send(vm, ReaderIntent.CameToForeground)

            // el nivel volvería a imponer la misma guía: cerrar la sesión perdería su medida para nada
            rig.sessions.all.single().isOpen shouldBe true
            vm.reading().snapshot.guideLevel shouldBe LEVEL_GUIDE
            vm.reading().phase shouldBe Phase.COUNTDOWN
        }
    }

    "volver de Ajustes justo cuando empieza un punto de guardado no toca el runner que se guarda (G17)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val before = vm.reading().runner

            // ON_RESUME y enseguida ON_PAUSE: los ajustes se leen con el fragmento ya guardándose
            rig.settings.update { it.copy(minWpm = RAISED_MIN_WPM) }
            vm.onIntent(ReaderIntent.CameToForeground)
            vm.onIntent(ReaderIntent.WentToBackground)
            rig.settle()

            // lo guardado es lo que se leyó, y el mínimo nuevo se aplica al fragmento que sigue
            val block = rig.sessions.blocks.single()
            rig.sessions.segments.filter { it.blockId == block.id }.map { it.nominalWpm } shouldContainExactly
                listOf(DEFAULT_WPM)
            val after = vm.reading()
            after.runner shouldNotBeSameInstanceAs before
            after.minWpm shouldBe RAISED_MIN_WPM
            after.wpm shouldBe RAISED_MIN_WPM
            after.runner.wpm shouldBe RAISED_MIN_WPM
            rig.sessions.all.single().isOpen shouldBe true
        }
    }

    "un ajuste congelado que llega mientras se guarda un fragmento cierra la sesión con ese fragmento dentro (G12)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            val word = vm.reading().runner.currentWord

            // guardar tarda, como en Room: el tema cambiado llega con el fragmento a medio escribir
            rig.settings.update { it.copy(readerTheme = ReaderTheme.LIGHT) }
            val gate = CompletableDeferred<Unit>()
            rig.sessions.gate = gate
            vm.onIntent(ReaderIntent.CameToForeground)
            vm.onIntent(ReaderIntent.WentToBackground)
            rig.settle()
            gate.complete(Unit)
            rig.settle()

            val first = rig.sessions.all.single()
            first.isOpen shouldBe false
            first.completed shouldBe false
            first.wordsPresented shouldBe rig.sessions.blocks.single().wordsPresented
            rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalWordsProcessed shouldBe
                first.wordsPresented

            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().isOpen shouldBe true
            vm.reading().runner.currentWord shouldBe word
            vm.reading().snapshot.readerTheme shouldBe ReaderTheme.LIGHT
        }
    }

    "un sondeo retomado con otro refresco sigue siendo un sondeo en la sesión que lo continúa (docs/04 §6.5)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val probe = rig.probeInterrupted(text.id)

            rig.device = rig.device.copy(displayRefreshHz = 120f)
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = probe.id)

            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().role shouldBe SessionRole.PROBE.name
        }
    }

    "un sondeo que un ajuste congelado reabre sigue siendo un sondeo (G12, docs/04 §6.5)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val probe = rig.probeInterrupted(text.id)
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = probe.id)
            rig.sessions.all.single().id shouldBe probe.id
            rig.go(vm)
            rig.frames(vm, FRAMES)

            rig.send(vm, ReaderIntent.OpenPanel, ReaderIntent.ToggleOrp)
            rig.compile(vm)
            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().role shouldBe SessionRole.PROBE.name
        }
    }

    "un texto sin cuerpo tras restaurar desde la nube dice BODY_MISSING, no que el texto no existe" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            // la fila está y el cuerpo no: la copia de la nube no se lleva los textos (docs/03 §5.1)
            rig.texts.missingBodies += text.id
            val vm = rig.viewModel()
            vm.start(text.id, segmentId = null, sessionId = null)
            rig.settle()

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.BODY_MISSING)
            vm.material.value.shouldBeNull()
            rig.sessions.all.shouldBeEmpty()

            // un texto que de verdad no está sigue diciendo eso
            val missing = rig.viewModel()
            missing.start("no-existe", segmentId = null, sessionId = null)
            rig.settle()
            missing.uiState.value shouldBe ReaderUiState.Error(ErrorReason.TEXT_NOT_FOUND)
        }
    }

    "pasar a segundo plano con el guardado roto deja SAVE_FAILED y no se lleva el proceso (docs/07 §8)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.sessions.failing += MemorySessions.Write.SAVE_BLOCK

            rig.send(vm, ReaderIntent.WentToBackground)

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.SAVE_FAILED)
            rig.sessions.blocks.shouldBeEmpty()
            val (message, error) = rig.warnings.single()
            error.shouldBeInstanceOf<WriteFailure>().write shouldBe MemorySessions.Write.SAVE_BLOCK
            // el registro nombra el tipo; el mensaje de la excepción no sale de ella
            (FAILURE_SENTINEL in message) shouldBe false
            rig.events.shouldBeEmpty()
            rig.send(vm, ReaderIntent.Leave)
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "al terminar el texto, una sesión que no se puede cerrar deja SAVE_FAILED en vez del resumen (docs/07 §8)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.sessions.failing += MemorySessions.Write.CLOSE
            rig.go(vm)
            rig.toEnd(vm)

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.SAVE_FAILED)
            rig.warnings.single().second.shouldBeInstanceOf<WriteFailure>().write shouldBe MemorySessions.Write.CLOSE
            withClue("el último fragmento sí se guardó; la sesión sigue abierta, sin un resumen que no es verdad") {
                rig.sessions.blocks shouldHaveSize 1
                rig.sessions.all.single().isOpen shouldBe true
            }
            rig.events.shouldBeEmpty()
        }
    }

    "una sesión que no se puede abrir al medir el texto deja SAVE_FAILED, sin cuenta atrás (docs/07 §8)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.sessions.failing += MemorySessions.Write.OPEN
            val vm = rig.viewModel()
            rig.open(vm, text.id)

            vm.uiState.value shouldBe ReaderUiState.Error(ErrorReason.SAVE_FAILED)
            rig.warnings.single().second.shouldBeInstanceOf<WriteFailure>().write shouldBe MemorySessions.Write.OPEN
            rig.sessions.all.shouldBeEmpty()
            rig.events.shouldBeEmpty()
        }
    }

    "salir con nadie escuchando no pierde la salida: espera a que la ruta vuelva a escuchar" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            // como tras recrearse la actividad: el ViewModel sigue y la ruta todavía no ha vuelto a escuchar
            val vm = rig.viewModel(collect = false)
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.RequestExit, ReaderIntent.ConfirmExit)
            rig.sessions.all.single().isOpen shouldBe false

            rig.collect(vm)
            rig.settle()
            rig.events shouldContainExactly listOf(ReaderEvent.Exit)
        }
    }

    "el final de una sesión del programa con nadie escuchando no pierde el cuestionario" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel(collect = false)
            rig.open(vm, text.id, levelId = LEVEL)
            rig.go(vm)
            rig.toEnd(vm)
            val session = rig.sessions.all.single()
            session.completed shouldBe true

            rig.collect(vm)
            rig.settle()
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))
        }
    }

    "dos «Medir» seguidos en el resumen piden un solo cuestionario (docs/07 §5 y §7.4)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.toEnd(vm)
            val session = rig.sessions.all.single()
            session.completed shouldBe true

            // un doble toque, Intro con teclado o TalkBack con el resumen aún en pantalla durante el fundido
            rig.send(vm, ReaderIntent.Measure, ReaderIntent.Measure)
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))
            rig.send(vm, ReaderIntent.Measure)
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))
        }
    }

    "una sesión del programa que ya pidió su cuestionario no pide otro por un toque en «Medir» (docs/07 §7.4)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id, levelId = LEVEL)
            rig.go(vm)
            rig.toEnd(vm)
            val session = rig.sessions.all.single()
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))

            // el toque manual llega durante el fundido hacia el cuestionario que el lector ya pidió solo
            rig.send(vm, ReaderIntent.Measure)
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(session.id))
        }
    }

    "tras «Leer otra vez», «Medir» pide el cuestionario de la sesión nueva: el cerrojo es por sesión" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.toEnd(vm)
            val first = rig.sessions.all.single()
            rig.send(vm, ReaderIntent.Measure)

            rig.send(vm, ReaderIntent.ReadAgain)
            rig.compile(vm)
            rig.go(vm)
            rig.toEnd(vm)
            val second = rig.sessions.all.last()
            second.id shouldNotBe first.id
            second.completed shouldBe true

            rig.send(vm, ReaderIntent.Measure, ReaderIntent.Measure)
            rig.events shouldContainExactly listOf(ReaderEvent.Measure(first.id), ReaderEvent.Measure(second.id))
        }
    }

    "una sesión pedida que lleva más de 30 minutos sin actividad no se retoma: se cierra y su trozo se lee en otra" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            chunks.size shouldBeGreaterThan 1
            val old = rig.interruptedOn(text.id, chunks[1].id)
            rig.clock.advance(Duration.ofMinutes(31))

            // una pantalla restaurada encima del inicio, que no pasó por `resumable`: «Retomar» no lleva trozo
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            withClue("pasados los 30 minutos no se retoma por ningún camino (docs/10 §103 b+d)") {
                val closed = rig.sessions.get(old.id).shouldNotBeNull()
                closed.isOpen shouldBe false
                closed.completed shouldBe false
            }
            rig.sessions.all shouldHaveSize 2
            val fresh = rig.sessions.all.last()
            fresh.isOpen shouldBe true
            withClue("el mismo trozo, no el primero del texto, y desde la primera palabra") {
                fresh.segmentId shouldBe chunks[1].id
                vm.reading().runner.currentWord shouldBe 0
                vm.reading().resumed shouldBe false
            }
            rig.sessions.blocks.filter { it.sessionId == fresh.id }.shouldBeEmpty()
        }
    }

    "tras actualizar la app, una sesión pedida de la versión anterior no se retoma aunque esté en la ventana" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val old = rig.interruptedOn(text.id, chunks[1].id)
            rig.clock.advance(Duration.ofMinutes(5))

            // Android mata el proceso al instalar encima: el lector es otro, restaurado o abierto con «Retomar»
            rig.updateApp(versionCode = 2)
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            withClue("se cierra como una caducada: lo leído ahora contaría como de la versión 1 (docs/02 §7.2)") {
                val closed = rig.sessions.get(old.id).shouldNotBeNull()
                closed.isOpen shouldBe false
                closed.completed shouldBe false
                closed.appVersionCode shouldBe 1
            }
            val fresh = rig.sessions.all.last()
            fresh.id shouldNotBe old.id
            fresh.isOpen shouldBe true
            fresh.appVersionCode shouldBe 2
            withClue("su mismo trozo, desde la primera palabra, como la que caduca") {
                fresh.segmentId shouldBe chunks[1].id
                vm.reading().runner.currentWord shouldBe 0
                vm.reading().resumed shouldBe false
            }
        }
    }

    "una sesión pedida con actividad hace menos de 30 minutos sí se retoma, en su palabra (docs/10 §103)" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val old = rig.interruptedOn(text.id, chunks[1].id)
            val saved = rig.sessions.blocks.single()
            rig.clock.advance(Duration.ofMinutes(29))

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            rig.sessions.all.single().id shouldBe old.id
            rig.sessions.all.single().isOpen shouldBe true
            vm.reading().resumed shouldBe true
            vm.reading().runner.currentWord shouldBe saved.endWordIndex + 1
        }
    }

    "una sesión del programa caducada se vuelve a leer con su nivel, aunque «Retomar» no lo lleve" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val old = rig.interruptedOn(text.id, chunks[1].id, levelId = LEVEL)
            old.levelId shouldBe LEVEL
            rig.clock.advance(Duration.ofMinutes(31))

            // «Retomar» desde el inicio solo nombra la sesión: ni nivel ni modo 5 en la ruta
            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            rig.sessions.get(old.id).shouldNotBeNull().isOpen shouldBe false
            val fresh = rig.sessions.all.last()
            fresh.id shouldNotBe old.id
            withClue("la relectura del trozo caducado sigue siendo del programa, no una lectura libre en RSVP") {
                fresh.segmentId shouldBe chunks[1].id
                fresh.plannedBy shouldBe SessionOrigin.LEVEL_PROGRAM
                fresh.levelId shouldBe LEVEL
                fresh.mode shouldBe ReadingMode.GUIDED_FIXATIONS
                vm.reading().programLevel shouldBe LEVEL
            }
        }
    }

    "una sesión del modo 5 caducada se vuelve a leer en el modo 5, aunque «Retomar» no lo lleve" {
        readerTest(CHUNKED) { rig ->
            val text = rig.import(LONG)
            val chunks = rig.texts.segments(text.id, SegmentKind.CHUNK)
            val old = rig.interruptedOn(text.id, chunks[1].id, guided = true)
            old.mode shouldBe ReadingMode.GUIDED_FIXATIONS
            rig.clock.advance(Duration.ofMinutes(31))

            val vm = rig.viewModel()
            rig.open(vm, text.id, sessionId = old.id)

            rig.sessions.get(old.id).shouldNotBeNull().isOpen shouldBe false
            val fresh = rig.sessions.all.last()
            fresh.id shouldNotBe old.id
            withClue("el mismo trozo y el mismo modo; sin nivel, porque no lo tenía") {
                fresh.segmentId shouldBe chunks[1].id
                fresh.mode shouldBe ReadingMode.GUIDED_FIXATIONS
                fresh.levelId.shouldBeNull()
                vm.guided.value shouldBe true
            }
        }
    }

    "tras matar el proceso, el lector restaurado retoma la sesión que abrió, en su palabra y sin abrir otra" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val saved = SavedStateHandle()
            val first = rig.viewModel(savedState = saved)
            rig.open(first, text.id)
            rig.go(first)
            rig.frames(first, FRAMES)
            // el último punto de guardado antes de que el sistema mate la app en segundo plano
            rig.send(first, ReaderIntent.WentToBackground)
            val block = rig.sessions.blocks.single()
            val session = rig.sessions.all.single()

            // la ruta vuelve a arrancar con sus mismos argumentos, que no nombran ninguna sesión
            val restored = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(restored, text.id)

            withClue("la misma sesión, en la palabra siguiente a la última vista (docs/10 §103d)") {
                rig.sessions.all.single().id shouldBe session.id
                rig.sessions.all.single().isOpen shouldBe true
                restored.reading().resumed shouldBe true
                restored.reading().runner.currentWord shouldBe block.endWordIndex + 1
            }
            rig.go(restored)
            rig.toEnd(restored)
            rig.sessions.all.single().completed shouldBe true
            rig.sessions.blocks shouldHaveSize 2
        }
    }

    "si el proceso muere en el resumen, el lector restaurado sale sin otra lectura; tras «Leer otra vez», retoma esa" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id)
            rig.go(vm)
            rig.toEnd(vm)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>()
            val closed = rig.sessions.all.single()

            withClue("la sesión ya está cerrada: ni otra lectura, ni otra variante gastada") {
                val restored = rig.viewModel(savedState = rig.afterDeath(saved))
                restored.start(text.id, segmentId = null, sessionId = null)
                rig.settle()
                rig.events shouldContainExactly listOf(ReaderEvent.Exit)
                restored.material.value.shouldBeNull()
                rig.sessions.all.single() shouldBe closed
            }

            // «Leer otra vez» abre otra sesión, y es esa la que queda apuntada
            rig.send(vm, ReaderIntent.ReadAgain)
            rig.compile(vm)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            val again = rig.sessions.all.last()
            again.isOpen shouldBe true

            val back = rig.viewModel(savedState = rig.afterDeath(saved))
            rig.open(back, text.id)
            rig.sessions.all shouldHaveSize 2
            rig.sessions.all.last().id shouldBe again.id
            back.reading().resumed shouldBe true
        }
    }

    "entrada por «Retomar»: tras matar el proceso manda la sesión que abrió, no la que nombra la ruta" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            rig.interrupted(text.id)
            val asked = rig.sessions.all.single()
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            rig.open(vm, text.id, sessionId = asked.id)
            vm.reading().resumed shouldBe true
            rig.go(vm)
            rig.toEnd(vm)
            vm.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>()
            val closed = rig.sessions.get(asked.id).shouldNotBeNull()
            closed.isOpen shouldBe false

            withClue("la ruta sigue nombrando la sesión retomada, ya cerrada: se sale sin abrir otra lectura") {
                val restored = rig.viewModel(savedState = rig.afterDeath(saved))
                restored.start(text.id, segmentId = null, sessionId = asked.id)
                rig.settle()
                rig.events shouldContainExactly listOf(ReaderEvent.Exit)
                restored.material.value.shouldBeNull()
                rig.sessions.all.single() shouldBe closed
            }

            // «Leer otra vez» abre otra sesión en la misma entrada, y la ruta no lo sabe
            rig.send(vm, ReaderIntent.ReadAgain)
            rig.compile(vm)
            rig.go(vm)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            val again = rig.sessions.all.last()
            again.id shouldNotBe asked.id
            again.isOpen shouldBe true
            val block = rig.sessions.blocks.last { it.sessionId == again.id }

            withClue("se retoma la de «Leer otra vez», en su palabra; no se abre otra en la primera") {
                val back = rig.viewModel(savedState = rig.afterDeath(saved))
                rig.open(back, text.id, sessionId = asked.id)
                rig.sessions.all shouldHaveSize 2
                rig.sessions.all.last().id shouldBe again.id
                back.reading().resumed shouldBe true
                back.reading().runner.currentWord shouldBe block.endWordIndex + 1
            }
        }
    }

    "la calibración no apunta ninguna sesión que retomar: no abre ninguna" {
        readerTest { rig ->
            val saved = SavedStateHandle()
            val vm = rig.viewModel(savedState = saved)
            vm.startCalibration()
            rig.settle()
            rig.compile(vm)

            vm.reading().calibration shouldBe true
            rig.sessions.all.shouldBeEmpty()
            saved.keys().shouldBeEmpty()
        }
    }

    "un salto hacia delante antes de matar el proceso deja la sesión retomada incompleta y sin medir (G18)" {
        readerTest { rig ->
            val text = rig.import(SHORT)
            val vm = rig.viewModel()
            rig.open(vm, text.id)
            rig.go(vm)
            rig.frames(vm, 2)
            rig.send(vm, ReaderIntent.ForwardSentence)
            rig.frames(vm, FRAMES)
            rig.send(vm, ReaderIntent.WentToBackground)
            val block = rig.sessions.blocks.single()
            withClue("el fragmento guarda sus extremos, y entre ellos hay palabras que no se vieron") {
                block.wordsPresented shouldBeLessThan block.endWordIndex - block.startWordIndex + 1
            }
            val session = rig.sessions.all.single()

            val next = rig.viewModel()
            rig.open(next, text.id, sessionId = session.id)
            next.reading().resumed shouldBe true
            rig.go(next)
            rig.toEnd(next)

            withClue("en memoria habría salido incompleta: que el sistema matara el proceso no la completa") {
                val closed = rig.sessions.all.single()
                closed.completed shouldBe false
                closed.excludedFromAnalysis shouldBe true
                val summary = next.uiState.value.shouldBeInstanceOf<ReaderUiState.Finished>().summary
                summary.completed shouldBe false
                summary.canMeasure shouldBe false
            }
        }
    }
})

/** Lo que está en pantalla, que tiene que ser una lectura. */
internal fun ReaderViewModel.reading(): ReaderUiState.Reading = uiState.value.shouldBeInstanceOf()

/**
 * Una lectura interrumpida para retomarla: presenta, sube un paso la velocidad, sigue y pasa a segundo
 * plano, que guarda el fragmento con la sesión abierta. Devuelve ese fragmento.
 */
private fun ReaderRig.interrupted(textId: String) = viewModel().let { vm ->
    open(vm, textId)
    go(vm)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.SpeedUp)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.WentToBackground)
    sessions.blocks.single()
}

/**
 * Una lectura del trozo [segmentId] abierta desde la ficha, interrumpida como [interrupted]: presenta un rato y
 * pasa a segundo plano, que guarda el fragmento con la sesión abierta. Devuelve la sesión.
 */
private fun ReaderRig.interruptedOn(
    textId: String,
    segmentId: String,
    guided: Boolean = false,
    levelId: Int? = null,
): SessionRecord = viewModel().let { vm ->
    open(vm, textId, segmentId = segmentId, guided = guided, levelId = levelId)
    go(vm)
    frames(vm, FRAMES)
    send(vm, ReaderIntent.WentToBackground)
    sessions.all.single().also { it.segmentId shouldBe segmentId }
}

/** Una lectura interrumpida, como [interrupted], cuya sesión es un sondeo (docs/04 §6.5). */
private suspend fun ReaderRig.probeInterrupted(textId: String): SessionRecord {
    interrupted(textId)
    val probe = sessions.all.single().copy(role = SessionRole.PROBE.name)
    sessions.update(probe)
    return probe
}

/**
 * La lectura recién medida sigue: la cuenta atrás acaba, presenta, y los fotogramas la mueven más allá
 * de [from]. Una lectura que no atendiera órdenes se quedaría en la cuenta atrás.
 */
private fun ReaderRig.readsOn(
    vm: ReaderViewModel,
    from: Int,
) {
    go(vm)
    vm.reading().phase shouldBe Phase.PRESENTING
    frames(vm, FRAMES)
    vm.reading().runner.currentWord shouldBeGreaterThan from
}

private const val DEFAULT_WPM = 250
private const val STEP = 25
private const val RAISED_MIN_WPM = 300
private const val FRAMES = 30
private const val FRAME_120HZ = 8_333_333L

/** El nivel 3 (docs/07 §6): dos palabras por fijación y guía 2. */
private const val LEVEL = 3
private const val LEVEL_GUIDE = 2
private const val LEVEL_WORDS = 2

/** Trozos de 100 a 200 palabras: el texto largo sale en varios. */
private val CHUNKED = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200)

internal const val SHORT =
    "El aprendizaje rápido requiere práctica deliberada. Hace falta, además, un entorno tranquilo.\n\n" +
        "La amplitud perceptiva es real pero limitada. ¿Se entrena? Solo en parte, y despacio."

private val PARAGRAPH = listOf(
    "Los lectores expertos no leen más deprisa porque muevan los ojos de otra manera, sino porque " +
        "reconocen antes las palabras y anticipan lo que viene. Esa ventaja se construye con años de " +
        "lectura variada, y ningún ejercicio aislado la sustituye.",
    "Cuando el texto es difícil, la velocidad baja sola: el lector vuelve atrás, relee una frase y " +
        "comprueba que ha entendido. Forzar el ritmo en esos momentos no ahorra tiempo, porque lo que " +
        "no se comprende hay que leerlo otra vez.",
    "Medir la comprensión junto a la velocidad es la única forma honesta de saber si un cambio " +
        "ayuda. Un número de palabras por minuto sin su comprensión al lado no dice nada de lo que " +
        "de verdad se ha leído.",
)

/** Seis párrafos de unas cuarenta palabras: con trozos de 100 a 200, al menos dos. */
internal val LONG = (0 until 6).joinToString("\n\n") { PARAGRAPH[it % PARAGRAPH.size] }
