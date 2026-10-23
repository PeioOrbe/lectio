package app.lectio.qgen.local

/**
 * La **forma gramatical** de una palabra, leída en su terminación (docs/06 §3.1, G910). Es lo que un lector
 * ve de un distractor antes de pensar en lo que significa: si es plural, si acaba en *-a* o en *-o*, si es
 * un infinitivo, un participio, un adverbio en *-mente* o un pretérito. Un cloze cuyas cuatro opciones no
 * comparten la forma se responde por la forma —«la ___ pequeña» con «casa», «correr», «hablaba» y
 * «rápidamente» se contesta sin haber leído nada—, así que los distractores se eligen con la misma forma
 * que la palabra oculta.
 *
 * No es un analizador morfológico: dos palabras con la misma etiqueta pueden ser de clases distintas
 * («lugar» y «hablar», las dos *-ar*; «vida» y «salida», las dos *-ida*), y una terminación irregular cae
 * en la casilla de su última letra («tendría» va con los imperfectos en *-ía*). Da igual: la etiqueta no se
 * enseña ni clasifica nada; solo **empareja**, y dos palabras que acaban igual se parecen a la vista aunque
 * el diccionario las separe. Qué clase de palabra cabe en el hueco lo mira [SlotContext], por lo que la
 * palabra tiene a su izquierda en el texto.
 *
 * Las terminaciones con nombre 🟦 son las que marcan clase o tiempo en español sin ambigüedad grave; lo
 * que no casa con ninguna lleva la etiqueta de su plural (*-os*, *-as*, *-es*) o de su última letra.
 */
internal object GrammaticalShape {
    /** Un stem más corto que esto no es una terminación: «dado» no es *-ado*. */
    private const val MIN_STEM = 2

    /** Con menos letras, una *-s* final no es un plural: «mes», «gas». */
    private const val MIN_PLURAL_LENGTH = 4

    /**
     * Las terminaciones con nombre, en el orden en que se prueban: dentro de cada familia la más larga
     * primero, y los tiempos del condicional y del pretérito antes que el imperfecto, con el que comparten
     * final («comería» es *-ería*, no *-ía*).
     */
    private val SUFFIXES: List<String> = listOf(
        "mente",
        "iendo", "yendo", "ando",
        "ciones", "siones", "ción", "sión",
        "dades", "tades", "tudes", "dad", "tad", "tud",
        "mientos", "miento",
        "arían", "erían", "irían", "aría", "ería", "iría",
        "arán", "erán", "irán", "ará", "erá", "irá",
        "ieron", "aron", "ió", "ó",
        "aban", "abas", "aba", "ían", "ías", "ía",
        "ados", "idos", "adas", "idas", "ado", "ido", "ada", "ida",
        "osos", "osas", "oso", "osa",
        "ivos", "ivas", "ivo", "iva",
        "ables", "ibles", "able", "ible",
        "ismos", "istas", "ismo", "ista",
        "ales", "al",
        "ones", "ón",
        "ar", "er", "ir",
    )

    private val PLURAL_TAILS = setOf("os", "as", "es")

    /** Las últimas letras que hacen casilla propia; cualquier otra va a [OTHER]. */
    private const val FINAL_LETTERS = "oaenrldzsáéíóú"

    private const val OTHER = "-?"

    /** La etiqueta de [word]: una terminación con nombre, un plural (`-os`, `-as`, `-es`) o su última letra (`-a`). */
    fun of(word: String): String {
        val lower = word.lowercase()
        val named = SUFFIXES.firstOrNull { lower.length >= it.length + MIN_STEM && lower.endsWith(it) }
        val plural = lower.takeLast(2).takeIf { lower.length >= MIN_PLURAL_LENGTH && it in PLURAL_TAILS }
        val last = lower.lastOrNull()?.takeIf { it in FINAL_LETTERS }
        return named ?: plural?.let { "-$it" } ?: last?.let { "-$it" } ?: OTHER
    }
}
