package app.lectio.engine.metrics

import app.lectio.core.model.QuestionType

/**
 * Lo que se responde en un ítem, visto desde la medida. No es la fila de la base: aquí solo está
 * lo que entra en el cálculo.
 */
data class ScoredItem(
    val type: QuestionType,
    val isCorrect: Boolean,
    /**
     * La pregunta trampa (docs/06 §3.1 punto 6). **No cuenta en el porcentaje**, ni en el numerador
     * ni en el denominador: no mide comprensión, mide si el lector está adivinando. Sale aparte,
     * en [Comprehension.trapFailed].
     */
    val isTrap: Boolean = false,
)

/**
 * La comprensión de un bloque o de una sesión, en las dos escalas que la app guarda (docs/04 §7.1).
 *
 * Se guardan las dos a propósito: **la bruta es la que se enseña**, porque es la que el usuario
 * entiende y la escala en la que está el objetivo del 85 % (docs/10 §175a y §76b); **la corregida
 * es la que se usa para calcular**, porque con cuatro opciones el 25 % de azar contamina justo el
 * rango que interesa mirar.
 */
data class Comprehension(
    /** 0..1, ponderada por los pesos de los tipos (docs/06 §6). */
    val raw: Double,
    /** 0..1, descontado el azar de 1/k. */
    val corrected: Double,
    /** Ítems que puntuaron: la trampa no está entre ellos. */
    val scoredItems: Int,
    /**
     * La trampa se falló. No baja la nota: es un aviso de que el lector puede estar reconociendo
     * vocabulario en vez de entendiendo, y así aparece en el resumen (docs/06 §3.1).
     */
    val trapFailed: Boolean,
) {
    companion object {
        /**
         * Mide un conjunto de respuestas. Devuelve `null` cuando no hay ni un ítem que puntúe: eso
         * es **«comprensión no medida»**, que es lo que la app dice en vez de inventarse un cero
         * (docs/10 §80b, docs/00 P1). Un cero significaría que el lector no entendió nada.
         */
        fun of(
            items: List<ScoredItem>,
            optionCount: Int,
            weights: Map<QuestionType, Double> = QuestionType.entries.associateWith { it.defaultWeight },
        ): Comprehension? {
            val scored = items.filterNot { it.isTrap }
            val total = scored.sumOf { weights[it.type] ?: it.type.defaultWeight }
            if (scored.isEmpty() || total <= 0.0) return null

            val hit = scored.filter { it.isCorrect }.sumOf { weights[it.type] ?: it.type.defaultWeight }
            val raw = hit / total
            return Comprehension(
                raw = raw,
                corrected = corrected(raw, optionCount),
                scoredItems = scored.size,
                trapFailed = items.any { it.isTrap && !it.isCorrect },
            )
        }
    }
}

/**
 * La comprensión descontado el azar (docs/04 §7.1). Con cuatro opciones, un 60 % bruto es un 47 %
 * corregido, y la diferencia importa justo donde se mide: entre el 60 % y el 80 %.
 *
 * Se recorta a 0 por abajo: por debajo del azar la fórmula da negativo, y una comprensión negativa
 * no significa nada que se pueda interpretar.
 */
fun corrected(
    raw: Double,
    optionCount: Int,
): Double {
    require(optionCount >= 2) { "hacen falta al menos dos opciones para que el azar signifique algo: $optionCount" }
    // Una comprensión no finita no se recorta a cero: es un fallo de quien la calculó, y un cero
    // silencioso sería una medida inventada, que es lo que el proyecto no hace (docs/00 P1). Del
    // dominio no puede venir: [Comprehension.of] devuelve null antes de dividir por cero.
    require(raw.isFinite()) { "la comprensión bruta tiene que ser un número: $raw" }
    val chance = 1.0 / optionCount
    return ((raw - chance) / (1 - chance)).coerceIn(0.0, 1.0)
}
