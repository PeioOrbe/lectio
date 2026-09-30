package app.lectio.feature.home

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las salidas del inicio que no son el lector (KDoc de [HomeRoute]): «Retomar» de una sesión con plan va a
 * su anfitrión con el id de la sesión, y no al lector; «Ejercicios» va a los ejercicios; «Experimentos», a
 * su lista; y «Estadísticas», de la barra superior, al panel. Con el ViewModel de verdad sobre una sesión
 * completa abierta, cuatro pasos hechos de once.
 *
 * «Estadísticas» se pulsa **después** de rodar la lista hasta «Ejercicios»: está en la barra, que no
 * rueda con ella, así que sigue estando donde estaba. Que esté siempre a un toque es justo lo que la
 * entrada viene a arreglar (docs/07 §8).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp")
class HomeRouteTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun retomarUnaSesionConPlanVaASuAnfitrionConSuIdYEjerciciosALosEjercicios() {
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 11))
        val viewModel = homeViewModel(sessions, Dispatchers.Main)
        val plans = mutableListOf<String>()
        val readings = mutableListOf<String>()
        var drills = 0
        var stats = 0
        var experiments = 0
        compose.setContent {
            HomeRoute(
                onTrain = {},
                onOpenProfile = {},
                onOpenLibrary = {},
                onImportFile = {},
                onPasteText = {},
                onOpenText = {},
                onReadChunk = { _, _ -> },
                onResumeSession = { sessionId, _ -> readings += sessionId },
                onOpenSettings = {},
                onResumePlan = { plans += it },
                onOpenDrills = { drills++ },
                onOpenStats = { stats++ },
                onOpenExperiments = { experiments++ },
                viewModel = viewModel,
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText("Sesión completa · paso 5 de 11").assertExists()
        compose.onNodeWithText("Retomar").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Ejercicios"))
        compose.onNodeWithText("Ejercicios").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Experimentos"))
        compose.onNodeWithText("Experimentos").performClick()
        compose.onNodeWithText("Estadísticas").performClick()
        compose.waitForIdle()

        plans shouldContainExactly listOf("plan")
        readings.shouldBeEmpty()
        drills shouldBe 1
        stats shouldBe 1
        experiments shouldBe 1
    }
}
