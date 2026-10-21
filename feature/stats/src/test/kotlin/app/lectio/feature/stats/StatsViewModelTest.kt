package app.lectio.feature.stats

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.GenreFamily
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.DashboardRepository
import app.lectio.domain.DrillRepository
import app.lectio.domain.ElapsedProbe
import app.lectio.domain.FatigueRepository
import app.lectio.domain.LoadRetentionCard
import app.lectio.domain.ObserveComprehensionChart
import app.lectio.domain.ObserveDrillCards
import app.lectio.domain.ObserveGenreHeatMap
import app.lectio.domain.ObserveReadingCards
import app.lectio.domain.ObserveSustainableSeries
import app.lectio.domain.ProfileRepository
import app.lectio.domain.RetentionCurvePoint
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SustainableSeriesCard
import app.lectio.domain.TextRepository
import app.lectio.domain.TimedScoringAnswer
import app.lectio.domain.VolumeCard
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El cableado de la pantalla desde los puertos: las estadísticas por sesión (docs/03 §2.4 y docs/04 §6.6) y
 * el panel de docs/07 §8.1–8.2.
 *
 * Los seis casos de uso del panel son clases y se construyen **de verdad**, con puertos falsos: lo que se
 * prueba aquí no es su agregación —eso es de `:domain`— sino lo que este fichero sí decide, y que es donde
 * P1 se juega algo: que una sección que **no se ha leído** no se confunda con una vacía, que una que
 * **falló** no se confunda con ninguna de las dos, y que un fallo de una mitad no se lleve la otra.
 *
 * Con Robolectric porque el ViewModel registra los fallos con `android.util.Log`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class StatsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun lasMediasSalenDeLosPasosYLosDeUnaSesionDeUnTextoNoSeLeen() = runTest(dispatcher) {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.FULL, wpm = 298.0)
        val reading = StatsFixtures.session("a", wpm = 420.0, comprehension = 0.9)
        val sessions = Sessions(MutableStateFlow(listOf(reading, plan)), mapOf("p" to StatsFixtures.fullSteps("p")))
        val viewModel = viewModel(sessions)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        state.loading shouldBe false
        state.summary.sessions shouldBe 2
        state.summary.total shouldBe 6
        state.summary.hasPlans shouldBe true
        withClue("el RSVP: la sesión de un texto; el primero del par, de tres ítems, va en recuento (G51)") {
            state.summary.byMode.single { it.mode == ReadingMode.RSVP }.measured shouldBe 1
            state.summary.counted.map { it.mode } shouldContainExactly listOf(ReadingMode.RSVP, ReadingMode.RSVP_ORP)
        }
        state.sessions.single { it.id == "p" }.mode shouldBe ReadingMode.GUIDED_FIXATIONS
        state.drills.map { it.type } shouldContainExactly listOf(DrillType.VISUAL_FIELD)
        withClue("los pasos de la sesión de un texto no se piden: su espejo es su fila") {
            sessions.stepReads shouldContainExactly listOf("p")
        }
    }

    /**
     * Una lectura en páginas (G578) no es una sesión de las estadísticas: ni fila en la lista ni sesión en el
     * recuento, ni lectura «sin medir» en el resumen. Sin la puerta, cada trozo leído a gusto sería una fila
     * más y una lectura sin comprensión más, como si se hubiera dejado de medir algo que nadie intentó medir.
     */
    @Test
    fun lasLecturasEnPaginasNoSonSesionesDeLasEstadisticas() = runTest(dispatcher) {
        val reading = StatsFixtures.session("a", wpm = 420.0, comprehension = 0.9)
        val pages = StatsFixtures.session("pag", mode = ReadingMode.COMFORT, comprehension = null, excluded = true)
        val sessions = Sessions(MutableStateFlow(listOf(reading, pages)), emptyMap())
        val viewModel = viewModel(sessions)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        state.sessions.map { it.id } shouldContainExactly listOf("a")
        state.summary.sessions shouldBe 1
        withClue("tampoco es una lectura sin medir del resumen") { state.summary.total shouldBe 1 }
    }

    @Test
    fun losPasosDeUnaSesionCerradaSeLeenUnaVez() = runTest(dispatcher) {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.SHORT)
        val all = MutableStateFlow(listOf(plan))
        val sessions = Sessions(all, mapOf("p" to StatsFixtures.fullSteps("p")))
        val viewModel = viewModel(sessions)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        all.value = listOf(plan, StatsFixtures.session("b"))
        advanceUntilIdle()

        viewModel.uiState.value.summary.sessions shouldBe 2
        sessions.stepReads shouldContainExactly listOf("p")
    }

    /**
     * La pantalla empieza en el panel, y **el panel sobrevive a que las sesiones no se puedan leer**: son dos
     * mitades con dos consultas, y antes un fallo de Room dejaba la pantalla entera en blanco.
     */
    @Test
    fun siLosPasosNoSePuedenLeerSeDiceYElPanelSigueEnPie() = runTest(dispatcher) {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.FULL)
        val sessions = Sessions(MutableStateFlow(listOf(plan)), emptyMap(), broken = true)
        val viewModel = viewModel(sessions)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        state.tab shouldBe StatsTab.DASHBOARD
        state.failed shouldBe true
        state.sessions.shouldBeEmpty()
        withClue("el panel lee otro puerto: su gráfico se leyó, y lo que dice es que no hay nada que dibujar") {
            state.dashboard.chart.shouldBeInstanceOf<DashboardSection.Ready<*>>()
            state.dashboard.hasNothingYet shouldBe true
        }
    }

    /**
     * Sin nada guardado, el panel dice **«todavía no hay nada que dibujar»** y no «no se pudo leer», y la
     * serie de la sostenible dice que no hay bucket del que enseñarla —que no es `NoData`, que afirma algo de
     * un bucket concreto—. Las dos ramas están aquí porque las dos son afirmaciones, y confundirlas es G315.
     *
     * **Y el panel no está entero hasta que la ruta pide la retención**, que es lo único del panel que no es
     * un flujo (`LoadRetentionCard`: su censo necesita un instante). Las dos cosas se comprueban en este
     * orden y no a la vez, porque antes se afirmaban las dos juntas y no podían ser verdad las dos: sin
     * pedirla, la retención está sin leer y `loading` lo dice. Lo que **sí** se puede afirmar sin ella es lo
     * que ya se leyó, y eso es lo que la tarjeta de «por dónde empezar» necesita.
     */
    @Test
    fun recienInstaladoElPanelDiceQueNoHayNadaYNoQueNoSePudoLeer() = runTest(dispatcher) {
        val viewModel = viewModel(Sessions(MutableStateFlow(emptyList()), emptyMap()))
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val beforeAsking = viewModel.uiState.value.dashboard
        withClue("la retención no es un flujo: hasta que la ruta la pide sigue sin leerse, que no es vacía") {
            beforeAsking.retention shouldBe DashboardSection.Loading
            beforeAsking.loading shouldBe true
        }
        withClue("y eso no impide afirmar lo que ya se leyó: de los grupos no hay nada que dibujar") {
            beforeAsking.hasNothingYet shouldBe true
        }

        // lo que hace la ruta al pasar la pantalla a primer plano (`StatsRoute`)
        viewModel.refreshRetention()
        advanceUntilIdle()

        val panel = viewModel.uiState.value.dashboard
        withClue("con las seis leídas el panel ya no se está leyendo, y lo que enseña es que no hay nada") {
            panel.loading shouldBe false
            panel.retention.shouldBeInstanceOf<DashboardSection.Ready<*>>()
        }
        panel.hasNothingYet shouldBe true
        withClue("sin ningún bucket elegido la serie es Ready(null): no hay bucket, no «ese bucket no dejó serie»") {
            panel.sustainable shouldBe DashboardSection.Ready<SustainableSeriesCard?>(null)
        }
        withClue("las dieciséis celdas están siempre, vacías (docs/07 §8.2)") {
            panel.heatMap.readyOrNull?.size shouldBe BUCKET_COUNT
        }
        withClue("sin fila de perfil, «Volumen» no son tres ceros") {
            panel.cards.readyOrNull?.volume shouldBe VolumeCard.NoProfile
        }
    }

    /** Pedida la curva de olvido, la sección pasa a leída; si la lectura falla, a «no se pudo leer». */
    @Test
    fun laCurvaDeOlvidoSePideYUnFalloSeDiceSinLlevarseElProceso() = runTest(dispatcher) {
        val sessions = Sessions(MutableStateFlow(emptyList()), emptyMap())
        val broken = Retention(broken = true)
        val viewModel = viewModel(sessions, retention = broken)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.refreshRetention()
        advanceUntilIdle()
        viewModel.uiState.value.dashboard.retention shouldBe DashboardSection.Failed

        val good = viewModel(sessions)
        backgroundScope.launch { good.uiState.collect {} }
        good.refreshRetention()
        advanceUntilIdle()
        withClue("las cuatro ventanas están siempre, pedidas o no (docs/07 §8.2)") {
            good.uiState.value.dashboard.retention.readyOrNull?.windows?.size shouldBe RETENTION_ROWS
        }
    }

    /** Una sección que no se puede leer **no** se cuenta como vacía: el mapa de calor falla y lo dice. */
    @Test
    fun unaSeccionQueFallaNoSeEnsenaComoVacia() = runTest(dispatcher) {
        val sessions = Sessions(MutableStateFlow(emptyList()), emptyMap())
        val viewModel = viewModel(sessions, adaptive = Adaptive(broken = true))
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val panel = viewModel.uiState.value.dashboard
        panel.heatMap shouldBe DashboardSection.Failed
        withClue("y el gráfico también lo lee, así que tampoco puede decir que no hay nada que dibujar") {
            panel.chart shouldBe DashboardSection.Failed
            panel.hasNothingYet shouldBe false
        }
    }

    /**
     * **La pestaña de sesiones no espera al panel.** Las dos mitades salen de dos consultas distintas, y el
     * panel es un `combine` de cinco flujos, uno de los cuales ajusta una curva iterativa: mientras a uno le
     * falte emitir, el `combine` de arriba no emitía nada y tocar «Sesiones» dejaba el área en blanco con las
     * sesiones ya leídas.
     */
    @Test
    fun lasSesionesNoEsperanAQueElPanelEsteEntero() = runTest(dispatcher) {
        val session = StatsFixtures.session("a", wpm = 420.0, comprehension = 0.9)
        val sessions = Sessions(MutableStateFlow(listOf(session)), emptyMap())
        val viewModel = viewModel(sessions, adaptive = Adaptive(silent = true))
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        val state = viewModel.uiState.value
        withClue("las sesiones están: su mitad ya se leyó") {
            state.loading shouldBe false
            state.sessions.map { it.id } shouldContainExactly listOf("a")
        }
        withClue("y el panel dice que se está leyendo, que es lo que le pasa: no se finge leído ni vacío") {
            state.dashboard.loading shouldBe true
            state.dashboard.chart shouldBe DashboardSection.Loading
        }
    }

    /**
     * **Con qué mitad se abre lo dice el destino** (docs/07 §7.4 y §8): «Ver detalle» del resumen pregunta por
     * **esa** sesión y abre la de sesiones; contestarle con el panel del grupo con más observaciones era
     * contestar otra pregunta. Y se pone una sola vez: una rotación vuelve a entrar en composición con este
     * mismo ViewModel, y no puede devolver al lector a la mitad de la que vino.
     */
    @Test
    fun elDestinoDiceConQueMitadSeAbreYUnaRotacionNoLaDevuelve() = runTest(dispatcher) {
        val viewModel = viewModel(Sessions(MutableStateFlow(emptyList()), emptyMap()))
        backgroundScope.launch { viewModel.uiState.collect {} }
        viewModel.openAt(StatsTab.SESSIONS)
        advanceUntilIdle()
        viewModel.uiState.value.tab shouldBe StatsTab.SESSIONS

        viewModel.onIntent(StatsIntent.SelectTab(StatsTab.DASHBOARD))
        // la ruta vuelve a entrar en composición con el mismo ViewModel: una rotación
        viewModel.openAt(StatsTab.SESSIONS)
        advanceUntilIdle()
        withClue("la de partida se pone una vez; después manda la que tocó el lector") {
            viewModel.uiState.value.tab shouldBe StatsTab.DASHBOARD
        }
    }

    /** El selector y la pestaña son estado de la pantalla, y cada uno mueve solo lo suyo. */
    @Test
    fun elSelectorPideOtroBucketYLaPestanaNoTocaLaPeticion() = runTest(dispatcher) {
        val viewModel = viewModel(Sessions(MutableStateFlow(emptyList()), emptyMap()))
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.onIntent(StatsIntent.SelectTab(StatsTab.SESSIONS))
        viewModel.onIntent(StatsIntent.ShowPreviousCurve(PREVIOUS))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        state.tab shouldBe StatsTab.SESSIONS
        state.dashboard.previousObservations shouldBe PREVIOUS

        viewModel.onIntent(StatsIntent.SelectBucket(BUCKET))
        advanceUntilIdle()
        withClue("cambiar de bucket no quita la curva superpuesta: es del bucket que se esté mirando") {
            viewModel.uiState.value.dashboard.previousObservations shouldBe PREVIOUS
        }
    }

    // --- el montaje ---

    private fun viewModel(
        sessions: Sessions,
        adaptive: AdaptiveRepository = Adaptive(),
        retention: RetentionRepository = Retention(),
    ): StatsViewModel {
        val dashboard = Dashboard()
        val settings = Settings()
        return StatsViewModel(
            sessions = sessions,
            texts = Texts(),
            drills = Drills(),
            chart = ObserveComprehensionChart(dashboard, sessions, adaptive, settings),
            sustainableSeries = ObserveSustainableSeries(adaptive, settings),
            genreHeatMap = ObserveGenreHeatMap(adaptive, settings),
            readingCards = ObserveReadingCards(dashboard, sessions, Fatigue(), Profiles()),
            drillCards = ObserveDrillCards(dashboard, sessions, Drills()),
            retentionCard = LoadRetentionCard(dashboard, sessions, retention),
            clock = Clock.fixed(NOW, ZoneOffset.UTC),
        )
    }

    /** Las sesiones, al día, y los pasos de las que tienen plan; cuenta qué pasos se piden. */
    private class Sessions(
        private val all: Flow<List<SessionRecord>>,
        private val steps: Map<String, List<SessionStepRecord>>,
        private val broken: Boolean = false,
    ) : SessionRepository by untouched<SessionRepository>() {
        val stepReads = mutableListOf<String>()

        override fun observeAll(): Flow<List<SessionRecord>> = all

        override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> {
            if (broken) error("la base no abre")
            stepReads += sessionId
            return steps[sessionId].orEmpty()
        }
    }

    private class Texts : TextRepository by untouched<TextRepository>() {
        override fun observeAll(): Flow<List<TextRecord>> = flowOf(emptyList())
    }

    /** Una pasada del campo visual y nada más. */
    private class Drills : DrillRepository by untouched<DrillRepository>() {
        override fun observeHistory(type: DrillType): Flow<List<DrillResultRecord>> {
            val field = type == DrillType.VISUAL_FIELD
            return flowOf(if (field) listOf(StatsFixtures.pass(DrillType.VISUAL_FIELD, 3.5, 1)) else emptyList())
        }
    }

    /** El puerto del panel: sin pasos propios y sin respuestas de retención. */
    private class Dashboard : DashboardRepository by untouched<DashboardRepository>() {
        override fun observeSteps(): Flow<List<SessionStepRecord>> = flowOf(emptyList())

        override fun observeUnscheduledRetentionAnswers(): Flow<List<TimedScoringAnswer>> = flowOf(emptyList())
    }

    /**
     * El adaptativo sin ningún estado; con [broken], una consulta que no se puede leer; con [silent], una que
     * no llega a emitir nunca —el gráfico y el mapa de calor se quedan sin leer, y el panel entero con ellos—.
     */
    private class Adaptive(
        private val broken: Boolean = false,
        private val silent: Boolean = false,
    ) : AdaptiveRepository by untouched<AdaptiveRepository>() {
        override fun observeStates(): Flow<List<AdaptiveStateRecord>> = when {
            broken -> flow { error("la base no abre") }
            silent -> flow { awaitCancellation() }
            else -> flowOf(emptyList())
        }

        override fun observeUpdates(bucket: AdaptiveBucket): Flow<List<AdaptiveUpdateRecord>> = flowOf(emptyList())

        override suspend fun observedUpdatesOf(
            bucket: AdaptiveBucket,
            limit: Int,
        ): List<AdaptiveUpdateRecord> = emptyList()
    }

    /** Las sondas: ninguna respondida y ninguna cita vencida; con [broken], la consulta del censo falla. */
    private class Retention(
        private val broken: Boolean = false,
    ) : RetentionRepository by untouched<RetentionRepository>() {
        override fun observeCurvePoints(): Flow<List<RetentionCurvePoint>> = flowOf(emptyList())

        override suspend fun elapsedProbes(
            asOf: Instant,
            since: Instant?,
            limit: Int,
        ): List<ElapsedProbe> = if (broken) error("la base no abre") else emptyList()
    }

    private class Settings : SettingsRepository by untouched<SettingsRepository>() {
        override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())
    }

    private class Fatigue : FatigueRepository by untouched<FatigueRepository>() {
        override fun observeAll(): Flow<List<FatigueReportRecord>> = flowOf(emptyList())
    }

    /** Sin fila de perfil: «Volumen» no puede leer sus totales, y eso no son tres ceros. */
    private class Profiles : ProfileRepository by untouched<ProfileRepository>() {
        override fun observe(id: String): Flow<UserProfileRecord?> = flowOf(null)
    }

    private companion object {
        val NOW: Instant = Instant.parse("2026-09-26T09:00:00Z")

        val BUCKET = AdaptiveBucket("local", ModeFamily.WORD_BY_WORD, GenreFamily.INFORMATIVE)

        /** Los dieciséis de docs/10 §92b: cuatro familias de modo × cuatro de género. */
        const val BUCKET_COUNT = 16

        /** Cuatro ventanas, y las dos con cita partidas en dentro y fuera de plazo (docs/07 §8.2). */
        const val RETENTION_ROWS = 6

        const val PREVIOUS = 20
    }
}

/** Un puerto que el caso no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el caso no llega a usarlo") } as T
