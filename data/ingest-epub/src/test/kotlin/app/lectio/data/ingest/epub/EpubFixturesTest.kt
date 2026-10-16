package app.lectio.data.ingest.epub

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.TextStylesCodec
import app.lectio.data.ingest.epub.fixtures.EpubFixtures
import app.lectio.domain.DocumentRef
import app.lectio.domain.DocumentReview
import app.lectio.domain.ExtractResult
import app.lectio.domain.ReviewChoices
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.tokenizer.SpanishFrequencyList
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El criterio 1 de la fase 11 (docs/encargos, §5): los fixtures EPUB contra su `.expected.txt`, con
 * capítulos, cursivas, separadores y portada. Es un test de regresión, no de opinión: cuando cambia el
 * extractor o la composición, el diff dice qué se ha roto, y lo que salió queda en `build/ingest-epub/`.
 *
 * Cada fixture se compara dos veces y por los dos caminos: el del extractor solo (`DocumentComposer` sobre lo
 * que extrae) y el de la app (la revisión de docs/05 §4 con los nueve limpiadores, como `ImportDocument`). Un
 * EPUB llega limpio, así que los dos tienen que dar lo mismo, y los estilos —cursiva, negrita, escenas,
 * citas y títulos— también, exactos, en la forma que se guarda en `texts/{id}.styles`.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class EpubFixturesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val extractor = EpubDocumentExtractor(context, EpubLimits(), UnconfinedTestDispatcher())
    private val profile = SpanishProfile(SpanishFrequencyList.load())

    @Test
    fun cadaFixtureDaSuTextoYSusEstilosSinLimpiar() = runTest {
        for (name in EpubFixtures.READABLE) {
            val composed = DocumentComposer.compose(extract(name).doc)
            compare(name, "extractor", composed)
        }
    }

    @Test
    fun laRevisionDeLaAppDejaElMismoTextoYLosMismosEstilos() = runTest {
        for (name in EpubFixtures.READABLE) {
            val review = DocumentReview(
                extracted = extract(name).doc,
                info = null,
                ref = null,
                pages = null,
                profile = profile,
                chunkConfig = ChunkConfig(),
            )
            val first = review.evaluate()
            val decisions = first.pendingJoins.associate { it.key to true }
            val snapshot = if (decisions.isEmpty()) {
                first
            } else {
                review.evaluate(ReviewChoices(hyphenDecisions = decisions))
            }
            withClue("$name: un EPUB no trae uniones dudosas") { decisions.keys.shouldBeEmpty() }
            compare(name, "revision", snapshot.composed)
            withClue("$name: los capítulos son los del índice") {
                snapshot.plan.chapters.map { it.label } shouldContainExactly CHAPTERS.getValue(name)
            }
        }
    }

    @Test
    fun laPortadaEsLaQueDibujoElGenerador() = runTest {
        for (name in EpubFixtures.COVERS.keys) {
            val cover = extract(name).cover
            withClue(name) {
                cover?.bytes?.contentEquals(EpubFixtures.coverOf(name)) shouldBe true
                cover?.mimeType shouldBe "image/png"
            }
        }
    }

    private fun compare(
        name: String,
        path: String,
        composed: ComposedText,
    ) {
        val text = EditableText.from(composed)
        val styles = TextStylesCodec.encode(composed.styles)
        val textDump = dump("$name.$path.actual.txt", text)
        val stylesDump = dump("$name.$path.actual-styles.txt", styles)
        withClue("$name ($path): el texto no es el de su .expected.txt; lo que salió está en $textDump") {
            text shouldBe EpubFixtures.text("$name.expected.txt")
        }
        withClue("$name ($path): los estilos no son los de su .expected-styles.txt; salieron en $stylesDump") {
            styles shouldBe EpubFixtures.text("$name.expected-styles.txt")
        }
    }

    private suspend fun extract(name: String): ExtractResult.Extracted {
        val dir = File(context.cacheDir, "fixtures-epub").also { it.mkdirs() }
        val file = EpubFixtures.copy("$name.epub", dir)
        val ref = DocumentRef(Uri.fromFile(file).toString(), file.name, EpubDocumentExtractor.EPUB_MIME_TYPE)
        return extractor.extract(ref).shouldBeInstanceOf<ExtractResult.Extracted>()
    }

    /** Deja lo que salió en `build/ingest-epub/` para poder compararlo con lo esperado. */
    private fun dump(
        file: String,
        text: String,
    ): File = File("build/ingest-epub", file).also {
        it.parentFile?.mkdirs()
        it.writeText(text, Charsets.UTF_8)
    }

    private companion object {
        /** Los capítulos de la biblioteca: los títulos del nivel más alto, que son las entradas del índice. */
        val CHAPTERS = mapOf(
            EpubFixtures.CHAPTERS to listOf("Capítulo primero", "Capítulo segundo", "Capítulo tercero"),
            EpubFixtures.NCX to listOf("Tratado primero", "Los molinos de viento"),
            EpubFixtures.NOTES to listOf("Prólogo"),
        )
    }
}
