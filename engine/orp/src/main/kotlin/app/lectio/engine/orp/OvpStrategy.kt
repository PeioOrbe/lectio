package app.lectio.engine.orp

import kotlin.math.roundToInt

/**
 * Qué letra de una palabra se alinea con el ancla (docs/04 §3.1). La palabra llega **desnuda**,
 * sin `¿`, `¡`, `«` ni raya: los signos de apertura no desplazan el ancla (docs/10 §45b).
 */
fun interface OvpStrategy {
    /** Índice de carácter (0-based) que se alinea con el ancla. */
    fun anchorIndex(word: String): Int

    companion object {
        /**
         * La estrategia de [id] (uno de [OrpStrategyId]) con los parámetros de [config]. `AB` no es
         * una estrategia por palabra sino una alternancia por frase: la resuelve [OrpResolver].
         */
        fun byId(
            id: String,
            config: OrpConfig,
        ): OvpStrategy = when (id) {
            OrpStrategyId.GEOMETRIC -> Geometric
            OrpStrategyId.LEFT_OF_CENTER -> LeftOfCenter
            OrpStrategyId.PROPORTIONAL -> Proportional(config.proportion)
            OrpStrategyId.CUSTOM -> Custom(config.proportion, config.customOffset, config.customMaxIndex)
            else -> throw IllegalArgumentException("estrategia ORP desconocida: $id")
        }
    }
}

/** Los ids que se guardan en `SessionConfigSnapshot.orpStrategyId` (docs/03 §2.3). No se renombran. */
object OrpStrategyId {
    const val GEOMETRIC = "GEOMETRIC"
    const val LEFT_OF_CENTER = "LEFT_OF_CENTER"
    const val PROPORTIONAL = "PROPORTIONAL"
    const val CUSTOM = "CUSTOM"
    const val AB = "AB"
}

/** 1. Centro geométrico, la condición de control: `floor((n − 1) / 2)`. */
object Geometric : OvpStrategy {
    override fun anchorIndex(word: String): Int = ((word.length - 1) / 2).coerceAtLeast(0)
}

/** 2. Un poco a la izquierda del centro, por tramos: la implementación clásica de las apps tipo Spritz. */
object LeftOfCenter : OvpStrategy {
    @Suppress("MagicNumber") // la tabla de docs/04 §3.1, tramo a tramo
    override fun anchorIndex(word: String): Int = when (word.length) {
        0, 1 -> 0
        in 2..5 -> 1
        in 6..9 -> 2
        in 10..13 -> 3
        else -> 4
    }
}

/** 3. Proporcional a la longitud, continua y sin escalones (docs/10 §40c: la predeterminada). */
class Proportional(
    private val p: Double = DEFAULT_PROPORTION,
    private val maxIndex: Int = DEFAULT_MAX_INDEX,
) : OvpStrategy {
    override fun anchorIndex(word: String): Int = if (word.length <= 1) {
        0 // sin esto, coerceIn(0, -1) lanza una excepción con la cadena vacía
    } else {
        (p * (word.length - 1)).roundToInt().coerceIn(0, minOf(word.length - 1, maxIndex))
    }

    companion object {
        const val DEFAULT_PROPORTION = 0.35
        const val DEFAULT_MAX_INDEX = 5
    }
}

/**
 * 4. Configurable: proporción, desplazamiento fijo y tope. Ignorar los signos iniciales no es
 * opción aquí porque vale para todas (docs/10 §45b): la palabra ya llega sin ellos.
 */
class Custom(
    private val p: Double,
    private val offset: Int,
    private val maxIndex: Int,
) : OvpStrategy {
    override fun anchorIndex(word: String): Int = if (word.length <= 1) {
        0
    } else {
        ((p * (word.length - 1)).roundToInt() + offset).coerceIn(
            0,
            minOf(word.length - 1, maxIndex.coerceAtLeast(0)),
        )
    }
}
