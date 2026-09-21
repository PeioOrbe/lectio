package app.lectio.engine.chunking

/**
 * Los pesos con que se juzga un grupo candidato (docs/04 §4.2). Un `chunked(N)` ingenuo produce
 * grupos horribles —`["y una", "buena capacidad", "de"]`—, así que el corte se elige minimizando
 * esta suma sobre el texto entero, no grupo a grupo.
 *
 * Los signos: lo que **penaliza** suma y lo que **premia** resta. Un premio es un coste negativo,
 * no un descuento sobre otra cosa.
 *
 * Ninguno de estos pesos es ajustable desde la interfaz. Si algún día lo fuera, tendría que
 * congelarse en `SessionConfigSnapshot` (regla 6); mientras tanto lo que se congela es la versión
 * del coste, en `chunkingStrategyId`, igual que `difficultyFormulaId` congela la fórmula con que
 * se midió una dificultad.
 */
data class ChunkCost(
    /** Peso de la desviación relativa respecto al ancho objetivo, al cuadrado. */
    val widthWeight: Double = 1.0,
    /**
     * Cortar dejando una palabra funcional al final (`de`, `y`, `la`). Penalización **media**
     * (docs/10 §51b): prohibirlo fuerza cortes peores en otro sitio.
     */
    val functionWordPenalty: Double = 3.0,
    /** Dejar suelta una sola palabra corta. */
    val orphanPenalty: Double = 6.0,
    /** Cortar tras coma o punto es bueno. */
    val punctuationBonus: Double = PUNCTUATION_BONUS,
    /** Cortar al final de párrafo es lo mejor que hay. */
    val paragraphBonus: Double = PARAGRAPH_BONUS,
    /** No cabe en pantalla: casi prohibido. */
    val overflowPenalty: Double = 50.0,
    /**
     * Que un grupo se lleve por delante un final de frase, una vez por cada uno que quede dentro
     * (docs/10 §50b: se permite, penalizado). El final de **párrafo** no tiene peso porque no se
     * cruza nunca: es frontera dura (§50d, [Chunker]).
     *
     * 🟦 El valor es una conjetura de esta fase: docs/04 §4.2 no lo preveía. Se coloca entre la
     * palabra funcional (3,0) y la palabra huérfana (6,0), de forma que un ajuste de ancho muy
     * bueno pueda pagarlo pero un ajuste mediocre no.
     */
    val sentenceCrossPenalty: Double = 4.0,
) {
    init {
        require(widthWeight >= 0.0) { "el peso del ancho no puede ser negativo: $widthWeight" }
        require(functionWordPenalty >= 0.0 && orphanPenalty >= 0.0) { "las penalizaciones suman, no restan" }
        require(sentenceCrossPenalty >= 0.0) { "cruzar una frase penaliza, no premia: $sentenceCrossPenalty" }
        require(overflowPenalty >= 0.0) { "desbordar penaliza: $overflowPenalty" }
        require(punctuationBonus <= 0.0 && paragraphBonus <= 0.0) { "un premio es un coste negativo" }
    }

    /*
     * Los dos premios viven aquí y no en la lista de parámetros por una tontería de herramienta:
     * detekt perdona los números de una declaración de propiedad, pero `-2,5` es una resta sobre
     * `2,5` y deja de serlo. Los valores son los de docs/04 §4.2.
     */
    private companion object {
        const val PUNCTUATION_BONUS: Double = -2.5
        const val PARAGRAPH_BONUS: Double = -8.0
    }
}
