package app.lectio.engine.rsvp

import app.lectio.core.model.ChunkingDefaults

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
        override val id: String = ChunkingDefaults.TIMING_PROPORTIONAL
    }

    /**
     * `msGrupo = a + b · caracteres`, la recomendada (docs/10 §48b). [fixedCostMillis] es la `a`:
     * lo que cuesta que el grupo aparezca, independientemente de lo que traiga dentro. La `b` no
     * se configura —se resuelve para que el bloque cuadre con el WPM pedido (ver [RsvpPlan])—,
     * que es precisamente lo que hace comparables el modo agrupado y el palabra a palabra al mismo
     * WPM nominal, como exige el experimento D.
     */
    data class FixedPlusLinear(val fixedCostMillis: Int = DEFAULT_FIXED_COST_MILLIS) : ChunkTiming {
        init {
            require(fixedCostMillis >= 0) { "el coste fijo de aparición no puede ser negativo: $fixedCostMillis" }
        }

        override val id: String = ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR
    }

    companion object {
        /**
         * 80 ms (docs/10 §49b). Es del orden de una fijación de lectura normal (~200–250 ms,
         * docs/01 §1) descontando lo que cuesta el contenido, y es 🟦 una conjetura: §49d deja
         * estimarlo de los propios datos del usuario a partir de la fase 7.
         */
        const val DEFAULT_FIXED_COST_MILLIS: Int = 80

        /** La temporización cuyo identificador es [id], o null si no se reconoce. */
        fun byId(id: String): ChunkTiming? = when (id) {
            ChunkingDefaults.TIMING_PROPORTIONAL -> Proportional
            ChunkingDefaults.TIMING_FIXED_PLUS_LINEAR -> FixedPlusLinear()
            else -> null
        }
    }
}

/**
 * Cómo quedó resuelta la temporización de un bloque agrupado: lo que permite responder, dos años
 * después, por qué aquel grupo duró lo que duró.
 *
 * **No se guarda en ninguna tabla, y no hace falta**: es determinista. Sale del texto, del snapshot
 * congelado —la disposición y `chunkTimingId`, que versiona la fórmula—, del WPM y el ítem inicial de
 * cada segmento (`block_segment`) y de los saltos, que abren tramo (`interaction_event`, con la palabra
 * de destino): todo eso se guarda. El análisis de la fase 8 la recalcula con
 * `RsvpPlan.build`; lo que no puede cambiar sin cambiar de identificador es la fórmula (docs/09 §11,
 * G93). Lo encontró la auditoría de datos de la fase 4: este comentario decía que se guardaba.
 */
data class ChunkFit(
    /** La `a` de `msGrupo = a + b·c`, en milisegundos. 0 en [ChunkTiming.Proportional]. */
    val fixedCostMillis: Double,
    /** La `b` resuelta, en milisegundos por carácter. 0 en [ChunkTiming.Proportional]. */
    val linearMillisPerChar: Double,
    /** El factor que escala las duraciones individuales. 1 en [ChunkTiming.FixedPlusLinear]. */
    val scale: Double,
    /**
     * Si la renormalización llegó al WPM pedido. Cuando es `false`, el bloque dura **más** de lo
     * que pedía la velocidad —el coste fijo de aparición no cabía en el presupuesto— y lo que se
     * enseña es el WPM que resulta, junto al pedido (docs/10 §32c): «420 WPM, real 400».
     */
    val exact: Boolean,
)
