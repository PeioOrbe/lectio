package app.lectio.domain

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyledHeading
import app.lectio.domain.IngestFixtures.PROSE
import app.lectio.domain.IngestFixtures.plainDoc
import app.lectio.domain.IngestFixtures.plainLine
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.DocumentComposer
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.TextLine
import app.lectio.engine.ingest.TextRun
import app.lectio.engine.tokenizer.SpanishProfile
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe

/**
 * Los estilos en la revisión (G599): salen de componer, se quedan tal cual mientras el texto sea el de la
 * cadena y, si se edita a mano, se recolocan por párrafos —los de un párrafo idéntico se desplazan, los de
 * uno cambiado se pierden— y la instantánea dice cuántos se perdieron, para que la revisión lo diga. Los
 * títulos del texto editado son los del editor.
 */
class DocumentReviewStylesTest : StringSpec({
    val chunkConfig = ChunkConfig(minWords = 40, maxWords = 80)

    fun review(doc: DocumentModel) = DocumentReview(
        doc,
        info = null,
        ref = null,
        pages = null,
        profile = SpanishProfile(),
        chunkConfig = chunkConfig,
    )

    /** Un párrafo con una palabra en cursiva, un trozo por estilo, como lo da el extractor del EPUB. */
    fun italicLine(
        before: String,
        italic: String,
        after: String,
    ) = TextLine(
        listOf(TextRun(before), TextRun(italic, isItalic = true), TextRun(after)),
        breakAfter = LineBreak.PARAGRAPH,
    )

    val first = "Era una noche oscura y nadie en la casa quería hablar de lo ocurrido."
    val middle = "Nadie dijo nada durante la cena, y los platos se enfriaron sin que nadie los tocara."
    val last = "Al día siguiente llovía sobre el puerto y los barcos no salieron."

    /** Tres párrafos: cursiva en el primero («noche») y en el último («llovía»), el del medio sin formato. */
    val novel = plainDoc(
        italicLine("Era una ", "noche", " oscura y nadie en la casa quería hablar de lo ocurrido."),
        plainLine(middle),
        italicLine("Al día siguiente ", "llovía", " sobre el puerto y los barcos no salieron."),
    )

    fun ReviewSnapshot.italics(): List<String> = composed.styles.spans
        .filter { it.kind == StyleKind.ITALIC }
        .map { composed.body.substring(it.start, it.end) }

    "sin editar, la revisión se queda con los estilos que salen de componer" {
        val snapshot = review(novel).evaluate()
        snapshot.composed.styles shouldBe DocumentComposer.compose(snapshot.pipeline.cleaned).styles
        snapshot.italics() shouldContainExactly listOf("noche", "llovía")
        snapshot.lostSpans shouldBe 0
    }

    "editar un párrafo sin formato desplaza los estilos de los demás y no pierde ninguno" {
        val r = review(novel)
        val original = r.evaluate()
        val edited = original.editable.replace(middle, "Nadie dijo una sola palabra durante la cena.")
        val snapshot = r.evaluate(ReviewChoices(editedText = edited))
        snapshot.composed.body.lines() shouldContainExactly
            listOf(first, "Nadie dijo una sola palabra durante la cena.", last)
        snapshot.italics() shouldContainExactly listOf("noche", "llovía")
        snapshot.lostSpans shouldBe 0
    }

    "editar el párrafo de una cursiva la pierde, y la instantánea lo cuenta" {
        val r = review(novel)
        val original = r.evaluate()
        val edited = original.editable.replace("Era una noche oscura", "Era una noche muy oscura")
        val snapshot = r.evaluate(ReviewChoices(editedText = edited))
        snapshot.italics() shouldContainExactly listOf("llovía")
        snapshot.lostSpans shouldBe 1
    }

    "borrar el párrafo de una cursiva también la cuenta como perdida" {
        val r = review(novel)
        val original = r.evaluate()
        val edited = original.editable.lines().filterNot { it == last }.joinToString("\n")
        val snapshot = r.evaluate(ReviewChoices(editedText = edited))
        snapshot.italics() shouldContainExactly listOf("noche")
        snapshot.lostSpans shouldBe 1
    }

    /**
     * B21 y B27 de la revisión de la capa B: un poemario de 1.100 versos, uno por párrafo, cabe en el editor, y
     * tocar el primero y el último deja en medio más párrafos de los que `StyleRemap` empareja. Las cursivas de
     * los versos que no se tocaron se pierden igual, pero no son «de los párrafos que editaste»: la instantánea
     * las cuenta aparte.
     */
    "con una edición demasiado grande para emparejar, lo perdido sin tocar se cuenta aparte" {
        val verses = 1_100
        val poem = plainDoc(
            *Array(verses) { k -> italicLine("Verso $k de la noche, con su palabra en ", "cursiva", " y nada más.") },
        )
        val r = review(poem)
        val original = r.evaluate()
        original.italics().size shouldBe verses
        val lines = original.editable.lines()
        val edited = (listOf("Primer verso corregido.") + lines.drop(1).dropLast(1) + "Último verso corregido.")
            .joinToString("\n")

        val snapshot = r.evaluate(ReviewChoices(editedText = edited))

        snapshot.italics().size shouldBe 0
        snapshot.lostSpans shouldBe 2 // las del primer verso y del último, que sí se editaron
        snapshot.lostSpansByCap shouldBe verses - 2
    }

    "volver al texto de la cadena devuelve sus estilos y no cuenta nada perdido" {
        val r = review(novel)
        val original = r.evaluate()
        r.evaluate(ReviewChoices(editedText = original.editable.replace("Era una noche", "Era la noche")))
        val back = r.evaluate(ReviewChoices())
        back.composed.styles shouldBe original.composed.styles
        back.lostSpans shouldBe 0
    }

    "los títulos del texto editado son los del editor: uno quitado no vuelve, uno añadido está y no se cuentan" {
        val withChapters = plainDoc(
            plainLine("CAPÍTULO 1"),
            italicLine("Era una ", "noche", " oscura y nadie en la casa quería hablar de lo ocurrido."),
            plainLine("CAPÍTULO 2"),
            plainLine(middle),
            plainLine(PROSE),
        )
        val r = review(withChapters)
        val original = r.evaluate()
        original.composed.styles.headings.map { it.text } shouldContainExactly listOf("CAPÍTULO 1", "CAPÍTULO 2")

        // se quita el segundo capítulo sin tocar el párrafo que lo sigue, y se añade una sección antes del último
        val edited = original.editable.lines()
            .filterNot { it.startsWith("#") && it.trimStart('#').trim() == "CAPÍTULO 2" }
            .flatMap { if (it == PROSE) listOf("## Una sección", it) else listOf(it) }
            .joinToString("\n")
        val snapshot = r.evaluate(ReviewChoices(editedText = edited))

        val headings = snapshot.composed.styles.headings
        headings shouldContainExactly snapshot.composed.headings.map { StyledHeading(it.text, it.level, it.bodyOffset) }
        headings.map { it.text } shouldContainExactly listOf("CAPÍTULO 1", "Una sección")
        headings.map { it.text } shouldNotContain "CAPÍTULO 2"
        // los títulos no son formato perdido: la cursiva del primer párrafo sigue y no se ha perdido nada
        snapshot.italics() shouldContainExactly listOf("noche")
        snapshot.lostSpans shouldBe 0
    }
})
