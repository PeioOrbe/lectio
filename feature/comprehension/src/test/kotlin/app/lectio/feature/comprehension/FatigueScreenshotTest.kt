package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las dos caras de la fatiga (docs/07 §7.3): sin tocar, con todas las escalas vacías y «Guardar»
 * apagado, que es el estado que docs/10 §136b pide; y rellena, con la subvocalización de una
 * sesión RSVP (docs/10 §135d).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FatigueScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: FatigueUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                FatigueScreen(state = state, onIntent = {}, onExit = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun sinTocarLasEscalasEstanVaciasYGuardarApagado() {
        capture("fatigue_untouched", FatigueUiState.Form(scales = scalesFor(ReadingMode.CONVENTIONAL)))
    }

    @Test
    fun rellenaConSubvocalizacionEnUnaSesionRsvp() {
        capture(
            "fatigue_filled",
            FatigueUiState.Form(
                scales = scalesFor(ReadingMode.RSVP),
                ratings = mapOf(
                    FatigueScale.VISUAL to 3,
                    FatigueScale.MENTAL to 5,
                    FatigueScale.PERCEIVED_DIFFICULTY to 6,
                    FatigueScale.CONCENTRATION to 7,
                    FatigueScale.SUBVOCALIZATION to 2,
                ),
                note = "Me costó el segundo párrafo.",
            ),
        )
    }
}
