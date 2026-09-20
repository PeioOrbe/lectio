package app.lectio.engine.chunking

/**
 * Cómo se reparte el tiempo entre los grupos (docs/04 §4.3).
 *
 * La premisa: presentar tres palabras juntas **no** cuesta el triple que presentar una. Hay un
 * coste fijo por que el grupo aparezca —la fijación— y otro variable por lo que contiene. De ahí
 * que la duración no sea `N × msPorPalabra`.
 *
 * Se guarda cuál se usó en `SessionConfigSnapshot.chunkTimingId`: son dos condiciones distintas y
 * mezclarlas en el análisis sería como mezclar dos velocidades.
 */
sealed interface ChunkTiming {
    /** El identificador que viaja congelado en la sesión (docs/03 §2.3). */
    val id: String

    /**
     * `msGrupo = Σ duraciones individuales`. Más lento y más conservador: es la hipótesis de que
     * agrupar no ahorra nada, y sirve para comprobar si el modelo lineal se sostiene.
     */
    data object Proportional : ChunkTiming {
        override val id: String = "PROPORTIONAL"
    }

    /**
     * `msGrupo = a + b · caracteres`, la recomendada (docs/10 §48b). [fixedCostMillis] es la `a`:
     * lo que cuesta que el grupo aparezca, independientemente de lo que traiga dentro. La `b` no
     * se configura —se resuelve para que el bloque cuadre con el WPM pedido (ver [ChunkPlan])—,
     * que es precisamente lo que hace comparables el modo agrupado y el palabra a palabra al mismo
     * WPM nominal, como exige el experimento D.
     */
    data class FixedPlusLinear(val fixedCostMillis: Int = DEFAULT_FIXED_COST_MILLIS) : ChunkTiming {
        init {
            require(fixedCostMillis >= 0) { "el coste fijo de aparición no puede ser negativo: $fixedCostMillis" }
        }

        override val id: String = "FIXED_PLUS_LINEAR"
    }

    companion object {
        /**
         * 80 ms (docs/10 §49b). Es del orden de una fijación de lectura normal (~200–250 ms,
         * docs/01 §1) descontando lo que cuesta el contenido, y es 🟦 una conjetura: §49d deja
         * estimarlo de los propios datos del usuario a partir de la fase 7.
         */
        const val DEFAULT_FIXED_COST_MILLIS: Int = 80

        /** El identificador de quien no agrupa: una palabra por presentación (`wordsPerFixation = 1`). */
        const val NONE_ID: String = "NONE"

        /** La temporización cuyo identificador es [id], o null si no se reconoce. */
        fun byId(id: String): ChunkTiming? = when (id) {
            Proportional.id -> Proportional
            "FIXED_PLUS_LINEAR" -> FixedPlusLinear()
            else -> null
        }
    }
}
