package app.lectio.tools.corpus

import java.text.Normalizer
import java.util.Locale

/**
 * Cómo se comparan dos trozos de español dentro del validador. Todo lo que mide parecido entre
 * cadenas pasa por aquí, para que haya **una** definición de «la misma palabra» y no cinco.
 *
 * La normalización quita las tildes pero **conserva la eñe**: `U+0303` sobrevive a propósito,
 * porque la ñ es una letra y no una a acentuada, y fundirla juntaría «año» con «ano».
 *
 * [STOP_WORDS] no toca `SpanishProfile.FUNCTION_WORDS`, la lista de palabras función del motor:
 * cambiar aquella movería la dificultad ya guardada de los textos (docs/04 §5.2).
 */
object Normalize {

    /** Las combinantes que se quitan son todas menos la tilde de la eñe. */
    private const val COMBINING_TILDE = '̃'

    /**
     * Palabras que no aportan contenido al comparar dos respuestas. Es una lista corta y a mano, y
     * **es una decisión de producto disfrazada de detalle**: mover una entrada cambia si `ECHO`
     * dispara. Se congela con el golden del piloto y no se toca sin volver a medir.
     */
    val STOP_WORDS: Set<String> = setOf(
        "el", "la", "los", "las", "un", "una", "unos", "unas", "lo", "al", "del",
        "de", "a", "ante", "bajo", "con", "contra", "desde", "en", "entre", "hacia",
        "hasta", "para", "por", "segun", "sin", "sobre", "tras", "durante", "mediante",
        "y", "e", "o", "u", "ni", "que", "qué", "como", "cuando", "donde", "porque",
        "es", "son", "era", "eran", "ser", "sido", "esta", "estan", "estaba", "estaban",
        "ha", "han", "habia", "habian", "hay", "se", "su", "sus", "le", "les", "me", "te",
        "mi", "tu", "no", "si", "mas", "muy", "ya", "solo", "tambien", "pero", "aunque",
        "cual", "cuales", "quien", "quienes", "cuyo", "cuya", "este", "esta", "esto",
        "ese", "esa", "eso", "aquel", "aquella", "aquello", "otro", "otra", "otros", "otras",
        "todo", "toda", "todos", "todas", "cada", "algun", "alguna", "algunos", "algunas",
    )

    /**
     * Vocabulario metalingüístico de una pregunta trampa: son las palabras con las que la trampa
     * habla **del texto**, no de su contenido. `TRAP_LEXICON` las descuenta antes de comprobar que
     * la respuesta correcta de una trampa no está en el texto; sin esto, «el relato no decía nada»
     * dispararía en cualquier relato que contenga «decía».
     */
    val META_WORDS: Set<String> = setOf(
        "texto", "relato", "pasaje", "fragmento", "ninguna", "ninguno", "tres", "anteriores",
        "decia", "hablaba", "aparecia", "contaba", "mencionaba", "nada", "sobre", "respecto",
        "explicaba", "afirmaba", "indicaba", "momento", "absoluto",
    )

    /**
     * Minúsculas, sin tildes (salvo la eñe) y sin signos: el texto que se compara. Los signos se
     * convierten en un espacio y los espacios se colapsan, así que «—Con nadie —dijo» y «con nadie
     * dijo» son la misma cadena. Es lo que permite ver una cita literal «menos la raya».
     */
    fun canonical(s: String): String {
        val lower = s.lowercase(Locale.ROOT)
        val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
        val stripped = buildString(decomposed.length) {
            decomposed.forEach { c ->
                val combining = Character.getType(c) == Character.NON_SPACING_MARK.toInt()
                if (!combining || c == COMBINING_TILDE) append(c)
            }
        }
        val recomposed = Normalizer.normalize(stripped, Normalizer.Form.NFC)
        val spaced = buildString(recomposed.length) {
            recomposed.forEach { c -> append(if (c.isLetterOrDigit()) c else ' ') }
        }
        return spaced.trim().replace(WHITESPACE, " ")
    }

    /** Las palabras de una cadena, normalizadas. */
    fun words(s: String): List<String> = canonical(s).split(' ').filter { it.isNotEmpty() }

