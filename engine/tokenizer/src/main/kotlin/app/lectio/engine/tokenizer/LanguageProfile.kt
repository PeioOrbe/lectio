package app.lectio.engine.tokenizer

/**
 * Lo que el motor necesita saber de una lengua (docs/07 §10): sílabas, palabras funcionales,
 * abreviaturas y léxico. Hoy solo existe [SpanishProfile]; un perfil inglés necesitaría su
 * propia lista de frecuencias y su propio contador de sílabas, y la app avisaría de que es
 * preliminar.
 */
interface LanguageProfile {
    /** Etiqueta BCP 47 de la lengua: `"es"`. */
    val languageTag: String

    val lexicon: Lexicon

    fun syllables(word: String): Int

    /** [lowercaseWord] ya en minúsculas y sin signos. */
    fun isFunctionWord(lowercaseWord: String): Boolean

    /**
     * Si el punto que sigue a [core] es de abreviatura y no cierra la frase. El núcleo llega tal
     * como está escrito, sin el punto final: las de una letra distinguen mayúsculas (`p.` es
     * página; `A.`, una letra suelta). [previous] es el núcleo de la palabra anterior, en
     * minúsculas, para las que solo lo son detrás de otra (`et al.`).
     */
    fun isAbbreviation(
        core: String,
        previous: String?,
    ): Boolean

    /**
     * Si [first] es la primera parte de un símbolo de dos (`a. C.`, `EE. UU.`, `p. ej.`) cuya
     * segunda es [second]: entonces el primer punto no cierra frase. Los dos llegan en minúsculas.
     */
    fun isAbbreviationPair(
        first: String,
        second: String,
    ): Boolean
}

/**
 * Lista de frecuencias que decide qué palabra es rara (docs/04 §5.2). Su [id] se congela en
 * cada sesión: si la lista cambia, cambian las palabras raras y con ellas la temporización
 * natural, así que una sesión tiene que poder decir con qué lista se leyó.
 */
interface Lexicon {
    val id: String

    fun isRare(lowercaseWord: String): Boolean
}

/**
 * Sin lista de frecuencias: ninguna palabra es rara. Es lo que se usa mientras no se decida
 * qué lista se empaqueta (CLAUDE.md, P7); las sesiones lo registran como `"NONE"`.
 */
object NoLexicon : Lexicon {
    override val id: String = "NONE"

    override fun isRare(lowercaseWord: String): Boolean = false
}

/**
 * Léxico por rango de frecuencia: es rara la palabra que queda fuera de las [rareAbove] más
 * frecuentes, o que no está en la lista. El umbral forma parte del [id] porque cambia qué
 * palabras son raras tanto como la propia lista.
 */
class RankedLexicon(
    private val listId: String,
    private val ranks: Map<String, Int>,
    private val rareAbove: Int = DEFAULT_RARE_ABOVE,
) : Lexicon {
    override val id: String = "$listId@$rareAbove"

    override fun isRare(lowercaseWord: String): Boolean = (ranks[lowercaseWord] ?: Int.MAX_VALUE) > rareAbove

    companion object {
        /** docs/04 §5.2: fuera de las 5.000 más frecuentes. */
        const val DEFAULT_RARE_ABOVE = 5_000
    }
}
