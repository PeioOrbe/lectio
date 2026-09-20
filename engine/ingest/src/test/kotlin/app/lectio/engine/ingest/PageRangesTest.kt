package app.lectio.engine.ingest

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import kotlin.random.Random

private fun valid(vararg pages: Int) = PageRangeResult.Valid(pages.toSet())

private fun pages(vararg ranges: IntRange) = PageRangeResult.Valid(ranges.flatMap { it }.toSet())

/** Las variantes de guion que el selector acepta: guion, semirraya, raya y signo menos. */
private val dashes = listOf("-", Char(0x2013).toString(), Char(0x2014).toString(), Char(0x2212).toString())

/** Espacios que pueden aparecer al escribir o al pegar: normal, varios, no separable y fino. */
private val spaces = listOf("", " ", "  ", Char(0xA0).toString(), Char(0x2009).toString())

class PageRangesTest : StringSpec({
    "el ejemplo de docs/05 §5: 12-18, 25, 40- sobre 52 páginas" {
        PageRanges.parse("12-18, 25, 40-", pageCount = 52) shouldBe pages(11..17, 24..24, 39..51)
    }

    "números desde 1, índices desde 0, y las formas que se aceptan" {
        listOf(
            Triple("-5", 52, pages(0..4)),
            Triple("3;7", 52, valid(2, 6)),
            Triple(" 1 – 3 ", 52, pages(0..2)),
            Triple("1—2", 52, pages(0..1)),
            Triple("1-5, 3-7", 52, pages(0..6)),
            Triple("12, , 25,", 52, valid(11, 24)),
            Triple("7", 7, valid(6)),
            Triple("1-1", 7, valid(0)),
            Triple("5-", 5, valid(4)),
            Triple("-1", 1, valid(0)),
            Triple("007", 10, valid(6)),
            Triple("25, 12-18", 52, pages(11..17, 24..24)),
        ).forAll { (input, count, expected) -> PageRanges.parse(input, count) shouldBe expected }
    }

    "el orden de los índices es creciente aunque se escriban al revés" {
        val parsed = PageRanges.parse("40-, 25, 12-18", 52) as PageRangeResult.Valid
        parsed.pages.toList() shouldBe parsed.pages.sorted()
    }

    "cada error, con el elemento que lo causa" {
        listOf(
            Triple("", 52, PageRangeError.Empty),
            Triple(" , ; ", 52, PageRangeError.Empty),
            Triple("a-3", 52, PageRangeError.Syntax("a-3")),
            Triple("1-2-3", 52, PageRangeError.Syntax("1-2-3")),
            Triple("-", 52, PageRangeError.Syntax("-")),
            Triple("1 2", 52, PageRangeError.Syntax("1 2")),
            Triple("3.5", 52, PageRangeError.Syntax("3.5")),
            Triple("0", 52, PageRangeError.OutOfRange("0", 0, 52)),
            Triple("53", 52, PageRangeError.OutOfRange("53", 53, 52)),
            Triple("60-", 52, PageRangeError.OutOfRange("60-", 60, 52)),
            Triple("-60", 52, PageRangeError.OutOfRange("-60", 60, 52)),
            Triple("50-60", 52, PageRangeError.OutOfRange("50-60", 60, 52)),
            Triple("99999999999", 52, PageRangeError.OutOfRange("99999999999", Int.MAX_VALUE, 52)),
            Triple("1", 0, PageRangeError.OutOfRange("1", 1, 0)),
            Triple("18-12", 52, PageRangeError.Reversed("18-12", 18, 12)),
            Triple("60-50", 52, PageRangeError.Reversed("60-50", 60, 50)),
            // el primero que falla, de izquierda a derecha
            Triple("1, x, 99", 52, PageRangeError.Syntax("x")),
        ).forAll { (input, count, error) -> PageRanges.parse(input, count) shouldBe PageRangeResult.Invalid(error) }
    }

    "la forma canónica: rachas con semirraya, sueltas, en orden y desde 1" {
        val dash = Char(0x2013)
        listOf(
            (11..17).toSet() + 24 + (39..51) to "12${dash}18, 25, 40${dash}52",
            setOf(0) to "1",
            setOf(1, 0) to "1${dash}2",
            setOf(9, 3, 4, 5, 0) to "1, 4${dash}6, 10",
            emptySet<Int>() to "",
        ).forAll { (pages, text) -> PageRanges.format(pages) shouldBe text }
    }

    "argumentos imposibles fallan al pedirlos" {
        shouldThrow<IllegalArgumentException> { PageRanges.format(listOf(-1)) }
        shouldThrow<IllegalArgumentException> { PageRanges.parse("1", -1) }
    }

    "leer la forma canónica devuelve las mismas páginas (propiedad)" {
        checkAll(Arb.int(1..400), Arb.long()) { count, seed ->
            val random = Random(seed)
            val density = random.nextDouble()
            val chosen = (0 until count).filter { random.nextDouble() < density }.toSet().ifEmpty { setOf(0) }
            PageRanges.parse(PageRanges.format(chosen), count) shouldBe PageRangeResult.Valid(chosen)
        }
    }

    "lo escrito con cualquier espaciado, separador y guion es la unión de sus rangos (propiedad)" {
        checkAll(Arb.int(1..400), Arb.int(1..6), Arb.long()) { count, items, seed ->
            val random = Random(seed)
            val expected = sortedSetOf<Int>()
            val written = List(items) {
                fun space() = spaces.random(random)
                val a = random.nextInt(1, count + 1)
                val b = random.nextInt(a, count + 1)
                val dash = dashes.random(random)
                val (text, range) = when (random.nextInt(4)) {
                    0 -> "$a" to a..a
                    1 -> "$a${space()}$dash${space()}$b" to a..b
                    2 -> "$a${space()}$dash" to a..count
                    else -> "$dash${space()}$b" to 1..b
                }
                expected += range.map { it - 1 }
                space() + text + space()
            }.joinToString(separator = "") { it + listOf(",", ";").random(random) }
            val parsed = PageRanges.parse(written, count) as PageRangeResult.Valid
            parsed.pages.toList() shouldContainExactly expected.toList()
        }
    }
})
