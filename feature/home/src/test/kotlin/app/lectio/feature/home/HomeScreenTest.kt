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
 * Lo que el inicio emite y dice de la sesión con plan (docs/02 §4 y docs/10 §103): «Retomar» de su
 * tarjeta es [HomeIntent.ResumePlan] y no el de la lectura de un texto, «Ejercicios» es
 * [HomeIntent.OpenDrills], y cada clase de plan se nombra como es.
 *
 * Y las dos entradas que no dependen de que haya sesión ninguna: el panel, en la barra superior
 * (docs/07 §8, 26-09-2026), y **Experimentos** (docs/02 §4, fase 8), que es un destino de primer nivel.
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

    /**
     * La entrada al panel está en la barra **y sin ninguna sesión por medio**: el estado es el de una app
     * recién instalada —sin sesión abierta, sin textos— y «Estadísticas» sigue ahí, que es exactamente lo
     * que faltaba (docs/07 §8). Con la otra entrada, el «Ver detalle» del resumen, este estado no tenía
     * ninguna.
     */
    @Test
    fun estadisticasEstaEnLaBarraReciénInstaladaLaApp() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1]))) { intents += it }

        compose.onNodeWithText("Estadísticas").performClick()

        intents shouldContainExactly listOf(HomeIntent.OpenStats)
    }

    /**
     * «Experimentos» también está recién instalada la app, y es su **única** entrada (docs/02 §4, fase 8):
     * el destino llevaba registrado desde la fase 0 sobre una pantalla vacía, y colgarlo de otra pantalla
     * lo dejaría alcanzable sin ser usable, que es el tercer paso del defecto de G293 y G326.
     */
    @Test
    fun experimentosEstaEnElInicioReciénInstaladaLaApp() {
        val intents = mutableListOf<HomeIntent>()
        show(HomeUiState(loading = false, train = TrainCard(LevelTable()[1]))) { intents += it }

        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Experimentos"))
        compose.onNodeWithText("Experimentos").performClick()

        intents shouldContainExactly listOf(HomeIntent.OpenExperiments)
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
