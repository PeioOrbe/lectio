package app.lectio.engine.chunking

import app.lectio.engine.orp.Geometric
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.tokenizer.Token
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/**
 * Las zonas de fijación de un renglón (docs/04 §4.4), que son el modo 5: el texto no se mueve y lo
 * que avanza es el resalte.
 */
class LineZonerTest : StringSpec({
    val tokenizer = Tokenizer()

    fun measurerOf(tokens: List<Token>): (Int, Int) -> Float = { start, end ->
        var chars = 0
        var shown = 0
        for (i in start until end) {
            val t = tokens[i]
            if (t.kind == Token.Kind.PARAGRAPH_BREAK) continue
            chars += t.leadingPunct.length + t.length + t.trailingPunct.length
            shown++
        }
        (chars + (shown - 1).coerceAtLeast(0)) * CHAR_PX
    }

    /** Un renglón: los primeros tokens del texto, con su ancho medido. */
    fun lineOf(
        tokens: List<Token>,
        words: Int,
    ): IntRange = 0 until minOf(words, tokens.size)

    "las zonas cubren el renglón entero y van en orden" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(LineZoner.MIN_FIXATIONS_PER_LINE..LineZoner.MAX_FIXATIONS_PER_LINE),
        ) { text, fixations ->
            val tokens = tokenizer.tokenize(text)
            val width = measurerOf(tokens)
            val line = lineOf(tokens, LINE_TOKENS)
            val zones = LineZoner(Geometric, widthOf = width)
                .zones(text, tokens, line, width(line.first, line.last + 1), fixations)

            var next = line.first
            for (z in zones) {
                z.range.first shouldBe next
                next = z.range.last + 1
            }
            next shouldBe line.last + 1
        }
    }

    // docs/07 §2.3: con una fijación por línea y guía 0, el modo 5 «es» lectura convencional con
    // marcapasos. Solo es cierto si una fijación es de verdad una, así que no se deja al coste.
    "con una sola fijación, la zona es el renglón entero" {
        checkAll(SpanishText.config, SpanishText.text()) { text ->
            val tokens = tokenizer.tokenize(text)
            val width = measurerOf(tokens)
            val line = lineOf(tokens, LINE_TOKENS)
            val zones = LineZoner(Geometric, widthOf = width)
                .zones(text, tokens, line, width(line.first, line.last + 1), fixations = 1)

            zones shouldHaveSize 1
            zones.first().range shouldBe line
        }
    }

    "el ancla cae dentro del texto visible de su zona" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(LineZoner.MIN_FIXATIONS_PER_LINE..LineZoner.MAX_FIXATIONS_PER_LINE),
        ) { text, fixations ->
            val tokens = tokenizer.tokenize(text)
            val width = measurerOf(tokens)
            val line = lineOf(tokens, LINE_TOKENS)
            val zones = LineZoner(Geometric, widthOf = width)
                .zones(text, tokens, line, width(line.first, line.last + 1), fixations)

            zones.forEach { zone ->
                val visible = zone.range
                    .map { tokens[it] }
                    .filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
                    .joinToString(" ") { it.display(text) }
                if (zone.anchorIndex != OrpResolver.CENTERED) {
                    zone.anchorIndex shouldBeGreaterThanOrEqual 0
                    zone.anchorIndex shouldBeLessThan visible.length
                }
            }
        }
    }

    // docs/04 §4.4 punto 3: «o simplemente en su centro si orpEnabled = false».
    "sin estrategia de ORP, todas las zonas se marcan al centro" {
        val text = "El aprendizaje rápido requiere práctica deliberada y mucha concentración."
        val tokens = tokenizer.tokenize(text)
        val width = measurerOf(tokens)
        val line = tokens.indices
        val zones = LineZoner(strategy = null, widthOf = width)
            .zones(text, tokens, line, width(0, tokens.size), fixations = 3)

        zones.forEach { it.anchorIndex shouldBe OrpResolver.CENTERED }
    }

    "un renglón vacío no tiene zonas" {
        val zoner = LineZoner(Geometric) { _, _ -> 0f }
        zoner.zones("", emptyList(), IntRange.EMPTY, 100f, fixations = 3) shouldBe emptyList()
    }

    // Un texto maquetado en renglones de unas nueve palabras, sin cruzar un salto de párrafo. Los
    // saltos quedan fuera de los renglones, como los deja el TextMeasurer.
    fun linesOf(tokens: List<Token>): List<IntRange> {
        val lines = ArrayList<IntRange>()
        var start = 0
        while (start < tokens.size) {
            if (tokens[start].kind == Token.Kind.PARAGRAPH_BREAK) {
                start++
                continue
            }
            var end = start
            while (end < tokens.size &&
                end - start < LINE_TOKENS &&
                tokens[end].kind != Token.Kind.PARAGRAPH_BREAK
            ) {
                end++
            }
            lines += start until end
            start = end
        }
        return lines
    }

    // Lo que hace de una zona del modo 5 un grupo del modo 4: cubre el texto entero, en orden, y
    // se puede disponer con RsvpItems.layoutGroups tal cual.
    "las zonas de un texto maquetado cubren todos sus tokens en orden, saltos incluidos" {
        checkAll(
            SpanishText.config,
            SpanishText.text(),
            Arb.int(LineZoner.MIN_FIXATIONS_PER_LINE..LineZoner.MAX_FIXATIONS_PER_LINE),
        ) { text, fixations ->
            val tokens = tokenizer.tokenize(text)
            val width = measurerOf(tokens)
            val lines = linesOf(tokens)
            val widths = FloatArray(lines.size) { width(lines[it].first, lines[it].last + 1) }
            val zones = LineZoner(Geometric, widthOf = width).zonesOf(text, tokens, lines, widths, fixations)

            var next = 0
            for (z in zones) {
                z.range.first shouldBe next
                next = z.range.last + 1
            }
            next shouldBe tokens.size
            // ninguna zona cruza de un renglón a otro
            zones.filter { z -> lines.none { l -> z.range.first in l && z.range.last in l } }
                .filter { z -> z.range.first != z.range.last }
                .shouldBeEmpty()
        }
    }

    "pedir cuatro fijaciones por renglón es un error" {
        val text = "Una línea cualquiera."
        val tokens = tokenizer.tokenize(text)
        val zoner = LineZoner(Geometric, widthOf = measurerOf(tokens))

        shouldThrow<IllegalArgumentException> {
            zoner.zones(text, tokens, tokens.indices, 300f, fixations = 4)
        }
    }
})

private const val CHAR_PX = 10f

/** Un renglón de móvil vertical a 18 sp: entre ocho y diez palabras. */
private const val LINE_TOKENS = 9
