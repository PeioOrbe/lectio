package app.lectio.feature.profile.session

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La ruta del anfitrión (KDoc de [TrainingSessionRoute]):
 *
 * - **Cuándo pregunta a la base**: al pasar a `RESUMED`, y no al componerse. Con la pantalla de un paso
 *   encima, la vista previa del atrás predictivo lo compone en `STARTED`; si preguntara entonces y el último
 *   paso acabara de marcarse, cerraría la sesión con el gesto a medias. Lo que el test ve de cada pregunta es
 *   la lectura de la sesión (`SessionRepository.get`), con todos los pasos hechos: si llegara a preguntar, la
 *   cerraría.
 * - **Atrás**, despachado de verdad por la actividad: con el paso en pantalla, y mientras carga, pregunta
 *   —nunca cierra la sesión ni sale sin preguntar—; tras un fallo, va al inicio sin tocarla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrainingSessionRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun laVistaPreviaNoPreguntaNiCierraYCadaVueltaAPrimerPlanoSí() {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(11))
        val owner = TestLifecycleOwner(Lifecycle.State.STARTED)
        val route = RouteRig(SessionFixtures.host(sessions), owner)
        compose.waitForIdle()
        withClue("compuesto en STARTED, como en la vista previa del atrás predictivo: ni se lee ni se cierra") {
            sessions.reads shouldBe 0
            sessions.closes shouldBe 0
        }

        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        sessions.closes shouldBe 1
        route.finished shouldBe 1
    }

    @Test
    fun atrásConElPasoEnPantallaPreguntaYNoCierraLaSesión() {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(4))
        val host = SessionFixtures.host(sessions)
        val route = RouteRig(host, TestLifecycleOwner(Lifecycle.State.RESUMED))
        compose.waitForIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>()

        pressBack()

        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe true
        sessions.session.shouldNotBeNull().isOpen shouldBe true
        route.left shouldBe 0
        compose.activity.isFinishing shouldBe false
    }

    @Test
    fun atrásMientrasCargaNoSaleYPreguntaAlLlegarElPaso() {
        // en STARTED no pregunta a la base: el anfitrión se queda cargando, como en su transición de entrada
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(4))
        val host = SessionFixtures.host(sessions)
        val owner = TestLifecycleOwner(Lifecycle.State.STARTED)
        val route = RouteRig(host, owner)
        compose.waitForIdle()
        host.uiState.value shouldBe TrainingSessionUiState.Loading

        pressBack()
        withClue("atrás no llegó a la pila: la actividad sigue, y la sesión, abierta") {
            compose.activity.isFinishing shouldBe false
            sessions.session.shouldNotBeNull().isOpen shouldBe true
            route.left shouldBe 0
        }

        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        host.uiState.value.shouldBeInstanceOf<TrainingSessionUiState.Ready>().confirmingExit shouldBe true
        sessions.session.shouldNotBeNull().isOpen shouldBe true
    }

    @Test
    fun atrásTrasUnFalloVaAlInicioSinTocarLaSesión() {
        val sessions = PlanSessions(broken = true)
        val host = SessionFixtures.host(sessions)
        val route = RouteRig(host, TestLifecycleOwner(Lifecycle.State.RESUMED))
        compose.waitForIdle()
        host.uiState.value shouldBe TrainingSessionUiState.Failed

        pressBack()

        route.left shouldBe 1
        sessions.closes shouldBe 0
        sessions.session.shouldNotBeNull().isOpen shouldBe true
        compose.activity.isFinishing shouldBe false
    }

    /** Atrás, como lo manda el sistema: por el despachador de la actividad. */
    private fun pressBack() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /** La ruta compuesta con [owner] como ciclo de vida, contando lo que pide a la navegación. */
    private inner class RouteRig(
        host: TrainingSessionViewModel,
        owner: LifecycleOwner,
    ) {
        var finished = 0
        var left = 0

        init {
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                    TrainingSessionRoute(
                        onOpenStep = {},
                        onFinished = { finished++ },
                        onLeave = { left++ },
                        viewModel = host,
                    )
                }
            }
        }
    }
}

/** El ciclo de vida que la vista previa del atrás predictivo da al destino de debajo, movido a mano. */
private class TestLifecycleOwner(initial: Lifecycle.State) : LifecycleOwner {
    private val registry = LifecycleRegistry(this).apply { currentState = initial }
    override val lifecycle: Lifecycle get() = registry

    fun move(state: Lifecycle.State) {
        registry.currentState = state
    }
}
