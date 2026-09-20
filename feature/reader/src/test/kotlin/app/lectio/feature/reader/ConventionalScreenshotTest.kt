package app.lectio.feature.reader

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.feature.reader.conventional.ConventionalScreen
import app.lectio.feature.reader.conventional.ConventionalUiState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El modo 1 (docs/07 §2.4). Lo que la captura vigila no es el estilo: es que el texto tenga la
 * medida de línea corta y el interlineado ancho que el documento pide, porque una maquetación
 * mala se mediría como lectura lenta y este modo es la referencia de todos los demás.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConventionalScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elTextoMaquetadoYCronometradoSinNadaQueSeMueva() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ConventionalScreen(
                    state = ConventionalUiState.Reading(
                        title = "El suelo que baja",
                        content = PASSAGE,
                        wordCount = 96,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/conventional_reading.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        val PASSAGE = listOf(
            "En algunas llanuras de regadío ocurre algo que desconcierta a quien lo ve por primera " +
                "vez: la tubería de un pozo sobresale del suelo más de lo que sobresalía hace " +
                "veinte años. Nadie la ha levantado.",
            "Ha pasado lo contrario, y es más lento y más difícil de deshacer: el terreno de " +
                "alrededor ha bajado. Cuando se extrae agua de un acuífero más deprisa de lo que " +
                "se repone, las capas de arcilla que había entre la arena se compactan.",
        ).joinToString("\n\n")
    }
}
