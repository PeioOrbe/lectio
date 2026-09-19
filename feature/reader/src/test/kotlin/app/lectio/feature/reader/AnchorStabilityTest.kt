package app.lectio.feature.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockCompiler
import app.lectio.feature.reader.block.CompiledBlock
import app.lectio.feature.reader.components.readerGeometry
import app.lectio.feature.reader.components.readerTextStyle
import app.lectio.feature.reader.components.textBounds
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El test de anclaje de docs/04 §3.3: las palabras `a`, `de`, `casa`, `lectura`, `cerebro`,
 * `comprensión`, `internacional` y `extraordinariamente` tienen que caer con su letra ancla en el
 * mismo píxel, con tolerancia de 1 px. Es la prueba objetiva de que el modo ORP hace lo que
 * dice; si falla, el modo ORP miente.
 *
 * Se hace con los ajustes por defecto (34 sp, margen de 24 dp, ancla al 42 %) en un móvil de
 * 411 dp. Ahí `extraordinariamente` entera no cabe con su letra ancla sobre el ancla, así que
 * se parte por sílaba (docs/10 §44b) y cada trozo se ancla por su propia letra: ningún ítem se
 * relaja. Se comprueba dos veces: sobre los desplazamientos que calcula [BlockCompiler] con un
 * `TextMeasurer` real, y con la captura de los ítems apilados, que Roborazzi compara con
 * `src/test/screenshots/anchor_stability.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnchorStabilityTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elAnclaCaeEnElMismoPixelEnLasOchoPalabras() {
        var compiled: CompiledBlock? = null
        var anchorX = 0f
        compose.setContent {
            val measurer = rememberTextMeasurer(cacheSize = 0)
            val density = LocalDensity.current
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val margin = prefs.horizontalMarginDp
            val geometry = readerGeometry(widthPx, heightPx, density, orpEnabled = true, horizontalMarginDp = margin)
            val (left, right) = textBounds(widthPx, density, margin)
            val block =
                compiled ?: BlockCompiler(measurer, readerTextStyle(material.snapshot), left, right, geometry.anchorX)
                    .compile(material)
                    .also {
                        compiled = it
                        anchorX = geometry.anchorX
                    }
            Stacked(block, anchorX, density)
        }
        compose.waitForIdle()
        val block = requireNotNull(compiled)
        val shown = (0 until block.size).filter { block.items.kinds[it].isText() }
        shown.map { block.items.wordIndex[it] }.distinct().size shouldBe WORDS.size
        val centers = shown.map { i ->
            block.offsetPx[i] +
                (block.anchorGlyphLeftPx[i] + block.anchorGlyphRightPx[i]) / 2f
        }
        centers.filter { abs(it - anchorX) > 1f }.shouldBeEmpty()
        shown.filter { block.anchorRelaxed[it] }.shouldBeEmpty()
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/anchor_stability.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun ItemKind.isText() = this == ItemKind.WORD || this == ItemKind.WORD_PART

    /** Los ítems apilados, cada uno en su desplazamiento, la letra ancla en color y una guía en el ancla. */
    @Suppress("MagicNumber")
    @androidx.compose.runtime.Composable
    private fun Stacked(
        block: CompiledBlock,
        anchorX: Float,
        density: Density,
    ) {
        val colors = ReaderTheme.DARK
        Canvas(Modifier.fillMaxSize().background(Color(colors.backgroundArgb))) {
            val step = 56f * density.density
            drawLine(Color(colors.guideArgb), Offset(anchorX, 0f), Offset(anchorX, size.height), 2f * density.density)
            var y = step
            for (i in 0 until block.size) {
                if (!block.items.kinds[i].isText()) continue
                val layout = block.layouts[i]
                val topLeft = Offset(block.offsetPx[i], y - layout.firstBaseline)
                drawText(layout, color = Color(colors.textArgb), topLeft = topLeft)
                val l = topLeft.x + block.anchorGlyphLeftPx[i]
                val r = topLeft.x + block.anchorGlyphRightPx[i]
                clipRect(left = l, top = 0f, right = r, bottom = size.height) {
                    drawText(layout, color = Color(colors.anchorArgb), topLeft = topLeft)
                }
                y += step
            }
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        val WORDS =
            listOf("a", "de", "casa", "lectura", "cerebro", "comprensión", "internacional", "extraordinariamente")
        val prefs = UserPreferences(orpEnabled = true, timingMode = TimingModeId.CONSTANT)
        val content = WORDS.joinToString(" ")
        val material = ReadingMaterial(
            text = TextRecord(
                id = "t", title = "ancla", author = null, source = TextSource.PASTED, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 8, charCount = 0, syllableCount = 0, sentenceCount = 1,
                paragraphCount = 1, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
                meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
                ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
                isCurated = false,
            ),
            content = content,
            tokens = Tokenizer().tokenize(content),
            snapshot = SessionConfigSnapshot.of(prefs, "NONE", null),
            preferences = prefs,
        )
    }
}
