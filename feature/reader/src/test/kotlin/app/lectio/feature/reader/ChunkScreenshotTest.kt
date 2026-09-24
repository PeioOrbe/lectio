package app.lectio.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.designsystem.theme.colors
import app.lectio.core.model.ReaderTheme
import app.lectio.core.testing.LectioScreenshots
import app.lectio.feature.reader.components.BlockSummaryScreen
import app.lectio.feature.reader.components.ChunkPositionLabel
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Las dos pantallas que la lectura por trozos añade al lector (docs/05 §5, docs/10 §70d): la línea
 * de posición de antes de empezar y el resumen con «Siguiente trozo» y «Repetir este trozo».
 *
 * Se capturan por separado y no sobre [ReaderScreen] entera porque la cuenta atrás y la
 * presentación corren por fotogramas (CLAUDE.md, regla 4) y no se quedan nunca quietas para una
 * captura; el resumen y la etiqueta sí. Roborazzi las compara con `src/test/screenshots`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChunkScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun laPosicionDelTrozoAntesDeEmpezar() {
        val colors = ReaderTheme.DARK.colors()
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                Box(Modifier.fillMaxSize().background(colors.background)) {
                    ChunkPositionLabel(
                        ChunkLabel(chapter = "Capítulo 3", number = 2, of = 5),
                        colors.onBackground,
                        Modifier.align(Alignment.TopStart),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/chunk_position.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /**
     * Con la comprensión «sin medir» al lado del WPM real, como manda la regla 2 de CLAUDE.md. Con el tema
     * del lector, como la ruta (fase 6): «Siguiente trozo» lleva el fondo sobre el ancla.
     */
    @Test
    fun resumenDeUnTrozoConSeguirYRepetir() {
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                BlockSummaryScreen(
                    BlockSummary(
                        wordsPresented = 468,
                        activeMillis = 94_000,
                        nominalWpm = 300,
                        achievedWpm = 298.7,
                        backtrackCount = 2,
                        timingValid = true,
                        timingJitterFrames = 0.4,
                        completed = true,
                        chunkRead = true,
                        hasNextChunk = true,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/block_summary_chunk.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }
}
