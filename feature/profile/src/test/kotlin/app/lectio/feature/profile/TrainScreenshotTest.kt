package app.lectio.feature.profile

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.TextGenre
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.TextRequirement
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «Entrenar» con plan y sin texto (docs/10 §156b). El único WPM es el de partida, con su
 * procedencia: una consigna (docs/10 §179a). Roborazzi las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TrainScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun capture(
        name: String,
        state: TrainUiState,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                TrainScreen(state = state, onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun planListoConTrozo() {
        capture(
            "train_ready",
            TrainUiState.Ready(
                level = Samples.table[3],
                textId = "t",
                title = "Sobre la memoria",
                genre = TextGenre.DIVULGACION,
                segmentId = "k1",
                chunk = ChunkLabel(chapter = "Capítulo 3", number = 2, of = 5),
                wordCount = 520,
                fixationsPerLine = 3,
                startWpm = 250,
                startFromAdaptive = false,
                probe = false,
            ),
        )
    }

    @Test
    fun sinTextoQueCumpla() {
        capture(
            "train_no_text",
            TrainUiState.NoText(
                level = Samples.table[6],
                requirement = TextRequirement(chunk = false, minWords = 600, maxWords = 900, difficultyAbove = null),
            ),
        )
    }

    /** El nivel 2: su palanca son los grupos, que esta sesión no aplica, y se dice qué aplica. */
    @Test
    fun nivelDeGruposConPlan() {
        capture(
            "train_ready_groups",
            TrainUiState.Ready(
                level = Samples.table[2],
                textId = "t",
                title = "Sobre la memoria",
                genre = TextGenre.DIVULGACION,
                segmentId = "k0",
                chunk = ChunkLabel(chapter = "", number = 1, of = 4),
                wordCount = 480,
                fixationsPerLine = 3,
                startWpm = 250,
                startFromAdaptive = false,
                probe = false,
                groupsPending = true,
            ),
        )
    }
}
