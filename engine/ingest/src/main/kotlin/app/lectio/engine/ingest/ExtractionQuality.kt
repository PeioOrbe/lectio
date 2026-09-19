package app.lectio.engine.ingest

import app.lectio.engine.tokenizer.Token

/**
 * La calidad de una extracción (docs/05 §7), calculada sobre cualquier texto importado y enseñada en
 * la revisión. Por debajo de [QualityConfig.lowThreshold] la revisión avisa y la sesión se marca con
 * `extractionQualityLow` para poder excluirla de los análisis (docs/03 §2.3).
 */
data class ExtractionQualityReport(
    /**
     * Proporción de las palabras alfabéticas que no están en el léxico. No cuenta las que parecen
     * nombres propios (mayúscula inicial a mitad de frase): una lista de frecuencias no los recoge y
     * no dicen nada de la extracción. Una palabra con guion está si lo están todas sus partes.
     */
    val nonLexiconRatio: Double,
    /**
     * De los finales de párrafo de las líneas de cuerpo, la proporción que no termina en puntuación
     * de cierre: líneas que ni cierran nada ni empalman con la siguiente (docs/05 §7).
     */
    val unterminatedLineRatio: Double,
    /**
     * Proporción de los tokens que son un carácter suelto: ni las palabras de una letra del español
     * (`y`, `a`, `o`, `e`, `u`) ni las cifras.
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
     * 30 %, y ahí resta todo su peso. Es el síntoma más directo: pasado el 18 % el texto sale bajo con
     * él solo. Un texto muy técnico también lo sube, pero no tanto.
     */
    val nonLexicon: Penalty = Penalty(tolerance = 0.06, saturation = 0.30, weight = 0.4),
    /**
     * Un párrafo bien reconstruido acaba en `.`, `?`, `!`, `…`, `:` o `;`, con sus comillas o
     * paréntesis de cierre detrás. Listas, versos y fechas sueltas no, y por eso hasta un 20 % no
     * resta. Cuando la reconstrucción de párrafos (docs/05 §3.5) falla, cada línea queda como párrafo
     * y la proporción pasa del 70 %: resta tanto que el texto sale bajo con este síntoma solo.
     */
    val unterminated: Penalty = Penalty(tolerance = 0.20, saturation = 0.70, weight = 0.4),
    /**
     * En prosa, un carácter suelto que no es `y`, `a`, `o`, `e`, `u` ni cifra es raro: una inicial,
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
     * [doc] es el documento limpio; [composed], su texto final, y [tokens], los del `Tokenizer` sobre
     * `composed.body`. [isKnownWord] dice si una palabra, en minúsculas y en NFC, está en el léxico:
     * el tipo del léxico lo decide quien llama.
     */
    fun measure(
        doc: DocumentModel,
        composed: ComposedText,
        tokens: List<Token>,
        isKnownWord: (String) -> Boolean,
        config: QualityConfig = QualityConfig(),
    ): ExtractionQualityReport {
        val body = composed.body
        val content = tokens.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        val words = content.count { it.isWord }
        val nonLexicon = nonLexiconRatio(body, content, isKnownWord)
        val unterminated = unterminatedRatio(doc)
        val singleChar = ratio(content.count { isStraySingleChar(body, it) }, content.size)
        val meanParagraph = ratio(words, content.count { it.isParagraphEnd })
        val score = if (words == 0) {
            0.0
        } else {
            val penalties = config.nonLexicon.of(nonLexicon) + config.unterminated.of(unterminated) +
                config.singleChar.of(singleChar) + config.shortParagraphs.of(meanParagraph)
            (1.0 - penalties).coerceIn(0.0, 1.0)
        }
        return ExtractionQualityReport(
            nonLexiconRatio = nonLexicon,
            unterminatedLineRatio = unterminated,
            singleCharTokenRatio = singleChar,
            meanParagraphWords = meanParagraph,
            score = score,
            isLow = score < config.lowThreshold,
        )
    }

    private fun nonLexiconRatio(
        body: String,
        content: List<Token>,
        isKnownWord: (String) -> Boolean,
    ): Double {
        val checked = content.filter { t ->
            val core = body.substring(t.start, t.end)
            t.kind == Token.Kind.WORD && ALPHABETIC.matches(core) && !(core[0].isUpperCase() && !t.isSentenceStart)
        }
        val unknown = checked.count { t ->
            val lower = body.substring(t.start, t.end).lowercase()
            !isKnownWord(lower) && !('-' in lower && lower.split('-').all(isKnownWord))
        }
        return ratio(unknown, checked.size)
    }

    private fun isStraySingleChar(
        body: String,
        t: Token,
    ): Boolean = t.length == 1 &&
        t.kind != Token.Kind.NUMBER &&
        !(t.kind == Token.Kind.WORD && body[t.start].lowercaseChar() in ONE_LETTER_WORDS)

    private fun unterminatedRatio(doc: DocumentModel): Double {
        val endings = paragraphEndings(doc)
        return ratio(endings.count { !isTerminated(it) }, endings.size)
    }

    /**
     * La última línea de cada párrafo del cuerpo, con las mismas uniones que [DocumentComposer]: una
     * línea cierra párrafo si su [LineBreak] no la une con la siguiente de cuerpo, si le sigue una
     * línea de cuerpo vacía o un título, o si es la última. Notas y bibliografía no cortan el flujo.
     */
    internal fun paragraphEndings(doc: DocumentModel): List<String> {
        val endings = ArrayList<String>()
        var open: String? = null
        var joinsNext = false
        fun close() {
            open?.let { endings += it }
            open = null
        }
        for (line in doc.allLines()) {
            val text = DocumentComposer.tidy(line.text)
            when {
                line.role == LineRole.HEADING && text.isNotEmpty() -> close()
                line.role != LineRole.BODY -> Unit
                text.isEmpty() -> close()
                else -> {
                    if (!joinsNext) close()
                    open = text
                    joinsNext = line.breakAfter == LineBreak.SPACE || line.breakAfter == LineBreak.NONE
                }
            }
        }
        close()
        return endings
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

    private const val ONE_LETTER_WORDS = "yaoeu"
    private const val TERMINALS = ".?!…:;"
    private const val CLOSERS = "»”’\"')]}—–"

    /** Letras, con guiones de unión entre ellas: `teórico-práctico` sí; `3.º` o `EE. UU.`, no. */
    private val ALPHABETIC = Regex("\\p{L}+(-\\p{L}+)*")
}
