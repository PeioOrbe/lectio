package app.lectio.feature.home

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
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
 *
 * Y las que sí van a leer: la tarjeta de seguir de un libro propio, como la ficha (G658) —«Seguir leyendo» a las
 * páginas y «Entrenar» al RSVP de corrido—, y «Retomar», que de un libro propio sigue de corrido y de uno curado
 * va trozo a trozo; un curado empezado no tiene tarjeta de seguir. Sobre [HalfReadBook], con su sesión abierta
 * para retomar.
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
                onReadInPages = {},
                onReadContinuously = {},
                onResumeSession = { sessionId, _, _ -> readings += sessionId },
                onOpenSettings = {},
                onResumePlan = { plans += it },
                onOpenDrills = { drills++ },
                onOpenStats = { stats++ },
                onOpenExperiments = { experiments++ },
                onOpenStrength = {},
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

    /**
     * Un libro propio (G658): la tarjeta hace lo mismo que la ficha. «Seguir leyendo» abre las páginas y
     * «Entrenar», el RSVP de corrido, los dos con solo el texto —aterrizan en el marcador—, y la tarjeta dice
     * dónde está eso en el libro; «Retomar» su lectura libre abierta sigue encadenando. Leídas las 100 primeras
     * palabras del trozo 2, la lectura va por la palabra 600 de 2.500: la tercera página de diez, el 24 %.
     *
     * «Seguir leyendo» también es el título de la tarjeta, que no se pulsa; «Entrenar» también es la entrada del
     * programa, arriba del todo, así que el de la tarjeta es el último.
     */
    @Test
    fun enUnLibroPropioSeguirLeyendoAbreLasPaginasYEntrenarElRsvpDeCorrido() {
        val calls = show(curated = false)

        compose.onNodeWithText("${HalfReadBook.CHAPTER} · página 3 de 10 · 24$NBSP%").assertExists()
        compose.onNodeWithText("Retomar").performClick()
        val pages = hasText("Seguir leyendo") and hasClickAction()
        compose.onNode(hasScrollAction()).performScrollToNode(pages)
        compose.onNode(pages).performClick()
        compose.onAllNodes(hasText("Entrenar") and hasClickAction()).onLast().performClick()
        compose.waitForIdle()

        calls.resumed shouldContainExactly listOf(Resumed("s", HalfReadBook.TEXT_ID, continuous = true))
        calls.pages shouldContainExactly listOf(HalfReadBook.TEXT_ID)
        calls.continuous shouldContainExactly listOf(HalfReadBook.TEXT_ID)
    }

    /**
     * Un texto curado empezado no tiene tarjeta de seguir (G658): su primera lectura ya está gastada y seguirlo la
     * volvería a medir con ventaja (G669). «Retomar» la sesión que quedó abierta sigue ahí, trozo a trozo.
     */
    @Test
    fun unTextoCuradoEmpezadoNoTieneTarjetaDeSeguirYRetomarVaTrozoATrozo() {
        val calls = show(curated = true)

        // arriba del todo, donde iría la tarjeta, sin rodar nada todavía
        compose.onAllNodesWithText("Seguir leyendo").assertCountEquals(0)
        compose.onNodeWithText("Retomar").performClick()
        withClue("la biblioteca ya había llegado: el curado está entre los recientes") {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText("Textos recientes"))
        }
        compose.waitForIdle()

        calls.resumed shouldContainExactly listOf(Resumed("s", HalfReadBook.TEXT_ID, continuous = false))
        calls.pages.shouldBeEmpty()
        calls.continuous.shouldBeEmpty()
    }

    /** El inicio sobre [HalfReadBook], con una lectura libre suya abierta; devuelve lo que se llamó. */
    private fun show(curated: Boolean): ReaderCalls {
        val sessions = HalfReadBook.sessions(lastWord = 99, open = Samples.session(textId = HalfReadBook.TEXT_ID))
        val viewModel = homeViewModel(sessions, Dispatchers.Main, HalfReadBook.texts(curated))
        val calls = ReaderCalls()
        compose.setContent {
            HomeRoute(
                onTrain = {},
                onOpenProfile = {},
                onOpenLibrary = {},
                onImportFile = {},
                onPasteText = {},
                onOpenText = {},
                onReadInPages = { textId -> calls.pages += textId },
                onReadContinuously = { textId -> calls.continuous += textId },
                onResumeSession = { sessionId, textId, continuous ->
                    calls.resumed += Resumed(sessionId, textId, continuous)
                },
                onOpenSettings = {},
                onResumePlan = {},
                onOpenDrills = {},
                onOpenStats = {},
                onOpenExperiments = {},
                onOpenStrength = {},
                viewModel = viewModel,
            )
        }
        compose.waitForIdle()
        return calls
    }

    /** Las tres salidas a leer, en el orden en que llegan. */
    private class ReaderCalls {
        val pages = mutableListOf<String>()
        val continuous = mutableListOf<String>()
        val resumed = mutableListOf<Resumed>()
    }

    private data class Resumed(
        val sessionId: String,
        val textId: String,
        val continuous: Boolean,
    )

    private companion object {
        /** El espacio duro que la cadena española pone antes del «%» (`&#160;` en el XML). */
        val NBSP = Char(0xA0)
    }
}