    /** Las palabras que dicen algo: sin las de [STOP_WORDS] y sin las de una sola letra. */
    fun content(s: String): List<String> = words(s).filter { it.length > 1 && it !in STOP_WORDS }

    /**
     * La raíz con la que se emparejan dos palabras: los primeros [Thresholds.stemPrefixMatch]
     * caracteres, o la palabra entera si es más corta. Es un sucedáneo de lematización: junta
     * «láminas» con «lámina» y pierde «abre» con «abren». Escribir un lematizador del español para
     * esto sería otra pieza frágil y más grande.
     */
    fun root(
        word: String,
        prefix: Int,
    ): String = word.take(prefix)

    fun roots(
        words: List<String>,
        prefix: Int,
    ): Set<String> = words.map { root(it, prefix) }.toSet()

    /** Dos palabras se emparejan si comparten raíz. */
    fun matches(
        a: String,
        b: String,
        prefix: Int,
    ): Boolean = root(canonical(a), prefix) == root(canonical(b), prefix) &&
        canonical(a).isNotEmpty()

    /**
     * Cuánto se pisan dos conjuntos de palabras de contenido: **coeficiente de contención**, no
     * Jaccard. Da 1,00 cuando uno está dentro del otro, que es justo lo que interesa detectar —una
     * respuesta que contiene a otra— y lo que Jaccard diluiría con el tamaño del más grande.
     *
     * Devuelve la proporción y **cuántas raíces** comparten: con una sola raíz común, la proporción
     * de dos respuestas cortas se dispara sin que signifique nada.
     */
    fun overlap(
        a: List<String>,
        b: List<String>,
        prefix: Int,
    ): Pair<Double, Int> {
        val ra = roots(a, prefix)
        val rb = roots(b, prefix)
        if (ra.isEmpty() || rb.isEmpty()) return 0.0 to 0
        val shared = ra.intersect(rb)
        return shared.size.toDouble() / minOf(ra.size, rb.size) to shared.size
    }

    /**
     * Jaccard sobre **todas** las palabras de dos cadenas, funciones incluidas: mide si dos
     * enunciados son la misma plantilla con una palabra cambiada, y ahí las palabras función son
     * precisamente la plantilla.
     */
    fun jaccard(
        a: String,
        b: String,
    ): Double {
        val wa = words(a).toSet()
        val wb = words(b).toSet()
        if (wa.isEmpty() || wb.isEmpty()) return 0.0
        return wa.intersect(wb).size.toDouble() / wa.union(wb).size
    }

    /** La tirada más larga de palabras de contenido seguidas que comparten dos listas. */
    fun longestCommonNgram(
        a: List<String>,
        b: List<String>,
        prefix: Int,
    ): Int {
        if (a.isEmpty() || b.isEmpty()) return 0
        val ra = a.map { root(it, prefix) }
        val rb = b.map { root(it, prefix) }
        var best = 0
        val previous = IntArray(rb.size + 1)
        val current = IntArray(rb.size + 1)
        ra.indices.forEach { i ->
            rb.indices.forEach { j ->
                current[j + 1] = if (ra[i] == rb[j]) previous[j] + 1 else 0
                if (current[j + 1] > best) best = current[j + 1]
            }
            current.copyInto(previous)
            current.fill(0)
        }
        return best
    }

    /**
     * La subcadena literal más larga, en caracteres, que comparten un fragmento y un texto, los dos
     * en forma canónica. Es lo que dice si una opción es el texto copiado: sin signos y sin tildes,
     * «—Sale despacio, y las láminas…» y «sale despacio y las laminas» son la misma cita.
     */
    fun longestLiteralSubstring(
        fragment: String,
        text: String,
    ): Int {
        val a = canonical(fragment)
        val b = canonical(text)
        if (a.isEmpty() || b.isEmpty()) return 0
        var best = 0
        val previous = IntArray(b.length + 1)
        val current = IntArray(b.length + 1)
        a.indices.forEach { i ->
            b.indices.forEach { j ->
                current[j + 1] = if (a[i] == b[j]) previous[j] + 1 else 0
                if (current[j + 1] > best) best = current[j + 1]
            }
            current.copyInto(previous)
            current.fill(0)
        }
        return best
    }

    private val WHITESPACE = Regex("\\s+")
}
