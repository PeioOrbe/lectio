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

    /**
     * Si [lowercaseWord] está en la lista, con cualquier rango: no solo entre las que deciden
     * [isRare]. Es la consulta de la reunión de palabras cortadas a final de línea (docs/05
     * §3.4), que pregunta si `concentración` existe y no si es frecuente; para eso se usa la lista
     * entera. La decisión del usuario (19-09-2026) es empaquetar la de 50.000 formas de
     * FrequencyWords 2018: con 5.000, que es lengua hablada, se quedan fuera palabras corrientes
     * por escrito (`comprensión`, `amplia`).
     * Las raras siguen siendo las de fuera de las 5.000, así que el [id], que congela lo que decide
     * [isRare], no cambia. Lo que decide esta consulta no se congela: la ingesta guarda el texto ya
     * unido, y la sesión lee ese texto.
     */
    fun contains(lowercaseWord: String): Boolean
}

/**
 * Sin lista de frecuencias: ninguna palabra es rara ni está en la lista. Lo registran como
 * `"NONE"` los textos y las sesiones anteriores a P7 (19-09-2026), y lo usa `SpanishProfile()` sin
 * argumentos (docs/04 §5.2). Sin léxico, la reunión de palabras cortadas (docs/05 §3.4) solo
 * decide con la mayúscula de la segunda parte y con [SpanishSyllables.isPlausible].
 */
object NoLexicon : Lexicon {
    override val id: String = "NONE"

    override fun isRare(lowercaseWord: String): Boolean = false

    override fun contains(lowercaseWord: String): Boolean = false
}

/**
 * Léxico por rango de frecuencia: es rara la palabra que queda fuera de las [rareAbove] más
 * frecuentes, o que no está en la lista. El umbral forma parte del [id] porque cambia qué
 * palabras son raras tanto como la propia lista. [contains] mira la lista entera, así que una
 * forma de rango mayor que [rareAbove] está en ella y es rara a la vez.
 */
class RankedLexicon(
    private val listId: String,
    private val ranks: Map<String, Int>,
    private val rareAbove: Int = DEFAULT_RARE_ABOVE,
) : Lexicon {
    override val id: String = "$listId@$rareAbove"

    override fun isRare(lowercaseWord: String): Boolean = (ranks[lowercaseWord] ?: Int.MAX_VALUE) > rareAbove

    override fun contains(lowercaseWord: String): Boolean = lowercaseWord in ranks

    companion object {
        /** docs/04 §5.2: fuera de las 5.000 más frecuentes. */
        const val DEFAULT_RARE_ABOVE = 5_000
    }
}
