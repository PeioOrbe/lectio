package app.lectio.engine.ingest.cleaners

import app.lectio.engine.ingest.CleanerIds
import app.lectio.engine.ingest.DocumentModel
import app.lectio.engine.ingest.LineBreak
import app.lectio.engine.ingest.RemovedSpan
import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import io.kotest.property.Arb
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.int
import io.kotest.property.checkAll

/** docs/05 §3.3: forma de número, en la banda y en secuencia con una página vecina. */
class PageNumberCleanerTest : StringSpec({
    val cleaner = PageNumberCleaner()

    fun numbered(vararg pages: Pair<Int, String?>): DocumentModel =
        DocumentModel(pages.map { (index, number) -> Book.page(index, footer = number) })

    "la forma de un número de página: cifras o romanos, cortos, con sus adornos" {
        listOf(
            "12" to 12,
            "  12  " to 12,
            "— 12 —" to 12,
            "- 12 -" to 12,
            "[7]" to 7,
            "(7)" to 7,
            "· 3 ·" to 3,
            "123456" to 123456,
            "xiv" to 14,
            "XIV" to 14,
            "— iv —" to 4,
            "MCMXC" to 1990,
        ).forAll { (text, value) -> PageNumberCleaner.pageNumberValue(text) shouldBe value }
    }

    "no son números de página: largos, con letras, con espacios dentro o romanos mal escritos" {
        listOf(
            "1234567", // siete cifras
            "mdccclxxxviii", // romano de más de 6 letras
            "12a",
            "p. 12",
            "1 2",
            "",
            "—",
            "iiii", // se escribe iv
            "mil", // solo letras romanas, pero no es un romano bien escrito
            "vid",
            "civil",
            "Capítulo",
        ).forAll { text -> PageNumberCleaner.pageNumberValue(text) shouldBe null }
        PageNumberCleaner.pageNumberValue("1234567", maxLength = 7) shouldBe 1234567
    }

    "libro de 8 páginas con los números abajo: se van todos, y el cuerpo se queda" {
        val book = DocumentModel((20..27).map { Book.page(it, footer = "${it + 1}") })

        val result = cleaner.clean(book)

        result.removed shouldBe (20..27).map { RemovedSpan(CleanerIds.PAGE_NUMBERS, it, "${it + 1}") }
        result.affected shouldBe 8
        result.doc.pages.forAll { Book.texts(it) shouldBe Book.body }
        cleaner.id shouldBe CleanerIds.PAGE_NUMBERS
    }

    "un número suelto sin secuencia se conserva" {
        val doc = numbered(0 to null, 1 to null, 2 to "1984", 3 to "7", 4 to "7")
        cleaner.clean(doc).removed.shouldBeEmpty()
    }

    "las cifras en secuencia fuera de la banda no se tocan" {
        val doc = DocumentModel((0..3).map { i -> Book.page(i, lines = Book.body + "${i + 1}") })
        cleaner.clean(doc).removed.shouldBeEmpty()
    }

    "romanos en el preliminar y arábigos después: se van todos" {
        val doc = numbered(0 to "i", 1 to "ii", 2 to "III", 3 to "— iv —", 4 to "1", 5 to "2", 6 to "3", 7 to "4")

        val result = cleaner.clean(doc)

        result.removed.map { it.text } shouldContainExactly listOf("i", "ii", "III", "— iv —", "1", "2", "3", "4")
    }

    "con un rango de páginas la secuencia se mide con el número del original" {
        val doc = numbered(12 to "13", 13 to "14", 14 to "15", 25 to "26")
        cleaner.clean(doc).removed.map { it.pageIndex } shouldContainExactly listOf(12, 13, 14, 25)
        val wrong = numbered(12 to "13", 13 to "14", 14 to "15", 25 to "16")
        cleaner.clean(wrong).removed.map { it.pageIndex } shouldContainExactly listOf(12, 13, 14)
    }

    "una página cuyas vecinas no llevan número se confirma con la siguiente" {
        val doc = numbered(0 to "1", 1 to null, 2 to "3", 3 to null, 4 to "5")
        cleaner.clean(doc).removed.size shouldBe 3
        PageNumberCleaner(PageNumberConfig(neighborPages = 1)).clean(doc).removed.shouldBeEmpty()
    }

    "un documento de dos páginas pierde sus números; uno de una sola, no" {
        cleaner.clean(numbered(0 to "1", 1 to "2")).removed.map { it.text } shouldContainExactly listOf("1", "2")
        val single = numbered(0 to "1")
        cleaner.clean(single).doc shouldBe single
    }

    "sin geometría devuelve el documento tal cual" {
        val doc = Docs.plain("1" to LineBreak.PARAGRAPH, "2" to LineBreak.PARAGRAPH, "3" to LineBreak.PARAGRAPH)
        val result = cleaner.clean(doc)
        result.doc shouldBeSameInstanceAs doc
        result.affected shouldBe 0
    }

    "la configuración rechaza valores sin sentido" {
        shouldThrow<IllegalArgumentException> { PageNumberConfig(bandRatio = 0f) }
        shouldThrow<IllegalArgumentException> { PageNumberConfig(bandRatio = 0.6f) }
        shouldThrow<IllegalArgumentException> { PageNumberConfig(maxLength = 0) }
        shouldThrow<IllegalArgumentException> { PageNumberConfig(neighborPages = 0) }
    }

    "no toca ninguna línea de fuera de las bandas, ni sola ni tras los encabezados (propiedad)" {
        val headers = RepeatedHeaderFooterCleaner()
        checkAll(SpanishText.config, Book.bandDocs) { doc ->
            Book.checkOnlyBandsTouched(cleaner, doc).removed.forAll {
                PageNumberCleaner.pageNumberValue(it.text) shouldNotBe null
            }
            Book.checkOnlyBandsTouched(cleaner, headers.clean(doc).doc)
        }
    }

    /** Páginas [first] y siguientes con su número abajo, una de cada tres con rayas alrededor. */
    fun sequence(
        first: Int,
        count: Int,
        number: (Int) -> String,
    ) = DocumentModel(
        (first until first + count).map { i ->
            Book.page(i, footer = if (i % 3 == 0) "— ${number(i + 1)} —" else number(i + 1))
        },
    )

    "un libro con todos sus números en secuencia los pierde todos, y nada más (propiedad)" {
        checkAll(SpanishText.config, Arb.int(0..5_000), Arb.int(1..40)) { first, count ->
            val result = cleaner.clean(sequence(first, count) { "$it" })
            result.removed.size shouldBe if (count >= 2) count else 0
            if (count >= 2) result.doc.pages.forAll { Book.texts(it) shouldBe Book.body }
        }
    }

    // De i a xxviii: todos caben en 6 caracteres; el primero que no cabe es xxxviii (38).
    "también en romanos, en mayúsculas o minúsculas (propiedad)" {
        checkAll(SpanishText.config, Arb.int(0..20), Arb.int(1..8), Arb.boolean()) { first, count, upper ->
            val result = cleaner.clean(
                sequence(first, count) {
                    if (upper) Book.roman(it).uppercase() else Book.roman(it)
                },
            )
            result.removed.size shouldBe if (count >= 2) count else 0
        }
    }
})
