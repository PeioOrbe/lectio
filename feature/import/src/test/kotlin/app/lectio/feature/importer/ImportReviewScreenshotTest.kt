package app.lectio.feature.importer

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.TextGenre
import app.lectio.core.testing.LectioScreenshots
import app.lectio.engine.ingest.CleanerIds
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Capturas de la revisión (docs/05 §4, docs/10 §156b): la pantalla entera con el aviso de calidad
 * baja, uniones dudosas y un limpiador apagado —y con las etiquetas de P2 (docs/00 §3): 🟦 en la
 * dificultad, la calidad y el género propuesto, 🟩 en el INFLESZ con su referencia—; la hoja de lo
 * quitado, la de uniones y el editor. La
 * revisión se captura en una pantalla alta para que quepa entera; las hojas y el editor, en la de un
 * móvil. Las hojas son ventanas aparte, y se capturan con la pantalla entera.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImportReviewScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun revisionCompleta() {
        show(review)
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/import_review.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** La misma en la tableta (G897): el contenido centrado, sin estirarse a lo ancho. */
    @Test
    @Config(qualifiers = TABLET)
    fun revisionCompletaEnLaTableta() {
        show(review)
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/import_review_tablet.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    /** Recalculando tras apagar un limpiador: la barra va con su rótulo (docs/07 §10). */
    @Test
    fun revisionRecalculando() {
        show(review.copy(evaluating = true))
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/import_review_evaluating.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = PHONE)
    fun hojaDeLoQuitado() {
        show(
            review.copy(
                sheet = ReviewSheet.Removed(
                    CleanerIds.FOOTNOTES,
                    listOf(
                        RemovedItemUi(page = 12, text = "1 Véase Kahneman (2011), cap. 3."),
                        RemovedItemUi(page = 12, text = "2"),
                        RemovedItemUi(page = 14, text = "3 Sobre la atención dividida, el capítulo siguiente."),
                    ),
                ),
            ),
        )
        captureScreenRoboImage(
            "src/test/screenshots/import_review_removed.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    @Config(qualifiers = PHONE)
    fun hojaDeUniones() {
        show(
            review.copy(
                sheet = ReviewSheet.Joins(
                    listOf(
                        JoinUi("a", "psico- lingüística", "psicolingüística", join = true),
                        JoinUi("b", "neuro- imagen", "neuroimagen", join = false),
                        JoinUi("c", "hiper- vínculo", "hipervínculo", join = true),
                    ),
                ),
            ),
        )
        captureScreenRoboImage(
            "src/test/screenshots/import_review_joins.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    @Test
    @Config(qualifiers = PHONE)
    fun editor() {
        show(
            review.copy(
                editor = "# Capítulo 1\nEl cerebro humano puede procesar información visual con enorme rapidez." +
                    "\n## La atención\nLa concentración no es un estado fijo: sube y baja a lo largo del día.",
            ),
        )
        compose.onRoot().captureRoboImage(
            "src/test/screenshots/import_review_editor.png",
            roborazziOptions = LectioScreenshots.options,
        )
    }

    private fun show(state: ReviewUi) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ImportFileScreen(
                    ImportFileUiState(
                        step = ImportStep.Review(state),
                        fileName = "Libro.pdf",
                    ),
                    onIntent = {
                    },
                )
            }
        }
        compose.waitForIdle()
    }

    private val review = ReviewUi(
        wordCount = 18_470,
        paragraphCount = 214,
        chunkCount = 37,
        chapterCount = 6,
        suggestedGenre = TextGenre.DIVULGACION,
        difficulty = 0.58,
        inflesz = 52.3,
        qualityPercent = 41,
        qualityLow = true,
        title = "La atención",
        author = "",
        genre = TextGenre.DIVULGACION,
        genreChosen = false,
        cleaners = listOf(
            CleanerRowUi(CleanerIds.NORMALIZE, enabled = true, affected = 130, hasDetails = false),
            CleanerRowUi(CleanerIds.HEADERS_FOOTERS, enabled = true, affected = 12, hasDetails = true),
            CleanerRowUi(CleanerIds.PAGE_NUMBERS, enabled = true, affected = 18, hasDetails = true),
            CleanerRowUi(CleanerIds.COLUMNS, enabled = false, affected = 0, hasDetails = false),
            CleanerRowUi(CleanerIds.FOOTNOTES, enabled = true, affected = 7, hasDetails = true),
            CleanerRowUi(CleanerIds.HEADINGS, enabled = true, affected = 6, hasDetails = true),
            CleanerRowUi(CleanerIds.BIBLIOGRAPHY, enabled = true, affected = 0, hasDetails = false),
            CleanerRowUi(CleanerIds.HYPHENATION, enabled = true, affected = 23, hasDetails = true),
            CleanerRowUi(CleanerIds.PARAGRAPHS, enabled = true, affected = 41, hasDetails = false),
        ),
        pendingJoins = 3,
        preview = listOf(
            PreviewBlock.Heading("Capítulo 1", 1),
            PreviewBlock.Paragraph(
                "El cerebro humano puede procesar información visual con enorme rapidez cuando la atención " +
                    "está correctamente dirigida.",
            ),
            PreviewBlock.Heading("La atención", 2),
            PreviewBlock.Paragraph("La concentración no es un estado fijo: sube y baja a lo largo del día."),
        ),
        edited = false,
        showPages = true,
    )

    private companion object {
        const val PHONE = "es-rES-w411dp-h891dp-normal-long-notround-any-420dpi-keyshidden-nonav"
    }
}

/** La tableta en vertical: la de las capturas de la biblioteca. */
private const val TABLET = "es-rES-w900dp-h1440dp-xlarge-long-notround-port-xhdpi-keyshidden-nonav"
