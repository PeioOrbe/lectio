package app.lectio.engine.difficulty

/*
 * Legibilidad clásica en español (docs/04 §5.1).
 */

private const val SZIGRISZT_BASE = 206.835
private const val SZIGRISZT_SYLLABLES = 62.3

/**
 * Szigriszt-Pazos, escala INFLESZ (validada para el español por Barrio-Cantalejo et al., 2008):
 * `I = 206,835 − 62,3 · (S / P) − (P / F)`, con S sílabas, P palabras y F frases.
 */
fun inflesz(
    syllables: Int,
    words: Int,
    sentences: Int,
): Double? = if (words == 0 || sentences == 0) {
    null
} else {
    SZIGRISZT_BASE - SZIGRISZT_SYLLABLES * syllables / words - words.toDouble() / sentences
}

/** Las cinco franjas de INFLESZ (docs/04 §5.1). */
enum class InfleszLabel {
    VERY_DIFFICULT,
    SOMEWHAT_DIFFICULT,
    NORMAL,
    FAIRLY_EASY,
    VERY_EASY,
    ;

    companion object {
        @Suppress("MagicNumber") // la tabla de docs/04 §5.1, franja a franja
        fun of(index: Double): InfleszLabel = when {
            index < 40 -> VERY_DIFFICULT
            index < 55 -> SOMEWHAT_DIFFICULT
            index < 65 -> NORMAL
            index < 80 -> FAIRLY_EASY
            else -> VERY_EASY
        }
    }
}

private const val HUERTA_BASE = 206.84
private const val HUERTA_SYLLABLES = 60.0
private const val HUERTA_SENTENCE = 1.02

/**
 * Fernández Huerta, **solo como señal secundaria** (docs/04 §5.1): circulan versiones con
 * coeficientes distintos. Esta es la corregida por Law (2011),
 * `L = 206,84 − 60 · (S / P) − 1,02 · (P / F)`, que arregla el signo de la original de 1959, donde
 * más frases por cada cien palabras daban un texto más difícil. Nunca decide nada por sí sola.
 */
fun fernandezHuerta(
    syllables: Int,
    words: Int,
    sentences: Int,
): Double? = if (words == 0 || sentences == 0) {
    null
} else {
    HUERTA_BASE - HUERTA_SYLLABLES * syllables / words - HUERTA_SENTENCE * words / sentences
}
