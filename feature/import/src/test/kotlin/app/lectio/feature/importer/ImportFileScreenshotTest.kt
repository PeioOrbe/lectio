package app.lectio.feature.importer

import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.testing.LectioScreenshots
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la importación de un fichero (docs/10 §156b): el selector de páginas con y sin
 * miniaturas (docs/05 §5), la extracción con su progreso y el PDF escaneado (docs/10 §60). Roborazzi
 * las compara con `src/test/screenshots/import_*.png`.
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

    @Test
    fun paginasSinMiniaturasYRangoMalEscrito() = capture(
        "import_pages_no_thumbnails",
        ImportStep.Pages(PageSelection.typed(PageSelectionUi(pageCount = 52), "12-18, 60-")),
    )

    @Test
    fun extrayendo() = capture("import_extracting", ImportStep.Extracting(done = 12, total = 52))

    @Test
    fun escaneado() = capture("import_scanned", ImportStep.Failed(ImportProblem.SCANNED))

    private fun capture(
        name: String,
        step: ImportStep,
    ) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ImportFileScreen(ImportFileUiState(step = step, fileName = "Libro.pdf"), onIntent = {})
            }
        }
        compose.waitForIdle()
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

    private companion object {
        const val PAGE_WIDTH = 160
        const val PAGE_HEIGHT = 226
        const val MARGIN = 16f
        const val TEXT_GREY = 0xFF8A8A8A
    }
}
