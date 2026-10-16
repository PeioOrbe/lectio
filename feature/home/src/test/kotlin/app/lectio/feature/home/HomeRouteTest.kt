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
 *
 * Y las dos que sí van al lector (fase 9): «Seguir» y «Retomar» de un libro propio leen de corrido, y los
 * de uno curado, trozo a trozo. Sobre [HalfReadBook], con su sesión abierta para retomar.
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
                onReadContinuously = {},
                onResumeSession = { sessionId, _, _ -> readings += sessionId },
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

    /**
     * Un libro propio (fase 9): «Seguir» lee de corrido con solo el texto —el lector elige el trozo y la
     * palabra por el marcador— y la tarjeta dice dónde está eso en el libro; «Retomar» su lectura libre
     * abierta sigue encadenando. Leídas las 100 primeras palabras del trozo 2, la lectura va por la palabra
     * 600 de 2.500: la tercera página de diez, el 24 %.
     */
    @Test
    fun enUnLibroPropioSeguirYRetomarLeenDeCorrido() {
        val calls = show(curated = false)

        compose.onNodeWithText("${HalfReadBook.CHAPTER} · página 3 de 10 · 24$NBSP%").assertExists()
        compose.onNodeWithText("Retomar").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Seguir"))
        compose.onNodeWithText("Seguir").performClick()
        compose.waitForIdle()

        calls.resumed shouldContainExactly listOf(Resumed("s", HalfReadBook.TEXT_ID, continuous = true))
        calls.continuous shouldContainExactly listOf(HalfReadBook.TEXT_ID)
        calls.chunks.shouldBeEmpty()
    }

    /**
     * Un texto curado se sigue leyendo trozo a trozo (docs/06 §2.5): «Seguir» abre el trozo que propone la
     * tarjeta, que dice qué trozo es y no un lugar en el libro, y «Retomar» no encadena.
     */
    @Test
    fun enUnTextoCuradoSeguirYRetomarVanTrozoATrozo() {
        val calls = show(curated = true)

        compose.onNodeWithText("${HalfReadBook.CHAPTER} · trozo 2 de 5").assertExists()
        compose.onNodeWithText("Retomar").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Seguir"))
        compose.onNodeWithText("Seguir").performClick()
        compose.waitForIdle()

        calls.resumed shouldContainExactly listOf(Resumed("s", HalfReadBook.TEXT_ID, continuous = false))
        calls.chunks shouldContainExactly listOf(HalfReadBook.TEXT_ID to "k1")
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
                onReadChunk = { textId, segmentId -> calls.chunks += textId to segmentId },
                onReadContinuously = { textId -> calls.continuous += textId },
                onResumeSession = { sessionId, textId, continuous ->
                    calls.resumed += Resumed(sessionId, textId, continuous)
                },
                onOpenSettings = {},
                onResumePlan = {},
                onOpenDrills = {},
                onOpenStats = {},
                onOpenExperiments = {},
                viewModel = viewModel,
            )
        }
        compose.waitForIdle()
        return calls
    }

    /** Las tres salidas al lector, en el orden en que llegan. */
    private class ReaderCalls {
        val chunks = mutableListOf<Pair<String, String>>()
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
