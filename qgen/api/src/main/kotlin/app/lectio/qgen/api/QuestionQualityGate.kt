package app.lectio.qgen.api

/**
 * Por qué se rechaza un ítem. Se devuelve en vez de un booleano porque el generador local necesita
 * saber cuál falló para intentar otra cosa, y porque un contador por motivo es lo que dice si un
 * generador está roto o si el texto no daba de sí.
 */
enum class Rejection {
    /** Dos opciones iguales: una de las cuatro no es una opción. */
    DUPLICATE_OPTIONS,

    /** La correcta destaca por su longitud, y entonces se responde por la forma y no por el texto. */
    CORRECT_STANDS_OUT,

    /** El enunciado es tan corto que no puede estar preguntando nada concreto. */
    STEM_TOO_SHORT,

    /** Una opción de una o dos letras no compite: reduce el azar real a tres opciones o menos. */
    OPTION_TOO_SHORT,

    /** El enunciado contiene la respuesta tal cual: el ítem se responde solo. */
    STEM_CONTAINS_ANSWER,
}

/**
 * La puerta de calidad de docs/06 §3.3. **Todo ítem generado pasa por aquí antes de mostrarse**, y
 * si tras el filtro no quedan suficientes, el bloque se marca «comprensión no medida» en lugar de
 * enseñar preguntas malas: una sesión sin medida es honesta, una con medida falsa envenena el
 * modelo adaptativo durante semanas.
 *
 * **Los números están duplicados a propósito.** Son los mismos que `Thresholds` en
 * `:tools:corpus-authoring`, que revisa el corpus escrito a mano, pero aquel es una herramienta de
 * consola que el código de producción no puede enlazar (ni debe: valida ficheros, no objetos).
 * Cuando uno cambie hay que mirar el otro, y hay un test que compara los dos valores para que el
 * olvido se note.
 *
 * Dos diferencias respecto al esbozo del documento, las dos declaradas:
 *
 *  1. La razón de longitudes se mira **en los dos sentidos**. El documento solo vigila que la
 *     correcta no sea la más larga, pero una correcta mucho más corta que las otras tres delata
 *     igual, y el informe del piloto lo señala expresamente.
 *  2. Se exige un suelo a la opción más larga ([MIN_LONGEST]) para que la razón signifique algo:
 *     entre opciones de doce y veinte caracteres, un 1,6 no es que una destaque.
 */
object QuestionQualityGate {

    /** docs/06 §3.3 literal: la correcta no puede sacarle esto a la más larga de las demás. */
    const val LENGTH_RATIO = 1.60

    /** Por debajo de esto la razón de longitudes es ruido (`Thresholds.ratioMinLongest`). */
    const val MIN_LONGEST = 25

    /** docs/06 §3.3 literal. */
    const val MIN_STEM_CHARS = 15

    /** docs/06 §3.3 literal. */
    const val MIN_OPTION_CHARS = 2

    /**
     * Suelo para que encontrar la respuesta dentro del enunciado no sea casualidad
     * (`Thresholds.verbatimMinChars`). La coincidencia se exige en frontera de palabra.
     */
    const val MIN_VERBATIM_CHARS = 4

    /** `null` = el ítem pasa. */
    fun reject(q: GeneratedQuestion): Rejection? = when {
        q.options.distinct().size != q.options.size -> Rejection.DUPLICATE_OPTIONS
        q.stem.trim().length < MIN_STEM_CHARS -> Rejection.STEM_TOO_SHORT
        q.options.any { it.trim().length < MIN_OPTION_CHARS } -> Rejection.OPTION_TOO_SHORT
        standsOutByLength(q) -> Rejection.CORRECT_STANDS_OUT
        stemContainsAnswerVerbatim(q) -> Rejection.STEM_CONTAINS_ANSWER
        else -> null
    }

    fun accept(q: GeneratedQuestion): Boolean = reject(q) == null

    /**
     * La correcta destaca por larga o por corta. Se compara contra la más larga y la más corta de
     * **las demás**, no contra la media: lo que delata un ítem es el contraste con su vecina, y
     * una media se come el caso de «tres de veinte y una de cuarenta».
     */
    private fun standsOutByLength(q: GeneratedQuestion): Boolean {
        val lengths = q.options.map { it.trim().length }
        val correct = lengths[q.correctIndex]
        val others = lengths.filterIndexed { i, _ -> i != q.correctIndex }
        val longestOther = others.max()
        val shortestOther = others.min()
        // Sin el suelo, entre opciones cortas cualquier palabra de más dispara la razón.
        val measurable = lengths.max() > MIN_LONGEST && correct > 0 && shortestOther > 0
        if (!measurable) return false

        val tooLong = correct.toDouble() / longestOther >= LENGTH_RATIO
        val tooShort = shortestOther.toDouble() / correct >= LENGTH_RATIO
        return tooLong || tooShort
    }

    /**
     * El enunciado contiene la respuesta tal cual. Se exige frontera de palabra para que «mar» no
     * dispare dentro de «marea». Se ignoran las mayúsculas pero **no las tildes**: en español una
     * tilde distinta suele ser una palabra distinta («practico» y «practicó»), y hacer la vista gorda
     * daría falsos positivos en los ítems de conjugación.
     */
    private fun stemContainsAnswerVerbatim(q: GeneratedQuestion): Boolean {
        val answer = q.correct.trim().lowercase()
        if (answer.length < MIN_VERBATIM_CHARS) return false

        val stem = q.stem.lowercase()
        return generateSequence(stem.indexOf(answer)) { stem.indexOf(answer, it + 1) }
            .takeWhile { it >= 0 }
            .any { !stem.getOrNull(it - 1).isWordChar() && !stem.getOrNull(it + answer.length).isWordChar() }
    }

    private fun Char?.isWordChar(): Boolean = this != null && (isLetterOrDigit() || this == '_')
}

/**
 * Filtra un conjunto por la puerta. Devuelve los aceptados y, para el registro, por qué cayó cada
 * uno de los otros.
 */
fun List<GeneratedQuestion>.throughQualityGate(): Pair<List<GeneratedQuestion>, Map<Rejection, Int>> {
    val rejected = mutableMapOf<Rejection, Int>()
    val accepted = filter { q ->
        val why = QuestionQualityGate.reject(q)
        if (why != null) rejected[why] = (rejected[why] ?: 0) + 1
        why == null
    }
    return accepted to rejected
}
