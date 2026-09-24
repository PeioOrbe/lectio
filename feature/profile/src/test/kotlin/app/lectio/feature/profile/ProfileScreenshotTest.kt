package app.lectio.feature.profile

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
 * Las dos caras del perfil (docs/10 §156b): recién instalado, en el nivel 1 con todo a cero y la
 * línea base sin hacer; y en el nivel 3 con progreso, dos niveles superados y los totales.
 * En ninguna aparece un WPM de resultado. Roborazzi las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: ProfileUiState,
        fontScale: Float = 1f,
    ) {
        compose.setContent {
            LargeFont(fontScale) {
                LectioTheme(dynamicColor = false) {
                    ProfileScreen(state = state, onIntent = {}, onBack = {})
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
    fun nivelUnoRecienInstalado() {
        capture("profile_level1_fresh", ProfileMapping.state(Samples.fresh()))
    }

    @Test
    fun nivelTresConProgreso() {
        capture("profile_level3_progress", ProfileMapping.state(Samples.atLevel3()))
    }

    /**
     * El nivel 2, el de grupos, con la propuesta de bajar y los números de la regla. Desde la fase 6 su
     * palanca la aplica el paso de grupos de la sesión completa, y el perfil ya no dice lo contrario (G133).
     */
    @Test
    fun nivelDosDeGruposProponiendoBajar() {
        capture("profile_level2_demotion", ProfileMapping.state(Samples.atLevel2Demoting()))
    }

    /** Con la letra del sistema al 200 % (docs/07 §10): el nivel, su criterio y la lista ruedan sin cortarse. */
    @Test
    fun nivelTresConLetraGrande() {
        capture("profile_level3_large_font", ProfileMapping.state(Samples.atLevel3()), fontScale = LARGE_FONT_SCALE)
    }
}
