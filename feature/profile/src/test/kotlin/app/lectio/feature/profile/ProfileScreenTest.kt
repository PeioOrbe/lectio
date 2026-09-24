package app.lectio.feature.profile

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La tarjeta de la línea base en la pantalla (docs/07 §6, docs/10 §83b y §85b): cuándo ofrece hacerla,
 * cuándo no puede y qué dice antes de empezar. Sin ViewModel: la pantalla no tiene estado.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class ProfileScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val intents = mutableListOf<ProfileIntent>()

    private fun show(state: ProfileUiState) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ProfileScreen(state = state, onIntent = { intents += it }, onBack = {})
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun laPrimeraRondaSeOfreceYAvisaDeQueTodavíaNoPodráMedirse() {
        show(ProfileMapping.state(Samples.fresh(), Samples.baselineProgress()))

        compose.onNodeWithText("Hacer la línea base").performScrollTo().assertIsEnabled().performClick()
        intents shouldContainExactly listOf(ProfileIntent.StartBaseline)
        withClue("lo dice antes de empezar, con su motivo (A5)") {
            compose.onNodeWithText("no están revisadas", substring = true).assertExists()
        }
        withClue("y que entrenar no está bloqueado (docs/09 §10)") {
            compose.onNodeWithText("no está bloqueado", substring = true).assertExists()
        }
        withClue("y lo que la pasada **gasta** aunque no mida: «se guardan igual» se leía como «no pierdo nada»") {
            compose.onNodeWithText("gastará los 2 textos reservados", substring = true).assertExists()
            compose.onNodeWithText("quedan 4 sin leer", substring = true).assertExists()
        }
    }

    @Test
    fun sinTextosReservadosNoSePuedeEmpezarYSeDiceCuántosFaltan() {
        show(ProfileMapping.state(Samples.fresh(), Samples.baselineMissing(available = 1)))

        compose.onNodeWithText("Hacer la línea base").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("1 de los 2", substring = true).assertExists()
        intents.shouldContainExactly(emptyList())
    }

    @Test
    fun laSegundaRondaEsperaSuFechaYNoSeImpone() {
        val at = Instant.parse("2026-09-21T10:00:00Z")
        val progress = Samples.baselineProgress(round = 2, availableAt = at)
        show(ProfileMapping.state(Samples.fresh(), progress))

        compose.onNodeWithText("Hacer la segunda ronda").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithText("Se podrá hacer a partir del", substring = true).assertExists()
    }

    @Test
    fun conLasDosRondasHechasNoHayBotón() {
        show(ProfileMapping.state(Samples.fresh(), Samples.baselineDone()))

        compose.onAllNodesWithText("Hacer la línea base").fetchSemanticsNodes().size shouldBe 0
        compose.onAllNodesWithText("Hacer la segunda ronda").fetchSemanticsNodes().size shouldBe 0
    }
}
