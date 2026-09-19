package app.lectio.engine.ingest

import app.lectio.engine.tokenizer.Token

/**
 * La calidad de una extracción (docs/05 §7), calculada sobre cualquier texto importado y enseñada en
 * la revisión. Por debajo de [QualityConfig.lowThreshold] la revisión avisa y la sesión se marca con
 * `extractionQualityLow` para poder excluirla de los análisis (docs/03 §2.3).
 */
data class ExtractionQualityReport(
    /**
     * Proporción de las palabras que no están en el léxico. No cuenta las que parecen nombres propios
     * (mayúscula inicial a mitad de frase): una lista de frecuencias no los recoge y no dicen nada de
     * la extracción. Una palabra con guion está si lo están todas sus partes. Una palabra estropeada
     * ([damagedWordRatio]) cuenta siempre, y siempre como fuera, aunque empiece por mayúscula: no está
     * en ningún léxico, y si se saltara, un texto con todas las tildes rotas saldría limpio.
     */
    val nonLexiconRatio: Double,
    /**
     * Proporción de las palabras con un carácter que ninguna palabra bien extraída lleva
     * ([ExtractionQuality.isDamaged]): `informaci�n`, `aÃ±o`, `informaci´on`, `informaci?n`. No está
     * entre las señales de docs/05 §7; es la de «alto = extracción mala» llevada a lo que no puede ser
     * una palabra rara, sino solo una codificación mal leída o un glifo sin traducir.
     */
    val damagedWordRatio: Double,
    /**
     * De las palabras del cuerpo, la proporción que está en párrafos que no terminan en puntuación de
     * cierre: líneas que ni cierran nada ni empalman con la siguiente (docs/05 §7). Se pondera por
     * palabras y no por párrafos: un título, un autor o un punto de lista sin punto pesan lo poco que
     * ocupan, mientras que cuando la reconstrucción de párrafos falla (§3.5) cada renglón es un
     * párrafo y casi todos quedan abiertos, así que la proporción sigue siendo alta.
     */
    val unterminatedLineRatio: Double,
    /**
     * Proporción de los tokens que son un carácter suelto: ni las palabras de una letra del español
     * (`y`, `a`, `o`, `e`, `u`, y `á`, `é`, `ó`, `ú` de la ortografía anterior a 1952) ni las cifras.
     */
    val singleCharTokenRatio: Double,
    /** Palabras por párrafo del cuerpo. */
    val meanParagraphWords: Double,
    /** 0..1, 1 = sin síntomas de mala extracción ([ExtractionQuality]). */
    val score: Double,
    val isLow: Boolean,
)

/**
 * Cuánto resta un síntoma: nada hasta [tolerance], [weight] entero desde [saturation], y en línea
 * recta entre los dos. [saturation] puede quedar por debajo de [tolerance] cuando lo malo es el valor
 * bajo, como en la longitud de párrafo.
 */
data class Penalty(
    val tolerance: Double,
    val saturation: Double,
    val weight: Double,
) {
    init {
        require(tolerance != saturation) { "tolerancia y saturación iguales: $tolerance" }
        require(weight >= 0.0) { "peso negativo: $weight" }
    }

    fun of(value: Double): Double = weight * ((value - tolerance) / (saturation - tolerance)).coerceIn(0.0, 1.0)
}

/**
 * Los umbrales de [ExtractionQuality]. docs/05 §7 dice qué se mide y no cómo se combina: la fórmula
 * y todos estos números son una hipótesis de la app (docs/01 🟦), calibrada sobre prosa generada y
 * sobre la misma prosa rota a propósito, no sobre extracciones reales. Tiene que revisarse con los
 * fixtures de la fase 2 y con los PDF del usuario.
 */
