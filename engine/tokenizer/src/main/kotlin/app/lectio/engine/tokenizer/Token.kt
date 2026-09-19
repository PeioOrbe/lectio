package app.lectio.engine.tokenizer

/**
 * Una unidad del texto (docs/04 §1). Los offsets apuntan al texto original y delimitan el
 * **núcleo**: la palabra sin los signos que lleva pegados. Los signos van aparte, en
 * [leadingPunct] y [trailingPunct], porque el ancla del ORP se calcula sobre la palabra
 * desnuda (docs/10 §45b) y la duración mira la puntuación final, no la inicial.
 *
 * [leadingPunct] no está en el esbozo de docs/04 §1: hace falta para que `¿` y la raya de
 * diálogo se presenten con su palabra sin contar como parte de ella.
 */
data class Token(
    /** Primer carácter del núcleo en el texto original. */
    val start: Int,
    /** Fin exclusivo del núcleo. */
    val end: Int,
    val kind: Kind,
    /** Signos de apertura que se presentan delante: `¿`, `¡`, `«`, `(`, la raya de diálogo. */
    val leadingPunct: String,
    /** Signos que se presentan detrás: `,`, `.`, `;`, `…`, `)`, `»`. */
    val trailingPunct: String,
    /** Solo en [Kind.WORD]; 0 en el resto. */
    val syllables: Int,
    val isSentenceStart: Boolean,
    val isSentenceEnd: Boolean,
    val isParagraphEnd: Boolean,
    /** Artículos, preposiciones, conjunciones y pronombres átonos. */
    val isFunctionWord: Boolean,
    /** Fuera de las N más frecuentes del [Lexicon] en uso (docs/04 §5.2). */
    val isRare: Boolean,
) {
    enum class Kind {
        WORD,
        NUMBER,

        /** Signos sin palabra a la que pegarse, como el `* * *` de un cambio de escena. */
        PUNCT,

        /** El salto entre dos párrafos; sus offsets cubren el espacio en blanco del salto. */
        PARAGRAPH_BREAK,
    }

    val length: Int get() = end - start

    /** Cuenta como palabra para el WPM: las palabras y las cifras, no los signos sueltos. */
    val isWord: Boolean get() = kind == Kind.WORD || kind == Kind.NUMBER

    /** Lo que se presenta en pantalla: signos iniciales, núcleo y signos finales. */
    fun display(text: String): String = leadingPunct + text.substring(start, end) + trailingPunct
}

/** Palabras y cifras del texto: el denominador de todo WPM. */
fun List<Token>.wordCount(): Int = count { it.isWord }
