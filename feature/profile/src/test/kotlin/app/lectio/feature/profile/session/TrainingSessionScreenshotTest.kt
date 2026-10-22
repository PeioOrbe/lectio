package app.lectio.feature.profile.session

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.StepDestination
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El anfitrión de una sesión con plan (docs/02 §4, docs/10 §156b): un paso de cada tipo —el
 * calentamiento con «Saltar», una lectura del par con su WPM de consigna, un ejercicio, unas preguntas
 * inmediatas, que no dicen cuántas, y la retención—, el
 * diálogo de salir, la sesión ya cerrada, y el calentamiento con la letra del sistema al 200 % (docs/07 §10).
 * El diálogo vive en su propia ventana y se captura con `captureScreenRoboImage`, que las compone todas.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrainingSessionScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private val steps = SessionFixtures.FULL

    private fun ready(
        index: Int,
        title: String? = null,
        confirmingExit: Boolean = false,
    ) = TrainingSessionUiState.Ready(
        planKind = SessionPlanKind.FULL,
        step = TrainingSessionMapping.card(StepDestination.of(steps[index], steps.size), title),
        confirmingExit = confirmingExit,
    )

    @Test
    fun calentamientoConSaltar() {
        capture("training_session_warmup") { TrainingSessionScreen(ready(0), onIntent = {}) }
    }

    @Test
    fun lecturaDelParConSuWpm() {
        capture("training_session_reading_pair") {
            TrainingSessionScreen(ready(5, title = "Sobre la memoria"), onIntent = {})
        }
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun lecturaDelParConSuWpmEnLaTableta() {
        capture("training_session_tablet") {
            TrainingSessionScreen(ready(5, title = "Sobre la memoria"), onIntent = {})
        }
    }

    @Test
    fun ejercicioDeCampoVisual() {
        capture("training_session_drill") { TrainingSessionScreen(ready(2), onIntent = {}) }
    }

    @Test
    fun preguntasInmediatasSinDecirCuantas() {
        // el cuestionario las cuenta con la trampa, que no se sabe antes de prepararlas
        capture("training_session_questions") { TrainingSessionScreen(ready(4), onIntent = {}) }
    }

    @Test
    fun retencion() {
        capture("training_session_retention") { TrainingSessionScreen(ready(10), onIntent = {}) }
    }

    @Test
    fun sesionCerrada() {
        capture("training_session_closed") { TrainingSessionScreen(TrainingSessionUiState.Closed, onIntent = {}) }
    }

    @Test
    fun calentamientoConLetraGrande() {
        capture("training_session_warmup_large_font", fontScale = LARGE_FONT_SCALE) {
            TrainingSessionScreen(ready(0), onIntent = {})
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun dialogoDeSalir() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                TrainingSessionScreen(ready(3, title = "Sobre la memoria", confirmingExit = true), onIntent = {})
            }
        }
        compose.waitForIdle()
        captureScreenRoboImage(
            "src/test/screenshots/training_session_exit.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun capture(
        name: String,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val base = LocalDensity.current
            // la escala de letra no es un cualificador de recursos: se emula con la densidad, como en la biblioteca
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale * base.fontScale)) {
                LectioTheme(dynamicColor = false) { content() }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private companion object {
        /** El tamaño de letra grande de Android (200 %), el mayor que ofrece el sistema sin accesibilidad. */
        const val LARGE_FONT_SCALE = 2f
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
