package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.LineRole
import app.lectio.engine.ingest.Page
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.ingest.testing.Docs.line
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

/** docs/05 §3.1 aplicado al documento: trozo a trozo y en todas las líneas. */
class NormalizeCleanerTest : StringSpec({
    val cleaner = NormalizeCleaner()

    fun texts(doc: DocumentModel) = doc.allLines().map { it.text }.toList()

    /** Las medidas y la fuente de cada trozo, sin su texto. */
    fun geometry(line: TextLine) = line.runs.map { it.copy(text = "") }

    fun run(
        text: String,
        x: Float,
    ) = TextRun(text, x = x, y = 100f, width = text.length * Docs.CHAR_WIDTH, height = 11f, fontSize = 11f)

    /** Un documento de 1 a 4 páginas con líneas de 1 a 3 trozos, ensuciadas como en un PDF. */
    val messyDocs: Arb<DocumentModel> = Arb.bind(SpanishText.text(minWords = 5, maxWords = 120), Arb.long()) {
            text,
            seed,
        ->
        val random = Random(seed)
        val exotic = "\u00A0\u2003\t\u0007\u200B\uFEFF\u00AD\u00AD\uFB01\u2010\u2015\u201E\u0301 «—"
        val lines = text.lines().map { raw ->
            val sb = StringBuilder(raw)
            repeat(random.nextInt(0, 4)) {
                sb.insert(random.nextInt(sb.length + 1), exotic[random.nextInt(exotic.length)])
            }
            val s = sb.toString()
            val cuts = List(random.nextInt(0, 3)) { random.nextInt(s.length + 1) }.sorted()
            val bounds = listOf(0) + cuts + s.length
            val runs = bounds.zipWithNext { a, b -> run(s.substring(a, b), x = Docs.LEFT + a * Docs.CHAR_WIDTH) }
            TextLine(runs, role = LineRole.entries[random.nextInt(LineRole.entries.size)])
        }
        val perPage = (lines.size + 3) / 4
        DocumentModel(lines.chunked(perPage.coerceAtLeast(1)).mapIndexed { i, ls -> Page(i, 420f, 595f, ls) })
    }

    "cada trozo se normaliza; cuenta las líneas que cambian y no toca las medidas" {
        val ligature = line("la \uFB01esta de\u00A0la casa")
        val clean = line("una línea sin nada raro", y = 74f)
        val dialogue = line("\u2015¿Vienes?\u00A0\u2015dijo", y = 88f)
        val doc = Docs.doc(Docs.page(0).copy(lines = listOf(ligature, clean, dialogue)))

        val result = cleaner.clean(doc)

        texts(result.doc) shouldContainExactly
            listOf("la fiesta de la casa", "una línea sin nada raro", "—¿Vienes? —dijo")
        result.affected shouldBe 2
        result.removed.shouldBeEmpty()
        result.changed.shouldBeEmpty()
        result.doc.allLines().zip(doc.allLines()).forEach { (after, before) ->
            geometry(after) shouldBe geometry(before)
        }
        result.doc.pages.single().lines[1] shouldBeSameInstanceAs clean
        cleaner.id shouldBe CleanerIds.NORMALIZE
    }

    "el guion blando solo se queda en el trozo que acaba la línea, aunque lo sigan espacios" {
        val cut = TextLine(listOf(run("en la con\u00AD", 50f), run("cen\u00AD", 130f), run("  ", 146f)))
        val inside = TextLine(listOf(run("pala\u00AD", 50f), run("bra", 71f)))
        val doc = Docs.doc(Docs.page(0).copy(lines = listOf(cut, inside)))

        texts(cleaner.clean(doc).doc) shouldContainExactly listOf("en la concen\u00AD  ", "palabra")
    }

    "sin geometría también: el TXT y el Markdown se normalizan igual y conservan sus uniones" {
        val doc = Docs.plain("de\u00A0la" to LineBreak.SPACE, "\uFB01n" to LineBreak.PARAGRAPH)

        val result = cleaner.clean(doc)

        texts(result.doc) shouldContainExactly listOf("de la", "fin")
        result.doc.allLines().map { it.breakAfter }.toList() shouldContainExactly
            listOf(LineBreak.SPACE, LineBreak.PARAGRAPH)
        result.doc.meta shouldBe doc.meta
    }

    "es idempotente, cuenta bien y no cambia líneas, papeles, uniones ni medidas (propiedad)" {
        checkAll(SpanishText.config, messyDocs) { doc ->
            val once = cleaner.clean(doc)
            val twice = cleaner.clean(once.doc)

            twice.doc shouldBe once.doc
            twice.affected shouldBe 0
            once.doc.pages.map { it.lines.size } shouldBe doc.pages.map { it.lines.size }
            val pairs = once.doc.allLines().zip(doc.allLines()).toList()
            once.affected shouldBe pairs.count { (after, before) -> after.text != before.text }
            pairs.forAll { (after, before) ->
                after.role shouldBe before.role
                after.breakAfter shouldBe before.breakAfter
                geometry(after) shouldBe geometry(before)
                after.text shouldBe CharacterNormalizer.normalize(after.text)
            }
        }
    }
})
