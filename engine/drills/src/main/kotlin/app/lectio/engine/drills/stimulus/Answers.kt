package app.lectio.engine.drills.stimulus

/** Cómo se responde a un ensayo. */
enum class AnswerFormat {
    /** Una de [AnswerSpec.options]; la respuesta es el texto de la opción. */
    CHOICE,

    /** Una posición de la fila, de 1 a n; la respuesta es el número. [AnswerSpec.options] son "1".."n". */
    POSITION,

    /** Se teclea: cifras o letras en orden. Sin opciones. */
    TYPED,

    /** Varias de [AnswerSpec.options]; se acierta con el conjunto exacto. Ver [AnswerSpec.encodeSelection]. */
    MULTI_CHOICE,
}

/**
 * La pregunta de un ensayo: qué se responde, entre qué y qué es lo correcto. `expected` y la
 * respuesta dada son cadenas porque así se guardan (`drill_trial.expected`, `drill_trial.given`).
 *
 * Las opciones no se repiten, y la correcta ocupa una posición sorteada: ni su sitio ni la longitud
 * de las demás la delatan (las falsas se buscan de su misma longitud).
 */
data class AnswerSpec(
    val format: AnswerFormat,
    val expected: String,
    val options: List<String>,
) {
    init {
        require(options.distinct().size == options.size) { "opciones repetidas: $options" }
        when (format) {
            AnswerFormat.CHOICE, AnswerFormat.POSITION ->
                require(expected in options) { "la respuesta correcta no está entre las opciones" }
            AnswerFormat.TYPED -> require(options.isEmpty()) { "una respuesta tecleada no tiene opciones" }
            AnswerFormat.MULTI_CHOICE ->
                require(
                    expected.split(SEPARATOR).all {
                        it in options
                    },
                ) { "la selección correcta no está entre las opciones" }
        }
    }

    /**
     * Si [given] es la respuesta correcta; null (sin respuesta, se acabó el tiempo) es un fallo. Lo
     * tecleado se compara sin espacios y en mayúsculas; una selección, como conjunto.
     */
    fun isCorrect(given: String?): Boolean = when {
        given == null -> false
        format == AnswerFormat.TYPED -> normalizeTyped(given) == expected
        format == AnswerFormat.MULTI_CHOICE -> given.split(SEPARATOR).toSet() == expected.split(SEPARATOR).toSet()
        else -> given == expected
    }

    /**
     * La respuesta de [MULTI_CHOICE][AnswerFormat.MULTI_CHOICE] como se guarda: las opciones
     * elegidas en el orden de [options], separadas por [SEPARATOR].
     */
    fun encodeSelection(selected: Collection<String>): String {
        require(selected.all { it in options }) { "se eligió algo que no era una opción: $selected" }
        return options.filter { it in selected }.joinToString(SEPARATOR)
    }

    /**
     * La probabilidad de acertar al azar (γ): 1/n con n opciones o posiciones; con una selección de
     * k entre n, 1/C(n, k); tecleando, 0.
     */
    val guessRate: Double
        get() = when (format) {
            AnswerFormat.CHOICE, AnswerFormat.POSITION -> 1.0 / options.size
            AnswerFormat.TYPED -> 0.0
            AnswerFormat.MULTI_CHOICE -> 1.0 / binomial(options.size, expected.split(SEPARATOR).size)
        }

    companion object {
        /** Separa las palabras de una selección. Ninguna palabra lo contiene: son solo letras. */
        const val SEPARATOR = "|"

        /** Lo tecleado, sin espacios ni separadores y en mayúsculas. */
        fun normalizeTyped(typed: String): String = typed.filter(Char::isLetterOrDigit).uppercase()

        private fun binomial(
            n: Int,
            k: Int,
        ): Double {
            var result = 1.0
            for (i in 1..k) result = result * (n - k + i) / i
            return result
        }
    }
}

/**
 * Las dos respuestas de la concordancia (docs/04 §8.2), como se guardan (`drill_trial.expected`,
 * `drill_trial.given`): independientes del idioma, que la pantalla traduce a «Sí» y «No».
 */
object AgreementAnswer {
    const val YES = "yes"
    const val NO = "no"
}
