package app.lectio.engine.metrics

import kotlin.math.pow

/**
 * Cómo se combina la velocidad con la comprensión (docs/04 §7.2).
 *
 * La **velocidad efectiva es una métrica interna de esta aplicación**, no una medida reconocida:
 * sirve para comparar tus propias sesiones entre sí, no para compararte con nadie. La pantalla lo
 * dice con esas palabras.
 *
 * Cada sesión congela el [id] de la que usó, así que cambiar de fórmula **recalcula el histórico en
 * vez de invalidarlo**: se puede alternar en el dashboard y comparar las dos.
 */
sealed interface ScoreFormula {
    val id: String

    /**
     * @param wpm el WPM real de la sesión, no el pedido.
     * @param comprehension la comprensión **bruta**: cada fórmula decide si la corrige.
     * @param optionCount la *k* de esa sesión, que es lo que hace repetible la corrección.
     */
    fun effectiveWpm(
        wpm: Double,
        comprehension: Double,
        optionCount: Int,
    ): Double

    /**
     * La del encargo. Simple y legible, y tramposa: `1000 × 0,30 = 300` sigue siendo un número
     * presentable para una sesión en la que no se entendió nada.
     */
    data object Linear : ScoreFormula {
        override val id = LINEAR

        override fun effectiveWpm(
            wpm: Double,
            comprehension: Double,
            optionCount: Int,
        ): Double = wpm * comprehension
    }

    /** La de por defecto (docs/10 §122d): descuenta el azar antes de multiplicar. */
    data object ChanceCorrected : ScoreFormula {
        override val id = CHANCE_CORRECTED

        override fun effectiveWpm(
            wpm: Double,
            comprehension: Double,
            optionCount: Int,
        ): Double = wpm * corrected(comprehension, optionCount)
    }

    /**
     * Penaliza fuerte por debajo del umbral: leer sin entender no cuenta. Disponible en Ajustes
     * (docs/10 §122d), no por defecto: es la más severa y la más difícil de explicar.
     */
    data class Thresholded(
        val floor: Double = DEFAULT_FLOOR,
        val exponent: Double = DEFAULT_EXPONENT,
    ) : ScoreFormula {
        override val id = THRESHOLDED

        override fun effectiveWpm(
            wpm: Double,
            comprehension: Double,
            optionCount: Int,
        ): Double {
            val cc = corrected(comprehension, optionCount)
            return if (cc < floor) wpm * cc * (cc / floor).pow(exponent) else wpm * cc
        }
    }

    companion object {
        const val LINEAR = "linear_v1"
        const val CHANCE_CORRECTED = "chance_corrected_v1"
        const val THRESHOLDED = "thresholded_v1"

        /** Lo que guarda una sesión **sin comprensión medida**: no es una fórmula, es su ausencia. */
        const val NONE = "NONE"

        private const val DEFAULT_FLOOR = 0.70
        private const val DEFAULT_EXPONENT = 2.0

        /**
         * La fórmula que nombra un identificador guardado. Devuelve `null` si no la conoce, y el
         * que llama decide: recalcular el histórico con otra sería cambiar los números de una
         * sesión antigua sin decirlo.
         */
        fun byId(id: String): ScoreFormula? = when (id) {
            LINEAR -> Linear
            CHANCE_CORRECTED -> ChanceCorrected
            THRESHOLDED -> Thresholded()
            else -> null
        }

        /** Las que se pueden elegir en Ajustes → Entrenamiento (docs/07 §9). */
        val SELECTABLE: List<ScoreFormula> = listOf(ChanceCorrected, Thresholded())
    }
}
