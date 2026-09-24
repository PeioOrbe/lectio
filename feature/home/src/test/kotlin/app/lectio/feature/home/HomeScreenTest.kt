package app.lectio.feature.home

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.engine.adaptive.LevelTable
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que el inicio emite y dice de la sesión con plan (docs/fase-6-diseno.md §4 y §7): «Retomar» de su
 * tarjeta es [HomeIntent.ResumePlan] y no el de la lectura de un texto, «Ejercicios» es
 * [HomeIntent.OpenDrills], y cada clase de plan se nombra como es.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class HomeScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun retomarLaSesionConPlanEmiteResumePlanYEjerciciosOpenDrills() {
        val intents = mutableListOf<HomeIntent>()
        show(planCard(SessionPlanKind.FULL, nextStep = 5, stepCount = 11)) { intents += it }

        compose.onNodeWithText("Retomar").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Ejercicios"))
        compose.onNodeWithText("Ejercicios").performClick()

        intents shouldContainExactly listOf(HomeIntent.ResumePlan, HomeIntent.OpenDrills)
    }

    @Test
    fun unaLineaBaseSeLlamaLineaBaseYNoSesionCompleta() {
        show(planCard(SessionPlanKind.BASELINE, nextStep = 3, stepCount = 6)) {}

        compose.onNodeWithText("Línea base · paso 3 de 6").assertExists()
    }

    @Test
    fun laCompletaYLaCortaConservanSuNombre() {
        show(planCard(SessionPlanKind.SHORT, nextStep = 2, stepCount = 4)) {}

        compose.onNodeWithText("Sesión corta · paso 2 de 4").assertExists()
    }

    private fun planCard(
        kind: SessionPlanKind,
        nextStep: Int,
        stepCount: Int,
    ) = HomeUiState(
        loading = false,
        train = TrainCard(LevelTable()[2]),
        resumePlan = PlanResumeCard(sessionId = "p", kind = kind, nextStep = nextStep, stepCount = stepCount),
    )

    private fun show(
        state: HomeUiState,
        onIntent: (HomeIntent) -> Unit,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(state = state, onIntent = onIntent)
            }
        }
        compose.waitForIdle()
    }
}
