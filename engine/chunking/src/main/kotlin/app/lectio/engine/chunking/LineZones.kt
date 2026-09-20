package app.lectio.engine.chunking

import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.orp.OvpStrategy
import app.lectio.engine.tokenizer.Token

/**
 * Una zona de fijación dentro de un renglón ya maquetado (docs/04 §4.4).
 */
data class LineZone(
    /** Los tokens de la zona, en índices del texto. */
    val range: IntRange,
    /**
     * Índice de carácter, dentro del texto visible de la zona, de la letra que va sobre el punto de
     * fijación; [OrpResolver.CENTERED] si la zona se marca en su centro. Es lo que dice el punto 3
     * de docs/04 §4.4: la estrategia de ORP aplicada **a la zona tratada como unidad**, o el centro
     * si el ORP está desactivado.
     *
     * Va en caracteres y no en píxeles a propósito: quien mide es la interfaz (regla 1).
     */
    val anchorIndex: Int,
)

/**
 * Parte un renglón **ya maquetado** en zonas de fijación (docs/04 §4.4), que es el modo 5: aquí el
 * texto no se mueve; lo que se mueve es el resalte.
 *
 * A diferencia de la agrupación del modo 4, que trabaja sobre el flujo de palabras, esto trabaja
 * sobre las líneas reales que devolvió el `TextMeasurer`: se parte cada línea en *k* zonas con el
 * mismo coste de [ChunkCost], pero con `targetPx = anchoDeLaLínea / k` y `maxSpan` igual al número
 * de palabras de la línea, para que una zona pueda ocuparla entera.
 *
 * **Con `k = 1` la zona es la línea entera, por construcción y no por coste.** El coste no garantiza
 * exactamente *k* zonas —es un objetivo de ancho, no una cuenta—, y con una coma en mitad del
 * renglón podría salir más barato partirlo en dos. Pero docs/07 §2.3 dice que con una fijación por
 * línea y guía 0 «el modo 5 **es** lectura convencional con marcapasos», y eso solo es cierto si una
 * fijación es de verdad una. Para `k ≥ 2` manda el coste, así que el número de zonas de un renglón
 * puede no ser exactamente *k*: lo que se guarda y se enseña es el valor configurado.
 */
class LineZoner(
    /** La estrategia de ORP, o `null` con el ORP desactivado: entonces la zona se marca al centro. */
    private val strategy: OvpStrategy?,
    private val cost: ChunkCost = ChunkCost(),
    /** Ancho en píxeles del rango de tokens `[start, end)`, medido por la interfaz. */
    private val widthOf: (Int, Int) -> Float,
) {
    /**
     * Las zonas de [line] —un rango de tokens que caben en un renglón de [lineWidthPx] píxeles—
     * repartidas en [fixations] fijaciones. [text] es el original al que apuntan los tokens.
     */
    fun zones(
        text: String,
        tokens: List<Token>,
        line: IntRange,
        lineWidthPx: Float,
        fixations: Int,
    ): List<LineZone> {
        require(fixations in MIN_FIXATIONS_PER_LINE..MAX_FIXATIONS_PER_LINE) {
            "fijaciones por línea fuera de $MIN_FIXATIONS_PER_LINE..$MAX_FIXATIONS_PER_LINE: $fixations"
        }
        if (line.isEmpty()) return emptyList()

        val ranges = if (fixations == 1) listOf(line) else split(tokens, line, lineWidthPx, fixations)
        return ranges.map { LineZone(it, anchorOf(text, tokens, it)) }
    }

    private fun split(
        tokens: List<Token>,
        line: IntRange,
        lineWidthPx: Float,
        fixations: Int,
    ): List<IntRange> {
        val words = tokens.wordsIn(line).coerceAtLeast(1)
        val config = ChunkConfig(
            targetPx = lineWidthPx / fixations,
            // Una zona nunca puede pasarse del renglón, pero tampoco hay nada más ancho donde
            // meterla: el máximo es la línea entera.
            maxPx = lineWidthPx,
            maxSpan = words,
            cost = cost,
        )
        return Chunker(config, widthOf).chunk(tokens, line)
    }

    /**
     * Dónde mirar dentro de la zona: la estrategia de ORP aplicada al texto visible de la zona como
     * si fuera una sola palabra (docs/04 §4.4, punto 3), o el centro si no hay estrategia.
     */
    private fun anchorOf(
        text: String,
        tokens: List<Token>,
        range: IntRange,
    ): Int {
        val visible = visibleText(text, tokens, range)
        return if (strategy == null || visible.isEmpty()) OrpResolver.CENTERED else strategy.anchorIndex(visible)
    }

    /** Lo que se ve de la zona: los tokens con sus signos, separados por un espacio. */
    private fun visibleText(
        text: String,
        tokens: List<Token>,
        range: IntRange,
    ): String = range
        .asSequence()
        .map { tokens[it] }
        .filter { it.kind != Token.Kind.PARAGRAPH_BREAK }
        .joinToString(" ") { it.display(text) }

    companion object {
        /**
         * Tres fijaciones por renglón es donde empieza la progresión de docs/04 §4.4; más que eso
         * dejaría zonas de dos palabras en un móvil vertical y no es lo que propone el método.
         */
        const val MAX_FIXATIONS_PER_LINE: Int = 3

        /**
         * Una fijación por renglón. docs/10 §53b la deja solo «si la comprensión aguanta»: la
         * progresión normal es 3 → 2, y bajar a 1 lo propone el adaptativo, que es de la fase 5.
         */
        const val MIN_FIXATIONS_PER_LINE: Int = 1
    }
}
