package app.lectio.feature.strength

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.DoubtOutcome
import io.kotest.assertions.withClue
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * **Atrás en «Sesión terminada» deshace primero lo abierto** (G750; capa C2a): con el selector de cargas de «Las cargas
 * de hoy» abierto, el atrás del sistema lo cierra como su «Volver», y no sale. Salir dejaría las preguntas que quedan
 * «sin confirmar» para siempre, y eso no puede pasar por un gesto de más. La ruta, con el ViewModel de verdad sobre una
 * sesión parada con una pregunta del final.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES")
class StoppedRouteTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun atrasConElSelectorDeCargasAbiertoLoCierraYNoSale() {
        val (world, sessionId) = runBlocking { stoppedWithDoubtSession() }
        val viewModel = world.stoppedViewModel()
        val left = mutableListOf<Unit>()
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                StoppedRoute(sessionId = sessionId, onBackToStrength = { left += Unit }, viewModel = viewModel)
            }
        }
        compose.waitForIdle()
        compose.waitUntil(timeoutMillis = AWAIT_MILLIS) { viewModel.uiState.value.review != null }
        val row = viewModel.uiState.value.review.shouldNotBeNull().rows.first()
        compose.runOnUiThread { viewModel.onIntent(StoppedIntent.FixLoad(row.setId)) }
        compose.waitForIdle()
        viewModel.uiState.value.correction.shouldNotBeNull()

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        withClue("atrás cierra el selector, como su «Volver»") { viewModel.uiState.value.correction.shouldBeNull() }
        withClue("y no sale: la pregunta del final sigue pendiente y la sesión en vivo sigue preguntando") {
            compose.activity.isFinishing.shouldBeFalse()
            left.shouldBeEmpty()
            world.liveStore.allDoubts().single().outcome shouldBe DoubtOutcome.PENDING
            world.host.lastStopped.value.shouldNotBeNull()
        }
    }

    private companion object {
        const val AWAIT_MILLIS = 5_000L
    }
}
