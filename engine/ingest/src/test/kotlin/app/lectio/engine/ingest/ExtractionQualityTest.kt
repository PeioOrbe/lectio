package app.lectio.engine.ingest

import app.lectio.engine.ingest.testing.Docs
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.engine.tokenizer.testing.SpanishText
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeGreaterThanOrEqual
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll
import java.nio.charset.Charset
import kotlin.random.Random

private val tokenizer = Tokenizer()

/** Las palabras más frecuentes del español que SpanishText usa además de su vocabulario, y sus verbos de diálogo. */
private val frequent = listOf(
    "de", "la", "que", "el", "en", "y", "a", "los", "se", "del", "las", "un", "por", "con", "no", "una", "su",
    "para", "es", "al", "lo", "como", "más", "o", "pero", "sus", "le", "ha", "me", "si", "sin", "sobre", "este",
    "ya", "entre", "cuando", "todo", "esta", "ser", "son", "dos", "también", "fue", "había", "era", "muy", "hasta",
    "desde", "está", "mi", "porque", "qué", "yo", "hay", "vez", "puede", "todos", "así", "nos", "ni", "tiene", "él",
    "donde", "bien", "dijo", "preguntó",
)

/**
 * El léxico de prueba, en lugar de las 50.000 formas: el vocabulario de SpanishText sin sus diez
 * palabras más largas, que hacen de las formas que la lista no recoge. Deja fuera unas pocas palabras
 * de cada cien, como le pasa a la lista con prosa real.
 */
private val lexicon: Set<String> = frequent.toSet() + SpanishText.words.sortedByDescending { it.length }.drop(10)

/**
 * [text] como lo deja un extractor: líneas de 6 a 12 palabras. [paragraphs] decide si se reconstruyeron
 * los párrafos (espacio dentro, fin de párrafo al final) o si cada línea quedó como párrafo.
 */
private fun lines(
    text: String,
    random: Random,
    paragraphs: Boolean = true,
): DocumentModel {
    val lines = ArrayList<Pair<String, LineBreak>>()
    for (paragraph in text.split('\n').filter { it.isNotBlank() }) {
        val words = paragraph.split(' ')
        var i = 0
        while (i < words.size) {
            val end = minOf(words.size, i + random.nextInt(6, 13))
            val last = end == words.size
            lines += words.subList(i, end).joinToString(" ") to
                if (last || !paragraphs) LineBreak.PARAGRAPH else LineBreak.SPACE
            i = end
        }
    }
    return Docs.plain(*lines.toTypedArray())
}

private fun measure(
    doc: DocumentModel,
    known: Set<String> = lexicon,
    config: QualityConfig = QualityConfig(),
): ExtractionQualityReport = measure(DocumentComposer.compose(doc), known, config)

private fun measure(
    composed: ComposedText,
    known: Set<String> = lexicon,
    config: QualityConfig = QualityConfig(),
): ExtractionQualityReport =
    ExtractionQuality.measure(composed, tokenizer.tokenize(composed.body), { it in known }, config)

private val fourLetters = Regex("\\p{L}{4,}")

/** Parte al azar una de cada tantas palabras de cuatro letras o más, como un texto mal extraído. */
private fun splitWords(
    text: String,
    random: Random,
    rate: Double,
): String = fourLetters.replace(text) { m ->
    val w = m.value
    if (random.nextDouble() < rate) {
        val at = random.nextInt(1, w.length)
        w.substring(0, at) + " " + w.substring(at)
    } else {
        w
    }
}

/** Mete consonantes sueltas entre las palabras, como el ruido de un OCR. */
private fun strayLetters(
    text: String,
    random: Random,
    rate: Double,
): String = text.split(' ').joinToString(" ") { w ->
    if (random.nextDouble() < rate) "$w ${"bcdfghjlmnprstvz".random(random)}" else w
}

private val windows1252: Charset = Charset.forName("windows-1252")

/** Un TXT en Windows-1252 (o latin-1) leído como UTF-8: cada tilde, eñe, `¿`, `«` o raya da `�`. */
private fun latin1ReadAsUtf8(text: String): String = String(text.toByteArray(windows1252), Charsets.UTF_8)

/** Un TXT en UTF-8 leído como Windows-1252: `año` da `aÃ±o`; `canción`, `canciÃ³n` (docs/05 §2.3). */
private fun utf8ReadAsWindows1252(text: String): String = String(text.toByteArray(Charsets.UTF_8), windows1252)

