package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.pdf.fixtures.Fixtures
import app.lectio.domain.DocumentRef
import app.lectio.domain.ExtractResult
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Los fixtures dicen lo que dicen sus `.expected.txt`: leído con el extractor y descartado lo que
 * se sabe que no es cuerpo por su geometría (bandas del 8 %, letra de nota, llamadas voladas), el
 * texto de cada PDF es el esperado letra a letra. Solo se ignoran los espacios, los saltos de
 * línea y los guiones cortos, que es justo lo que la limpieza tiene que decidir.
 *
 * No es un test de los limpiadores (eso es el test de la cadena completa, que compara con los
 * `.expected.txt` tal cual): es la garantía de que esos ficheros describen de verdad los PDF.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FixturesMatchExpectedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val extractor = PdfDocumentExtractor(context, PdfExtractorConfig(), UnconfinedTestDispatcher())

    @Test
    fun elCuerpoDeCadaPdfEsElDeSuExpectedTxt() = runTest {
        for (name in Fixtures.WITH_TEXT) {
            val doc = extract(name)
            val body = doc.pages.flatMap { page -> readingOrder(bodyLines(page), page) }
                .joinToString(separator = "\n") { line ->
                    line.runs.filter { it.fontSize >= line.fontSize - 1f }.joinToString("") { it.text }
                }
            val expected = Fixtures.text("$name.expected.txt").lines().joinToString("\n") { it.replace(HEADING, "") }
            withClue(name) { squash(body) shouldBe squash(expected) }
        }
    }

    @Test
    fun lasNotasDelPdfSonLasDeSuExpectedNotesTxt() = runTest {
        val doc = extract(Fixtures.FOOTNOTES)
        val notes = doc.pages.flatMap { page -> page.lines.filter { it.fontSize < NOTE_MAX && inBody(it, page) } }
        squash(notes.joinToString("\n") { it.text }) shouldBe
            squash(Fixtures.text("${Fixtures.FOOTNOTES}.expected-notes.txt"))
    }

    @Test
    fun elEscaneadoNoEsperaTexto() {
        Fixtures.text("${Fixtures.SCANNED}.expected.txt") shouldBe ""
    }

    private suspend fun extract(name: String): DocumentModel {
        val dir = File(context.cacheDir, "fixtures-expected").also { it.mkdirs() }
        val file = Fixtures.copy("$name.pdf", dir)
        val password = if (name == Fixtures.PROTECTED) Fixtures.PASSWORD else null
        val ref = DocumentRef(Uri.fromFile(file).toString(), file.name, "application/pdf")
        return extractor.extract(ref, password).shouldBeInstanceOf<ExtractResult.Extracted>().doc
    }

    private companion object {
        const val BAND = 0.08f

        /** Las notas van a 8,5 pt; el cuerpo más pequeño de los fixtures, el del libro, a 10. */
        const val NOTE_MAX = 9.5f
        val HEADING = Regex("^#+ ")
        val IGNORED = Regex("[\\s-]")

        fun squash(text: String): String = text.replace(IGNORED, "")

        fun inBody(
            line: TextLine,
            page: Page,
        ): Boolean = line.y in BAND * page.heightPt..(1 - BAND) * page.heightPt

        fun bodyLines(page: Page): List<TextLine> = page.lines.filter { inBody(it, page) && it.fontSize >= NOTE_MAX }

        fun readingOrder(
            lines: List<TextLine>,
            page: Page,
        ): List<TextLine> = lines.sortedWith(compareBy({ it.x >= page.widthPt / 2 }, { it.y }))
    }
}
