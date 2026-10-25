package app.lectio.data.corpus

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.QualityTier
import app.lectio.core.model.corpus.CORPUS_SCHEMA_VERSION
import app.lectio.core.model.corpus.CorpusSchema
import app.lectio.qgen.curated.CorpusMapping
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El corpus que va **dentro del APK**, leído de verdad.
 *
 * No es una comprobación de formato repetida: el validador de `:tools:corpus-authoring` mira los
 * ficheros de `docs/corpus`, y esto mira los que se empaquetan, que es otra copia. Si alguien
 * añade un texto a `docs/` y olvida copiarlo aquí —o al revés— esto no lo dice; lo que sí dice es
 * que lo empaquetado se puede leer y con qué calidad entra, que es lo que decide para qué sirve.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AssetCorpusCatalogTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val catalog = AssetCorpusCatalog(context, Dispatchers.Unconfined)

    @Test
    fun `los ochenta y cinco borradores estan empaquetados y se leen con el esquema estricto`() = runTest {
        val texts = catalog.texts()

        // docs/06 §2: los doce del MVP (docs/10, 12 textos x 2 variantes x 6 preguntas mas la trampa),
        // los trece de divulgacion sacados de Wikipedia, div-006 a div-018 (docs/09 G932), y los diez de
        // informatica, redes y ciberseguridad, div-019 a div-028 (docs/09 G935), y los cincuenta de la
        // oleada 3, div-029 a div-078 (docs/09 G936).
        texts.size shouldBe 85
        texts.map { it.id }.distinct().size shouldBe 85
        texts.forEach { text ->
            text.schemaVersion shouldBe CORPUS_SCHEMA_VERSION
            text.language shouldBe "es"
            val variants = if (text.id in WITH_VARIANT_C) listOf("A", "B", "C") else listOf("A", "B")
            text.questionSets.map { it.variant } shouldContainExactly variants
            text.questionSets.forEach { set ->
                set.questions.size shouldBe CorpusSchema.QUESTIONS_PER_SET
                set.questions.count { it.trap } shouldBe 1
                set.questions.forEach { it.options.size shouldBe CorpusSchema.OPTIONS_PER_QUESTION }
            }
        }
    }

    @Test
    fun `ninguno esta descartado por el filtro 1, asi que los ochenta y cinco se cargan`() = runTest {
        // `answerableWithoutText` a cierto rechazaria el fichero entero: seria un item que se
        // respondio con el texto tapado, y cargarlo seria medir conocimiento previo.
        val rejected = catalog.texts().mapNotNull { text ->
            CorpusMapping.rejectionOf(text)?.let { text.id to it }
        }

        rejected.shouldBeEmpty()
    }

    @Test
    fun `entran como calidad B porque todavia no los ha revisado nadie`() = runTest {
        // docs/06 2.4: la calidad A la da una persona. Mientras A5 no este hecha, estos ochenta y cinco
        // sirven para entrenar y **no** para una linea base, que es exactamente lo que son.
        val sets = catalog.texts().flatMap { CorpusMapping.setsOf(it) }

        // 75 textos con A y B, y los 10 de la primera oleada (div-007 a div-016) tambien con C
        sets.size shouldBe 75 * 2 + 10 * 3
        sets.map { it.qualityTier }.distinct() shouldContainExactly listOf(QualityTier.B)
    }

    @Test
    fun `los offsets de cada item apuntan dentro de su texto`() = runTest {
        // Es lo que rompe si alguien normaliza el cuerpo al cargarlo, y por eso
        // `ImportCuratedText` no lo toca.
        catalog.texts().forEach { text ->
            text.questionSets.flatMap { it.questions }.forEach { question ->
                val start = question.sourceCharStart
                val end = question.sourceCharEnd
                if (start != null && end != null) {
                    start shouldBeGreaterThanOrEqual 0
                    (end <= text.text.length) shouldBe true
                    (start < end) shouldBe true
                }
            }
        }
    }

    private companion object {
        /** La primera oleada de la ampliación trae la variante C, la de las ventanas diferidas (docs/06 §7). */
        val WITH_VARIANT_C = (7..16).map { "div-%03d".format(it) }.toSet()
    }
}
