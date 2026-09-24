package app.lectio.feature.home

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.TextGenre
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.adaptive.LevelTable
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la pantalla de inicio (docs/10 §156b): «Entrenar» con su nivel, la sesión que se puede
 * retomar, el trozo con el que seguir, las tres entradas y los textos recientes; y el inicio recién
 * instalado, sin textos y en el nivel 1. Ningún WPM en ninguna de las dos (docs/07 §8). Roborazzi
 * las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun inicioConSesionParaRetomarTrozoPendienteYTextosRecientes() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(
                    state = HomeUiState(
                        loading = false,
                        train = TrainCard(LevelTable()[3]),
                        resume = ResumeCard(
                            sessionId = "s",
                            textId = "1",
                            title = "El aprendizaje rápido",
                            wordsRead = 380,
                        ),
                        continueReading = ContinueCard(
                            textId = "2",
                            segmentId = "k1",
                            title = "Sobre la memoria",
                            chapter = "Capítulo 3",
                            chunkNumber = 2,
                            chunkCount = 5,
                        ),
                        recent = listOf(
                            recent("1", "El aprendizaje rápido", words = 1_240, difficulty = 0.35),
                            recent("2", "Sobre la memoria", words = 4_800, difficulty = 0.7),
                            recent("3", "Cómo leemos", words = 9_600, difficulty = 0.55),
                        ),
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/home.png", roborazziOptions = LectioScreenshots.options)
    }

    @Test
    fun inicioSinNingunTexto() {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                HomeScreen(state = HomeUiState(loading = false, train = TrainCard(LevelTable()[1])), onIntent = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/home_empty.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun recent(
        id: String,
        title: String,
        words: Int,
        difficulty: Double,
    ) = RecentText(
        textId = id,
        title = title,
        author = "Autor",
        genre = TextGenre.DIVULGACION,
        words = words,
        difficulty = difficulty,
    )
}
