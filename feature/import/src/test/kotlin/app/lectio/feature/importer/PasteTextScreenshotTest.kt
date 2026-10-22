package app.lectio.feature.importer

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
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

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun formularioConTextoPegadoEnLaTableta() {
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
            "src/test/screenshots/paste_text_tablet.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Un texto largo pegado: el campo del cuerpo está acotado por arriba, así que rueda por dentro y
     * «Guardar y leer» sigue a la vista. Sin el tope el campo crecía con el texto y el botón quedaba muy
     * por debajo del borde, con el arrastre comido por el campo (prueba en el emulador, fase 6).
     */
    @Test
    fun formularioConUnTextoLargo() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                PasteTextScreen(
                    state = PasteTextUiState(
                        title = "Un texto largo",
                        text = LONG_TEXT,
                        approxWords = 260,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText(
            ApplicationProvider.getApplicationContext<Context>().getString(I18nR.string.paste_save_and_read),
        ).assertIsDisplayed()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/paste_text_long.png",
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

    private companion object {
        /** Un párrafo repetido hasta pasar de largo lo que el campo puede enseñar de una vez. */
        val LONG_TEXT = List(10) {
            "La casa es grande y tiene un jardín con dos árboles que dan sombra por la tarde. " +
                "Detrás hay un pozo con una tubería que sobresale un poco más cada año."
        }.joinToString(" ")
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
