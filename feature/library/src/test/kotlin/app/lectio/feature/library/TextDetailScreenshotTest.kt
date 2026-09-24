package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la ficha de un texto (docs/10 §156b): con capítulos, sin capítulos, terminada, con el
 * aviso de calidad de la extracción, con notas al pie, con bibliografía, leída entera antes de que
 * existieran los trozos, el diálogo de quitar y las hojas de notas y de bibliografía.
 *
 * Son también las que enseñan las etiquetas de P2 (docs/00 §3): la ficha lleva la 🟦 en la
 * dificultad compuesta, en el género propuesto y en la calidad de la extracción.
 *
 * El diálogo y la hoja viven en su propia ventana, así que esas dos se capturan con
 * `captureScreenRoboImage`, que compone todas las ventanas de la pantalla.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextDetailScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun fichaConCapitulos() {
        capture("detail_chapters", scrollTo = "Capítulos") {
            TextDetailScreen(LibrarySamples.detailWithChapters(), onIntent = {})
        }
    }

    @Test
    fun fichaSinCapitulos() {
        capture("detail_no_chapters") { TextDetailScreen(LibrarySamples.detailWithoutChapters(), onIntent = {}) }
    }

    @Test
    fun fichaTerminada() {
        capture("detail_finished") { TextDetailScreen(LibrarySamples.detailFinished(), onIntent = {}) }
    }

    @Test
    fun fichaConCalidadBaja() {
        capture("detail_low_quality") { TextDetailScreen(LibrarySamples.detailLowQuality(), onIntent = {}) }
    }

    @Test
    fun fichaConNotas() {
        capture("detail_notes", scrollTo = "Notas al pie") {
            TextDetailScreen(LibrarySamples.detailWithNotes(), onIntent = {})
        }
    }

    @Test
    fun fichaConBibliografia() {
        capture("detail_bibliography", scrollTo = "Bibliografía (") {
            TextDetailScreen(LibrarySamples.detailWithBibliography(), onIntent = {})
        }
    }

    /** Leída entera antes de los trozos: lo dice con esas palabras, no «0 de 5 trozos». */
    @Test
    fun fichaLeidaAntesDeLosTrozos() {
        capture("detail_read_before_chunks") {
            TextDetailScreen(LibrarySamples.detailReadBeforeChunks(), onIntent = {})
        }
    }

    /**
     * Con prólogo: el capítulo anterior al primer título no tiene cabecera que desplegar, así que
     * sus trozos tienen que verse. El título, largo, se lee entero en la cabecera y recortado en la
     * barra.
     */
    @Test
    fun fichaConPrologo() {
        capture("detail_prologue") { TextDetailScreen(LibrarySamples.detailWithPrologue(), onIntent = {}) }
    }

    /**
     * Sus lecturas (fase 6): las libres y los pasos de las sesiones con plan que lo leyeron, cada uno con
     * su comprensión —en porcentaje, en recuento con pocos ítems, o «sin medir»— y ningún WPM.
     */
    @Test
    fun fichaConSusLecturas() {
        capture("detail_readings", scrollTo = "sin terminar") {
            TextDetailScreen(LibrarySamples.detailWithReadings(), onIntent = {})
        }
    }

    /** Las lecturas con la letra del sistema al 200 % (docs/07 §10): cada una crece y la ficha rueda. */
    @Test
    fun fichaConSusLecturasConLetraGrande() {
        capture("detail_readings_large_font", scrollTo = "sin terminar", fontScale = LARGE_FONT_SCALE) {
            TextDetailScreen(LibrarySamples.detailWithReadings(), onIntent = {})
        }
    }

    @Test
    fun fichaConUnFallo() {
        capture("detail_error") { TextDetailScreen(LibrarySamples.detailWithError(), onIntent = {}) }
    }

    @Test
    fun dialogoDeQuitar() {
        captureWholeScreen("detail_remove_dialog") {
            TextDetailScreen(LibrarySamples.detailRemoveAsked(), onIntent = {})
        }
    }

    @Test
    fun hojaDeNotas() {
        captureWholeScreen("detail_notes_sheet") {
            TextDetailScreen(LibrarySamples.detailNotes(), onIntent = {})
        }
    }

    @Test
    fun hojaDeBibliografia() {
        captureWholeScreen("detail_bibliography_sheet") {
            TextDetailScreen(LibrarySamples.detailBibliography(), onIntent = {})
        }
    }

    /**
     * La hoja con treinta notas: si dejara de rodar, esta captura lo enseñaría —las últimas notas y
     * el botón de cerrar caerían fuera del borde inferior—.
     */
    @Test
    fun hojaDeNotasLarga() {
        captureWholeScreen("detail_notes_sheet_long") {
            TextDetailScreen(LibrarySamples.detailManyNotes(), onIntent = {})
        }
    }

    /**
     * [scrollTo] lleva a la vista la sección que la captura tiene que enseñar. Los botones de la fase 4
     * empujaron las notas y la bibliografía fuera de los 891 dp, y esas dos capturas dejaron de vigilar
     * lo que dicen sus nombres (revisión de la fase 4).
     */
    private fun capture(
        name: String,
        scrollTo: String? = null,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad (docs/07 §10)
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        compose.waitForIdle()
        scrollTo?.let { compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(it, substring = true)) }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWholeScreen(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent { LectioTheme(dynamicColor = false) { content() } }
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
