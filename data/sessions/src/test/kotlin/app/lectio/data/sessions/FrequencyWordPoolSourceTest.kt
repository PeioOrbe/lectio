package app.lectio.data.sessions

import app.lectio.engine.tokenizer.SpanishFrequencyList
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe

/**
 * Las palabras de los ejercicios sobre la lista de frecuencias (docs/04 §8.1): comunes, de 3 a
 * 8 letras, en minúsculas y del alfabeto español, en el orden de la lista y con su identificador.
 */
class FrequencyWordPoolSourceTest : StringSpec({
    "el filtro deja las formas de 3 a 8 letras del alfabeto español, en su orden y sin repetir" {
        FrequencyWordPoolSource.select(
            listOf(
                "de", "casa", "Casa", "árbol", "niño", "jack", "okay", "walter", "extraordinario", "a1b", "qué",
                "jessica", "anne", "robert", "sarah", "henry", "you", "tribu", "estoy", "reloj", "acción", "leer",
            ),
        ) shouldContainExactly listOf("casa", "árbol", "niño", "qué", "tribu", "estoy", "reloj", "acción", "leer")
    }

    "lo que tiene pinta de español: sin dobles ajenas y con una terminación española" {
        listOf("casa", "calle", "perro", "acción", "leer", "cooperar", "rey", "estoy", "muy", "tribu", "reloj", "luz")
            .forAll { FrequencyWordPoolSource.looksSpanish(it) shouldBe true }
        listOf("jessica", "anne", "tommy", "scott", "pizza", "robert", "sarah", "henry", "tony", "you", "club", "")
            .forAll { FrequencyWordPoolSource.looksSpanish(it) shouldBe false }
    }

    "el conjunto es la lista de P7 filtrada, con un identificador que nombra la lista y el filtro" {
        val pool = FrequencyWordPoolSource().wordPool()
        pool.id shouldBe "FREQUENCYWORDS_ES_2018@5000:3-8:v2"
        pool.words.size shouldBeGreaterThan 3_000
        pool.words.forAll { word ->
            word.length shouldBe word.length.coerceIn(3, 8)
            word shouldBe word.lowercase()
        }
        pool.words shouldContain "casa"
        pool.words shouldNotContain "de"
        // las raras, fuera de las 5.000 primeras, no entran
        pool.words shouldNotContain "comprensión"
        // ni los nombres y las palabras de otra lengua que sus letras delatan
        pool.words shouldNotContain "jessica"
        pool.words shouldNotContain "tommy"
        pool.words shouldNotContain "henry"
        pool.words shouldContain "muy"
        pool.words.take(3) shouldBe SpanishFrequencyList.forms().let { FrequencyWordPoolSource.select(it) }.take(3)
    }

    "el conjunto se lee una sola vez por fuente" {
        var reads = 0
        val source = FrequencyWordPoolSource {
            reads++
            listOf("casa", "mesa")
        }
        source.wordPool().words shouldBe listOf("casa", "mesa")
        source.wordPool()
        reads shouldBe 1
    }
})
