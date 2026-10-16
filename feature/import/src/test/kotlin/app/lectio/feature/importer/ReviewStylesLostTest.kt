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
 * El formato que se lleva la edición a mano (G599): la revisión dice cuántas marcas se perdieron, con su
 * plural, debajo de «Editado a mano», y no dice nada cuando no se perdió ninguna. Las capturas no lo cubren:
 * ninguna enseña una revisión editada con formato perdido.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "es-rES-w411dp-h1700dp-normal-long-notround-any-420dpi-keyshidden-nonav")
class ReviewStylesLostTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun conVariasMarcasPerdidasLoDiceEnPlural() {
        show(review.copy(edited = true, lostStyleSpans = 3))

        compose.onNodeWithText(lost(3)).assertExists()
        lost(3) shouldBe "Se han perdido 3 marcas de formato (cursivas, negritas, citas o separadores de escena) " +
            "de los párrafos que editaste."
    }

    @Test
    fun conUnaSolaVaEnSingular() {
        show(review.copy(edited = true, lostStyleSpans = 1))

        compose.onNodeWithText(lost(1)).assertExists()
        lost(1) shouldBe "Se ha perdido 1 marca de formato (cursiva, negrita, cita o separador de escena) " +
            "de los párrafos que editaste."
    }

    /**
     * B21 y B27 de la revisión de la capa B: lo que se perdió porque había demasiados párrafos que emparejar no
     * se achaca a los párrafos editados. Su frase es otra, y la de «los párrafos que editaste» no sale.
     */
    @Test
    fun loPerdidoPorElTopeTieneSuFraseYNoSeAchacaALoEditado() {
        // por debajo de mil, para que la cifra no dependa del separador de miles de la JVM
        show(review.copy(edited = true, lostStyleSpansByCap = 340))

        compose.onNodeWithText(unplaced(340)).assertExists()
        unplaced(340) shouldBe "Se han perdido 340 marcas de formato (cursivas, negritas, citas o separadores de " +
            "escena) que no se pudieron recolocar: entre el primer cambio y el último hay demasiados párrafos para " +
            "emparejarlos."
        unplaced(1) shouldBe "Se ha perdido 1 marca de formato (cursiva, negrita, cita o separador de escena) que no " +
            "se pudo recolocar: entre el primer cambio y el último hay demasiados párrafos para emparejarlos."
        compose.onAllNodesWithText(NOTICE_TAIL, substring = true).fetchSemanticsNodes().size shouldBe 0
    }

    /** Las dos causas a la vez: cada cifra con su frase. */
    @Test
    fun conLasDosCausasDiceCadaUnaConSuCifra() {
        show(review.copy(edited = true, lostStyleSpans = 2, lostStyleSpansByCap = 7))

        compose.onNodeWithText(lost(2)).assertExists()
        compose.onNodeWithText(unplaced(7)).assertExists()
    }

    /** Editado sin perder nada: «Editado a mano» y ni rastro del aviso. */
    @Test
    fun editadoSinPerderNadaNoLoDice() {
        show(review.copy(edited = true))

        compose.onNodeWithText(context.getString(R.string.import_review_edited)).assertExists()
        compose.onAllNodesWithText(NOTICE_TAIL, substring = true).fetchSemanticsNodes().size shouldBe 0
    }

    @Test
    fun sinEditarNoLoDice() {
        show(review)

        compose.onAllNodesWithText(NOTICE_TAIL, substring = true).fetchSemanticsNodes().size shouldBe 0
    }

    private fun lost(count: Int): String =
        context.resources.getQuantityString(R.plurals.import_review_styles_lost, count, count.toString())

    private fun unplaced(count: Int): String =
        context.resources.getQuantityString(R.plurals.import_review_styles_unplaced, count, count.toString())

    private fun show(state: ReviewUi) {
        compose.setContent {
            LectioTheme(dynamicColor = false) {
                ImportFileScreen(
                    ImportFileUiState(step = ImportStep.Review(state), fileName = "La noche.epub"),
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
        suggestedGenre = TextGenre.LITERATURA,
        difficulty = 0.42,
        inflesz = 61.0,
        qualityPercent = 98,
        qualityLow = false,
        title = "La noche",
        author = "",
        genre = TextGenre.LITERATURA,
        genreChosen = false,
        cleaners = emptyList(),
        pendingJoins = 0,
        preview = emptyList(),
        edited = false,
    )

    private companion object {
        /** El final del aviso, en singular y en plural. */
        const val NOTICE_TAIL = "de los párrafos que editaste."
    }
}