private val acuteVowels = mapOf(
    'á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u',
    'Á' to 'A', 'É' to 'E', 'Í' to 'I', 'Ó' to 'O', 'Ú' to 'U',
)

/** Un PDF de LaTeX con el acento como glifo aparte: `información` da `informaci´on`. */
private fun looseAccents(text: String): String = buildString {
    for (c in text) {
        val vowel = acuteVowels[c]
        if (vowel == null) append(c) else append('´').append(vowel)
    }
}

private val threeLetters = Regex("\\p{L}{3,}")

/** Pone un acento suelto de LaTeX delante de la última letra de una de cada tantas palabras de tres letras o más. */
private fun damageSome(
    text: String,
    random: Random,
    rate: Double,
): String = threeLetters.replace(text) { m ->
    val w = m.value
    if (random.nextDouble() < rate) w.dropLast(1) + "´" + w.last() else w
}

/** [n] palabras frecuentes, todas del léxico, desde la [from]-ésima; mayúscula inicial y sin punto. */
private fun frequentWords(
    n: Int,
    from: Int = 0,
): String = List(n) { frequent[(from + it) % frequent.size] }.joinToString(" ").replaceFirstChar { it.uppercase() }

/** Un diálogo de párrafos de una o dos palabras, todos cerrados. */
private val dialogue = listOf("—Sí.", "—No.", "—Ya.", "—Bien, bien.")

