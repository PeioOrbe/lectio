package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las caras de la fatiga (docs/07 §7.3): sin tocar, con todas las escalas vacías y «Guardar»
 * apagado, que es el estado que docs/10 §136b pide; rellena, con la subvocalización de una sesión
 * RSVP (docs/10 §135d); y la de la sesión corta, con sus dos escalas (docs/07 §7.2), también con la
 * letra al 200 % (docs/07 §10).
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
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            WithFontScale(fontScale) {
                LectioTheme(dynamicColor = false) {
                    FatigueScreen(state = state, onIntent = {}, onExit = {})
                }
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

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun rellenaConSubvocalizacionEnUnaSesionRsvpEnLaTableta() {
        capture(
            "fatigue_tablet",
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

    @Test
    fun laCortaPreguntaSoloLaVisualYLaMental() {
        capture("fatigue_short", shortForm())
    }

    /** Con la letra al 200 %: las once celdas siguen cabiendo en la fila y «Guardar» sigue a la vista. */
    @Test
    fun laCortaConLetraGrande() {
        capture("fatigue_short_large_font", shortForm(), fontScale = LARGE_FONT_SCALE)
    }

    private fun shortForm() = FatigueUiState.Form(
        scales = scalesFor(SessionPlanKind.SHORT, ReadingMode.ADAPTIVE),
        ratings = mapOf(FatigueScale.VISUAL to 8),
    )
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
