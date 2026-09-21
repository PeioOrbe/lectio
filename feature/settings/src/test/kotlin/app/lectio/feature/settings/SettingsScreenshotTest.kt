package app.lectio.feature.settings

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
 * Captura de los ajustes con los valores por defecto (docs/10 §156b, docs/07 §9), con Velocidad y
 * Temporización desplegadas: se ven las explicaciones y el aviso de comparabilidad en los ajustes
 * congelados. Roborazzi la compara con `src/test/screenshots/settings.png`; si un valor por
 * defecto cambia, cambia la captura, y eso es lo que se quiere ver en la revisión.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun ajustesConLosValoresPorDefecto() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.SPEED, SettingsSection.TIMING)),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * La sección de Entrenamiento con el tamaño del trozo (docs/10 §68d): se ve que las dos filas no
     * llevan el aviso de comparabilidad —no cambian la presentación— y que sí llevan la línea de a
     * qué textos se aplica.
     */
    @Test
    fun trozosDeLecturaDesplegados() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.TRAINING)),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_training.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * La sección de Agrupación de la fase 4 (docs/07 §9, sección 4): los cuatro ajustes con su
     * aviso de comparabilidad —los congela el snapshot— y, encima, la etiqueta de P2 que dice que
     * agrupar por fijaciones es una propuesta del método y no un resultado (docs/01 §2.1).
     */
    @Test
    fun agrupacionDesplegada() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                SettingsScreen(
                    SettingsUiState(loading = false, expanded = setOf(SettingsSection.GROUPING)),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_grouping.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}
