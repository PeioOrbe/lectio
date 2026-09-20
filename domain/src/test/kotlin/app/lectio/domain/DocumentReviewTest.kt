package app.lectio.domain

import app.lectio.core.model.TextGenre
import app.lectio.domain.IngestFixtures.PROSE
import app.lectio.domain.IngestFixtures.Para
import app.lectio.domain.IngestFixtures.RUNNING_HEADER
import app.lectio.domain.IngestFixtures.Title
import app.lectio.domain.IngestFixtures.bookPage
import app.lectio.domain.IngestFixtures.para
import app.lectio.domain.IngestFixtures.plainDoc
import app.lectio.domain.IngestFixtures.plainLine
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.Heading
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.wordCount
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

class DocumentReviewTest : StringSpec({
    val chunkConfig = ChunkConfig(minWords = 40, maxWords = 80)

    fun review(
        doc: DocumentModel,
        profile: LanguageProfile = SpanishProfile(),
    ) = DocumentReview(doc, info = null, ref = null, pages = null, profile = profile, chunkConfig = chunkConfig)

    // un renglón justificado que acaba en «concen-» y el siguiente que empieza por «tración»
    val cut = Para(
        listOf(
            "Cuando el lector se cansa, la concen-",
            "tración baja y los ojos vuelven atrás sin que él lo note. Descansar un",
            "momento ayuda más que forzar la vista.",
        ),
    )

    /** Un libro de cuatro páginas con cabecera, números de página y dos capítulos. */
    val book = DocumentModel(
        listOf(
            bookPage(0, listOf(Title("CAPÍTULO 1"), para(PROSE), cut)),
            bookPage(1, listOf(para(PROSE), para(PROSE))),
            bookPage(2, listOf(Title("CAPÍTULO 2"), para(PROSE), para(PROSE))),
            bookPage(3, listOf(para(PROSE))),
        ),
    )

    /** Un TXT: títulos por el patrón y una nota al pie que el extractor ya marcó. */
    val plain = plainDoc(
        plainLine("CAPÍTULO 1"),
        plainLine("El primer capítulo empieza aquí y cuenta algo sencillo."),
        plainLine("1 Una nota al pie que se aparta.", role = LineRole.FOOTNOTE),
        plainLine("CAPÍTULO 2"),
        plainLine("El segundo capítulo sigue con otra idea distinta."),
    )

    "la revisión pasa la cadena entera, compone el cuerpo y lo trocea por capítulos (docs/05 §4)" {
        val snapshot = review(book).evaluate()
        snapshot.pipeline.steps.map { it.cleanerId } shouldContainExactly CleanerIds.ORDER
        snapshot.pipeline.steps.forAll { it.enabled shouldBe true }
        val body = snapshot.composed.body
        (RUNNING_HEADER in body) shouldBe false
        body.lines().forAll { line -> line.trim().all { it.isDigit() } shouldBe false } // sin números de página
        ("CAPÍTULO" in body) shouldBe false // los títulos no son cuerpo (docs/10 §65b)
        snapshot.composed.headings.map { it.text } shouldContainExactly listOf("CAPÍTULO 1", "CAPÍTULO 2")
        snapshot.plan.chapters.map { it.label } shouldContainExactly listOf("CAPÍTULO 1", "CAPÍTULO 2")
        snapshot.plan.chunks.first().charStart shouldBe 0
        snapshot.plan.chunks.last().charEnd shouldBe body.length
        snapshot.plan.chunks.forAll { (it.label in setOf("CAPÍTULO 1", "CAPÍTULO 2")) shouldBe true }
        snapshot.metrics.wordCount shouldBe Tokenizer(SpanishProfile()).tokenize(body).wordCount()
        snapshot.plan.chunks.sumOf { it.wordCount } shouldBe snapshot.metrics.wordCount
        (snapshot.difficultyScore in 0.0..1.0) shouldBe true
        snapshot.editable.lines().first() shouldBe "# CAPÍTULO 1"
    }

    "una unión dudosa queda propuesta hasta que el usuario decide (docs/10 §62b)" {
        val r = review(book) // sin léxico: «concentración» solo es plausible, confianza 0,6
        val first = r.evaluate()
        val join = first.pendingJoins.single()
        join.cleanerId shouldBe CleanerIds.HYPHENATION
        ("concen-tración" in first.composed.body) shouldBe true

        val joined = r.evaluate(ReviewChoices(hyphenDecisions = mapOf(join.key to true)))
        ("concentración" in joined.composed.body) shouldBe true
        joined.pendingJoins.shouldBeEmpty()

        val kept = r.evaluate(ReviewChoices(hyphenDecisions = mapOf(join.key to false)))
        ("concen-tración" in kept.composed.body) shouldBe true
        kept.pendingJoins.shouldBeEmpty()
    }

    "la cadena consulta el léxico del perfil: con la palabra en él, la unión se aplica sola" {
        val lexicon = object : Lexicon {
            override val id = "TEST"

            override fun isRare(lowercaseWord: String) = false

            override fun contains(lowercaseWord: String) = lowercaseWord == "concentración"
        }
        val snapshot = review(book, SpanishProfile(lexicon)).evaluate()
        ("concentración" in snapshot.composed.body) shouldBe true
        snapshot.pendingJoins.shouldBeEmpty()
    }

    "apagar un limpiador recompone el texto sin él" {
        val off = review(book).evaluate(ReviewChoices(disabledCleaners = setOf(CleanerIds.HEADERS_FOOTERS)))
        off.pipeline.step(CleanerIds.HEADERS_FOOTERS).shouldNotBeNull().let {
            it.enabled shouldBe false
            it.result.shouldBeNull()
        }
        (RUNNING_HEADER in off.composed.body) shouldBe true
    }

    "sin geometría: títulos por el patrón, la nota apartada y los capítulos del plan" {
        val snapshot = review(plain).evaluate()
        snapshot.composed.headings.map { it.text } shouldContainExactly listOf("CAPÍTULO 1", "CAPÍTULO 2")
        snapshot.composed.footnotes shouldContainExactly listOf("1 Una nota al pie que se aparta.")
        ("nota al pie" in snapshot.composed.body) shouldBe false
        snapshot.plan.chapters.map { it.label } shouldContainExactly listOf("CAPÍTULO 1", "CAPÍTULO 2")
        snapshot.plan.chapters.map { it.wordCount } shouldContainExactly listOf(9, 8)
    }

    "el texto editado se normaliza línea a línea y conserva las notas de la cadena" {
        val r = review(plain)
        val fromPipeline = r.evaluate()
        // los separadores de línea y de párrafo de Unicode también cortan línea (docs/05 §3.1): el
        // editor es donde el usuario pega, y el normalizador los convertiría en espacios
        val edited = "# Primera parte\u2029Una ligadura: \uFB01n, y un espacio\u00A0duro.\u0085\u2028" +
            "## Detalle\nOtro párrafo más."
        val snapshot = r.evaluate(ReviewChoices(editedText = edited))
        val body = "Una ligadura: fin, y un espacio duro.\nOtro párrafo más."
        snapshot.composed.body shouldBe body
        snapshot.composed.headings shouldContainExactly listOf(
            Heading("Primera parte", 1, 0),
            Heading("Detalle", 2, body.indexOf("Otro")),
        )
        snapshot.composed.footnotes shouldBe fromPipeline.composed.footnotes
        snapshot.plan.chapters.map { it.label } shouldContainExactly listOf("Primera parte")
        snapshot.editable shouldBe
            "# Primera parte\nUna ligadura: fin, y un espacio duro.\n## Detalle\nOtro párrafo más."
        // editar solo cambia el texto: la cadena es la de antes, sin volver a ejecutarla
        snapshot.pipeline shouldBeSameInstanceAs fromPipeline.pipeline
    }

    "abrir el editor y volver sin cambiar nada deja el mismo texto" {
        val r = review(book)
        val original = r.evaluate()
        val roundTrip = r.evaluate(ReviewChoices(editedText = original.editable))
        roundTrip.composed shouldBe original.composed
        roundTrip.plan shouldBe original.plan
    }

    "la calidad se mide sobre el texto que se va a leer (docs/05 §7)" {
        val r = review(plain)
        val clean = r.evaluate()
        val broken = r.evaluate(
            ReviewChoices(editedText = "La informaciÃ³n del aÃ±o pasado llegÃ³ tarde a la reuniÃ³n de la direcciÃ³n."),
        )
        broken.quality.score shouldBeLessThan clean.quality.score
        broken.quality.isLow shouldBe true
    }

    "propone el género del texto revisado (docs/10 §71b)" {
        val legal = plainDoc(
            plainLine("Artículo 1. Objeto."),
            plainLine(
                "La presente ley regula el régimen de las disposiciones generales. Lo dispuesto en el " +
                    "apartado segundo se aplicará conforme al reglamento, y el decreto citado en el artículo " +
                    "anterior queda derogado por la resolución del tribunal.",
            ),
        )
        review(legal).evaluate().suggestedGenre shouldBe TextGenre.JURIDICO
    }

    "un libro largo se revisa entero, sin nada cuadrático".config(timeout = 10.seconds) {
        // 120 páginas, unas 34.000 palabras: en lineal son décimas de segundo y cabe en el segundo
        // que pide .claude/rules/tests.md; algo cuadrático se pasa del tope de 10 s con creces
        val pages = (0 until 120).map { p ->
            val blocks = ArrayList<IngestFixtures.Block>()
            if (p % 20 == 0) blocks += Title("CAPÍTULO ${p / 20 + 1}")
            repeat(if (p % 20 == 0) 4 else 6) { blocks += para(PROSE) }
            bookPage(p, blocks)
        }
        val snapshot = review(DocumentModel(pages)).evaluate()
        snapshot.plan.chapters.size shouldBe 6
        snapshot.plan.chunks.sumOf { it.wordCount } shouldBe snapshot.metrics.wordCount
        (RUNNING_HEADER in snapshot.composed.body) shouldBe false
    }

    "evaluar dos veces lo mismo da lo mismo" {
        val r = review(book)
        r.evaluate(ReviewChoices()) shouldBe r.evaluate(ReviewChoices())
    }

    "una revisión que ya no interesa se puede cancelar: recomponer al vuelo no ocupa la CPU de balde" {
        // la pantalla recompone con cada interruptor (docs/05 §4): el léxico cancela en su primera
        // consulta (la cadena al unir palabras cortadas, el tokenizador al marcar las raras) y la
        // evaluación no llega al final
        val job = Job()
        val cancelling = object : Lexicon {
            override val id = "TEST"

            override fun isRare(lowercaseWord: String): Boolean {
                job.cancel()
                return false
            }

            override fun contains(lowercaseWord: String): Boolean {
                job.cancel()
                return false
            }
        }
        val r = review(book, SpanishProfile(cancelling))
        shouldThrow<CancellationException> { withContext(job) { r.evaluate() } }
    }
})
