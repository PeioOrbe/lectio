package app.lectio.feature.reader

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioReaderTheme
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.UserPreferences
import app.lectio.core.testing.LectioScreenshots
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.conventionalPage
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.conventional.ConventionalScreen
import app.lectio.feature.reader.conventional.ConventionalUiState
import app.lectio.feature.reader.paged.PageCompiler
import app.lectio.feature.reader.paged.pageGeometry
import app.lectio.feature.reader.paged.pagedTextStyle
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.Instant
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * El modo 1 (docs/07 §2.4), ya en páginas (docs/10 §57b). Lo que la captura vigila no es el estilo:
 * es que el texto tenga la medida de línea corta y el interlineado ancho que el documento pide,
 * porque una maquetación mala se mediría como lectura lenta y este modo es la referencia de todos los
 * demás. La segunda captura es el mismo texto **con marcapasos**, que es otro modo (§54d): un renglón
 * resaltado y nada más, porque el marcapasos se puede ignorar. La tercera, el mismo texto con un párrafo
 * más **en dos columnas estrechas** (docs/10 §119c): la de la izquierda llena y el texto que sigue arriba
 * en la de la derecha, sin asomar por debajo de la primera.
 *
 * Con el tema del lector (`LectioReaderTheme`), como la ruta: «He terminado» lleva el fondo sobre el
 * ancla, no el morado de Material.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConventionalScreenshotTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun elTextoMaquetadoYCronometradoSinNadaQueSeMueva() {
        capture(paced = false, columns = 1, "src/test/screenshots/conventional_reading.png")
    }

    @Test
    fun conMarcapasosSoloSeResaltaUnRenglon() {
        capture(paced = true, columns = 1, "src/test/screenshots/conventional_paced.png")
    }

    @Test
    fun enDosColumnasEstrechasLaIzquierdaYDespuesLaDerecha() {
        capture(paced = false, columns = 2, "src/test/screenshots/conventional_two_columns.png", LONG_PASSAGE)
    }

    private fun capture(
        paced: Boolean,
        columns: Int,
        path: String,
        passage: String = PASSAGE,
    ) {
        // el reloj de Compose a mano: un solo fotograma, y el marcapasos se queda en su tercer renglón
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LectioReaderTheme(ReaderTheme.DARK) {
                val tokens = remember(passage) { Tokenizer().tokenize(passage) }
                val block = pagedBlock(paced, columns, passage, tokens)
                val pacer = remember(block) {
                    if (paced) BlockRunner(block.items, tokens, WPM, FRAME, THIRD_LINE, Instant.EPOCH) else null
                }
                ConventionalScreen(
                    state = ConventionalUiState.Reading(
                        block = block,
                        theme = ReaderTheme.DARK,
                        page = 0,
                        pacer = pacer,
                        pacerRunning = paced,
                        marks = if (paced) 0 else 2,
                        // el pasaje cabe en una página, también el largo en dos columnas: «He terminado» a la vista
                        reachedEnd = true,
                        hapticsEnabled = true,
                    ),
                    onIntent = {},
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.onRoot().captureRoboImage(path, roborazziOptions = LectioScreenshots.options)
    }

    @Composable
    private fun pagedBlock(
        paced: Boolean,
        columns: Int,
        passage: String,
        tokens: List<Token>,
    ): PagedBlock {
        val measurer = rememberTextMeasurer(cacheSize = 0)
        val density = LocalDensity.current
        return remember(paced, columns, passage) {
            val prefs = UserPreferences()
            val snapshot = SessionConfigSnapshot.of(prefs, "NONE", null)
                .conventionalPage(pacerWpm = if (paced) WPM else null, columns = columns)
            val material = ReadingMaterial(
                text = RECORD,
                content = passage,
                tokens = tokens,
                snapshot = snapshot,
                preferences = prefs,
            )
            val page = pageGeometry(
                WIDTH_DP * density.density,
                HEIGHT_DP * density.density,
                density,
                MARGIN_DP,
                snapshot.columnCount,
            )
            PageCompiler(measurer, pagedTextStyle(), page).compile(material)
        }
    }

    private companion object {
        const val WIDTH_DP = 411f
        const val HEIGHT_DP = 891f
        const val MARGIN_DP = 24
        const val WPM = 250
        const val FRAME = 16_666_667L
        const val THIRD_LINE = 2

        val PASSAGE = listOf(
            "En algunas llanuras de regadío ocurre algo que desconcierta a quien lo ve por primera " +
                "vez: la tubería de un pozo sobresale del suelo más de lo que sobresalía hace " +
                "veinte años. Nadie la ha levantado.",
            "Ha pasado lo contrario, y es más lento y más difícil de deshacer: el terreno de " +
                "alrededor ha bajado. Cuando se extrae agua de un acuífero más deprisa de lo que " +
                "se repone, las capas de arcilla que había entre la arena se compactan.",
        ).joinToString("\n\n")

        /** Con un párrafo más, que en dos columnas no cabe en la de la izquierda y sigue en la de la derecha. */
        val LONG_PASSAGE = PASSAGE + "\n\n" +
            "La arcilla compactada no recupera su volumen aunque el acuífero vuelva a llenarse. Por eso el " +
            "descenso se mide en centímetros por año y se suma década tras década, y por eso quien lo estudia " +
            "habla de un daño que se puede frenar pero casi nunca deshacer."
        val RECORD = TextRecord(
            id = "t", title = "El suelo que baja", author = null, source = TextSource.PASTED, originalUri = null,
            contentPath = "", contentHash = "h", language = "es", genre = TextGenre.DIVULGACION,
            genreAssignedBy = AssignedBy.USER, wordCount = 96, charCount = 0, syllableCount = 0, sentenceCount = 4,
            paragraphCount = 2, inflesz = null, fernandezHuerta = null, meanWordLength = 0.0,
            meanSentenceLength = 0.0, rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.0,
            ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
            isCurated = false,
        )
    }
}