data class QualityConfig(
    /** docs/03 §2.3, `extractionQualityLow`: calidad dudosa por debajo de 0,8. */
    val lowThreshold: Double = DEFAULT_LOW_THRESHOLD,
    /**
     * Supone el léxico de 50.000 formas de FrequencyWords 2018 (CLAUDE.md, plan de la fase 2). En
     * prosa bien extraída quedan fuera algunas formas verbales, tecnicismos y erratas, unas pocas de
     * cada cien: hasta el 6 % no resta. Un OCR malo, palabras partidas o un texto en otra lengua pasan del
     * 30 %, y ahí resta todo su peso. Pasado el 18 % el texto sale bajo con este síntoma solo. Un texto
     * muy técnico también lo sube, pero no tanto.
     */
    val nonLexicon: Penalty = Penalty(tolerance = 0.06, saturation = 0.30, weight = 0.4),
    /**
     * Una palabra fuera del léxico puede ser rara y estar bien escrita; una estropeada no lo está nunca,
     * y por eso este síntoma tolera mucho menos: hasta el 1 % no resta (un apóstrofo escrito con `´`,
     * una dirección con `?`), desde el 5 % resta todo, y pasado el 3 % el texto sale bajo con él solo.
     * Una codificación mal leída (docs/05 §2.3) estropea toda palabra con tilde o eñe; un PDF de LaTeX
     * con los acentos sueltos, todas las que llevan tilde; un glifo sin traducir, todas las que llevan
     * esa letra. En prosa española lleva tilde alrededor de una palabra de cada diez: contadas solo
     * como palabras fuera del léxico, no llegan al 18 % que ese síntoma necesita para sacar el texto
     * bajo, y la extracción rota pasaría por buena.
     */
    val damaged: Penalty = Penalty(tolerance = 0.01, saturation = 0.05, weight = 0.4),
    /**
     * Un párrafo bien reconstruido acaba en `.`, `?`, `!`, `…`, `:` o `;`, con sus comillas o
     * paréntesis de cierre detrás. Títulos, listas, versos y fechas sueltas no; como se cuenta por
     * palabras, pesan poco (diez puntos de lista entre diez párrafos de prosa no llegan al 10 %), y hasta
     * un 20 % no resta. Cuando la reconstrucción de párrafos (docs/05 §3.5) falla, cada renglón queda
     * como párrafo y la proporción pasa del 70 %: resta tanto que el texto sale bajo con este síntoma
     * solo.
     */
    val unterminated: Penalty = Penalty(tolerance = 0.20, saturation = 0.70, weight = 0.4),
    /**
     * En prosa, un carácter suelto que no es una palabra de una letra ni cifra es raro: una inicial,
     * un número romano, una viñeta. Un OCR que parte palabras en letras o una extracción que deja
     * signos sueltos los multiplica. Hasta el 2 % no resta; desde el 10 %, todo.
     */
    val singleChar: Penalty = Penalty(tolerance = 0.02, saturation = 0.10, weight = 0.4),
    /**
     * Palabras por párrafo, donde lo malo es quedarse corto: una tabla o una columna estrecha con
     * cada línea como párrafo dan 3 a 6. El diálogo también hace párrafos cortos, así que el peso no
     * llega a sacar un texto por debajo del umbral sin otro síntoma: solo refuerza a los otros.
     */
    val shortParagraphs: Penalty = Penalty(tolerance = 8.0, saturation = 3.0, weight = 0.15),
) {
    companion object {
        const val DEFAULT_LOW_THRESHOLD = 0.8
    }
}

/**
 * Mide la calidad de la extracción (docs/05 §7). La puntuación es `1 − Σ penalizaciones`, cada una
 * de un síntoma ([QualityConfig]), y no baja de 0. Un texto sin ninguna palabra puntúa 0: un PDF
 * escaneado que se importara por error saldría aquí.
 *
 * Los párrafos largos no restan: un texto sin saltos de párrafo no tiene las palabras mal, y el corte
 * en trozos lo parte por frases (docs/10 §69b).
 */
