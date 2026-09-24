package app.lectio.feature.profile.session

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cuándo el anfitrión pregunta a la base (KDoc de [TrainingSessionRoute]): al pasar a `RESUMED`, y no al
 * componerse. Con la pantalla de un paso encima, la vista previa del atrás predictivo lo compone en
 * `STARTED`; si preguntara entonces y el último paso acabara de marcarse, cerraría la sesión con el gesto a
 * medias. Lo que el test ve de cada pregunta es la lectura de la sesión (`SessionRepository.get`), con todos
 * los pasos hechos: si llegara a preguntar, la cerraría.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class TrainingSessionRouteTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laVistaPreviaNoPreguntaNiCierraYCadaVueltaAPrimerPlanoSí() {
        val sessions = PlanSessions(steps = SessionFixtures.fullDoneUpTo(11))
        val owner = TestLifecycleOwner(Lifecycle.State.STARTED)
        var finished = 0
        val host = SessionFixtures.host(sessions)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                TrainingSessionRoute(
                    onOpenStep = {},
                    onFinished = { finished++ },
                    onLeave = {},
                    viewModel = host,
                )
            }
        }
        compose.waitForIdle()
        withClue("compuesto en STARTED, como en la vista previa del atrás predictivo: ni se lee ni se cierra") {
            sessions.reads shouldBe 0
            sessions.closes shouldBe 0
        }

        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.waitForIdle()
        sessions.closes shouldBe 1
        finished shouldBe 1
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
