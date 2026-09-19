package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la biblioteca (docs/10 §156b): con varios textos —géneros, progreso, terminado y una
 * fecha antigua—, buscando, con los filtros abiertos, vacía y con filtros que no dejan pasar nada.
 * Los estados salen de [LibrarySamples], los mismos que las previsualizaciones.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun bibliotecaConVariosTextos() {
        capture("library_texts") { LibraryScreen(LibrarySamples.withTexts(), onIntent = {}) }
    }

    @Test
    fun bibliotecaBuscando() {
        capture("library_searching") { LibraryScreen(LibrarySamples.searching(), onIntent = {}) }
    }

    @Test
    fun bibliotecaConFiltros() {
        capture("library_filters") { LibraryScreen(LibrarySamples.withFilters(), onIntent = {}) }
    }

    @Test
    fun bibliotecaVacia() {
        capture("library_empty") { LibraryScreen(LibrarySamples.empty(), onIntent = {}) }
    }

    @Test
    fun bibliotecaSinCoincidencias() {
        capture("library_no_matches") { LibraryScreen(LibrarySamples.noMatches(), onIntent = {}) }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { LectioTheme(dynamicColor = false) { content() } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}
