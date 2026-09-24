package app.lectio.feature.comprehension

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.feature.comprehension.StepFixtures.IMMEDIATE
import app.lectio.feature.comprehension.StepFixtures.READ_AT
import app.lectio.feature.comprehension.StepFixtures.SESSION
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Adónde va el cuestionario al terminar (KDoc de [ComprehensionRoute]): el de un paso vuelve al anfitrión
 * (`onStepDone`), con la sesión abierta; el libre, a la fatiga (`onDone`). Mandar a la fatiga las preguntas
 * del paso 4 de una completa la pediría a mitad de sesión, con seis pasos pendientes. Lo decide el
 * `stepIndex` del ViewModel, así que se prueba también sin pasárselo a la ruta.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class ComprehensionRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun lasPreguntasDeUnPasoVuelvenAlAnfitriónYNoALaFatiga() {
        val sessions =
            StepSessions(steps = listOf(StepFixtures.reading(), StepFixtures.immediate(), StepFixtures.retention()))
        val vm = stepViewModel(sessions, MovableClock(READ_AT.plusSeconds(30)), stepIndex = IMMEDIATE)
        val exits = route(vm, routeStepIndex = null)

        compose.runOnIdle {
            val answering = vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Answering>()
            repeat(answering.total) {
                vm.onIntent(ComprehensionIntent.Select(0))
                vm.onIntent(ComprehensionIntent.Next)
            }
        }
        compose.waitForIdle()
        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Reviewed>()

        compose.onNodeWithText(context.getString(R.string.comprehension_step_continue)).performClick()
        compose.waitForIdle()

        withClue("sin que la ruta reciba el paso: lo sabe el ViewModel, que es el que trabaja sobre él") {
            exits.stepDone shouldBe listOf(SESSION)
            exits.done shouldBe emptyList()
        }
    }

    @Test
    fun elCuestionarioLibreVaALaFatiga() {
        // una sesión de un texto sin terminar: «sin medir», y de ahí a la fatiga, como siempre
        val sessions = StepSessions(
            session = StepFixtures.session().copy(textId = "t1", segmentId = "k1", achievedWpm = 250.0),
            steps = emptyList(),
        )
        val vm = stepViewModel(sessions, MovableClock(READ_AT), stepIndex = null)
        val exits = route(vm, routeStepIndex = null)
        vm.state.value.shouldBeInstanceOf<ComprehensionUiState.Unmeasured>()

        compose.onNodeWithText(context.getString(R.string.comprehension_done)).performClick()
        compose.waitForIdle()

        exits.done shouldBe listOf(SESSION)
        exits.stepDone shouldBe emptyList()
    }

    /** Lo que la ruta pidió a la navegación al terminar. */
    private class Exits {
        val done = mutableListOf<String>()
        val stepDone = mutableListOf<String>()
    }

    private fun route(
        vm: ComprehensionViewModel,
        routeStepIndex: Int?,
    ): Exits {
        val exits = Exits()
        compose.setContent {
            ComprehensionRoute(
                onDone = { exits.done += it },
                stepIndex = routeStepIndex,
                onStepDone = { exits.stepDone += it },
                viewModel = vm,
            )
        }
        compose.waitForIdle()
        return exits
    }
}
