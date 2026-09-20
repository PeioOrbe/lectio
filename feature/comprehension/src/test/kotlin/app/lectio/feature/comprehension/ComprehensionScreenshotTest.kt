package app.lectio.feature.comprehension

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.QuestionType
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las tres caras de la comprensión. La que más importa es la tercera: **sin medir** es un
 * resultado y tiene que verse como tal, no como una pantalla rota (docs/00 P1, CLAUDE.md regla 2).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComprehensionScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: ComprehensionUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ComprehensionScreen(state = state, onIntent = {}, onDone = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun respondiendoUnaPreguntaConSuEscalaDeSeguridad() {
        capture(
            "comprehension_answering",
            ComprehensionUiState.Answering(
                questions = (0 until 7).map { question(it, trap = it == 6) },
                index = 1,
                selected = mapOf("set-1#1" to 2),
                confidence = mapOf("set-1#1" to 3),
            ),
        )
    }

    @Test
    fun laCorreccionConLosTresNumerosYLaEvidencia() {
        capture(
            "comprehension_reviewed",
            ComprehensionUiState.Reviewed(
                items = listOf(
                    ReviewedItem(
                        question = question(0),
                        selectedIndex = 0,
                        isCorrect = true,
                        evidence = "la tubería de un pozo sobresale del suelo",
                    ),
                    ReviewedItem(
                        question = question(1, type = QuestionType.MAIN_IDEA, evidence = null),
                        selectedIndex = 2,
                        isCorrect = false,
                        evidence = null,
                    ),
                    ReviewedItem(
                        question = question(2, trap = true, evidence = null),
                        selectedIndex = null,
                        isCorrect = false,
                        evidence = null,
                    ),
                ),
                result = result(),
                trapFailed = true,
                missingTypes = mapOf(QuestionType.INFERENCE to 2),
            ),
        )
    }

    @Test
    fun sinMedirEsUnResultadoYSeVeComoTal() {
        capture(
            "comprehension_unmeasured",
            ComprehensionUiState.Unmeasured(
                reason = UnmeasuredReason.NO_QUESTIONS,
                result = result(comprehension = null),
            ),
        )
    }
}