object ExtractionQuality {
    /**
     * [composed] es el texto final, el de la composición o el que devuelve el editor de la revisión
     * ([EditableText.parse]), y [tokens], los del `Tokenizer` sobre `composed.body`. Todo se mide sobre
     * ese cuerpo y no sobre el `DocumentModel`: tras el editor de texto plano (docs/05 §4) ya no hay
     * documento, y la cifra que enseña la revisión tiene que ser la del texto que se va a leer.
     * [isKnownWord] dice si una palabra, en minúsculas y en NFC, está en el léxico: el tipo del léxico
     * lo decide quien llama.
     */
    fun measure(
        composed: ComposedText,
        tokens: List<Token>,
        isKnownWord: (String) -> Boolean,
        config: QualityConfig = QualityConfig(),
    ): ExtractionQualityReport {
        val body = composed.body
        val content = tokens.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        val damaged = BooleanArray(content.size) { content[it].kind == Token.Kind.WORD && isDamaged(body, content[it]) }
        val words = content.count { it.isWord }
        val nonLexicon = nonLexiconRatio(body, content, damaged, isKnownWord)
        val damagedRatio = ratio(damaged.count { it }, content.count { it.kind == Token.Kind.WORD })
        val unterminated = unterminatedRatio(body, content)
        val singleChar = ratio(content.count { isStraySingleChar(body, it) }, content.size)
        val meanParagraph = ratio(words, content.count { it.isParagraphEnd })
        val score = if (words == 0) {
            0.0
        } else {
            val penalties = config.nonLexicon.of(nonLexicon) + config.damaged.of(damagedRatio) +
                config.unterminated.of(unterminated) + config.singleChar.of(singleChar) +
                config.shortParagraphs.of(meanParagraph)
            (1.0 - penalties).coerceIn(0.0, 1.0)
        }
        return ExtractionQualityReport(
            nonLexiconRatio = nonLexicon,
            damagedWordRatio = damagedRatio,
            unterminatedLineRatio = unterminated,
            singleCharTokenRatio = singleChar,
            meanParagraphWords = meanParagraph,
            score = score,
            isLow = score < config.lowThreshold,
        )
    }

    /**
     * Si la palabra [t] de [text] lleva un carácter que ninguna palabra bien extraída lleva. En
     * cualquier parte, signos pegados incluidos, porque una tilde al final o al principio deja la
     * letra estropeada fuera del núcleo (`est�`, `�l`):
     *
     * - `�` (U+FFFD): bytes que no eran UTF-8, como un TXT en latin-1 leído como UTF-8
     *   (`informaci�n`), o un glifo que el extractor no supo traducir;
     * - *mojibake*: `Ã`, `Â` o `â` seguidas de un carácter de la mitad alta de Windows-1252 (`aÃ±o`,
     *   `canciÃ³n`, `estÃ¡`, `Â¿`, `â€”`): UTF-8 leído como Windows-1252, el «Ã±» contra el que avisa
     *   docs/05 §2.3;
     * - un carácter de control, de uso privado, sin asignar o un sustituto suelto (Cc, Co, Cn, Cs): la
     *   normalización (§3.1) quita los de control, y los otros son glifos sin traducir.
     *
     * Dentro del núcleo, además:
     *
     * - `?`, el glifo sin mapear de PdfBox (`informaci?n`);
     * - `~` o un símbolo de las categorías So o Sk: el acento suelto de los PDF de LaTeX
     *   (`informaci´on`, `a˜no`, `a~no`, `ping¨uino`), que la normalización no recompone porque no es
     *   una tilde combinante;
     * - un carácter de formato (Cf), como un guion blando que parte la palabra. Fuera del núcleo no
     *   cuenta: un guion blando al final es una palabra cortada sin unir, que ya mide el léxico.
     *
     * Lo legítimo no cuenta: el punto y el espacio fino de `EE. UU.`, el apóstrofo de `O'Donnell`, la
     * barra de `y/o`, el `+` de `I+D` (por eso Sm no está, salvo `~`: el mojibake que da un Sm ya lo
     * cubre `Ã`), el `°` de `25°C`, y los signos pegados fuera del núcleo, como la `?` que cierra una
     * pregunta o la `®` de una marca.
     */
    internal fun isDamaged(
        text: String,
        t: Token,
    ): Boolean {
        val display = t.display(text)
        val core = t.leadingPunct.length until t.leadingPunct.length + t.length
        var damaged = false
        var i = 0
        while (!damaged && i < display.length) {
            val cp = display.codePointAt(i)
            val next = i + Character.charCount(cp)
            val mojibake = cp in MOJIBAKE_LEADS && next < display.length && display[next].code in MOJIBAKE_TAILS
            damaged = cp == REPLACEMENT ||
                Character.getType(cp) in NEVER_IN_TEXT ||
                mojibake ||
                (i in core && isDamagingInCore(cp))
            i = next
        }
        return damaged
    }

    private fun isDamagingInCore(cp: Int): Boolean {
        val type = Character.getType(cp)
        return cp == '?'.code ||
            cp == '~'.code ||
            type == Character.MODIFIER_SYMBOL.toInt() ||
            type == Character.FORMAT.toInt() ||
            (type == Character.OTHER_SYMBOL.toInt() && cp != DEGREE)
    }

