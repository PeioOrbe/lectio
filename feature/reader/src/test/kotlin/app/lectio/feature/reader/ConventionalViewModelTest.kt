package app.lectio.feature.reader

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.DeviceContext
import app.lectio.domain.FatigueRepository
import app.lectio.domain.ImportPastedText
import app.lectio.domain.LevelRepository
import app.lectio.domain.PrepareReading
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RecordConventionalBlock
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SuggestedStart
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.feature.reader.conventional.ConventionalEvent
import app.lectio.feature.reader.conventional.ConventionalIntent
import app.lectio.feature.reader.conventional.ConventionalUiState
import app.lectio.feature.reader.conventional.ConventionalUseCases
import app.lectio.feature.reader.conventional.ConventionalViewModel
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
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

    private fun conventional(body: suspend CoroutineScope.(ConventionalRig) -> Unit) =
        runTest(main) { body(ConventionalRig(this)) }

    private companion object {
        const val SECOND = 1_000_000_000L
        const val DEFAULT_WPM = 250
        const val FRAMES = 20

        /** Unas setecientas palabras: varias páginas en la pantalla del test. */
        val PAGES = (1..3).joinToString("\n\n") { LONG }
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
    val device = DeviceContext("rig", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)
    val events = mutableListOf<ConventionalEvent>()

    /** Lo que devuelve `System.nanoTime` para el cronómetro. */
    var nanos = 7_000_000_000L
    private var frameTime = 5_000_000_000L

    fun viewModel(collect: Boolean = true): ConventionalViewModel {
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), NoAdaptiveState(), untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings, clock, CountingIds("u"),
        )
        val use = ConventionalUseCases(
            prepare = PrepareReading(texts, settings, profile, SeedSource { ReaderRig.SEED }),
            lifecycle = SessionLifecycle(sessions, clock, ids),
            record = RecordConventionalBlock(sessions, blockIds, clock),
            suggestedStart = SuggestedStart(NoAdaptiveState(), settings, ApplyPendingOutcomes(sessions, apply)),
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
    ) {
        vm.start(textId, segmentId = null, origin = origin, paced = paced)
        settle()
        measure(vm)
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
}

private fun ConventionalViewModel.reading(): ConventionalUiState.Reading = uiState.value.shouldBeInstanceOf()
