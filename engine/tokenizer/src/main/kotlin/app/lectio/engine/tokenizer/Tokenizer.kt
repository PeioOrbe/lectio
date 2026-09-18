package app.lectio.engine.tokenizer

/**
 * Segmenta un texto en [Token] con las reglas del español de docs/04 §1.
 *
 * - Un **párrafo** termina en cualquier salto de línea. El texto llega ya limpio: unir las
 *   líneas partidas de un PDF es cosa de los limpiadores de la ingesta (docs/05 §3), no de aquí.
 * - Una **palabra** es una racha sin espacios cuyo núcleo empieza y acaba en letra o cifra. Lo
 *   de dentro se conserva: enclíticos (`dármelo`), guion de unión (`teórico-práctico`),
 *   decimales y miles (`3,14`, `1.000`), ordinales (`3.º`).
 * - El **espacio fino** (U+2009, U+202F) no separa: `EE. UU.` es un solo token.
 * - Los **signos sueltos** se pegan a la palabra que les toca ([LoosePunctuation]).
 * - El **punto** no cierra frase tras una abreviatura de la lista de [LanguageProfile] ni tras
 *   una inicial de nombre (`J. R. R. Tolkien`, `Juan R. Jiménez`).
 * - Ningún signo cierra frase si la palabra siguiente empieza en minúscula: `¿Vienes? —preguntó`,
 *   `Pues... no sé`, `a las diez p. m. y luego`. El final de párrafo siempre cierra frase.
 *
 * Las dos últimas reglas no están en docs/04 §1: salieron de la revisión de la fase 1 y pasan a
 * la especificación al cerrarla.
 *
 * El texto llega en NFC (docs/05 §3.1); con tildes combinantes aparte, las sílabas fallan.
 */
class Tokenizer(private val profile: LanguageProfile = SpanishProfile()) {
    fun tokenize(text: String): List<Token> {
        val units = TextScanner.scan(text)
        LoosePunctuation.attach(units)
        return buildTokens(text, units)
    }

    private fun buildTokens(
        text: String,
        units: List<ScannedUnit>,
    ): List<Token> {
        val content = units.filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        val paragraphEnd = BooleanArray(content.size) { i ->
            i == content.lastIndex || content[i + 1].paragraph != content[i].paragraph
        }
        val sentenceEnd = BooleanArray(content.size) { i ->
            paragraphEnd[i] || closesSentence(text, content, i)
        }

        val tokens = ArrayList<Token>(units.size)
        var contentIndex = 0
        var startNext = true
        for (u in units) {
            if (u.kind == Token.Kind.PARAGRAPH_BREAK) {
                tokens += Token(u.start, u.end, u.kind, "", "", 0, false, false, false, false, false)
            } else {
                val i = contentIndex++
                tokens += toToken(text, u, isStart = u.isWord && startNext, sentenceEnd[i], paragraphEnd[i])
                // Un signo suelto no consume el comienzo de frase: se lo deja a la palabra siguiente.
                startNext = if (u.isWord) sentenceEnd[i] else startNext || sentenceEnd[i]
            }
        }
        return tokens
    }

    private fun toToken(
        text: String,
        u: ScannedUnit,
        isStart: Boolean,
        isSentenceEnd: Boolean,
        isParagraphEnd: Boolean,
    ): Token {
        val isWord = u.kind == Token.Kind.WORD
        val core = text.substring(u.start, u.end)
        val lower = core.lowercase()
        return Token(
            start = u.start,
            end = u.end,
            kind = u.kind,
            leadingPunct = u.attachedLeading.toString() + u.ownLeading,
            trailingPunct = u.trailing.toString(),
            syllables = if (isWord) profile.syllables(core) else 0,
            isSentenceStart = isStart,
            isSentenceEnd = isSentenceEnd,
            isParagraphEnd = isParagraphEnd,
            isFunctionWord = isWord && profile.isFunctionWord(lower),
            isRare = isWord && profile.lexicon.isRare(lower),
        )
    }

    private fun closesSentence(
        text: String,
        content: List<ScannedUnit>,
        i: Int,
    ): Boolean {
        val u = content[i]
        val terminal = terminalOf(u.trailing)
        return u.isWord &&
            terminal != null &&
            !startsLowercase(text, content.getOrNull(i + 1)) &&
            !(terminal == '.' && isAbbreviationPeriod(text, content, i))
    }

    /** El último signo que cuenta, quitadas comillas, paréntesis y rayas de cierre, si cierra frase. */
    private fun terminalOf(trailing: CharSequence): Char? {
        var j = trailing.length - 1
        while (j >= 0 && trailing[j] in CLOSERS_AFTER_TERMINAL) j--
        return trailing.getOrNull(j)?.takeIf { it in TERMINALS }
    }

    private fun isAbbreviationPeriod(
        text: String,
        content: List<ScannedUnit>,
        i: Int,
    ): Boolean {
        val u = content[i]
        val next = content.getOrNull(i + 1)
        val core = u.core(text).replace(TextScanner.THIN_SPACE, ' ').replace(TextScanner.NARROW_NO_BREAK_SPACE, ' ')
        val pair = next != null &&
            next.trailing.startsWith('.') &&
            profile.isAbbreviationPair(core.lowercase(), next.core(text).lowercase())
        val previous = content.getOrNull(i - 1)?.core(text)?.lowercase()
        return u.kind == Token.Kind.WORD &&
            (profile.isAbbreviation(core, previous) || pair || isInitial(text, content, i))
    }

    /**
     * Una mayúscula sola con punto es inicial de nombre si le sigue otra inicial (`J. R. R.`) o
     * si va entre dos palabras en mayúscula (`Juan R. Jiménez`). `grupo A. Los demás` cierra frase.
     */
    private fun isInitial(
        text: String,
        content: List<ScannedUnit>,
        i: Int,
    ): Boolean {
        val previous = content.getOrNull(i - 1)
        val next = content.getOrNull(i + 1) ?: return false
        return content[i].isInitialShaped(text) &&
            (next.isInitialShaped(text) || (previous?.isCapitalized(text) == true && next.isCapitalized(text)))
    }

    private fun startsLowercase(
        text: String,
        next: ScannedUnit?,
    ): Boolean = next?.kind == Token.Kind.WORD && next.firstLetter(text)?.isLowerCase() == true

    private companion object {
        const val TERMINALS = ".?!…"
        const val CLOSERS_AFTER_TERMINAL = "»”’›)]}\"'—–"
    }
}
