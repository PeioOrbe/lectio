package app.lectio.feature.importer

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.TextGenre
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.ingest.CleanerIds
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la importación de un fichero (docs/10 §156b): el selector de páginas con y sin
 * miniaturas (docs/05 §5), la extracción con su progreso, el PDF escaneado (docs/10 §60), los fallos
 * que dejan volver a elegir páginas del mismo PDF y la revisión con un texto demasiado largo para el
 * editor (docs/05 §4). Roborazzi las compara con `src/test/screenshots/import_*.png`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportFileScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun paginasConMiniaturas() = capture(
        "import_pages_thumbnails",
        ImportStep.Pages(
            PageSelection.typed(PageSelectionUi(pageCount = 52), "1-3, 5").copy(
                thumbnailsAvailable = true,
                // la 6 aún sin dibujar: la rejilla la pide al aparecer
                thumbnails = (0..4).associateWith(::page),
            ),
        ),
    )

    /** La misma en la tableta: la rejilla de miniaturas usa el ancho entero, con más páginas por fila (G901). */
    @Test
    @Config(qualifiers = TABLET)
    fun paginasConMiniaturasEnLaTableta() = capture(
        "import_pages_tablet",
        ImportStep.Pages(
            PageSelection.typed(PageSelectionUi(pageCount = 52), "1-3, 5").copy(
                thumbnailsAvailable = true,
                // la 6 aún sin dibujar: la rejilla la pide al aparecer
                thumbnails = (0..4).associateWith(::page),
            ),
        ),
    )

    @Test
    fun paginasSinMiniaturasYRangoMalEscrito() = capture(
        "import_pages_no_thumbnails",
        ImportStep.Pages(PageSelection.typed(PageSelectionUi(pageCount = 52), "12-18, 60-")),
    )

    @Test
    fun extrayendo() = capture("import_extracting", ImportStep.Extracting(done = 12, total = 52))

    /** El plural va con el total: «1 de 1 página», no «1 de 1 páginas». */
    @Test
    fun extrayendoUnaPaginaVaEnSingular() {
        show(ImportStep.Extracting(done = 0, total = 1))
        compose.onNodeWithText("0 de 1 página").assertIsDisplayed()
    }

    /**
     * B25 de la revisión de la capa B: un EPUB se extrae fichero a fichero, y esos ficheros no son las páginas
     * de ningún lector. El progreso dice partes, con su plural, y la palabra «página» no sale.
     */
    @Test
    fun unEpubCuentaPartesYNoPaginas() {
        show(ImportStep.Extracting(done = 12, total = 27, unit = ExtractionUnit.PARTS))
        compose.onNodeWithText("12 de 27 partes").assertIsDisplayed()
        compose.onAllNodesWithText("página", substring = true, ignoreCase = true).assertCountEquals(0)
    }

    @Test
    fun lasPartesTambienVanEnSingular() {
        show(ImportStep.Extracting(done = 0, total = 1, unit = ExtractionUnit.PARTS))
        compose.onNodeWithText("0 de 1 parte").assertIsDisplayed()
    }

    @Test
    fun escaneado() = capture("import_scanned", ImportStep.Failed(ImportProblem.SCANNED))

    /** Un PDF de varias páginas que parece escaneado: se puede volver al selector a por las que tengan texto. */
    @Test
    fun escaneadoConPaginasQueElegir() {
        capture("import_scanned_pages", ImportStep.Failed(ImportProblem.SCANNED, canChoosePages = true))
        compose.onNodeWithText("Elegir páginas con texto").assertIsDisplayed()
    }

    /** Un rango sin texto: lo dice de las páginas elegidas, no del documento, y deja elegir otras. */
    @Test
    fun paginasElegidasSinTexto() {
        capture("import_empty_pages", ImportStep.Failed(ImportProblem.EMPTY, canChoosePages = true))
        compose.onNodeWithText("Las páginas elegidas no tienen texto que leer.").assertIsDisplayed()
        compose.onNodeWithText("Elegir otras páginas").assertIsDisplayed()
    }

    /**
     * Por encima del tope del editor (docs/05 §4) el botón se queda desactivado y se dice por qué, con
     * los caracteres en el formato del idioma. En una pantalla alta, para que la revisión quepa entera.
     */
    @Test
    @Config(qualifiers = TALL)
    fun revisionConTextoDemasiadoLargoParaEditar() {
        capture("import_review_edit_too_long", ImportStep.Review(longReview))
        compose.onNodeWithText("Editar texto").assertIsNotEnabled()
        compose.onNodeWithText("184.700 caracteres", substring = true).assertIsDisplayed()
    }

    private fun show(step: ImportStep) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ImportFileScreen(ImportFileUiState(step = step, fileName = "Libro.pdf"), onIntent = {})
            }
        }
        compose.waitForIdle()
    }

    private fun capture(
        name: String,
        step: ImportStep,
    ) {
        show(step)
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/$name.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Una página de mentira, siempre igual: renglones grises de largo variable sobre blanco. */
    private fun page(index: Int): ImageBitmap {
        val bitmap = ImageBitmap(PAGE_WIDTH, PAGE_HEIGHT)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { color = Color.White }
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), paint)
        paint.color = Color(TEXT_GREY)
        var y = MARGIN
        var line = 0
        while (y < PAGE_HEIGHT - MARGIN) {
            val shorter = ((line * 7 + index * 3) % 5) * 9f
            canvas.drawRect(MARGIN, y, PAGE_WIDTH - MARGIN - shorter, y + 4f, paint)
            y += if (line % 6 == 5) 16f else 9f
            line++
        }
        return bitmap
    }

    /** Un libro entero importado sin elegir páginas: más caracteres de los que el editor abre. */
    private val longReview = ReviewUi(
        wordCount = 31_204,
        paragraphCount = 402,
        chunkCount = 62,
        chapterCount = 12,
        suggestedGenre = TextGenre.NARRATIVA_SENCILLA,
        difficulty = 0.41,
        inflesz = 63.0,
        qualityPercent = 92,
        qualityLow = false,
        title = "El libro entero",
        author = "",
        genre = TextGenre.NARRATIVA_SENCILLA,
        genreChosen = false,
        cleaners = CleanerIds.ORDER.map { CleanerRowUi(it, enabled = true, affected = 0, hasDetails = false) },
        pendingJoins = 0,
        preview = listOf(
            PreviewBlock.Heading("Capítulo 1", 1),
            PreviewBlock.Paragraph("Era la primera vez que salía del pueblo, y todo le parecía demasiado grande."),
        ),
        edited = false,
        showPages = true,
        editableChars = 184_700,
        editorTooLong = true,
    )

    private companion object {
        /** Como la clase, pero alta: la revisión entera, hasta el botón de editar. */
        const val TALL = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav"
        const val PAGE_WIDTH = 160
        const val PAGE_HEIGHT = 226
        const val MARGIN = 16f
        const val TEXT_GREY = 0xFF8A8A8A
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