    private fun nonLexiconRatio(
        body: String,
        content: List<Token>,
        damaged: BooleanArray,
        isKnownWord: (String) -> Boolean,
    ): Double {
        var checked = 0
        var unknown = 0
        content.forEachIndexed { i, t ->
            if (damaged[i]) {
                checked++
                unknown++
            } else if (t.kind == Token.Kind.WORD) {
                val core = body.substring(t.start, t.end)
                if (ALPHABETIC.matches(core) && !(core[0].isUpperCase() && !t.isSentenceStart)) {
                    checked++
                    val lower = core.lowercase()
                    if (!isKnownWord(lower) && !('-' in lower && lower.split('-').all(isKnownWord))) unknown++
                }
            }
        }
        return ratio(unknown, checked)
    }

    private fun isStraySingleChar(
        body: String,
        t: Token,
    ): Boolean = t.length == 1 &&
        t.kind != Token.Kind.NUMBER &&
        !(t.kind == Token.Kind.WORD && body[t.start].lowercaseChar() in ONE_LETTER_WORDS)

    /**
     * Las palabras de los párrafos de [body] que no terminan en puntuación de cierre, entre todas las
     * palabras. Cada párrafo es una línea de `body`; sus palabras, los tokens [Token.isWord] que empiezan
     * en él. Un párrafo sin palabras (`* * *`) no pesa.
     */
    private fun unterminatedRatio(
        body: String,
        content: List<Token>,
    ): Double {
        var open = 0
        var total = 0
        var t = 0
        var from = 0
        while (from < body.length) {
            val end = body.indexOf('\n', from).let { if (it < 0) body.length else it }
            var words = 0
            while (t < content.size && content[t].start < end) {
                if (content[t].isWord) words++
                t++
            }
            total += words
            if (!isTerminated(body.substring(from, end))) open += words
            from = end + 1
        }
        return ratio(open, total)
    }

    /** Termina en puntuación de cierre, quitadas las comillas, paréntesis y rayas que la sigan. */
    internal fun isTerminated(paragraph: String): Boolean {
        val end = paragraph.trimEnd { it in CLOSERS || it.isWhitespace() }
        return end.isNotEmpty() && end.last() in TERMINALS
    }

    private fun ratio(
        part: Int,
        whole: Int,
    ): Double = if (whole == 0) 0.0 else part.toDouble() / whole

    /** Las de hoy y las acentuadas de antes de 1952 (`á la casa ó al campo`), que traen los clásicos. */
    private const val ONE_LETTER_WORDS = "yaoeuáéóú"
    private const val TERMINALS = ".?!…:;"
    private const val CLOSERS = "»”’\"')]}—–"

    /** Letras, con guiones de unión entre ellas: `teórico-práctico` sí; `3.º` o `EE. UU.`, no. */
    private val ALPHABETIC = Regex("\\p{L}+(-\\p{L}+)*")

    private const val REPLACEMENT = 0xFFFD
    private const val DEGREE = 0xB0

    private val NEVER_IN_TEXT: Set<Int> = setOf(
        Character.CONTROL,
        Character.PRIVATE_USE,
        Character.SURROGATE,
        Character.UNASSIGNED,
    ).mapTo(HashSet()) { it.toInt() }

    /** `Ã`, `Â` y `â`: los primeros bytes de las letras latinas y de la puntuación general en UTF-8. */
    private val MOJIBAKE_LEADS: Set<Int> = setOf(0xC3, 0xC2, 0xE2)

    /**
     * Lo que Windows-1252 (o Latin-1) hace de un byte de continuación de UTF-8, 0x80 a 0xBF: los
     * caracteres de 0x80 a 0xBF y los que Windows-1252 pone en 0x80–0x9F (`€`, `‚`, `ƒ`, `„`, `…`,
     * `†`, `‡`, `ˆ`, `‰`, `Š`, `‹`, `Œ`, `Ž`, `‘`, `’`, `“`, `”`, `•`, `–`, `—`, `˜`, `™`, `š`, `›`,
     * `œ`, `ž`, `Ÿ`).
     */
    private val MOJIBAKE_TAILS: Set<Int> = (0x80..0xBF).toHashSet() + setOf(
        0x20AC, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x017D,
        0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x017E,
        0x0178,
    )
}
