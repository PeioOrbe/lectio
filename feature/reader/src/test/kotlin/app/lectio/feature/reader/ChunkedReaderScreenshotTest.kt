package app.lectio.feature.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.components.ControlSheetContent
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El modo 4 tal como se ve (docs/07 §2.2 y §2.7), con los ajustes por defecto salvo tres palabras
 * por fijación, en un móvil de 411 dp y en español:
 *
 * - **La pantalla de lectura en pausa**: el primer grupo con su letra ancla en color, el punto tenue
 *   que marca dónde mirar (guía 2 o más) y abajo «380 WPM · 3 palabras/fijación».
 * - **El panel** con las dos filas de la fase 4 donde las pone el dibujo del documento, la etiqueta
 *   de P2 junto a la primera y la nota de qué abre sesión nueva.
 *
 * Roborazzi las compara con `src/test/screenshots/chunked_reading.png` y `control_sheet_grouping.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChunkedReaderScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lecturaPorGruposEnPausa() {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                ReaderScreen(readingState(Phase.PAUSED), onIntent = {}, onOpenSettings = {})
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/chunked_reading.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    fun panelConPalabrasPorFijacionYNivelDeGuia() {
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                        ControlSheetContent(readingState(Phase.PANEL), onIntent = {}, onOpenSettings = {})
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/control_sheet_grouping.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Un bloque del modo 4 compilado con la geometría de esta pantalla, como lo prepara el ViewModel. */
    @Composable
    private fun readingState(phase: Phase): ReaderUiState.Reading {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(phase) {
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val margin = prefs.horizontalMarginDp
            val geometry = readerGeometry(widthPx, heightPx, density, orpEnabled = true, horizontalMarginDp = margin)
            val (left, right) = textBounds(widthPx, density, margin)
            val compiled = BlockCompiler(measurer, readerTextStyle(material.snapshot), left, right, geometry.anchorX)
                .compile(material)
            val runner = BlockRunner(compiled.items, material.tokens, WPM, FRAME_NANOS, firstItem = 0, Instant.EPOCH)
            ReaderUiState.Reading(
                compiled = compiled,
                runner = runner,
                phase = phase,
                wpm = WPM,
                snapshot = material.snapshot,
                minWpm = prefs.minWpm,
                maxWpm = material.snapshot.maxWpm,
                wpmStep = material.snapshot.wpmStep,
                started = true,
            )
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val WPM = 380
        const val FRAME_NANOS = 16_666_667L

        val prefs = UserPreferences(orpEnabled = true, wordsPerFixation = 3, guideLevel = GuideLevel.ZONE_AND_DIM.level)
            .coherent()

        const val CONTENT = "La amplitud perceptiva es real pero limitada. Los lectores rápidos la aprovechan mejor."
        val material = ReadingMaterial(
            text = TextRecord(
                id = "t", title = "grupos", author = null, source = TextSource.PASTED, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 13, charCount = 0, syllableCount = 0,
                sentenceCount = 2, paragraphCount = 1, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
                meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
                ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
                isCurated = false,
            ),
            content = CONTENT,
            tokens = Tokenizer().tokenize(CONTENT),
            snapshot = SessionConfigSnapshot.of(prefs, "NONE", null),
            preferences = prefs,
        )
    }
}
