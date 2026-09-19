package app.lectio.data.ingest.pdf

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.data.ingest.pdf.fixtures.Fixtures
import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.ExtractResult
import app.lectio.domain.ReviewChoices
import app.lectio.domain.ReviewSnapshot
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.tokenizer.SpanishFrequencyList
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El criterio de aceptación de la fase 2 (docs/05 §7): la cadena entera —extraer con PdfBox, limpiar
 * con los nueve limpiadores de §3, componer el texto— devuelve de cada fixture exactamente su
 * `.expected.txt`. Es un test de regresión, no de opinión: cuando un limpiador cambia, el diff dice
 * qué se ha roto.
 *
 * Va por el mismo camino que la app: `DocumentReview`, con el perfil del español y su lista de
 * frecuencias de 50.000 formas. Se evalúa dos veces, como haría el usuario en la pantalla de revisión
 * (docs/05 §4): la primera deja propuestas las uniones de palabras con confianza menor que 0,7 y la
 * segunda las confirma en bloque (docs/10 §62b), que es lo que el usuario ve como «⚠ N uniones
 * dudosas · revisar». Las que se aplican solas ya están en la primera.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class IngestChainTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val extractor = PdfDocumentExtractor(context, PdfExtractorConfig(), UnconfinedTestDispatcher())
    private val profile = SpanishProfile(SpanishFrequencyList.load())

    @Test
    fun laCadenaDevuelveElTextoEsperadoDeCadaFixture() = runTest {
        for (name in Fixtures.WITH_TEXT) {
            val (snapshot, confirmed) = review(name)
            val produced = EditableText.from(snapshot.composed)
            val dump = dump("$name.actual.txt", produced)
            withClue("$name: el texto limpio no es el de su .expected.txt; lo que salió está en $dump") {
                produced shouldBe Fixtures.text("$name.expected.txt")
            }
            withClue("$name: quedaron uniones dudosas sin resolver tras confirmarlas") {
                snapshot.pendingJoins.shouldBeEmpty()
            }
            withClue("$name: la calidad de la extracción tendría que ser alta") {
                snapshot.quality.score shouldBeGreaterThan QUALITY_FLOOR
                snapshot.quality.isLow shouldBe false
            }
            withClue("$name: sin trozos no se puede leer") { snapshot.plan.chunks.size shouldBeGreaterThan 0 }
            confirmed(name)
        }
    }

    @Test
    fun lasNotasApartadasSonLasDeSuExpectedNotesTxt() = runTest {
        val (snapshot, _) = review(Fixtures.FOOTNOTES)
        snapshot.composed.footnotes.joinToString("\n") shouldBe
            Fixtures.text("${Fixtures.FOOTNOTES}.expected-notes.txt")
    }

    /** Un PDF sin capa de texto no llega a la revisión: se detecta antes (docs/10 §60). */
    @Test
    fun elEscaneadoNoDaCuerpo() = runTest {
        val doc = extract(Fixtures.SCANNED)
        doc.pages.size shouldBe Fixtures.PAGES.getValue(Fixtures.SCANNED)
        doc.pages.flatMap { it.lines }.shouldBeEmpty()
    }

    /** Evalúa la revisión dos veces: la segunda con las uniones dudosas confirmadas en bloque. */
    private suspend fun review(name: String): Pair<ReviewSnapshot, (String) -> Unit> {
        val review = DocumentReview(
            extracted = extract(name),
            info = null,
            ref = null,
            pages = null,
            profile = profile,
            chunkConfig = ChunkConfig(),
        )
        val first = review.evaluate()
        val decisions = first.pendingJoins.associate { it.key to true }
        val snapshot = if (decisions.isEmpty()) first else review.evaluate(ReviewChoices(hyphenDecisions = decisions))
        // el aviso de la revisión: cuántas uniones quedaron para confirmar
        return snapshot to { fixture: String ->
            println("$fixture: ${decisions.size} uniones dudosas confirmadas")
        }
    }

    private suspend fun extract(name: String) = with(File(context.cacheDir, "fixtures-chain").also { it.mkdirs() }) {
        val file = Fixtures.copy("$name.pdf", this)
        val password = if (name == Fixtures.PROTECTED) Fixtures.PASSWORD else null
        val ref = DocumentRef(Uri.fromFile(file).toString(), file.name, "application/pdf")
        extractor.extract(ref, password).shouldBeInstanceOf<ExtractResult.Extracted>().doc
    }

    /** Deja lo que salió en `build/ingest-chain/` para poder compararlo con el `.expected.txt`. */
    private fun dump(
        file: String,
        text: String,
    ): File = File("build/ingest-chain", file).also {
        it.parentFile?.mkdirs()
        it.writeText(text, Charsets.UTF_8)
    }

    private companion object {
        /** Prosa limpia y bien extraída: muy por encima del 0,8 que marca la extracción dudosa (docs/05 §7). */
        const val QUALITY_FLOOR = 0.85
    }
}