class ExtractionQualityTest : StringSpec({
    "un síntoma resta en línea recta entre la tolerancia y la saturación, también hacia abajo" {
        val rising = Penalty(tolerance = 0.1, saturation = 0.3, weight = 0.5)
        val falling = Penalty(tolerance = 8.0, saturation = 3.0, weight = 0.15)
        listOf(
            rising.of(0.05) to 0.0,
            rising.of(0.2) to 0.25,
            rising.of(0.3) to 0.5,
            rising.of(0.9) to 0.5,
            falling.of(10.0) to 0.0,
            falling.of(5.5) to 0.075,
            falling.of(1.0) to 0.15,
        ).forAll { (actual, expected) -> actual shouldBe (expected plusOrMinus 1e-12) }
        shouldThrow<IllegalArgumentException> { Penalty(1.0, 1.0, 0.1) }
        shouldThrow<IllegalArgumentException> { Penalty(0.0, 1.0, -0.1) }
    }

    "cada indicador y la puntuación de un texto pequeño, término a término" {
        val doc = Docs.plain(
            "El gato come pescado en la casa." to LineBreak.PARAGRAPH,
            "Luego duerme en" to LineBreak.SPACE,
            "la casa x" to LineBreak.PARAGRAPH,
            "Ayer vio a Pedro y a Ana" to LineBreak.PARAGRAPH,
            // la ortografía de antes de 1952, la de los clásicos de dominio público
            "Fue á la casa ó al campo." to LineBreak.PARAGRAPH,
        )
        val known = setOf(
            "el", "gato", "come", "pescado", "en", "la", "casa", "luego", "duerme", "vio", "a", "y", "fue", "á", "ó",
            "al", "campo",
        )
        val report = measure(doc, known)
        // 25 palabras miradas (Pedro y Ana, nombres a mitad de frase, no); fuera: «ayer» y «x»
        report.nonLexiconRatio shouldBe (2.0 / 25 plusOrMinus 1e-12)
        report.damagedWordRatio shouldBe 0.0
        // de 27 palabras, las 6 de «Luego duerme en la casa x» y las 7 de «Ayer vio a Pedro y a Ana» no cierran
        report.unterminatedLineRatio shouldBe (13.0 / 27 plusOrMinus 1e-12)
        // de 27 tokens, la «x»: «a», «y», «á» y «ó» son palabras
        report.singleCharTokenRatio shouldBe (1.0 / 27 plusOrMinus 1e-12)
        report.meanParagraphWords shouldBe (27.0 / 4 plusOrMinus 1e-12)
        val penalties = 0.4 * (2.0 / 25 - 0.06) / 0.24 + 0.4 * (13.0 / 27 - 0.2) / 0.5 +
            0.4 * (1.0 / 27 - 0.02) / 0.08 + 0.15 * (8 - 27.0 / 4) / 5
        report.score shouldBe (1 - penalties plusOrMinus 1e-12)
        report.isLow shouldBe true
    }

    "una palabra con guion está en el léxico si lo están sus partes" {
        val doc = Docs.plain("Un curso teórico-práctico y un concen-tración." to LineBreak.PARAGRAPH)
        val known = setOf("un", "curso", "teórico", "práctico", "y")
        measure(doc, known).nonLexiconRatio shouldBe (1.0 / 6 plusOrMinus 1e-12)
    }

    "qué es una palabra estropeada y qué no" {
        val replacement = Char(0xFFFD)
        listOf(
            // latin-1 leído como UTF-8, también con la tilde al final o al principio
            "informaci${replacement}n" to true,
            "est$replacement" to true,
            "${replacement}l" to true,
            // UTF-8 leído como Windows-1252, también cuando lo que sigue a «Ã» es una letra o un signo pegado
            "canciÃ³n" to true,
            "aÃ±o" to true,
            "mÃºsica" to true,
            "estÃ¡" to true,
            "Â¿QuÃ©" to true,
            "â€”dijo" to true,
            // el acento suelto de LaTeX
            "informaci´on" to true,
            "a˜no" to true,
            "a~no" to true,
            "ping¨uino" to true,
            // un glifo sin mapear, un guion blando que parte la palabra, un carácter de uso privado
            "informaci?n" to true,
            "pala${Char(0xAD)}bra" to true,
            "pala${Char(0xE000)}bra" to true,
            "de${Char(0xE000)}" to true,
            // lo legítimo
            "información" to false,
            "año" to false,
            "pingüino" to false,
            "teórico-práctico" to false,
            "O'Donnell" to false,
            "d’Artagnan" to false,
            "y/o" to false,
            "S.A." to false,
            "EE.${Char(0x2009)}UU." to false,
            "I+D" to false,
            "25°C" to false,
            "H₂O" to false,
            "col·lecció" to false,
            "SÃO" to false,
            "¿Qué?" to false,
            "«Así»," to false,
            "Marca®" to false,
            // un guion blando al final es una palabra cortada sin unir: la mide el léxico, no esto
            "concen${Char(0xAD)}" to false,
        ).forAll { (word, damaged) ->
            ExtractionQuality.isDamaged(word, tokenizer.tokenize(word).single()) shouldBe damaged
        }
    }

    "una palabra estropeada cuenta fuera del léxico, también si parece un nombre propio" {
        val doc = Docs.plain("La informaci?n de Mart?nez llegó." to LineBreak.PARAGRAPH)
        val known = setOf("la", "información", "de", "martínez", "llegó")
        val report = measure(doc, known)
        // «Mart?nez» ya no se salta por la mayúscula: 5 miradas, 2 fuera
        report.nonLexiconRatio shouldBe (2.0 / 5 plusOrMinus 1e-12)
        report.damagedWordRatio shouldBe (2.0 / 5 plusOrMinus 1e-12)
    }

    "el diálogo hace párrafos cortos, pero eso solo no marca el texto" {
        val random = Random(3)
        val doc = Docs.plain(*Array(20) { dialogue.random(random) to LineBreak.PARAGRAPH })
        val known = setOf("sí", "no", "ya", "bien")
        val report = measure(doc, known)
        report.score shouldBe (1 - 0.15 plusOrMinus 1e-12)
        report.isLow shouldBe false
        measure(doc, known, QualityConfig(lowThreshold = 0.9)).isLow shouldBe true
    }

    "sin palabras la puntuación es 0: un escaneado que se colara saldría aquí" {
        measure(DocumentModel(emptyList())) shouldBe
            ExtractionQualityReport(0.0, 0.0, 0.0, 0.0, 0.0, score = 0.0, isLow = true)
        measure(Docs.plain("* * *" to LineBreak.PARAGRAPH)).score shouldBe 0.0
    }

    "qué cuenta como puntuación de cierre al final de un párrafo" {
        listOf(
            "Fin." to true,
            "¿Qué?" to true,
            "¡Ya!" to true,
            "Y entonces…" to true,
            "«Así.»" to true,
            "(ver la nota.)" to true,
            "Dijo:" to true,
            "uno; dos;" to true,
            "sin punto" to false,
            "Madrid, 1998" to false,
            "Pero yo—" to false,
            "»" to false,
            "" to false,
        ).forAll { (paragraph, terminated) -> ExtractionQuality.isTerminated(paragraph) shouldBe terminated }
    }

    "los párrafos sin cerrar pesan sus palabras: diez puntos de lista entre diez párrafos de prosa no restan" {
        val items = (0 until 10).flatMap { i ->
            listOf(
                frequentWords(80, from = i) + "." to LineBreak.PARAGRAPH,
                frequentWords(6, from = i) to LineBreak.PARAGRAPH,
            )
        }
        val report = measure(Docs.plain(*items.toTypedArray()))
        // contados por párrafos serían la mitad, y el texto saldría bajo
        report.unterminatedLineRatio shouldBe (60.0 / 860 plusOrMinus 1e-12)
        report.score shouldBe (1.0 plusOrMinus 1e-12)
    }

    "un título, un autor y una fecha sin punto delante de la prosa no restan" {
        val lines = listOf(
            "El arte de leer deprisa" to LineBreak.PARAGRAPH,
            "Ana Pérez" to LineBreak.PARAGRAPH,
            "Madrid, 1998" to LineBreak.PARAGRAPH,
        ) + (0 until 3).map { frequentWords(100, from = 7 * it) + "." to LineBreak.PARAGRAPH }
        val report = measure(Docs.plain(*lines.toTypedArray()))
        report.unterminatedLineRatio shouldBe (9.0 / 309 plusOrMinus 1e-12)
        report.score shouldBe (1.0 plusOrMinus 1e-12)
    }

    "tras el editor de la revisión se mide el texto editado, sin documento" {
        // la reconstrucción de párrafos falló: cada renglón quedó como párrafo
        val doc = Docs.plain(
            "El cerebro humano puede procesar" to LineBreak.PARAGRAPH,
            "información visual con enorme" to LineBreak.PARAGRAPH,
            "rapidez cuando la atención está" to LineBreak.PARAGRAPH,
            "dirigida y la lectura sigue" to LineBreak.PARAGRAPH,
            "su curso sin obstáculo." to LineBreak.PARAGRAPH,
        )
        val known = setOf(
            "el", "cerebro", "humano", "puede", "procesar", "información", "visual", "con", "enorme", "rapidez",
            "cuando", "la", "atención", "está", "dirigida", "y", "lectura", "sigue", "su", "curso", "sin", "obstáculo",
        )
        measure(doc, known).isLow shouldBe true
        // el usuario une los renglones en el editor de texto plano (docs/05 §4)
        val edited = EditableText.parse(EditableText.from(DocumentComposer.compose(doc)).replace('\n', ' '))
        val report = measure(edited, known)
        report.unterminatedLineRatio shouldBe 0.0
        report.score shouldBe (1.0 plusOrMinus 1e-12)
    }

    "prosa limpia, con unas pocas palabras de cada cien fuera del léxico: 0,9 o más y nada estropeado (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val report = measure(lines(text, Random(seed)))
            report.damagedWordRatio shouldBe 0.0
            report.score shouldBeGreaterThanOrEqual 0.9
            report.isLow shouldBe false
        }
    }

    "unas pocas palabras partidas, dos de cada cien, no bastan para marcar el texto (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(splitWords(text, random, rate = 0.02), random)).isLow shouldBe false
        }
    }

    "palabras partidas al azar, dos de cada cinco: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(splitWords(text, random, rate = 0.4), random)).score shouldBeLessThan 0.8
        }
    }

    "letras sueltas tras una de cada ocho palabras: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(strayLetters(text, random, rate = 0.125), random)).score shouldBeLessThan 0.8
        }
    }

    "cada línea como párrafo, casi siempre sin punto: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            measure(lines(text, Random(seed), paragraphs = false)).score shouldBeLessThan 0.8
        }
    }

    "Windows-1252 leído como UTF-8, con «�» en cada tilde: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            measure(lines(latin1ReadAsUtf8(text), Random(seed))).isLow shouldBe true
        }
    }

    "UTF-8 leído como Windows-1252, con «Ã±» y «Ã³»: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            measure(lines(utf8ReadAsWindows1252(text), Random(seed))).isLow shouldBe true
        }
    }

    "los acentos sueltos de un PDF de LaTeX, «informaci´on»: por debajo de 0,8 (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            measure(lines(looseAccents(text), Random(seed))).isLow shouldBe true
        }
    }

    "una palabra estropeada de cada doscientas no marca el texto (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(damageSome(text, random, rate = 0.005), random)).isLow shouldBe false
        }
    }

    "una de cada diez estropeada, como las tildes de la prosa real, ya marca el texto (propiedad)" {
        checkAll(SpanishText.config, SpanishText.text(), Arb.long()) { text, seed ->
            val random = Random(seed)
            measure(lines(damageSome(text, random, rate = 0.15), random)).isLow shouldBe true
        }
    }
})
