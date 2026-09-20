package app.lectio.feature.importer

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
 * Capturas de la pantalla de pegar texto (docs/10 §156b, hueco G6): título, género y texto con
 * su recuento aproximado, y el texto que llega compartido desde otra app. Roborazzi las compara con
 * `src/test/screenshots/paste_text.png` y `paste_text_shared.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PasteTextScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun formularioConTextoPegado() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                PasteTextScreen(
                    state = PasteTextUiState(
                        title = "Un texto",
                        text = "La casa es grande. Tiene un jardín con dos árboles.",
                        approxWords = 10,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/paste_text.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Texto compartido desde otra app (docs/05 §2.4, docs/10 §67b): llega en el campo y se dice. */
    @Test
    fun textoCompartidoDesdeOtraApp() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                PasteTextScreen(
                    state = PasteTextUiState(
                        text = "Leer deprisa sin entender no es leer. La comprensión se mide en cada sesión.",
                        approxWords = 14,
                        shared = true,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/paste_text_shared.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}
