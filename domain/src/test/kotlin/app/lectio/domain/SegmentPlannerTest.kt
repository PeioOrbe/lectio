package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.Heading
import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.NoLexicon
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import app.lectio.engine.tokenizer.wordCount
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.checkAll
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext

class SegmentPlannerTest : StringSpec({
    val tokenizer = Tokenizer(SpanishProfile())
    val small = ChunkConfig(minWords = 40, maxWords = 80)

    suspend fun plan(
        composed: ComposedText,
        config: ChunkConfig = small,
    ): SegmentPlan = SegmentPlanner.plan(composed, tokenizer.tokenize(composed.body), NoLexicon, config)

    /** Un párrafo de [n] palabras: «Una palabra más.» repetido, que cierra frase cada tres. */
    fun paragraph(n: Int): String {
        require(n % 3 == 0)
        return List(n / 3) { "Una palabra más." }.joinToString(" ")
    }

    fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** El cuerpo con un título delante de los párrafos de [at] (índices de párrafo). */
    fun composed(
        paragraphs: List<String>,
        vararg at: Pair<Int, Heading>,
    ): ComposedText {
        val body = paragraphs.joinToString("\n")
        val offsets = paragraphs.runningFold(0) { acc, p -> acc + p.length + 1 }
        return ComposedText(body, at.map { (i, h) -> h.copy(bodyOffset = minOf(offsets[i], body.length)) })
    }

    fun heading(
        text: String,
        level: Int = 1,
    ) = Heading(text, level, 0)

    "sin títulos no hay capítulos, y los trozos cubren el texto entero sin etiqueta" {
        val body = List(6) { paragraph(30) }.joinToString("\n")
        val p = plan(ComposedText(body))
        p.chapters.shouldBeEmpty()
        p.chunks.first().charStart shouldBe 0
        p.chunks.last().charEnd shouldBe body.length
        p.chunks.forAll { it.label shouldBe "" }
        p.chunks.map { it.orderIndex } shouldContainExactly p.chunks.indices.toList()
        p.chunks.sumOf { it.wordCount } shouldBe 180
    }

    "el nivel más alto presente corta capítulos; los inferiores no, y lo de antes del primero va sin etiqueta" {
        val c = composed(
            List(6) { paragraph(30) },
            1 to heading("La memoria", level = 2),
            2 to heading("Un detalle", level = 3),
            4 to heading("La atención", level = 2),
        )
        val p = plan(c)
        p.chapters.map { it.label } shouldContainExactly listOf("", "La memoria", "La atención")
        p.chapters.map { it.charStart to it.charEnd } shouldContainExactly listOf(
            0 to c.headings[0].bodyOffset,
            c.headings[0].bodyOffset to c.headings[2].bodyOffset,
            c.headings[2].bodyOffset to c.body.length,
        )
        p.chapters.map { it.wordCount } shouldContainExactly listOf(30, 90, 60)
        p.chapters.map { it.orderIndex } shouldContainExactly listOf(0, 1, 2)
    }

    "títulos seguidos del mismo nivel sin palabras entre ellos son un capítulo, con « · »" {
        val c = composed(
            listOf(paragraph(30), paragraph(30), "* * *", paragraph(30), paragraph(30)),
            0 to heading("Parte I"),
            0 to heading("Capítulo 1"),
            2 to heading("Capítulo 2"),
            3 to heading("Capítulo 3"),
        )
        val p = plan(c)
        // entre «Capítulo 2» y «Capítulo 3» solo hay un «* * *»: sin palabras, también se unen
        p.chapters.map { it.label } shouldContainExactly listOf("Parte I · Capítulo 1", "Capítulo 2 · Capítulo 3")
        p.chapters.map { it.wordCount } shouldContainExactly listOf(60, 60)
        p.chunks.map { it.label }.toSet() shouldBe setOf("Parte I · Capítulo 1", "Capítulo 2 · Capítulo 3")
    }

    "un capítulo sin palabras no se guarda: un adorno delante va al primero y un título final, al anterior" {
        val c = composed(
            listOf("* * *", paragraph(30), paragraph(30)),
            1 to heading("Uno"),
            3 to heading("Epílogo"), // al final del cuerpo, sin nada detrás
        )
        val p = plan(c)
        p.chapters.map { it.label } shouldContainExactly listOf("Uno")
        p.chapters.single().charStart shouldBe 0
        p.chapters.single().charEnd shouldBe c.body.length
        p.chunks.first().charStart shouldBe 0
        p.chunks.last().charEnd shouldBe c.body.length
    }

    "un texto con títulos y sin palabras no tiene capítulos ni trozos" {
        val p = plan(ComposedText("* * *", listOf(Heading("Uno", 1, 0))))
        p.chapters.shouldBeEmpty()
        p.chunks.shouldBeEmpty()
    }

    "cada trozo se lee aparte con las mismas palabras y sílabas, y su hash es el de su texto recortado" {
        // PrepareReading lee `body.substring(charStart, charEnd).trim()` y lo tokeniza aparte
        val c = composed(List(9) { paragraph(30) }, 0 to heading("A"), 5 to heading("B"))
        val p = plan(c)
        (p.chapters + p.chunks).forAll { s ->
            val alone = c.body.substring(s.charStart, s.charEnd).trim()
            val m = TextMetrics.of(alone, tokenizer.tokenize(alone))
            s.wordCount shouldBe m.wordCount
            s.charCount shouldBe m.charCount // letras y cifras, no charEnd − charStart
            s.syllableCount shouldBe m.syllableCount
            s.contentHash shouldBe sha256(alone)
        }
    }

    "la dificultad se mide por segmento: un libro no es homogéneo (docs/03 §2.1)" {
        val easy = List(4) { "El perro come. La niña ríe. El sol sale." }.joinToString("\n")
        val hard = List(4) {
            "La consideración epistemológica de la fenomenología hermenéutica contemporánea exige, " +
                "aunque resulte paradójico, una reconstrucción metodológica de la intencionalidad " +
                "mediante categorías conceptuales cuya justificación permanece indeterminada."
        }.joinToString("\n")
        val c = ComposedText(
            "$easy\n$hard",
            listOf(Heading("Fácil", 1, 0), Heading("Difícil", 1, easy.length + 1)),
        )
        val p = plan(c, ChunkConfig(minWords = 10, maxWords = 30))
        val easyScore = p.chapters[0].difficultyScore
        p.chapters[1].difficultyScore shouldBeGreaterThan easyScore
        p.chunks.filter { it.label == "Difícil" }.forAll { it.difficultyScore shouldBeGreaterThan easyScore }
    }

    "trocear un libro se puede cancelar: comprueba la cancelación segmento a segmento" {
        // el léxico cancela cuando le preguntan su id, que es lo que TextMetrics.of consulta al medir
        // cada segmento: así el trabajo se interrumpe con el primero y no llega al final
        val job = Job()
        val cancelling = object : Lexicon {
            override val id: String
                get() {
                    job.cancel()
                    return "TEST"
                }

            override fun isRare(lowercaseWord: String): Boolean = false

            override fun contains(lowercaseWord: String): Boolean = false
        }
        val c = composed(List(9) { paragraph(30) }, 0 to heading("A"), 5 to heading("B"))
        shouldThrow<CancellationException> {
            withContext(job) { SegmentPlanner.plan(c, tokenizer.tokenize(c.body), cancelling, small) }
        }
    }

    "toRecords pone el id del texto y uno nuevo a cada segmento, capítulos y trozos" {
        val p = plan(composed(List(6) { paragraph(30) }, 0 to heading("A"), 3 to heading("B")))
        val records = p.toRecords("t1", CountingIds("s"))
        records.map { it.id } shouldContainExactly (1..records.size).map { "s$it" }
        records.forAll {
            it.textId shouldBe "t1"
            it.hasQuestionSet shouldBe false
            it.genreOverride shouldBe null
        }
        records.count { it.kind == SegmentKind.CHAPTER } shouldBe 2
        records.count { it.kind == SegmentKind.CHUNK } shouldBe p.chunks.size
    }

    // --- propiedades, sobre prosa generada con títulos en principios de párrafo al azar ---

    val withHeadings: Arb<ComposedText> = arbitrary { rs ->
        val paragraphs = SpanishText.text(minWords = 60, maxWords = 1_200).bind()
            .lines().map { it.trim() }.filter { it.isNotEmpty() }
        val body = paragraphs.joinToString("\n")
        val offsets = paragraphs.runningFold(0) { acc, p -> acc + p.length + 1 }.dropLast(1) + body.length
        val headings = offsets.withIndex()
            .filter { rs.random.nextInt(4) == 0 }
            .map { (i, offset) -> Heading("Título $i", rs.random.nextInt(1, 4), offset) }
        ComposedText(body, headings)
    }

    "los trozos cubren el cuerpo sin huecos ni solapes, y suman sus palabras (propiedad)" {
        checkAll(SpanishText.config, withHeadings) { c ->
            val tokens = tokenizer.tokenize(c.body)
            val p = SegmentPlanner.plan(c, tokens, NoLexicon, small)
            p.chunks.first().charStart shouldBe 0
            p.chunks.last().charEnd shouldBe c.body.length
            p.chunks.zipWithNext().forAll { (a, b) -> b.charStart shouldBe a.charEnd }
            p.chunks.sumOf { it.wordCount } shouldBe tokens.wordCount()
            // el trozo es la unidad comparable: sus caracteres tienen que sumar los del texto
            p.chunks.sumOf { it.charCount } shouldBe TextMetrics.of(c.body, tokens).charCount
            p.chunks.map { it.orderIndex } shouldContainExactly p.chunks.indices.toList()
        }
    }

    // El índice de palabra global del mapa de páginas (fase 9, `BookContext`) es la suma de las palabras
    // de los trozos anteriores más la palabra dentro del trozo, y esa la cuenta el lector tokenizando el
    // trozo aparte (`PrepareReading`). Si las dos cuentas se separaran, las páginas de todos los PDF se
    // correrían sin que nada fallara: por eso se comprueba que son las mismas palabras, no solo cuántas.
    "cada trozo leído aparte da sus palabras, y son las del cuerpo tras las de los trozos anteriores (propiedad)" {
        checkAll(SpanishText.config, withHeadings) { c ->
            val tokens = tokenizer.tokenize(c.body)
            val words = tokens.filter { it.isWord }.map { c.body.substring(it.start, it.end) }
            val p = SegmentPlanner.plan(c, tokens, NoLexicon, small)
            p.chunks.sumOf { it.wordCount } shouldBe words.size
            var before = 0
            p.chunks.sortedBy { it.orderIndex }.forEach { chunk ->
                val alone = c.body.substring(chunk.charStart, chunk.charEnd).trim()
                val own = tokenizer.tokenize(alone).filter { it.isWord }.map { alone.substring(it.start, it.end) }
                own.size shouldBe chunk.wordCount
                own shouldBe words.subList(before, before + chunk.wordCount)
                before += chunk.wordCount
            }
        }
    }

    "los capítulos están en orden, no se solapan, tienen palabras y ningún trozo cruza uno (propiedad)" {
        checkAll(SpanishText.config, withHeadings) { c ->
            val p = SegmentPlanner.plan(c, tokenizer.tokenize(c.body), NoLexicon, small)
            (p.chapters.isEmpty()) shouldBe c.headings.isEmpty()
            p.chapters.zipWithNext().forAll { (a, b) -> b.charStart shouldBe a.charEnd }
            p.chapters.forAll { (it.wordCount > 0) shouldBe true }
            p.chapters.map { it.orderIndex } shouldContainExactly p.chapters.indices.toList()
            p.chunks.forAll { chunk ->
                val inside = p.chapters.filter { chunk.charStart >= it.charStart && chunk.charEnd <= it.charEnd }
                if (p.chapters.isEmpty()) {
                    chunk.label shouldBe ""
                } else {
                    inside.size shouldBe 1
                    chunk.label shouldBe inside.single().label
                }
            }
            // con títulos, los capítulos cubren el cuerpo y reparten las mismas palabras que los trozos
            if (p.chapters.isNotEmpty()) p.chapters.sumOf { it.wordCount } shouldBe p.chunks.sumOf { it.wordCount }
        }
    }
})
