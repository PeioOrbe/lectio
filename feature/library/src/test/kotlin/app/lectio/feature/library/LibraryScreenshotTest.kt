package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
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

    /**
     * Con el tamaño de letra grande del sistema, que hay que respetar fuera del lector (docs/07 §10):
     * los filtros ocupan varias filas más y, si el panel y la lista no rodaran juntos, «Quitar los
     * filtros» —la única salida de «Ningún texto coincide»— se quedaría fuera de la pantalla.
     */
    @Test
    fun bibliotecaSinCoincidenciasConLetraGrande() {
        capture("library_no_matches_large_font", fontScale = LARGE_FONT_SCALE) {
            LibraryScreen(LibrarySamples.noMatches(), onIntent = {})
        }
    }

    private fun capture(
        name: String,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // El tamaño de letra se emula aquí y no con los cualificadores: la escala de fuente no
            // es un cualificador de recursos, y así la captura no depende del entorno.
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale * base.fontScale),
            ) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
