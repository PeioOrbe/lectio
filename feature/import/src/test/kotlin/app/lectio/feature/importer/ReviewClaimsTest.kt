package app.lectio.feature.importer

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.model.TextGenre
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Dónde puede y dónde no puede aparecer una etiqueta de P2 en la revisión (docs/00 §3).
 *
 * Las capturas vigilan el aspecto; esto vigila dos reglas que una captura del caso normal no ve:
 * la 🟩 del INFLESZ solo acompaña a un índice que exista, y cada afirmación se hace en un sitio.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class ReviewClaimsTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** La referencia avala la escala de Barrio-Cantalejo (2008); sin índice no hay nada que avalar. */
    @Test
    fun sinIndiceNoSeEnsenaLaReferenciaDelInflesz() {
        show(review.copy(inflesz = null))

        compose.onNodeWithText(context.getString(R.string.import_review_inflesz_none)).assertExists()
        compose
            .onAllNodesWithText(context.getString(R.string.import_review_inflesz_reference))
            .fetchSemanticsNodes().size shouldBe 0
    }

    @Test
    fun conIndiceLaReferenciaVaConEl() {
        show(review)

        compose
            .onAllNodesWithText(context.getString(R.string.import_review_inflesz_reference))
            .fetchSemanticsNodes().size shouldBe 1
    }

    /**
     * El género propuesto se decía dos veces —en el resumen y en el selector— y solo la segunda
     * llevaba su 🟦, a pantalla y media de distancia. Se afirma una vez, donde está la explicación.
     */
    @Test
    fun elGeneroPropuestoSeAfirmaUnaSolaVez() {
        show(review)

        val suggested = context.getString(
            R.string.import_review_genre_suggested,
            context.getString(app.lectio.core.i18n.R.string.genre_divulgacion),
        )
        compose.onAllNodesWithText(suggested, substring = true).fetchSemanticsNodes().size shouldBe 1
    }

    private fun show(state: ReviewUi) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ImportFileScreen(
                    ImportFileUiState(step = ImportStep.Review(state), fileName = "Libro.pdf"),
                    onIntent = {},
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
        cleaners = emptyList(),
        pendingJoins = 0,
        preview = emptyList(),
        edited = false,
        showPages = true,
    )
}
