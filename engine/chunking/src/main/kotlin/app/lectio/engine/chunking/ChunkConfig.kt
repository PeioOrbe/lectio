package app.lectio.engine.chunking

import app.lectio.core.model.FixationLimits

/**
 * Qué grupo se busca (docs/04 §4.2). El ancho va en **píxeles medidos**, no en palabras ni en
 * caracteres (docs/10 §47c): «tres palabras» son nueve caracteres o treinta y cuatro según
 * cuáles, y lo que limita de verdad es el ancho, que es lo que se corresponde con la amplitud
 * perceptiva de docs/01 §1.
 *
 * Por eso el ancho lo mide quien sabe medirlo —la capa de interfaz, con su `TextMeasurer`— y aquí
 * entra como una función. El motor no conoce Compose (regla 1).
 */
data class ChunkConfig(
    /** Ancho al que tiende un grupo. Sale del ancho de pantalla y de las palabras por fijación. */
    val targetPx: Float,
    /** Ancho que no se puede pasar: más allá, el grupo no cabe en el renglón. */
    val maxPx: Float,
    /**
     * Máximo de palabras en un grupo. 6 por decisión de docs/10 §52b: pasar de ahí contradice lo
     * que sabemos de la amplitud perceptiva (docs/01 §1).
     *
     * En el modo de 2 y 3 fijaciones por renglón (docs/04 §4.4) se pasa el número de palabras de
     * la línea, para que una zona de k = 1 quepa entera.
     */
    val maxSpan: Int = MAX_WORDS_PER_FIXATION,
    val cost: ChunkCost = ChunkCost(),
) {
    init {
        require(targetPx > 0f) { "el ancho objetivo tiene que ser positivo: $targetPx" }
        require(maxPx >= targetPx) { "el ancho máximo ($maxPx) no puede quedar por debajo del objetivo ($targetPx)" }
        require(maxSpan >= 1) { "un grupo tiene al menos una palabra: $maxSpan" }
    }

    companion object {
        /**
         * El tope de docs/10 §52b, el mismo que aplica `UserPreferences.coherent()`. Se delega en
         * vez de repetir el 6: dos constantes con el mismo valor se separan en cuanto una cambia.
         */
        const val MAX_WORDS_PER_FIXATION: Int = FixationLimits.MAX_WORDS_PER_FIXATION
    }
}
