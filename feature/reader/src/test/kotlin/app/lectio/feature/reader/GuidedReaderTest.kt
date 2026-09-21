package app.lectio.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import app.lectio.engine.rsvp.ItemKind
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import com.github.takahirom.roborazzi.captureRoboImage
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **Modo 5 — fijaciones guiadas** (docs/07 §2.3) con un `TextMeasurer` de verdad: lo que solo se
 * puede comprobar con la maquetación real. Las zonas cubren todas las palabras, ninguna cruza de un
 * renglón a otro, el punto de fijación cae dentro de su zona y las páginas avanzan en orden. Con una
 * fijación por renglón, cada zona es el renglón entero.
 *
 * Y las dos capturas del modo, la pantalla de lectura en pausa con guía 3 y con guía 1, que Roborazzi
 * compara con `src/test/screenshots/guided_reading_guide3.png` y `guided_reading_guide1.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GuidedReaderTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun lasZonasCubrenElTextoSinCruzarRenglonYElPuntoCaeDentro() {
        val block = compile(prefsOf(fixations = 3, guide = GuideLevel.ZONE_AND_DIM))
        val items = block.items
        val zones = (0 until items.size).filter {
            items.kinds[it] == ItemKind.GROUP || items.kinds[it] == ItemKind.WORD
        }
        val layout = block.paged.layout
        val tokens = material(prefsOf(3, GuideLevel.ZONE_AND_DIM)).tokens

        items.wordCount() shouldBe tokens.count { it.isWord }
        zones.size shouldBeGreaterThan 0
        zones.filter { i ->
            layout.getLineForOffset(tokens[items.tokenIndex[i]].start) !=
                layout.getLineForOffset(tokens[items.tokenEnd[i] - 1].start)
        }.shouldBeEmpty()
        zones.filter { i ->
            val z = block.zones
            !(z.left[i] < z.right[i] && z.top[i] < z.bottom[i] && z.pointX[i] in z.left[i]..z.right[i])
        }.shouldBeEmpty()
        (1 until items.size).filter { block.zones.page[it] < block.zones.page[it - 1] }.shouldBeEmpty()
    }

    // docs/07 §2.3: con una fijación por renglón y guía 0 el modo 5 «es» lectura convencional con
    // marcapasos. Solo es cierto si una fijación es el renglón entero.
    @Test
    fun conUnaFijacionPorRenglonCadaZonaEsElRenglon() {
        val block = compile(prefsOf(fixations = 1, guide = GuideLevel.NONE))
        val items = block.items
        val shownLines = block.paged.tokenLines(material(prefsOf(1, GuideLevel.NONE)).tokens).size
        (0 until items.size).count { !block.isPause(it) } shouldBe shownLines
    }

    // Lo encontró la revisión de la fase 4: el tokenizador deja «teórico-práctico» entero, pero la
    // maquetación puede partirlo tras el guion, y una palabra más ancha que la columna la parte a la
    // fuerza. La zona tiene que acabar en el borde de su renglón, no con el rectángulo invertido.
    @Test
    fun unaPalabraQueLaMaquetacionParteSeCortaEnElBordeDeSuRenglon() {
        val content = (1..6).joinToString(" ") { "el análisis teórico-práctico del problema franco-alemán" } +
            " anticonstitucionalísimamenteelectroencefalográficamente fin."
        var blocks: List<PagedBlock> = emptyList()
        compose.setContent {
            blocks =
                (1..3).map { fixations -> pagedBlock(material(prefsOf(fixations, GuideLevel.ZONE_AND_DIM), content)) }
        }
        compose.waitForIdle()
        blocks.size shouldBe 3
        for (block in blocks) {
            val z = block.zones
            (0 until block.size).filter { !block.isPause(it) }
                .filter { !(z.left[it] < z.right[it] && z.pointX[it] in z.left[it]..z.right[it]) }
                .shouldBeEmpty()
            // y la zona cubre cada letra suya que cae en su renglón, también la parte de la palabra
            // partida que se queda en él: acabar en la letra del renglón siguiente la dejaría corta
            (0 until block.size).filter { !block.isPause(it) }
                .filter { lettersOutsideZone(block, it, content) > 0 }
                .shouldBeEmpty()
        }
    }

    // Lo encontró la revisión de E: la maquetación puede cortar tras una raya y dejarla al final del
    // renglón anterior. La zona del renglón siguiente empezaba en la caja de esa raya, casi en el borde
    // derecho, y con el ORP activado compilar lanzaba (`coerceIn` con un rango vacío).
    @Test
    fun unaRayaQueSeQuedaEnElRenglonAnteriorNoInvierteLaZona() {
        val speakers = listOf("dijo", "respondió Marta", "añadió", "murmuró el viejo", "gritó")
        val content = (1..60).joinToString(" ") { n ->
            "ya " + "voy ".repeat(n % 5) + "a" + "a".repeat(n % 9) + " —${speakers[n % speakers.size]}"
        }
        var blocks: List<PagedBlock> = emptyList()
        compose.setContent {
            blocks = (1..3).map { k -> pagedBlock(material(prefsOf(k, GuideLevel.ZONE_AND_DIM), content)) }
        }
        compose.waitForIdle()
        blocks.size shouldBe 3
        val layout = blocks.first().paged.layout
        // la condición del caso: algún renglón empieza justo después de una raya
        (1 until layout.lineCount).count { content[layout.getLineStart(it) - 1] == '—' } shouldBeGreaterThan 0
        for (block in blocks) {
            val z = block.zones
            (0 until block.size).filter { !block.isPause(it) }
                .filter { !(z.left[it] <= z.right[it] && z.pointX[it] in z.left[it]..z.right[it]) }
                .shouldBeEmpty()
        }
    }

    private fun lettersOutsideZone(
        block: PagedBlock,
        i: Int,
        content: String,
    ): Int {
        val layout = block.paged.layout
        val items = block.items
        val line = layout.getLineForOffset(items.charStart[i])
        return (items.charStart[i] until items.charEnd[i])
            .filter { content[it].isLetterOrDigit() && layout.getLineForOffset(it) == line }
            .count {
                val box = layout.getBoundingBox(it)
                box.left < block.zones.left[i] - EDGE_PX || box.right > block.zones.right[i] + EDGE_PX
            }
    }

    @Test
    fun lecturaGuiadaConGuia3() {
        capture(
            prefsOf(fixations = 3, guide = GuideLevel.ZONE_AND_DIM),
            "src/test/screenshots/guided_reading_guide3.png",
        )
    }

    @Test
    fun lecturaGuiadaConGuia1() {
        capture(prefsOf(fixations = 2, guide = GuideLevel.POINT), "src/test/screenshots/guided_reading_guide1.png")
    }

    private fun compile(
        prefs: UserPreferences,
        content: String = CONTENT,
    ): PagedBlock {
        var block: PagedBlock? = null
        compose.setContent { block = pagedBlock(material(prefs, content)) }
        compose.waitForIdle()
        return requireNotNull(block)
    }

    private fun capture(
        prefs: UserPreferences,
        path: String,
    ) {
        val m = material(prefs)
        compose.setContent {
            LectioTheme(darkTheme = true, dynamicColor = false) {
                val block = pagedBlock(m)
                // en la cuarta zona, para que se vea que el resalte no está siempre al principio
                val first = minOf(FOURTH_ITEM, block.size - 1)
                val runner =
                    remember(block) { BlockRunner(block.items, m.tokens, WPM, FRAME_NANOS, first, Instant.EPOCH) }
                ReaderScreen(
                    ReaderUiState.Reading(
                        compiled = block,
                        runner = runner,
                        phase = Phase.PAUSED,
                        wpm = WPM,
                        snapshot = m.snapshot,
                        minWpm = prefs.minWpm,
                        maxWpm = m.snapshot.maxWpm,
                        wpmStep = m.snapshot.wpmStep,
                        started = true,
                    ),
                    onIntent = {},
                    onOpenSettings = {},
                )
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(path, roborazziOptions = LectioScreenshots.options)
    }

    /** El bloque paginado con la geometría de esta pantalla, como lo prepara la ruta del lector. */
    @Composable
    private fun pagedBlock(m: ReadingMaterial): PagedBlock {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(m) {
            val widthPx = WIDTH_DP * density.density
            val heightPx = HEIGHT_DP * density.density
            val page = pageGeometry(widthPx, heightPx, density, m.snapshot.horizontalMarginDp)
            PageCompiler(measurer, pagedTextStyle(), page).compile(m)
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val WPM = 340
        const val FRAME_NANOS = 16_666_667L
        const val FOURTH_ITEM = 3

        /** Lo que se tolera en el borde de una zona: el redondeo de la maquetación, no una letra. */
        const val EDGE_PX = 1f

        fun prefsOf(
            fixations: Int,
            guide: GuideLevel,
        ) = UserPreferences(orpEnabled = true, fixationsPerLine = fixations, guideLevel = guide.level).coherent()

        const val CONTENT = "El aprendizaje rápido requiere práctica deliberada y una buena capacidad de " +
            "concentración, además de un entorno que permita mantener la atención durante periodos " +
            "largos.\n\nLa amplitud perceptiva es real pero limitada. Los lectores rápidos la aprovechan " +
            "mejor que los lentos, y eso no se consigue de un día para otro."

        fun material(
            prefs: UserPreferences,
            content: String = CONTENT,
        ) = ReadingMaterial(
            text = TextRecord(
                id = "t", title = "guiada", author = null, source = TextSource.PASTED, originalUri = null,
                contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
                genreAssignedBy = AssignedBy.USER, wordCount = 50, charCount = 0, syllableCount = 0,
                sentenceCount = 3, paragraphCount = 2, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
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
