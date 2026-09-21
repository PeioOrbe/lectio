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
import app.lectio.core.model.coherent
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
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlin.math.abs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El modo 4 con un `TextMeasurer` de verdad (docs/04 §4, docs/07 §2.2): los tests de
 * `:engine:chunking` y `:engine:rsvp` prueban la agrupación y el reparto con un medidor sintético,
 * y aquí se comprueba lo que solo la interfaz puede comprobar.
 *
 * - **El ancla de cada grupo cae en el píxel del ancla**, con tolerancia de 1 px, igual que la de
 *   una palabra en `AnchorStabilityTest`: «el ancla del grupo se calcula igual que el de una
 *   palabra» (docs/07 §2.2).
 * - **Ningún grupo se relaja.** El ancho máximo de un grupo no es el del texto, sino el que deja el
 *   lado más corto del ancla; si ese cálculo estuviera mal, los grupos anchos se saldrían de la
 *   pantalla y quedarían registrados como relajados.
 * - **Ningún grupo pasa de las palabras pedidas**, que es lo que dice la cifra de la pantalla.
 *
 * Con los ajustes por defecto (34 sp, margen de 24 dp, ancla al 42 %, ORP proporcional) en un
 * móvil de 411 dp, y tres palabras por fijación. La captura apila los grupos con su letra ancla en
 * color y una guía vertical en el ancla, y Roborazzi la compara con
 * `src/test/screenshots/group_anchor.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupAnchorTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun cadaGrupoCaeConSuAnclaEnElPixelDelAnclaYNingunoSeRelaja() {
        assertGroupsAnchored(material, capture = "src/test/screenshots/group_anchor.png")
    }

    /**
     * Lo que encontró la revisión de la fase 4: las estrategias de ORP ponen un tope al índice del
     * ancla —cinco letras en la proporcional—, así que en un grupo largo el ancla cae mucho más a la
     * izquierda que el 35 % que suponía el ancho máximo, y el grupo se sale por la derecha. A 34 sp y
     * con tres palabras no se veía; a 18 sp y con seis, sí.
     */
    @Test
    fun conLetraPequenaYSeisPalabrasTampocoSeRelajaNinguno() {
        val small = UserPreferences(
            orpEnabled = true,
            timingMode = TimingModeId.CONSTANT,
            wordsPerFixation = 6,
            fontSizeSp = 18f,
        )
            .coherent()
        assertGroupsAnchored(materialOf(small), capture = null, wordsPerFixation = 6)
    }

    private fun assertGroupsAnchored(
        material: ReadingMaterial,
        capture: String?,
        wordsPerFixation: Int = WORDS_PER_FIXATION,
    ) {
        var compiled: CompiledBlock? = null
        var anchorX = 0f
        compose.setContent {
            val measurer = rememberTextMeasurer(cacheSize = 0)
            val density = LocalDensity.current
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val margin = material.preferences.horizontalMarginDp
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
        val groups = (0 until block.size).filter { block.items.kinds[it] == ItemKind.GROUP }

        groups.size shouldBeGreaterThan 0
        groups.filter { block.items.wordsIn[it] > wordsPerFixation }.shouldBeEmpty()
        groups.filter { block.anchorRelaxed[it] }.map { block.display[it] }.shouldBeEmpty()
        val offCenter = groups.filter { i ->
            abs(block.offsetPx[i] + (block.anchorGlyphLeftPx[i] + block.anchorGlyphRightPx[i]) / 2f - anchorX) > 1f
        }
        offCenter.shouldBeEmpty()
        // todas las palabras del texto están en algún ítem, y ninguna dos veces
        block.items.wordCount() shouldBe material.tokens.count { it.isWord }

        if (capture != null) {
            compose.onRoot().captureRoboImage(capture, roborazziOptions = LectioScreenshots.options)
        }
    }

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
                if (block.isPause(i)) continue
                val layout = block.layouts[i]
                val topLeft = Offset(block.offsetPx[i], y - layout.firstBaseline)
                drawText(layout, color = Color(colors.textArgb), topLeft = topLeft)
                if (block.anchorDisplayIndex[i] >= 0) {
                    val l = topLeft.x + block.anchorGlyphLeftPx[i]
                    val r = topLeft.x + block.anchorGlyphRightPx[i]
                    clipRect(left = l, top = 0f, right = r, bottom = size.height) {
                        drawText(layout, color = Color(colors.anchorArgb), topLeft = topLeft)
                    }
                }
                y += step
            }
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val WORDS_PER_FIXATION = 3

        val prefs = UserPreferences(
            orpEnabled = true,
            timingMode = TimingModeId.CONSTANT,
            wordsPerFixation = WORDS_PER_FIXATION,
        ).coherent()

        /** Palabras cortas, largas, funcionales y una frase que termina: lo que el coste tiene que sopesar. */
        const val CONTENT = "La amplitud perceptiva es real pero limitada. Los lectores rápidos la aprovechan mejor " +
            "que los lentos, y eso no se consigue de un día para otro."
        val material = materialOf(prefs)

        fun materialOf(prefs: UserPreferences) = ReadingMaterial(
            text = TextRecord(
                id = "t", title = "grupos", author = null, source = TextSource.PASTED, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 24, charCount = 0, syllableCount = 0,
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
