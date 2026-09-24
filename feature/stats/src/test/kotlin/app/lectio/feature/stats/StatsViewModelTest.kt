package app.lectio.feature.stats

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.domain.DrillRepository
import app.lectio.domain.SessionRepository
import app.lectio.domain.TextRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.lang.reflect.Proxy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
 * Las estadísticas desde los puertos (docs/fase-6-diseno.md §2 y §5): los pasos de una sesión con plan se
 * leen de la base una vez, los de una sesión de un texto no se leen (su paso 0 es su espejo), las medias
 * salen de las lecturas, los ejercicios del historial de cada uno, y un fallo de lectura se dice.
 *
 * Con Robolectric porque el ViewModel registra el fallo con `android.util.Log`.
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
        val viewModel = StatsViewModel(sessions, Texts(), Drills())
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

    @Test
    fun losPasosDeUnaSesionCerradaSeLeenUnaVez() = runTest(dispatcher) {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.SHORT)
        val all = MutableStateFlow(listOf(plan))
        val sessions = Sessions(all, mapOf("p" to StatsFixtures.fullSteps("p")))
        val viewModel = StatsViewModel(sessions, Texts(), Drills())
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        all.value = listOf(plan, StatsFixtures.session("b"))
        advanceUntilIdle()

        viewModel.uiState.value.summary.sessions shouldBe 2
        sessions.stepReads shouldContainExactly listOf("p")
    }

    @Test
    fun siLosPasosNoSePuedenLeerSeDiceEnVezDeQuedarseCargando() = runTest(dispatcher) {
        val plan = StatsFixtures.session("p", kind = SessionPlanKind.FULL)
        val sessions = Sessions(MutableStateFlow(listOf(plan)), emptyMap(), broken = true)
        val viewModel = StatsViewModel(sessions, Texts(), Drills())
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value shouldBe StatsUiState(loading = false, failed = true)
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
}

/** Un puerto que el caso no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el caso no llega a usarlo") } as T
