package app.lectio.engine.ingest

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlin.random.Random

class PageMapTest : StringSpec({
    val config = PropTestConfig(iterations = 200)

    "encode escribe pm1: y las entradas p,w separadas por punto y coma" {
        PageMap(intArrayOf(0, 2, 3), intArrayOf(0, 148, 395)).encode() shouldBe "pm1:0,0;2,148;3,395"
        PageMap(intArrayOf(12), intArrayOf(0)).encode() shouldBe "pm1:12,0"
        PageMap.EMPTY.encode() shouldBe "pm1:"
        PageMap.FORMAT shouldBe "pm1"
    }

    "ida y vuelta: decode(encode(m)) es m (propiedad)" {
        checkAll(config, pageMaps()) { m ->
            val back = PageMap.decode(m.encode())
            back shouldBe m
            back.hashCode() shouldBe m.hashCode()
        }
    }

    "decode da null con null, UNKNOWN, otro formato o cualquier cosa mal formada" {
        listOf(
            null,
            "UNKNOWN",
            "",
            "pm1",
            "pmX:1,2",
            "pm2:1,2",
            "PM1:1,2",
            " pm1:1,2",
            "pm1:a,b",
            "pm1:1",
            "pm1:1,",
            "pm1:,1",
            "pm1:1,2;",
            "pm1:;",
            "pm1:1,2,3",
            "pm1: 1,2",
            "pm1:1,2 ",
            "pm1:-1,2",
            "pm1:1,-2",
            "pm1:+1,2",
            "pm1:1.5,2",
            // páginas que no crecen y palabras que no crecen
            "pm1:3,5;2,9",
            "pm1:1,5;1,9",
            "pm1:1,5;2,5",
            "pm1:1,9;2,5",
            // no caben en un Int
            "pm1:2147483648,1",
            "pm1:1,99999999999",
        ).forAll { PageMap.decode(it).shouldBeNull() }
    }

    "decode de pm1: vacío es un mapa vacío con pageAt siempre null" {
        val empty = PageMap.decode("pm1:").shouldNotBeNull()
        empty.size shouldBe 0
        empty shouldBe PageMap.EMPTY
        checkAll(config, Arb.int(-1_000..1_000_000)) { w -> empty.pageAt(w).shouldBeNull() }
    }

    "decode nunca lanza, y lo que acepta vuelve igual por encode (propiedad)" {
        checkAll(config, Arb.string(0..40)) { s ->
            PageMap.decode(s)?.let { PageMap.decode(it.encode()) shouldBe it }
            PageMap.decode("pm1:$s")?.let { PageMap.decode(it.encode()) shouldBe it }
        }
        var accepted = 0
        checkAll(config, mapLikeStrings()) { s ->
            PageMap.decode(s)?.let {
                PageMap.decode(it.encode()) shouldBe it
                accepted++
            }
        }
        // el generador tiene que dar también cadenas válidas, o la segunda mitad no prueba nada
        accepted shouldBeGreaterThan 0
    }

    "pageAt: no decrece con la palabra, da pages[i] desde firstWords[i] y null antes de la primera (propiedad)" {
        checkAll(config, pageMaps()) { m ->
            if (m.size == 0) {
                m.pageAt(0).shouldBeNull()
            } else {
                for (i in 0 until m.size) {
                    m.pageAt(m.firstWords[i]) shouldBe m.pages[i]
                    val end = if (i + 1 < m.size) m.firstWords[i + 1] else m.firstWords[i] + 50
                    m.pageAt(end - 1) shouldBe m.pages[i]
                }
                (m.firstWords[0] - 30 until m.firstWords[0]).toList().forAll { m.pageAt(it).shouldBeNull() }
                var previous = -1
                for (w in 0..m.firstWords.last() + 5) {
                    val page = m.pageAt(w) ?: -1
                    page shouldBeGreaterThanOrEqual previous
                    previous = page
                }
            }
        }
    }

    "el constructor exige listas del mismo tamaño, estrictamente crecientes y sin negativos" {
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(1), IntArray(0)) }
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(2, 1), intArrayOf(0, 5)) }
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(1, 1), intArrayOf(0, 5)) }
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(1, 2), intArrayOf(5, 5)) }
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(-1), intArrayOf(0)) }
        shouldThrow<IllegalArgumentException> { PageMap(intArrayOf(0), intArrayOf(-3)) }
    }

    "la igualdad es por contenido" {
        val m = PageMap(intArrayOf(1, 4), intArrayOf(0, 230))
        m shouldBe PageMap(intArrayOf(1, 4), intArrayOf(0, 230))
        m.hashCode() shouldBe PageMap(intArrayOf(1, 4), intArrayOf(0, 230)).hashCode()
        m shouldNotBe PageMap(intArrayOf(1, 4), intArrayOf(0, 231))
        m shouldNotBe PageMap(intArrayOf(1, 5), intArrayOf(0, 230))
        m.equals("pm1:1,0;4,230") shouldBe false
        m.toString() shouldBe "PageMap(pm1:1,0;4,230)"
    }

    "of: cada offset va a la primera palabra que empieza en él o después" {
        // «¿Qué hora es? —preguntó García.»: los tokens empiezan en 0, 5, 10, 14 y 24 y sus palabras,
        // sin los signos de apertura, en 1, 5, 10, 15 y 24. Una página que empieza en «¿Qué» o en
        // «—preguntó» empieza en su palabra.
        val words = intArrayOf(1, 5, 10, 15, 24)
        val starts = PageStarts(intArrayOf(0, 1, 2), intArrayOf(0, 14, 24))
        PageMap.of(starts, words) shouldBe PageMap(intArrayOf(0, 1, 2), intArrayOf(0, 3, 4))
    }

    "of: dos páginas en la misma palabra se quedan con la posterior" {
        val words = intArrayOf(0, 4, 10, 17)
        val starts = PageStarts(intArrayOf(3, 4, 5), intArrayOf(0, 11, 12))
        PageMap.of(starts, words) shouldBe PageMap(intArrayOf(3, 5), intArrayOf(0, 3))
    }

    "of: un offset más allá de la última palabra no entra" {
        val words = intArrayOf(0, 4, 10, 17, 25)
        PageMap.of(PageStarts(intArrayOf(0, 1), intArrayOf(0, 30)), words) shouldBe
            PageMap(intArrayOf(0), intArrayOf(0))
        PageMap.of(PageStarts(intArrayOf(0), intArrayOf(0)), IntArray(0)) shouldBe PageMap.EMPTY
        PageMap.of(PageStarts(IntArray(0), IntArray(0)), words) shouldBe PageMap.EMPTY
    }

    "of exige los inicios de palabra en orden" {
        shouldThrow<IllegalArgumentException> {
            PageMap.of(PageStarts(intArrayOf(0), intArrayOf(0)), intArrayOf(5, 3))
        }
    }

    "of coincide con la búsqueda a mano sobre inicios y offsets cualesquiera (propiedad)" {
        checkAll(config, startsAndWords()) { (starts, words) ->
            val expectedPages = ArrayList<Int>()
            val expectedWords = ArrayList<Int>()
            for (i in 0 until starts.size) {
                val w = words.indexOfFirst { it >= starts.offsets[i] }
                if (w < 0) continue
                if (expectedWords.lastOrNull() == w) {
                    expectedPages.removeAt(expectedPages.lastIndex)
                    expectedWords.removeAt(expectedWords.lastIndex)
                }
                expectedPages += starts.pages[i]
                expectedWords += w
            }
            val map = PageMap.of(starts, words)
            map.pages.toList() shouldContainExactly expectedPages
            map.firstWords.toList() shouldContainExactly expectedWords
        }
    }
})

