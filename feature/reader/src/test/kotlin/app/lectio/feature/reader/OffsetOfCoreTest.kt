package app.lectio.feature.reader

import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.paged.offsetOfCore
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * Dónde cae el punto de fijación de una zona del modo 5 cuando la estrategia de ORP señala algo que
 * no es una letra. Las estrategias cuentan sobre el texto de la zona tal cual, con sus comas y sus
 * espacios, y lo encontró la revisión de la fase 4: el punto se iba a la palabra siguiente.
 */
class OffsetOfCoreTest : StringSpec({
    val tokenizer = Tokenizer()

    // «sí, dijo»: s0 í1 ,2 ␠3 d4 i5 j6 o7
    val text = "sí, dijo"
    val tokens = tokenizer.tokenize(text)
    val zone = tokens.indices

    "una letra de la zona es esa letra" {
        offsetOfCore(tokens, zone, core = 1) shouldBe text.indexOf('í')
        offsetOfCore(tokens, zone, core = 4) shouldBe text.indexOf('d')
    }

    "un ancla en la coma se queda en la última letra de su palabra, no en la siguiente" {
        offsetOfCore(tokens, zone, core = 2) shouldBe text.indexOf('í')
    }

    "un ancla en el espacio entre dos palabras se queda en la anterior" {
        offsetOfCore(tokens, zone, core = 3) shouldBe text.indexOf('í')
    }

    "más allá del final, la última letra de la zona" {
        offsetOfCore(tokens, zone, core = 40) shouldBe text.lastIndex
    }
})
