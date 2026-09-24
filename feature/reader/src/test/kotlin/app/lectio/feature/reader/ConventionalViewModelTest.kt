package app.lectio.feature.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.DeviceContext
import app.lectio.domain.FatigueRepository
import app.lectio.domain.ImportPastedText
import app.lectio.domain.LevelRepository
import app.lectio.domain.PlannedStep
import app.lectio.domain.PlannedText
import app.lectio.domain.PrepareReading
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.RecordConventionalStep
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TrainingPlan
import app.lectio.domain.conventionalPage
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.feature.reader.conventional.ConventionalEvent
import app.lectio.feature.reader.conventional.ConventionalIntent
import app.lectio.feature.reader.conventional.ConventionalStepUseCases
import app.lectio.feature.reader.conventional.ConventionalUiState
import app.lectio.feature.reader.conventional.ConventionalUseCases
import app.lectio.feature.reader.conventional.ConventionalViewModel
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThan as shouldComeAfter
import io.kotest.matchers.floats.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **Modo 1** (`ConventionalViewModel`, docs/07 §2.4) de punta a punta: lo que hoy hace con la sesión,
 * el cronómetro y el marcapasos, fijado antes de partir el lector (fase 6).
 *
 * Con Robolectric porque el modo 1 se lee sobre páginas, y una página necesita la maquetación de
 * verdad (`PagedBlock` guarda un `TextLayoutResult`): no se puede construir sin medir. El resto es el
 * arnés de [ReaderRig]: los casos de uso de verdad sobre los puertos en memoria, el hilo principal en
 * un despachador de prueba, y el cronómetro sobre un reloj de mentira ([ConventionalRig.nanos]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConventionalViewModelTest {
    private val main = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun congelaLoQueElModoAplicaYAbreLaSesionAlMaquetarNoAntes() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        vm.start(text.id, segmentId = null, origin = SessionOrigin.FREE, paced = false)
        rig.settle()

        val snapshot = vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Measuring>().material.snapshot
        snapshot.pacerEnabled shouldBe false
        snapshot.pacerWpm.shouldBeNull()
        snapshot.guideLevel shouldBe GuideLevel.NONE.level
        snapshot.fixationsPerLine shouldBe 1
        snapshot.wordsPerFixation shouldBe 1
        rig.sessions.all.shouldBeEmpty()

        rig.measure(vm)
        val session = rig.sessions.all.single()
        session.isOpen shouldBe true
        session.mode shouldBe ReadingMode.CONVENTIONAL
        session.plannedBy shouldBe SessionOrigin.FREE
        // sin marcapasos no hay velocidad pedida: la pone quien lee (revisión de E)
        session.nominalWpm shouldBe 0
        val reading = vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Reading>()
        reading.page shouldBe 0
        reading.pageCount shouldBeGreaterThan 1
        reading.reachedEnd shouldBe false
        reading.pacer.shouldBeNull()
    }

    @Test
    fun heTerminadoSoloEnLaUltimaPaginaYConElTiempoDelCronometroSinElSegundoPlano() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)
        val session = rig.sessions.all.single()

        rig.nanos += 20 * SECOND
        rig.send(vm, ConventionalIntent.Finish)
        // antes de la última página no hay «he terminado»: lo que hay es salir
        rig.sessions.all.single().isOpen shouldBe true
        rig.events.shouldBeEmpty()

        val pages = vm.reading().pageCount
        repeat(pages - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        vm.reading().reachedEnd shouldBe true
        rig.nanos += 10 * SECOND
        rig.send(vm, ConventionalIntent.WentToBackground)
        rig.nanos += 300 * SECOND // una llamada: no es lectura
        rig.send(vm, ConventionalIntent.CameToForeground)
        rig.nanos += 30 * SECOND
        rig.send(vm, ConventionalIntent.Finish)

        val block = rig.sessions.blocks.single()
        block.activeMillis shouldBe 60_000L
        block.wordsPresented shouldBe text.wordCount
        block.startedAt shouldBe session.startedAt
        val closed = rig.sessions.all.single()
        closed.completed shouldBe true
        closed.activeMillis shouldBe 60_000L
        rig.events shouldContainExactly listOf(ConventionalEvent.Measure(session.id))
        // el cierre suma al perfil lo que cerró, en su transacción (SessionRepository.close): el cronómetro
        val profile = rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull()
        profile.totalSessions shouldBe 1
        profile.totalActiveMillis shouldBe 60_000L
        profile.totalWordsProcessed shouldBe text.wordCount
    }

    /**
     * El cronómetro es la medida de este modo y mide desde que la página **se ve**: `start()` se llama al
     * abrir, antes de emitir el estado y de construir el marcapasos —que trocea el texto entero—, y hasta
     * el primer fotograma lo que hay en pantalla es el indicador de carga.
     */
    @Test
    fun elCronometroEmpiezaEnElPrimerFotogramaEnQueLaPaginaSeDibuja() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)

        // entre abrir y el primer fotograma: maquetar el marcapasos, emitir el estado y trazar la página
        rig.nanos += 2 * SECOND
        rig.send(vm, ConventionalIntent.PageShown(rig.nanos))
        rig.nanos += 40 * SECOND
        val pages = vm.reading().pageCount
        repeat(pages - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.send(vm, ConventionalIntent.Finish)

        withClue("los dos segundos de antes del primer fotograma no son lectura") {
            rig.sessions.blocks.single().activeMillis shouldBe 40_000L
        }
    }

    @Test
    fun unSegundoAvisoDePaginaDibujadaNoAlargaNiAcortaLaMedida() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)

        rig.nanos += 2 * SECOND
        rig.send(vm, ConventionalIntent.PageShown(rig.nanos))
        rig.nanos += 30 * SECOND
        // otro fotograma más tarde (una recomposición): la medida no se reajusta dos veces
        rig.send(vm, ConventionalIntent.PageShown(rig.nanos))
        rig.nanos += 10 * SECOND
        val pages = vm.reading().pageCount
        repeat(pages - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.send(vm, ConventionalIntent.Finish)

        rig.sessions.blocks.single().activeMillis shouldBe 40_000L
    }

    @Test
    fun salirConLaLecturaEnMarchaPreguntaYCierraLaSesionIncompleta() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)

        rig.send(vm, ConventionalIntent.RequestExit)
        vm.reading().exitRequested shouldBe true
        rig.send(vm, ConventionalIntent.CancelExit)
        vm.reading().exitRequested shouldBe false
        rig.sessions.all.single().isOpen shouldBe true

        rig.send(vm, ConventionalIntent.RequestExit, ConventionalIntent.ConfirmExit)
        val closed = rig.sessions.all.single()
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        rig.sessions.blocks.shouldBeEmpty()
        rig.events shouldContainExactly listOf(ConventionalEvent.Exit)
    }

    @Test
    fun sinLecturaEnMarchaSalirNoPreguntaNiDejaSesion() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        vm.start(text.id, null, SessionOrigin.FREE, paced = false)
        rig.settle()

        rig.send(vm, ConventionalIntent.RequestExit)
        rig.sessions.all.shouldBeEmpty()
        rig.events shouldContainExactly listOf(ConventionalEvent.Exit)
    }

    @Test
    fun conMarcapasosEsOtroModoQueCongelaSuVelocidadYElSegundoPlanoLoPara() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id, paced = true)

        val session = rig.sessions.all.single()
        session.mode shouldBe ReadingMode.CONVENTIONAL_PACED
        session.nominalWpm shouldBe DEFAULT_WPM
        session.config.pacerEnabled shouldBe true
        session.config.pacerWpm shouldBe DEFAULT_WPM
        session.config.guideLevel shouldBe GuideLevel.ZONE.level
        val pacer = vm.reading().pacer.shouldNotBeNull()
        vm.reading().pacerRunning shouldBe true
        pacer.wpm shouldBe DEFAULT_WPM

        // el marcapasos avanza con los fotogramas, y el segundo plano lo para donde estaba
        rig.pacerFrames(vm, FRAMES)
        val elapsed = pacer.clock.elapsedNanos
        elapsed shouldBeGreaterThan 0L
        rig.send(vm, ConventionalIntent.WentToBackground)
        pacer.clock.pauseCount shouldBe 1
        rig.pacerFrames(vm, FRAMES)
        pacer.clock.elapsedNanos shouldBe elapsed
        rig.send(vm, ConventionalIntent.CameToForeground)
        rig.pacerFrames(vm, FRAMES)
        pacer.clock.elapsedNanos shouldBeGreaterThan elapsed

        // llegar al final no es terminar: quien lee puede seguir, el resalte ya no
        rig.send(vm, ConventionalIntent.PacerEnded)
        vm.reading().pacerRunning shouldBe false
        rig.sessions.all.single().isOpen shouldBe true
    }

    @Test
    fun laLineaBaseLeeElModo1SinMarcapasosLoPidaQuienLoPida() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id, origin = SessionOrigin.BASELINE, paced = true)

        val session = rig.sessions.all.single()
        session.mode shouldBe ReadingMode.CONVENTIONAL
        session.plannedBy shouldBe SessionOrigin.BASELINE
        session.config.pacerEnabled shouldBe false
        vm.reading().pacer.shouldBeNull()
    }

    @Test
    fun heTerminadoNoSePierdeSiNadieEscuchaEnEseMomento() = conventional { rig ->
        val text = rig.import(PAGES)
        // como tras recrearse la actividad: el ViewModel sigue y la ruta todavía no ha vuelto a escuchar
        val vm = rig.viewModel(collect = false)
        rig.open(vm, text.id)
        repeat(vm.reading().pageCount - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.send(vm, ConventionalIntent.Finish)
        val session = rig.sessions.all.single()
        session.completed shouldBe true

        rig.collect(vm)
        rig.settle()
        rig.events shouldContainExactly listOf(ConventionalEvent.Measure(session.id))
    }

    @Test
    fun unHeTerminadoDobleCierraLaSesionUnaSolaVez() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)
        repeat(vm.reading().pageCount - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }

        // un doble toque: el segundo llega con el primero guardando
        rig.send(vm, ConventionalIntent.Finish, ConventionalIntent.Finish)

        val session = rig.sessions.all.single()
        session.completed shouldBe true
        rig.sessions.blocks shouldHaveSize 1
        rig.events shouldContainExactly listOf(ConventionalEvent.Measure(session.id))
        rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalSessions shouldBe 1
    }

    @Test
    fun salirYTerminarALaVezEsSalir() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id)
        repeat(vm.reading().pageCount - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }

        // «he terminado» llega con la salida ya confirmada: la sesión ya se está cerrando incompleta
        rig.send(vm, ConventionalIntent.RequestExit, ConventionalIntent.ConfirmExit, ConventionalIntent.Finish)

        val closed = rig.sessions.all.single()
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        rig.sessions.blocks.shouldBeEmpty()
        rig.events shouldContainExactly listOf(ConventionalEvent.Exit)
        rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalSessions shouldBe 1
    }

    @Test
    fun elModo1DeUnPasoCierraElPasoYNoLaSesionYDicePasoHecho() = conventional { rig ->
        val text = rig.import(PAGES)
        val sessionId = rig.baselineLike(text.id)
        val vm = rig.viewModel()
        rig.openStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        val step = checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP))
        rig.sessions.all.map { it.id } shouldContainExactly listOf(sessionId)
        vm.reading().planned shouldBe true
        vm.reading().pacer.shouldBeNull()
        repeat(vm.reading().pageCount - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.send(vm, ConventionalIntent.RereadMark)
        rig.nanos += 45 * SECOND
        rig.send(vm, ConventionalIntent.Finish)

        val block = rig.sessions.blocks.single()
        block.stepIndex shouldBe CONVENTIONAL_STEP
        block.mode shouldBe ReadingMode.CONVENTIONAL
        block.activeMillis shouldBe 45_000L
        // el bloque empieza con la lectura, no con la sesión, que empezó antes
        block.startedAt shouldComeAfter checkNotNull(rig.sessions.get(sessionId)).startedAt
        rig.sessions.events.map { it.blockId } shouldContainExactly listOf(block.id)
        val done = checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP))
        done.status shouldBe StepStatus.DONE
        done.completed shouldBe true
        done.wordsPresented shouldBe checkNotNull(rig.texts.segment(checkNotNull(step.segmentId))).wordCount
        block.wordsPresented shouldBe done.wordsPresented
        checkNotNull(rig.sessions.get(sessionId)).isOpen shouldBe true
        rig.events shouldContainExactly listOf(ConventionalEvent.StepDone(sessionId))
        rig.profiles.get(SessionLifecycle.LOCAL_PROFILE).shouldNotBeNull().totalSessions shouldBe 0
    }

    /**
     * El modo 1 no guarda nada hasta «he terminado», así que sin esta marca una lectura abandonada a
     * medias no dejaba ningún rastro: la biblioteca decía que el texto no se había leído y la línea base
     * volvía a ofrecer un texto reservado ya visto (`PlanBaselineSession`).
     */
    @Test
    fun abrirLaLecturaDeUnPasoLoDejaEmpezadoAunqueSeSalgaSinTerminar() = conventional { rig ->
        val text = rig.import(PAGES)
        val sessionId = rig.baselineLike(text.id)
        rig.device = rig.device.copy(displayRefreshHz = 120f)
        val vm = rig.viewModel()
        rig.openStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        val opened = checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP)).startedAt.shouldNotBeNull()
        withClue("la marca va después de noteStepDevice, que mira si es la primera lectura de la sesión") {
            checkNotNull(rig.sessions.get(sessionId)).displayRefreshHz shouldBe 120f
        }

        rig.send(vm, ConventionalIntent.RequestExit, ConventionalIntent.ConfirmExit)

        val after = checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP))
        withClue("el texto se vio: el paso queda empezado, pendiente y sin nada más guardado") {
            after.startedAt shouldBe opened
            after.status shouldBe StepStatus.PENDING
            after.completed shouldBe false
        }
        rig.sessions.blocks.shouldBeEmpty()
    }

    @Test
    fun salirDeUnPasoDelModo1CierraLaSesionEnteraYDejaElPasoComoEstaba() = conventional { rig ->
        val text = rig.import(PAGES)
        val sessionId = rig.baselineLike(text.id)
        val vm = rig.viewModel()
        rig.openStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        rig.send(vm, ConventionalIntent.RequestExit, ConventionalIntent.ConfirmExit, ConventionalIntent.Finish)

        rig.sessions.blocks.shouldBeEmpty()
        checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP)).status shouldBe StepStatus.PENDING
        val closed = checkNotNull(rig.sessions.get(sessionId))
        closed.isOpen shouldBe false
        closed.completed shouldBe false
        rig.events shouldContainExactly listOf(ConventionalEvent.Exit)
    }

    @Test
    fun enDosColumnasCongelaColumnCount2YMideComoElModo1() = conventional { rig ->
        val text = rig.import(PAGES)
        val single = rig.viewModel(collect = false).also { rig.open(it, text.id) }.reading()

        val vm = rig.viewModel()
        vm.start(text.id, segmentId = null, origin = SessionOrigin.FREE, paced = false, columns = 2)
        rig.settle()
        val snapshot = vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Measuring>().material.snapshot
        snapshot.columnCount shouldBe 2
        withClue("lo demás, como en una columna: una fijación por renglón, guía 0 y sin marcapasos") {
            snapshot shouldBe rig.sessions.all.first().config.copy(columnCount = 2)
        }
        rig.measure(vm)

        val reading = vm.reading()
        reading.block.paged.columns shouldBe 2
        reading.block.geometry.columns shouldBe 2
        withClue("dos columnas estrechas: cada una, algo menos de la mitad de la de una columna") {
            (reading.block.geometry.columnWidth * 2) shouldBeLessThan single.block.geometry.columnWidth
        }
        val session = rig.sessions.all.last()
        session.mode shouldBe ReadingMode.CONVENTIONAL
        session.config.columnCount shouldBe 2

        // la marca de relectura dice la primera palabra de la página a la vista, que abre su columna izquierda
        rig.send(vm, ConventionalIntent.TurnPage(+1))
        rig.send(vm, ConventionalIntent.RereadMark)
        repeat(vm.reading().pageCount) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.nanos += 50 * SECOND
        rig.send(vm, ConventionalIntent.Finish)

        val block = rig.sessions.blocks.single()
        block.activeMillis shouldBe 50_000L
        block.wordsPresented shouldBe text.wordCount
        val mark = rig.sessions.events.single()
        val items = reading.block.items
        val firstOnPage1 = (0 until items.size).first { reading.block.zones.page[it] == 1 && items.wordsIn[it] > 0 }
        mark.wordIndex shouldBe items.wordIndex[firstOnPage1]
        rig.sessions.all.last().completed shouldBe true
        rig.events shouldContainExactly listOf(ConventionalEvent.Measure(session.id))
    }

    @Test
    fun laLineaBaseLeeEnUnaColumnaLaPidaQuienLaPida() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id, origin = SessionOrigin.BASELINE, columns = 2)
        rig.sessions.all.single().config.columnCount shouldBe 1
        vm.reading().block.paged.columns shouldBe 1
    }

    @Test
    fun enDosColumnasNoHayMarcapasosAunqueSePida() = conventional { rig ->
        val text = rig.import(PAGES)
        val vm = rig.viewModel()
        rig.open(vm, text.id, paced = true, columns = 2)

        // con marcapasos sería CONVENTIONAL_PACED, en el bucket del modo 5 del programa y quizá un sondeo
        val session = rig.sessions.all.single()
        session.mode shouldBe ReadingMode.CONVENTIONAL
        session.role shouldBe SessionRole.STANDARD.name
        session.nominalWpm shouldBe 0
        session.config.columnCount shouldBe 2
        (session.config.pacerEnabled to session.config.pacerWpm) shouldBe (false to null)
        vm.reading().pacer.shouldBeNull()
    }

    @Test
    fun elDispositivoDeUnPasoDelModo1VaALaSesionComoEnElLector() = conventional { rig ->
        val text = rig.import(PAGES)
        // «Entrenar» o la línea base la empiezan sin ahorro de batería y sin pedir el modo de más refresco
        val sessionId = rig.baselineLike(text.id)
        rig.device = rig.device.copy(powerSaveActive = true, displayRefreshHz = 120f)
        val vm = rig.viewModel()
        rig.openStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        val session = checkNotNull(rig.sessions.get(sessionId))
        session.powerSaveActive shouldBe true
        withClue("es la primera lectura de la sesión: la fila toma el refresco de la pantalla que presenta") {
            session.displayRefreshHz shouldBe 120f
        }
        repeat(vm.reading().pageCount - 1) { rig.send(vm, ConventionalIntent.TurnPage(+1)) }
        rig.nanos += 45 * SECOND
        rig.send(vm, ConventionalIntent.Finish)
        val done = checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP))
        (done.status to done.completed) shouldBe (StepStatus.DONE to true)
        withClue("con la sesión marcada, el paso queda fuera del análisis (docs/fase-6-diseno.md §5)") {
            done.excludedFromAnalysis shouldBe true
        }
    }

    @Test
    fun unPasoQueNoEsDelModo1NoSeLeeEnSuPantalla() = conventional { rig ->
        val text = rig.import(PAGES)
        val sessionId = rig.baselineLike(text.id, mode = ReadingMode.RSVP) { it }
        val vm = rig.viewModel()
        rig.startStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Failed>()
        rig.sessions.blocks.shouldBeEmpty()
        checkNotNull(rig.sessions.step(sessionId, CONVENTIONAL_STEP)).status shouldBe StepStatus.PENDING
        checkNotNull(rig.sessions.get(sessionId)).isOpen shouldBe true
    }

    @Test
    fun unPasoDelModo1ConElMarcapasosCongeladoNoSeLee() = conventional { rig ->
        val text = rig.import(PAGES)
        // una condición de control con marcapasos no es una condición de control (docs/10 §54d)
        val sessionId = rig.baselineLike(text.id) { it.conventionalPage(pacerWpm = 300) }
        val vm = rig.viewModel()
        rig.startStep(vm, text.id, sessionId, CONVENTIONAL_STEP)

        vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Failed>()
        rig.sessions.blocks.shouldBeEmpty()
        checkNotNull(rig.sessions.get(sessionId)).isOpen shouldBe true
    }

    private fun conventional(body: suspend CoroutineScope.(ConventionalRig) -> Unit) =
        runTest(main) { body(ConventionalRig(this)) }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val DEFAULT_WPM = 250
        const val FRAMES = 20

        /** Unas setecientas palabras: varias páginas en la pantalla del test. */
        val PAGES = (1..3).joinToString("\n\n") { LONG }

        /** El paso del modo 1 de la sesión con plan de [ConventionalRig.baselineLike]. */
        const val CONVENTIONAL_STEP = 0
    }
}

