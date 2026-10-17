package app.lectio.feature.bookreader.sheets

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.ComfortLimits
import app.lectio.core.model.ComfortMargins
import app.lectio.core.model.ComfortPreferences
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.ReaderTheme
import app.lectio.domain.BookChapter
import app.lectio.feature.bookreader.bars.BarsSamples
import app.lectio.feature.bookreader.bars.Themed
import app.lectio.feature.bookreader.page.PHONE_QUALIFIERS
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los paneles del lector cómodo por lo que dicen y lo que devuelven (§5 y ajuste 8), en el móvil y en español, sin
 * la hoja modal —que Robolectric pone en otra ventana—: lo que va dentro de ella.
 *
 * - «Aa»: cada control devuelve un cambio, que aplicado a los ajustes da los mismos con lo tocado cambiado, y dos
 *   toques seguidos se suman aunque el panel no haya cambiado todavía; el tamaño no pasa de los topes de
 *   [ComfortLimits];
 *   el interlineado se escribe con la coma del español; «Justificado, con guiones» mueve los dos ajustes; «Pasar
 *   página sin animación» es el contrario de animar; y la nota de la cursiva sintética sale solo con Atkinson (G590).
 * - El índice: tocar un capítulo lo devuelve; «Preguntas (N)» sale solo en los capítulos con preguntas listas y no en
 *   los de 0, y lleva a las de ese capítulo; un capítulo sin título se nombra con su frase.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = PHONE_QUALIFIERS)
class SheetsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun aMenosNoBajaDelMinimoYAMasSube() {
        val changes = aa(ComfortPreferences(fontSizeSp = ComfortLimits.MIN_FONT_SP))
        compose.onNodeWithContentDescription("Letra más pequeña").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Tamaño de letra: 14").assertExists()
        compose.onNodeWithContentDescription("Letra más grande").assertIsEnabled().performClick()
        changes.single().fontSizeSp shouldBe ComfortLimits.MIN_FONT_SP + ComfortLimits.FONT_STEP_SP
    }

    @Test
    fun aMasNoSubeDelMaximo() {
        aa(ComfortPreferences(fontSizeSp = ComfortLimits.MAX_FONT_SP))
        compose.onNodeWithContentDescription("Letra más grande").assertIsNotEnabled()
        compose.onNodeWithContentDescription("Letra más pequeña").assertIsEnabled()
    }

    @Test
    fun elInterlineadoSeEscribeConLaComaDelEspanol() {
        val changes = aa(ComfortPreferences())
        compose.onNodeWithContentDescription("Interlineado 1,6").assertIsSelected()
        compose.onNodeWithContentDescription("Interlineado 1,8").performClick()
        changes.single().lineHeightEm shouldBe 1.8f
    }

    @Test
    fun cadaTemaYCadaMargenSeEligen() {
        val changes = aa(ComfortPreferences())
        compose.onNodeWithText("Sepia").assertIsSelected()
        compose.onNodeWithText("Oscuro").performClick()
        compose.onNodeWithText("Anchos").performScrollTo().performClick()
        changes.map { it.theme } shouldContainExactly listOf(ReaderTheme.DARK, ReaderTheme.SEPIA)
        changes.map { it.margins } shouldContainExactly listOf(ComfortMargins.MEDIUM, ComfortMargins.WIDE)
    }

    @Test
    fun cadaLetraSeElige() {
        val changes = aa(ComfortPreferences())
        compose.onNodeWithText("Literata").assertIsSelected()
        compose.onNodeWithText("Atkinson").performClick()
        compose.onNodeWithText("Sistema").performClick()
        changes.map { it.font } shouldContainExactly
            listOf(FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT, FontFamilyId.SYSTEM)
    }

    /** G590: la nota de la cursiva sintética, solo con Atkinson. */
    @Test
    fun conLiterataNoHayNotaDeLaCursiva() {
        aa(ComfortPreferences())
        compose.onNodeWithText(ITALIC_NOTE, substring = true).assertDoesNotExist()
    }

    @Test
    fun conAtkinsonLaNotaDiceQueLaCursivaEsSintetica() {
        aa(ComfortPreferences(font = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT))
        compose.onNodeWithText(ITALIC_NOTE, substring = true).assertExists()
    }

    /** Un interruptor para los dos ajustes, como en la maqueta: apagarlo apaga el justificado y los guiones. */
    @Test
    fun justificadoConGuionesMueveLosDos() {
        val changes = aa(ComfortPreferences(justified = true, hyphenated = true))
        compose.onNodeWithText("Justificado, con guiones").performScrollTo().performClick()
        changes.single().justified shouldBe false
        changes.single().hyphenated shouldBe false
    }

    @Test
    fun sinAnimacionEsElContrarioDeAnimarYElVolumenSeEnciende() {
        val changes = aa(ComfortPreferences(pageAnimation = true, volumeKeys = false))
        compose.onNodeWithText("Pasar página sin animación").performScrollTo().performClick()
        compose.onNodeWithText("Pasar página con el volumen").performScrollTo().performClick()
        changes.map { it.pageAnimation } shouldContainExactly listOf(false, true)
        changes.map { it.volumeKeys } shouldContainExactly listOf(false, true)
    }

    @Test
    fun tocarUnCapituloLoDevuelve() {
        val toc = toc(quizzes = emptyMap())
        compose.onNodeWithText("Capítulo III").performScrollTo().performClick()
        toc.picked.map { it.index } shouldContainExactly listOf(3)
        toc.quizzes.size shouldBe 0
    }

    /** Ajuste 8: «Preguntas (N)» solo en los capítulos con preguntas listas, y lleva a las de ese capítulo. */
    @Test
    fun lasPreguntasSalenSoloDondeEstanListasYLlevanALasDeEseCapitulo() {
        val toc = toc(quizzes = mapOf("cap-1" to 6, "cap-2" to 0))
        compose.onNodeWithContentDescription("Responder 6 preguntas de «Capítulo primero»")
            .performScrollTo()
            .performClick()
        compose.onNodeWithContentDescription("preguntas de «Capítulo II»", substring = true).assertDoesNotExist()
        toc.quizzes.map { it.segmentId } shouldContainExactly listOf("cap-1")
        toc.picked.size shouldBe 0
    }

    @Test
    fun unCapituloSinTituloSeNombraConSuFrase() {
        toc(quizzes = emptyMap())
        compose.onNodeWithText("Antes del primer título").assertExists()
    }

    @Test
    fun unTextoSinCapitulosEsElTextoEntero() {
        toc(quizzes = emptyMap(), chapters = listOf(BarsSamples.wholeText), current = 0)
        compose.onNodeWithText("El texto entero").assertExists()
        compose.onNodeWithText("Estás aquí").assertExists()
    }

    @Test
    fun elActualDiceDondeEstasYLosLeidosQueEstanLeidos() {
        toc(quizzes = emptyMap())
        compose.onNodeWithText("Estás aquí").assertExists()
        compose.onAllNodesWithText("Leído").assertCountEquals(2)
    }

    /**
     * Dos toques seguidos mientras el panel sigue enseñando los ajustes de antes —la página nueva tarda en cortarse—:
     * cada cambio se aplica a lo último que se pidió, así que se suman y ninguno deshace al otro. Con los ajustes
     * enteros armados sobre lo que enseña el panel, dos «A+» subían un paso y «Anchos» devolvía el tamaño de antes.
     */
    @Test
    fun dosToquesSeguidosSeSumanAunqueElPanelNoHayaCambiadoTodavia() {
        val shown = ComfortPreferences(fontSizeSp = START_SP, justified = true, hyphenated = true)
        val changes = aaChanges(shown)
        compose.onNodeWithContentDescription("Letra más grande").performClick()
        compose.onNodeWithContentDescription("Letra más grande").performClick()
        compose.onNodeWithText("Anchos").performScrollTo().performClick()
        compose.onNodeWithText("Justificado, con guiones").performScrollTo().performClick()
        compose.onNodeWithText("Justificado, con guiones").performScrollTo().performClick()

        val result = changes.fold(shown) { comfort, change -> change(comfort) }
        result.fontSizeSp shouldBe START_SP + 2 * ComfortLimits.FONT_STEP_SP
        result.margins shouldBe ComfortMargins.WIDE
        result.justified shouldBe true
        result.hyphenated shouldBe true
    }

    /** El panel «Aa» con [comfort]; devuelve, en orden, los ajustes que da cada toque aplicado a [comfort]. */
    private fun aa(comfort: ComfortPreferences): List<ComfortPreferences> {
        val changes = mutableListOf<ComfortPreferences>()
        compose.setContent { Themed { AaSheetContent(comfort, onChange = { changes += it(comfort) }) } }
        compose.waitForIdle()
        return changes
    }

    /** El panel «Aa» con [comfort], que no cambia al tocarlo; devuelve, en orden, el cambio que pide cada toque. */
    private fun aaChanges(comfort: ComfortPreferences): List<(ComfortPreferences) -> ComfortPreferences> {
        val changes = mutableListOf<(ComfortPreferences) -> ComfortPreferences>()
        compose.setContent { Themed { AaSheetContent(comfort, onChange = { changes += it }) } }
        compose.waitForIdle()
        return changes
    }

    /** El índice del libro de [BarsSamples], en el capítulo [current] con los dos de antes leídos. */
    private fun toc(
        quizzes: Map<String, Int>,
        chapters: List<BookChapter> = BarsSamples.chapters,
        current: Int = 3,
    ): Toc {
        val toc = Toc()
        compose.setContent {
            Themed {
                TocSheetContent(
                    chapters = chapters,
                    current = current,
                    read = setOf(1, 2),
                    quizzes = quizzes,
                    onPick = { toc.picked += it },
                    onQuiz = { toc.quizzes += it },
                )
            }
        }
        compose.waitForIdle()
        return toc
    }

    /** Lo que pidió el índice: los capítulos tocados y los cuestionarios abiertos. */
    private class Toc {
        val picked = mutableListOf<BookChapter>()
        val quizzes = mutableListOf<BookChapter>()
    }

    private companion object {
        const val ITALIC_NOTE = "Atkinson no tiene cursiva propia"
        const val START_SP = 19f
    }
}
