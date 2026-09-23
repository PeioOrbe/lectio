package app.lectio.engine.drills.stimulus

/**
 * Las palabras de las que salen los estímulos, con el identificador que se guarda junto a la semilla
 * (`drill_result.wordPoolId`): la semilla sola no reproduce nada si la lista cambia. La lista viene
 * de fuera —de la de frecuencias (P7), a través de la capa de datos— y su orden cuenta: los sorteos
 * eligen por posición.
 *
 * Solo se usan las palabras de letras y en minúsculas, sin repetir y en el orden dado: una cifra, un
 * guion o una mayúscula inicial harían distinta una palabra por algo que no es lo que se mide.
 */
class WordPool(
    val id: String,
    words: List<String>,
) {
    init {
        require(id.isNotBlank()) { "un conjunto de palabras sin identificador" }
    }

    /** Las palabras utilizables, en el orden dado. */
    val words: List<String> = words.filter(::usable).distinct()

    private val byRange = HashMap<IntRange, List<String>>()

    /** Las palabras con una longitud (en caracteres) dentro de [lengths], en el orden de [words]. */
    fun ofLength(lengths: IntRange): List<String> = byRange.getOrPut(lengths) { words.filter { it.length in lengths } }

    private fun usable(word: String): Boolean =
        word.isNotEmpty() && word.all(Char::isLetter) && word == word.lowercase()
}
