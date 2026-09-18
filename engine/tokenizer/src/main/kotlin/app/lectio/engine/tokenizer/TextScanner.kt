package app.lectio.engine.tokenizer

/** Un trozo del texto antes de convertirse en [Token]. */
internal class ScannedUnit(
    val start: Int,
    val end: Int,
    val kind: Token.Kind,
    val paragraph: Int,
    /** Los signos que el propio trozo lleva pegados delante del núcleo. */
    val ownLeading: String,
    /** Solo en los trozos de signos sueltos: su texto. */
    val punct: String = "",
) {
    /** Signos sueltos anteriores que se le pegan; van delante de [ownLeading]. */
    val attachedLeading = StringBuilder()

    /** Signos pegados detrás, propios y sueltos, en el orden del texto. */
    val trailing = StringBuilder()

    /** Signos sueltos que ya se pegaron a una palabra y no serán token propio. */
    var absorbed = false

    val isWord: Boolean get() = kind == Token.Kind.WORD || kind == Token.Kind.NUMBER

    fun core(text: String): String = text.substring(start, end)

    fun firstLetter(text: String): Char? = (start until end).firstOrNull { text[it].isLetter() }?.let { text[it] }

    fun isCapitalized(text: String): Boolean = firstLetter(text)?.isUpperCase() == true

    /** Una sola mayúscula seguida de punto: `J.` */
    fun isInitialShaped(text: String): Boolean =
        end - start == 1 && text[start].isUpperCase() && trailing.startsWith('.')
}

/**
 * Primer paso del [Tokenizer]: corta el texto en rachas sin espacio y separa en cada una el
 * núcleo de los signos pegados. Un salto de línea en el espacio entre dos rachas abre párrafo.
 */
internal object TextScanner {
    const val THIN_SPACE = '\u2009'
    const val NARROW_NO_BREAK_SPACE = '\u202F'

    /** Raya y semirraya; el guion de unión no está porque une. */
    private const val DASHES = "—–"

    /** `º` y `ª` son letras para Unicode, pero `3.º` es una cifra. */
    private const val ORDINAL_MARKS = "ºª"

    fun scan(text: String): MutableList<ScannedUnit> {
        val state = ScanState(text)
        var i = 0
        while (i < text.length) {
            val breaking = isBreakingSpace(text[i])
            var end = i
            while (end < text.length && isBreakingSpace(text[end]) == breaking) end++
            if (breaking) state.space(i, end) else state.chunk(i, end)
            i = end
        }
        return state.units
    }

    /** Lo que el escaneo arrastra de una racha a la siguiente: el párrafo en curso y el salto pendiente. */
    private class ScanState(val text: String) {
        val units = ArrayList<ScannedUnit>()
        private var paragraph = 0
        private var pendingBreak: IntRange? = null

        fun space(
            start: Int,
            end: Int,
        ) {
            val newline = (start until end).any { isNewline(text[it]) }
            if (newline && units.isNotEmpty() && pendingBreak == null) pendingBreak = start until end
        }

        fun chunk(
            start: Int,
            end: Int,
        ) {
            val chunk = trimThinSpaces(text, start, end) ?: return
            pendingBreak?.let { gap ->
                units += ScannedUnit(gap.first, gap.last + 1, Token.Kind.PARAGRAPH_BREAK, paragraph, "")
                paragraph++
            }
            pendingBreak = null
            for (part in splitAtDashes(text, chunk.first, chunk.last + 1)) {
                units += chunkUnit(text, part.first, part.last + 1, paragraph)
            }
        }
    }

    /**
     * Una raya pegada entre dos palabras abre unidad (docs/04 §1): `hablaba—dijo` son dos palabras,
     * la segunda con la raya delante, y `¿Vienes?—preguntó` también. Se corta en la raya cuando
     * hay letras o cifras a los dos lados; la de cierre (`él—.`) se queda donde está. El guion de
     * unión (`teórico-práctico`) no corta.
     */
    private fun splitAtDashes(
        text: String,
        from: Int,
        to: Int,
    ): List<IntRange> {
        val parts = ArrayList<IntRange>(1)
        var start = from
        for (j in from + 1 until to) {
            if (text[j] in DASHES && hasLetterOrDigit(text, start, j) && hasLetterOrDigit(text, j + 1, to)) {
                parts += start until j
                start = j
            }
        }
        parts += start until to
        return parts
    }

    private fun hasLetterOrDigit(
        text: String,
        from: Int,
        to: Int,
    ): Boolean = (from until to).any { text[it].isLetterOrDigit() }

    /** Un espacio fino en el borde de una racha no une nada: se trata como separador. */
    private fun trimThinSpaces(
        text: String,
        start: Int,
        end: Int,
    ): IntRange? {
        var from = start
        var to = end
        while (from < to && isThinSpace(text[from])) from++
        while (to > from && isThinSpace(text[to - 1])) to--
        return if (from < to) from until to else null
    }

    private fun chunkUnit(
        text: String,
        chunkStart: Int,
        chunkEnd: Int,
        paragraph: Int,
    ): ScannedUnit {
        val a = (chunkStart until chunkEnd).firstOrNull { text[it].isLetterOrDigit() }
            ?: return ScannedUnit(
                chunkStart,
                chunkEnd,
                Token.Kind.PUNCT,
                paragraph,
                ownLeading = "",
                punct = text.substring(chunkStart, chunkEnd),
            )
        var coreEnd = (chunkEnd - 1 downTo a).first { text[it].isLetterOrDigit() } + 1
        // Una tilde combinante al final del núcleo es parte de la letra, no un signo.
        while (coreEnd < chunkEnd && isCombiningMark(text[coreEnd])) coreEnd++

        val hasLetter = (a until coreEnd).any { text[it].isLetter() && text[it] !in ORDINAL_MARKS }
        val unit = ScannedUnit(
            start = a,
            end = coreEnd,
            kind = if (hasLetter) Token.Kind.WORD else Token.Kind.NUMBER,
            paragraph = paragraph,
            ownLeading = text.substring(chunkStart, a),
        )
        unit.trailing.append(text, coreEnd, chunkEnd)
        return unit
    }

    /** El espacio fino (U+2009, U+202F) no separa: `EE. UU.` es un solo token (docs/04 §1). */
    private fun isBreakingSpace(c: Char): Boolean = !isThinSpace(c) && (c.isWhitespace() || isNewline(c))

    private fun isThinSpace(c: Char): Boolean = c == THIN_SPACE || c == NARROW_NO_BREAK_SPACE

    private fun isNewline(c: Char): Boolean = c == '\n' || c == '\r' || c == '\u0085' || c == '\u2028' || c == '\u2029'

    private fun isCombiningMark(c: Char): Boolean = when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
        else -> false
    }
}
