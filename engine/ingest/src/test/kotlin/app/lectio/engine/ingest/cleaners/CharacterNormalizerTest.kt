package app.lectio.engine.ingest.cleaners

import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.char
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import java.text.Normalizer
import kotlin.random.Random

/** docs/05 §3.1: una fila por caso, y las tres propiedades de la normalización. */
class CharacterNormalizerTest : StringSpec({
    fun nfc(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC)

    fun nfd(s: String) = Normalizer.normalize(s, Normalizer.Form.NFD)

    fun normalize(s: String) = CharacterNormalizer.normalize(s)

    val lineBreaks = "\n\r\u000B\u000C\u0085\u2028\u2029"

    /**
     * Lo que se encuentra en un PDF o en un TXT mal guardado: espacios de todo tipo, controles,
     * invisibles, guiones blandos, ligaduras, guiones y comillas raros, tildes combinantes y
     * también los que ya son buenos (el espacio fino, la raya, las comillas latinas).
     */
    val exotic = "\u00A0\u2007\u2003\u3000\u2009\u202F\t\n\r\u0085\u2028\u0007\u007F\u0093" +
        "\u200B\u200D\uFEFF\u200E\u00AD\u00AD\uFB01\uFB03\uFB05\u2010\u2011\u2012\u2212" +
        "\u2015\u2E3A\u201A\u201E\uFF02\u0301\u0303\u0308«»—–“”"

    /** Un texto de [SpanishText] con entre 1 y 30 caracteres de [exotic] metidos en cualquier sitio. */
    val messy: Arb<String> = Arb.bind(SpanishText.text(minWords = 5, maxWords = 60), Arb.long()) { text, seed ->
        val random = Random(seed)
        val sb = StringBuilder(text)
        repeat(random.nextInt(1, 31)) {
            sb.insert(random.nextInt(sb.length + 1), exotic[random.nextInt(exotic.length)])
        }
        sb.toString()
    }

    /** Cualquier cosa del plano básico, sustitutos sueltos incluidos. */
    val anyBmp: Arb<String> = Arb.list(Arb.char('\u0000'..'\uFFFF'), 0..200).map { it.joinToString("") }

    /**
     * Lo que un PDF hace con un texto sin cambiarlo: espacios sin ruptura, anchos o tabuladores
     * donde había espacios, ligaduras, invisibles y guiones blandos dentro de las palabras, y las
     * tildes descompuestas. La normalización tiene que devolver el texto de partida.
     */
    fun soil(
        line: String,
        random: Random,
    ): String {
        val spaces = "\u00A0\u2003\t\u2007"
        val invisibles = "\u200B\uFEFF\u200D\u00AD\u0007"
        val ligatures = mapOf(
            "fi" to '\uFB01',
            "fl" to '\uFB02',
        )
        val text = nfd(line)
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val ligature = ligatures[text.substring(i, minOf(i + 2, text.length))]
            val beforeLetter = c.isLetter() && text.getOrNull(i + 1)?.isLetter() == true
            when {
                c == ' ' && random.nextInt(3) == 0 -> sb.append(spaces.random(random))
                ligature != null && random.nextBoolean() -> sb.append(ligature).also { i++ }
                beforeLetter && random.nextInt(8) == 0 -> sb.append(c).append(invisibles.random(random))
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    "ligaduras de un solo carácter a sus letras, sin NFKC, que rompería 3.º" {
        listOf(
            "o\uFB00side" to "offside",
            "\uFB01esta" to "fiesta",
            "\uFB02or" to "flor",
            "\uFB03" to "ffi",
            "\uFB04" to "ffl",
            "\uFB05" to "st",
            "\uFB06" to "st",
            "el 3.º y la 2.ª" to "el 3.º y la 2.ª",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "espacios sin ruptura, anchos, tabuladores y saltos a espacio normal; el fino y el estrecho se quedan" {
        listOf(
            "de\u00A0la" to "de la",
            "diez\u2007mil" to "diez mil",
            "a\u2003b\u3000c\u205Fd\u200Ae\u1680f" to "a b c d e f",
            "a\tb" to "a b",
            "a\nb\rc\u0085d\u2028e\u2029f\u000Bg\u000Ch" to "a b c d e f g h",
            "EE.\u2009UU." to "EE.\u2009UU.",
            "10\u202F000" to "10\u202F000",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "controles e invisibles fuera" {
        listOf(
            "a\u0007b\u007Fc\u0093d" to "abcd",
            "pa\u200Blabra" to "palabra",
            "\uFEFFHola" to "Hola",
            "a\u200C\u200D\u2060b" to "ab",
            "\u200Eárabe\u200F" to "árabe",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "guiones al guion ASCII y la barra horizontal a la raya de diálogo" {
        listOf(
            "teórico\u2010práctico" to "teórico-práctico",
            "no\u2011ruptura" to "no-ruptura",
            "555\u20121234" to "555-1234",
            "\u22125 grados" to "-5 grados",
            "\u2015Hola \u2015dijo él\u2015." to "—Hola —dijo él—.",
            "Así\u2E3A y así\u2E3B" to "Así— y así—",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "comillas que el tokenizador no conoce, a las que sí conoce" {
        listOf(
            "\u201EHola\u201D" to "“Hola”",
            "\u201FHola\u201D" to "“Hola”",
            "\u201AHola\u2019" to "‘Hola’",
            "\u201BHola\u2019" to "‘Hola’",
            "\uFF02Hola\uFF02 y \uFF07ya\uFF07" to "\"Hola\" y 'ya'",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "las comillas y las rayas que el tokenizador ya conoce no se tocan" {
        val known = "«Sí» “no” ‘quizá’ \"ya\" 'bien' —dijo— de 1990–2000 y teórico-práctico"
        normalize(known) shouldBe known
    }

    "el guion blando se queda al final de la línea, y en cualquier otro sitio se quita" {
        listOf(
            "concen\u00AD" to "concen\u00AD",
            "concen\u00AD  " to "concen\u00AD  ",
            "concen\u00AD\u200B" to "concen\u00AD",
            "con\u00ADcen\u00AD" to "concen\u00AD",
            "concen\u00AD\u00AD" to "concen\u00AD",
            "con\u00ADcentración" to "concentración",
            "concen\u00AD tración" to "concen tración",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
        CharacterNormalizer.normalize("concen\u00AD", endsLine = false) shouldBe "concen"
    }

    "NFC: la ñ es un carácter, también si un invisible separaba la letra de su tilde" {
        listOf(
            "n\u0303" to "ñ",
            "Fi\u0301n" to "Fín",
            "pingu\u0308ino" to "pingüino",
            "n\u200B\u0303" to "ñ",
        ).forAll { (raw, expected) -> normalize(raw) shouldBe expected }
    }

    "línea a línea, lo mismo que PastedTextNormalizer en su caso de prueba (:domain)" {
        normalize("Fi\u0301n  de\u00A0la\u00A0\uFB01esta.") shouldBe "Fín  de la fiesta."
        normalize("—¿Vienes? «Sí».\u0007") shouldBe "—¿Vienes? «Sí»."
    }

    "sin caracteres raros solo hace NFC (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 10, maxWords = 150)) { text ->
            text.lines().forAll { line ->
                normalize(line) shouldBe nfc(line)
                normalize(nfd(line)) shouldBe nfc(line)
            }
        }
    }

    "deshace lo que un PDF ensucia sin cambiar el texto (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(minWords = 10, maxWords = 150), Arb.long()) { text, seed ->
            val random = Random(seed)
            text.lines().forAll { line -> normalize(soil(line, random)) shouldBe nfc(line) }
        }
    }

    "es idempotente (propiedad)" {
        checkAll(SpanishText.config, messy, Arb.boolean()) { text, endsLine ->
            val once = CharacterNormalizer.normalize(text, endsLine)
            CharacterNormalizer.normalize(once, endsLine) shouldBe once
        }
        checkAll(SpanishText.config, anyBmp, Arb.boolean()) { text, endsLine ->
            val once = CharacterNormalizer.normalize(text, endsLine)
            CharacterNormalizer.normalize(once, endsLine) shouldBe once
        }
    }

    "nunca deja un salto de línea, aunque le llegue alguno (propiedad)" {
        checkAll(SpanishText.config, messy) { text ->
            normalize(text).none { it in lineBreaks } shouldBe true
        }
        checkAll(SpanishText.config, anyBmp) { text ->
            normalize(text).none { it in lineBreaks } shouldBe true
        }
    }

    "solo queda un guion blando, y solo al final de la línea (propiedad)" {
        checkAll(SpanishText.config, messy, Arb.boolean()) { text, endsLine ->
            val out = CharacterNormalizer.normalize(text, endsLine)
            val soft = out.indexOf(CharacterNormalizer.SOFT_HYPHEN)
            if (soft >= 0) {
                endsLine shouldBe true
                out.substring(soft + 1).all { it.isWhitespace() } shouldBe true
            }
        }
    }
})