/** Una lista estrictamente creciente de [size] enteros desde [from], con saltos de 1 a [maxStep]. */
private fun Random.ascending(
    size: Int,
    from: Int,
    maxStep: Int,
): IntArray {
    var value = from - 1
    return IntArray(size) {
        value += nextInt(1, maxStep + 1)
        value
    }
}

/** Mapas como los de un libro: hasta 60 páginas, con huecos, de unas cientos de palabras cada una. */
private fun pageMaps(): Arb<PageMap> = arbitrary { rs ->
    val random = rs.random
    val size = random.nextInt(0, 61)
    PageMap(
        pages = random.ascending(size, from = random.nextInt(0, 20), maxStep = 3),
        firstWords = random.ascending(size, from = 0, maxStep = 400),
    )
}

/** Cadenas con el prefijo y solo cifras, comas, puntos y comas y algún signo menos: casi mapas. */
private fun mapLikeStrings(): Arb<String> = arbitrary { rs ->
    val random = rs.random
    val alphabet = "0123456789012345678901234567890123456789,,,,;;;-"
    "pm1:" + String(CharArray(random.nextInt(0, 30)) { alphabet[random.nextInt(alphabet.length)] })
}

/**
 * Inicios de palabra crecientes y unos PageStarts cualesquiera sobre el mismo cuerpo, con offsets que
 * caen en cualquier sitio: entre palabras, en la misma o detrás de la última.
 */
private fun startsAndWords(): Arb<Pair<PageStarts, IntArray>> = arbitrary { rs ->
    val random = rs.random
    val words = random.ascending(random.nextInt(0, 200), from = 0, maxStep = 9)
    val span = (words.lastOrNull() ?: 0) + 20
    val count = random.nextInt(0, 30)
    val offsets = (0 until count).map { random.nextInt(0, span) }.distinct().sorted().toIntArray()
    val pages = random.ascending(offsets.size, from = random.nextInt(0, 5), maxStep = 2)
    PageStarts(pages, offsets) to words
}
