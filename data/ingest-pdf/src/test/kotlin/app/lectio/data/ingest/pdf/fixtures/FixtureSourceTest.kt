package app.lectio.data.ingest.pdf.fixtures

import app.lectio.data.ingest.pdf.fixtures.FixtureSource.Block
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.EditableText
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll

class FixtureSourceTest : StringSpec({
    "cada .expected.txt es el que sale de su texto fuente: nadie lo ha retocado a mano" {
        for (name in Fixtures.WITH_TEXT) {
            val blocks = FixtureSource.parse(Fixtures.source(name))
            withClue(name) { Fixtures.text("$name.expected.txt") shouldBe FixtureSource.expectedBody(blocks) }
        }
        val notes = FixtureSource.parse(Fixtures.source(Fixtures.FOOTNOTES))
        Fixtures.text("${Fixtures.FOOTNOTES}.expected-notes.txt") shouldBe FixtureSource.expectedNotes(notes)
    }

    "las marcas de maquetación y las llamadas no llegan al texto esperado" {
        listOf(
            "la concen|tración:" to "la concentración:",
            "un curso teórico-|práctico" to "un curso teórico-práctico",
            "de Castilla-|La Mancha" to "de Castilla-La Mancha",
            "desde la ado||lescencia" to "desde la adolescencia",
            "la tradición{3}. Y" to "la tradición. Y",
            "eliminar{12}, sino" to "eliminar, sino",
            "nada| que quitar" to "nada que quitar",
        ).forAll { (source, plain) -> FixtureSource.plain(source) shouldBe plain }
    }

    "quitar las marcas devuelve el texto tal cual, las pongan donde las pongan" {
        checkAll(
            SpanishText.config,
            SpanishText.text(minWords = 20, maxWords = 80),
            Arb.list(Arb.int(0..10_000), 0..6),
        ) {
                text,
                cuts,
            ->
            val marked = StringBuilder(text)
            for (cut in cuts.map { it % (text.length + 1) }.sortedDescending()) {
                marked.insert(cut, if (cut % 3 == 0) "{${cut % 9 + 1}}" else "|")
            }
            FixtureSource.plain(marked.toString()) shouldBe text
        }
    }

    "un bloque por línea: títulos, notas y párrafos" {
        val source = "# Capítulo 1. Uno\n\n## 1. Introducción\nUn párrafo{1}.\n[1] La nota.\n  Otro párrafo.  \n"
        val blocks = FixtureSource.parse(source)
        blocks shouldContainExactly listOf(
            Block.Heading(1, "Capítulo 1. Uno"),
            Block.Heading(2, "1. Introducción"),
            Block.Paragraph("Un párrafo{1}."),
            Block.Note(1, "La nota."),
            Block.Paragraph("Otro párrafo."),
        )
        FixtureSource.expectedBody(blocks) shouldBe
            "# Capítulo 1. Uno\n## 1. Introducción\nUn párrafo.\nOtro párrafo."
        FixtureSource.expectedNotes(blocks) shouldBe "1 La nota."
    }

    "cada .expected.txt está en el formato exacto de EditableText, sin salto de línea al final" {
        for (name in Fixtures.WITH_TEXT) {
            val expected = Fixtures.text("$name.expected.txt")
            withClue(name) {
                // Lo que el editor lee y vuelve a escribir es lo mismo: ni un blanco ni un salto de más.
                EditableText.from(EditableText.parse(expected)) shouldBe expected
                expected.endsWith("\n") shouldBe false
            }
        }
        Fixtures.text("${Fixtures.FOOTNOTES}.expected-notes.txt").endsWith("\n") shouldBe false
        Fixtures.text("${Fixtures.SCANNED}.expected.txt") shouldBe EditableText.from(ComposedText(body = ""))
    }
})
