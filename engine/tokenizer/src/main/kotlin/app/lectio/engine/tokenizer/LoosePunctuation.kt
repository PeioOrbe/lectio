package app.lectio.engine.tokenizer

/**
 * Segundo paso del [Tokenizer]: pega cada racha de signos sueltos a la palabra que le toca
 * dentro del mismo párrafo (docs/04 §1). Los que abren van a la siguiente —`¿`, `¡`, `«` y la
 * raya de diálogo, que abre unidad y no la cierra— y los que cierran a la anterior. Lo que no
 * tiene ningún signo reconocible (`***`, `&`, `§`) se queda como token propio.
 */
internal object LoosePunctuation {
    private const val OPENING = "¿¡«“‘‹([{—–-"
    private const val CLOSING = ".,;:?!…»”’›)]}%"

    /** Las comillas rectas pueden abrir o cerrar; se resuelven por la palabra que tengan cerca. */
    private const val AMBIGUOUS = "\"'"

    private class Placement(
        val word: ScannedUnit,
        val asLeading: Boolean,
    )

    fun attach(units: MutableList<ScannedUnit>) {
        units.forEachIndexed { index, unit -> if (unit.kind == Token.Kind.PUNCT) place(units, index, unit) }
        units.removeAll { it.absorbed }
    }

    private fun place(
        units: List<ScannedUnit>,
        index: Int,
        unit: ScannedUnit,
    ) {
        val placement = placement(
            unit.punct,
            previous = neighbourWord(units, index, step = -1),
            next = neighbourWord(units, index, step = +1),
        ) ?: return
        if (placement.asLeading) {
            placement.word.attachedLeading.append(unit.punct)
        } else {
            placement.word.trailing.append(unit.punct)
        }
        unit.absorbed = true
    }

    private fun placement(
        p: String,
        previous: ScannedUnit?,
        next: ScannedUnit?,
    ): Placement? {
        val before = previous?.let { Placement(it, asLeading = false) }
        val after = next?.let { Placement(it, asLeading = true) }
        return when {
            p.none(::isSign) -> null
            p.all(::mayClose) -> before ?: after
            p.all(::mayOpen) -> after ?: before
            p.first() in CLOSING -> before ?: after
            else -> after ?: before
        }
    }

    /** La palabra más cercana en la dirección [step] dentro del mismo párrafo, saltando signos sueltos. */
    private fun neighbourWord(
        units: List<ScannedUnit>,
        from: Int,
        step: Int,
    ): ScannedUnit? {
        val paragraph = units[from].paragraph
        var found: ScannedUnit? = null
        var i = from + step
        while (found == null && i in units.indices && units[i].isSameParagraph(paragraph)) {
            if (units[i].isWord) found = units[i]
            i += step
        }
        return found
    }

    private fun isSign(c: Char): Boolean = mayOpen(c) || mayClose(c)

    private fun mayOpen(c: Char): Boolean = c in OPENING || c in AMBIGUOUS

    private fun mayClose(c: Char): Boolean = c in CLOSING || c in AMBIGUOUS

    private fun ScannedUnit.isSameParagraph(paragraph: Int): Boolean =
        this.paragraph == paragraph && kind != Token.Kind.PARAGRAPH_BREAK
}
