package app.lectio.feature.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.UserPreferences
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
     * La sección de Entrenamiento entera, en una pantalla alta para que se vea todo lo que tiene: el
     * tamaño del trozo (docs/10 §68d), sin el aviso de comparabilidad —no cambia la presentación— y con
     * la línea de a qué textos se aplica; la comprensión; de la fase 6, la sesión que «Entrenar» ofrece
     * primero y la distancia a la pantalla «sin introducir», sin aviso tampoco (no van al snapshot); y de
     * la fase 7, las pruebas de retención diferidas —encendidas al instalar—, el aviso de que en esta
     * versión **no se piden** (P1, docs/00; docs/08 §8) y su hora de aviso, que de fábrica es «sin aviso»
     * (docs/10 §94b). La pantalla es 300 dp más alta que en la fase 6 por esas dos filas: si no cupieran,
     * la captura las dejaría fuera en vez de fallar. El aviso son unas líneas más, y por eso se mira en
     * la captura y no solo en el test de la pantalla: lo que se quiere ver es que se lee **al lado del
     * interruptor encendido**, no al final de la sección.
     */
    @Test
    @Config(qualifiers = "es-rES-w411dp-h1900dp-normal-long-notround-any-420dpi-keyshidden-nonav")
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
     * Entrenamiento con la letra del sistema al 200 % (docs/07 §10), con la corta elegida y una distancia
     * introducida, rodada hasta la distancia: las filas crecen y la pantalla rueda, sin cortar ni el valor
     * ni los botones. Con las filas de la fase 7 debajo, lo que se ve al llegar a la distancia cambia; el
     * ajuste que se rueda hasta ver sigue siendo el mismo.
     */
    @Test
    fun entrenamientoConLetraGrande() {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de fuente no es un cualificador de recursos: se emula con la densidad
            CompositionLocalProvider(LocalDensity provides Density(base.density, LARGE_FONT_SCALE * base.fontScale)) {
                LectioTheme(dynamicColor = false) {
                    SettingsScreen(
                        SettingsUiState(
                            loading = false,
                            preferences = UserPreferences(
                                defaultSessionKind = SessionPlanKind.SHORT,
                                eyeDistanceCm = 38,
                            ),
                            expanded = setOf(SettingsSection.TRAINING),
                        ),
                        onIntent = {},
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("38 cm").performScrollTo()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/settings_training_large_font.png",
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

/** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
private const val LARGE_FONT_SCALE = 2f
