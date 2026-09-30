package app.lectio.qgen.remote

/**
 * Por qué cae una pregunta del modelo antes de guardarse, además de los motivos de la puerta de calidad
 * (`Rejection`, docs/06 §3.3). Viaja por su nombre en `ModelDigest.discarded`, y de ahí al `lastError` de
 * la fila de la cola: «no quedó ninguna porque todas marcaban mal la clave» no se arregla igual que «no
 * quedó ninguna porque todas preguntaban una fecha».
 */
internal enum class RemoteRejection {
    /** Sin la forma pedida: no se puede leer, no trae cuatro opciones o la correcta no está entre 0 y 3. */
    MALFORMED,

    /** Un tipo que no es ninguno de los tres que se piden. */
    UNKNOWN_TYPE,

    /** Dos opciones o más con cifras: pregunta por un dato, no por una idea. */
    NUMERIC_OPTIONS,

    /** Tres opciones o más que son nombres propios sueltos. */
    NAME_OPTIONS,

    /** Una pregunta de sí o no, que se acierta la mitad de las veces sin leer. */
    YES_NO,

    /** «Todas las anteriores» o «ninguna de las anteriores». */
    ALL_OR_NONE,

    /** El mismo enunciado que otra pregunta de la misma respuesta. */
    DUPLICATE_STEM,

    /** Una inferencia o una causa cuya cita no aparece en el trozo: puede ser inventada. */
    QUOTE_NOT_FOUND,

    /** La segunda llamada eligió otra opción, o dijo que ninguna o más de una. */
    KEY_MISMATCH,

    /** La segunda llamada no dio una respuesta que se pueda leer. */
    VERIFY_UNUSABLE,
}

/**
 * Lo que el prompt prohíbe y un modelo pequeño escribe igual (docs/10 §146): las formas de pregunta que
 * se aciertan sin haber entendido el texto —un dato, un nombre, un sí o un no, «todas las anteriores»—.
 * La puerta de calidad de docs/06 §3.3 no las ve, porque mira la forma de las opciones y no lo que dicen.
 *
 * Son heurísticas 🟦 (docs/01), sin medir sobre preguntas de verdad:
 *  - Una opción de una sola palabra en mayúscula («Miedo») cuenta como nombre propio, porque sin
 *    diccionario no se distingue de «Madrid». Con tres así, la pregunta cae aunque no preguntara por
 *    nombres; una pregunta de una palabra por opción tampoco suele preguntar por una idea.
 *  - Cualquier cifra cuenta, también la de «el siglo 19»: con dos opciones así la pregunta es de datos.
 */
internal object TriviaFilter {

    /** El primer motivo por el que [options] no se admiten, en el orden de docs/10 §146, o null. */
    fun reject(options: List<String>): RemoteRejection? = when {
        options.count { option -> option.any(Char::isDigit) } >= MIN_NUMERIC_OPTIONS -> RemoteRejection.NUMERIC_OPTIONS
        options.count(::looksLikeName) >= MIN_NAME_OPTIONS -> RemoteRejection.NAME_OPTIONS
        options.any(::isYesOrNo) -> RemoteRejection.YES_NO
        options.any(::isAllOrNone) -> RemoteRejection.ALL_OR_NONE
        else -> null
    }

    /**
     * De una a tres palabras, todas con mayúscula inicial salvo las partículas en minúscula de un nombre
     * («Juan de Mairena»), y al menos una con mayúscula. «La memoria» no lo es: «memoria» no es partícula.
     */
    private fun looksLikeName(option: String): Boolean {
        val words = option.trim().split(WHITESPACE).filter { it.isNotEmpty() }
        val nameLike = words.all { word -> startsUpper(word) || word in NAME_PARTICLES }
        return words.size in NAME_WORDS && nameLike && words.any(::startsUpper)
    }

    private fun startsUpper(word: String): Boolean = word.firstOrNull(Char::isLetter)?.isUpperCase() == true

    /** «Sí», «no», «verdadero», «falso» —o en inglés—, solos o seguidos de una coma («No, porque…»). */
    private fun isYesOrNo(option: String): Boolean {
        val bare = option.trim().lowercase().trim { it in WRAPPING }
        return bare in YES_NO_WORDS || YES_NO_LEAD.containsMatchIn(bare)
    }

    private fun isAllOrNone(option: String): Boolean {
        val lower = option.lowercase()
        return ALL_OR_NONE_ES.containsMatchIn(lower) || ALL_OR_NONE_EN.containsMatchIn(lower)
    }

    private const val MIN_NUMERIC_OPTIONS = 2
    private const val MIN_NAME_OPTIONS = 3
    private val NAME_WORDS = 1..3
    private val WHITESPACE = Regex("""\s+""")
    private val NAME_PARTICLES = setOf("de", "del", "la", "las", "los", "y", "e", "da", "di", "van", "von", "of", "the")
    private const val WRAPPING = ".,;:!¡?¿\"'«»“”"
    private val YES_NO_WORDS = setOf("sí", "si", "no", "verdadero", "falso", "yes", "true", "false")
    private val YES_NO_LEAD = Regex("""^(sí|si|no|yes)\s*,""")
    private val ALL_OR_NONE_ES = Regex("""\b(todas|ninguna)( de)? las (opciones )?anteriores\b""")
    private val ALL_OR_NONE_EN = Regex("""\b(all|none) of the above\b""")
}
