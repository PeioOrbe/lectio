package app.lectio.tools.corpus

/**
 * Lo que el validador encuentra. Un hallazgo dice **qué midió y dónde**; no dice qué hacer, y no
 * dice nunca que un ítem esté bien (docs/06 §2.4: la calidad A la da una persona).
 */
data class Finding(
    /** El identificador de la regla, en mayúsculas: `TRAP_EVIDENCE`, `OPTION_LENGTH`… */
    val rule: String,
    val severity: Severity,
    val scope: Scope,
    /** En español y en una línea: lo que lee quien revisa. */
    val message: String,
    /**
     * La medida que disparó la regla, si la hay: `1,83`, `0,60 con 3 raíces`, `50 caracteres`. Se
     * imprime siempre, también cuando la regla no dispara: un umbral con los números delante se
     * puede recalibrar; uno que solo habla cuando falla es un umbral que nadie revisa.
     */
    val measure: String? = null,
)

enum class Severity {
    /**
     * Defecto demostrable: esquema, identificadores, composición del conjunto, codificación,
     * offsets y contradicciones. Es lo que impide cargar el fichero.
     */
    ERROR,

    /**
     * Lo heurístico: longitud, eco, cita, plantilla, recencia. docs/06 §2.3 dice que el validador
     * «detecta estos patrones por longitud y estructura **y avisa**», así que avisa.
     */
    WARNING,

    /** Medidas que se imprimen disparen o no. */
    INFO,
}

/** A qué se refiere un hallazgo. */
sealed interface Scope {
    /** A la pasada entera: identificadores repetidos entre ficheros, por ejemplo. */
    data object Corpus : Scope

    data class Text(val textId: String) : Scope

    data class Set(
        val textId: String,
        val variant: String,
    ) : Scope

    data class Item(val questionId: String) : Scope

    /** Para ordenar el informe y para leerlo: `div-001-A-3`, `div-001 · A`, `div-001`. */
    fun label(): String = when (this) {
        is Corpus -> "corpus"
        is Text -> textId
        is Set -> "$textId · $variant"
        is Item -> questionId
    }
}