/**
 * El arnés del modo 1: el de [ReaderRig] con lo que este modo tiene de propio, que es maquetar en
 * páginas de verdad ([measure]) y un cronómetro que el test mueve a mano ([nanos]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
private class ConventionalRig(
    private val test: TestScope,
    prefs: UserPreferences = UserPreferences(),
) {
    val texts = MemoryTexts()
    val profiles = MemoryProfiles()
    val sessions = MemorySessions(profiles)
    val settings = MemorySettings(prefs)
    val clock = TickingClock()
    private val profile = SpanishProfile()
    private val ids = CountingIds("s")
    private val blockIds = CountingIds("b")
    private val textIds = CountingIds("t")
    private val lifecycle = SessionLifecycle(sessions, clock, ids)

    /** Empieza sesiones con plan como «Entrenar» o la línea base (`StartTrainingSession`). */
    val startTraining = StartTrainingSession(sessions, clock, ids)

    /** El dispositivo que la ruta pasaría al maquetar: 60 Hz y sin ahorro de batería. */
    var device = DeviceContext("rig", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)
    val events = mutableListOf<ConventionalEvent>()

    /** Lo que devuelve `System.nanoTime` para el cronómetro. */
    var nanos = 7_000_000_000L
    private var frameTime = 5_000_000_000L

    fun viewModel(collect: Boolean = true): ConventionalViewModel {
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), NoAdaptiveState(), untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings, clock, CountingIds("u"),
        )
        val prepare = PrepareReading(texts, settings, profile, SeedSource { ReaderRig.SEED })
        val use = ConventionalUseCases(
            prepare = prepare,
            lifecycle = lifecycle,
            record = RecordConventionalBlock(sessions, blockIds, clock),
            suggestedStart = SuggestedStart(NoAdaptiveState(), settings, ApplyPendingOutcomes(sessions, apply)),
            steps = ConventionalStepUseCases(
                sessions = sessions,
                prepare = PrepareStepReading(sessions, prepare),
                record = RecordConventionalStep(sessions, texts, blockIds, clock),
                abandon = AbandonTrainingSession(sessions, lifecycle),
            ),
        )
        val vm = ConventionalViewModel(use, clock, nanoTime = { nanos })
        if (collect) collect(vm)
        return vm
    }

    /** La ruta escucha los eventos mientras está en pantalla. */
    fun collect(vm: ConventionalViewModel) {
        test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) {
            vm.events.collect { events += it }
        }
    }

    suspend fun import(content: String) =
        ImportPastedText(texts, settings, profile, clock, textIds)("Texto", content, TextGenre.DIVULGACION).text

    fun open(
        vm: ConventionalViewModel,
        textId: String,
        origin: SessionOrigin = SessionOrigin.FREE,
        paced: Boolean = false,
        columns: Int = 1,
    ) {
        vm.start(textId, segmentId = null, origin = origin, paced = paced, columns = columns)
        settle()
        measure(vm)
    }

    /**
     * Lo que hace la ruta al abrir un paso del modo 1 de una sesión con plan: la navegación trae el texto
     * del paso, pero lo que se lee lo dice el paso.
     */
    fun openStep(
        vm: ConventionalViewModel,
        textId: String,
        sessionId: String,
        stepIndex: Int,
    ) {
        startStep(vm, textId, sessionId, stepIndex)
        measure(vm)
    }

    /** Arrancar la pantalla sobre un paso, sin maquetar: lo que sale de preparar el paso. */
    fun startStep(
        vm: ConventionalViewModel,
        textId: String,
        sessionId: String,
        stepIndex: Int,
    ) {
        vm.start(textId, null, SessionOrigin.FREE, paced = false, sessionId = sessionId, stepIndex = stepIndex)
        settle()
    }

    /** Lo que hace la ruta: maquetar el material en páginas con el tamaño de la pantalla y devolverlo. */
    fun measure(vm: ConventionalViewModel) {
        val m = vm.uiState.value.shouldBeInstanceOf<ConventionalUiState.Measuring>().material
        vm.onMeasured(measuredPages(m), device)
        settle()
    }

    /** Fotogramas del marcapasos, como el bucle de la pantalla mientras corre. */
    fun pacerFrames(
        vm: ConventionalViewModel,
        n: Int,
    ) {
        val pacer = vm.reading().pacer ?: return
        repeat(n) {
            pacer.clock.onFrame(frameTime)
            frameTime += pacer.frameNanos
        }
    }

    fun send(
        vm: ConventionalViewModel,
        vararg intents: ConventionalIntent,
    ) {
        intents.forEach(vm::onIntent)
        settle()
    }

    fun settle() = test.advanceUntilIdle()

    /**
     * Una sesión con plan con la forma de la línea base (docs/fase-6-diseno.md §3.3), empezada como la
     * empieza el perfil: el primer trozo de [textId] en el modo 1 —con la configuración que el plan le
     * congela, `conventionalPage`— y sus preguntas. **Sin paso del nivel**: una línea base no tiene
     * ninguno, porque se mide antes de entrenar y no cuenta para ningún nivel (docs/10 §83b). Devuelve su
     * id. Con [mode] y [frozen], el primer paso es otro modo o congela otra cosa: lo que la pantalla del
     * modo 1 no tiene que leer.
     */
    suspend fun baselineLike(
        textId: String,
        mode: ReadingMode = ReadingMode.CONVENTIONAL,
        frozen: (SessionConfigSnapshot) -> SessionConfigSnapshot = { it.conventionalPage(pacerWpm = null) },
    ): String {
        val prefs = settings.current.coherent()
        val plain = SessionConfigSnapshot.of(prefs, "NONE", orpAbSeed = null)
        suspend fun read(id: String) = PlannedText(
            text = checkNotNull(texts.get(id)),
            segment = texts.segments(id, SegmentKind.CHUNK).first(),
            chunkPosition = null,
        )
        val steps = listOf(
            PlannedStep(
                index = 0,
                kind = SessionStepRecord.kindFor(mode),
                mode = mode,
                plannedMillis = 60_000L,
                config = frozen(plain),
                reading = read(textId),
            ),
            PlannedStep(
                index = 1,
                kind = BlockKind.TEST,
                mode = ReadingMode.COMPREHENSION_TEST,
                plannedMillis = 60_000L,
                config = plain,
                aboutStepIndex = 0,
                delayBucket = DelayBucket.IMMEDIATE,
                questionCount = 10,
            ),
        )
        return startTraining(TrainingPlan.Ready(SessionPlanKind.BASELINE, LevelTable()[1], steps), device)
    }
}

private fun ConventionalViewModel.reading(): ConventionalUiState.Reading = uiState.value.shouldBeInstanceOf()
