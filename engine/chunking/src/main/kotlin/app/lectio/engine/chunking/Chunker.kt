package app.lectio.engine.chunking

import app.lectio.engine.tokenizer.Token

/**
 * Parte un texto en grupos de fijación por programación dinámica (docs/04 §4.1 y §4.2).
 *
 * El problema: dado un objetivo de ancho, partir el texto en grupos que no rompan palabras, queden
 * cerca del objetivo, prefieran cortar donde el corte es natural y **quepan en el ancho
 * disponible**. Se minimiza el coste de [ChunkCost] sobre el texto entero, no grupo a grupo: por
 * eso un corte malo aquí puede ser el precio de dos buenos más adelante, que es justo lo que un
 * `chunked(N)` ingenuo no sabe hacer.
 *
 * [widthOf] mide en píxeles el rango de tokens `[start, end)` tal y como se pintaría, con sus
 * signos y sus espacios. Lo aporta quien sabe medir —la interfaz, con su `TextMeasurer`—; el
 * motor no conoce Compose (regla 1). Conviene que memoice: se le llama `O(n · maxSpan)` veces.
 *
 * Complejidad `O(n · maxSpan)`, lineal en la práctica. Un capítulo de 10.000 palabras, unos pocos
 * milisegundos.
 *
 * **En qué se aparta del esbozo de docs/04 §4.2**, y por qué:
 *
 * 1. **El final de párrafo es frontera dura** (docs/10 §50d): ningún grupo se lo lleva por
 *    delante. El esbozo solo lo premiaba con [ChunkCost.paragraphBonus], y un premio se puede
 *    pagar; una frontera, no. El premio se conserva para elegir entre cortes que ya son legales.
 * 2. **Cruzar un final de frase penaliza** (§50b), una vez por cada final que quede dentro del
 *    grupo. El esbozo no lo contemplaba: solo premiaba cortar *en* la puntuación.
 * 3. **El salto de párrafo va solo.** Un `PARAGRAPH_BREAK` no se presenta (no tiene ancho ni
 *    letras) y forma su propio grupo, como hace `RsvpItems.layout` al disponer los ítems. Quien
 *    consuma estos rangos lo descarta igual que descarta ese token.
 * 4. **El infinito es `POSITIVE_INFINITY`**, no `MAX_VALUE`: sumarle un coste a `MAX_VALUE` da un
 *    número finito mayor, y un camino imposible podría ganar.
 */
class Chunker(
    private val config: ChunkConfig,
    private val widthOf: (Int, Int) -> Float,
) {
    /**
     * Los grupos de [tokens], en orden y sin huecos: cada token cae en exactamente un rango, y los
     * rangos cubren `0 until tokens.size`. Con la lista vacía, ninguno.
     */
    fun chunk(tokens: List<Token>): List<IntRange> {
        val n = tokens.size
        if (n == 0) return emptyList()

        // best[i] = coste mínimo de partir `0 until i`; from[i] = dónde empieza su último grupo.
        val best = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }
        best[0] = 0.0
        val from = IntArray(n + 1)
        for (end in 1..n) relax(tokens, end, best, from)
        return reconstruct(from, n)
    }

    /** Elige el mejor comienzo para el grupo que termina en [end] y lo deja en [best] y [from]. */
    private fun relax(
        tokens: List<Token>,
        end: Int,
        best: DoubleArray,
        from: IntArray,
    ) {
        // Un salto de párrafo no se presenta: va solo y no admite compañía.
        if (tokens[end - 1].kind == Token.Kind.PARAGRAPH_BREAK) {
            best[end] = best[end - 1]
            from[end] = end - 1
            return
        }

        // Finales de frase que quedan DENTRO del grupo, es decir en `start until end - 1`. Al
        // bajar `start` de uno en uno, el token que entra en ese interior es el propio `start`,
        // así que la cuenta se lleva sola y no hay que recorrer el grupo cada vez.
        var crossings = 0
        for (start in end - 1 downTo maxOf(0, end - config.maxSpan)) {
            if (start < end - 1) {
                val entering = tokens[start]
                // Ni el salto de párrafo ni el final de párrafo pueden quedar dentro del grupo; y
                // como todo comienzo menor también los contendría, aquí se acaba la búsqueda.
                if (entering.kind == Token.Kind.PARAGRAPH_BREAK || entering.isParagraphEnd) return
                if (entering.isSentenceEnd) crossings++
            }
            val total = best[start] + costOf(tokens, start, end, crossings)
            if (total < best[end]) {
                best[end] = total
                from[end] = start
            }
        }
    }

    /**
     * Lo que cuesta presentar `[start, end)` como un grupo, con [crossings] finales de frase
     * dentro. `POSITIVE_INFINITY` en una rama muerta: varias palabras que no caben en el renglón.
     *
     * Una palabra **sola** más ancha que la pantalla sí se admite, penalizada. Si no, `end`
     * quedaría inalcanzable y la reconstrucción devolvería rangos basura.
     */
    private fun costOf(
        tokens: List<Token>,
        start: Int,
        end: Int,
        crossings: Int,
    ): Double {
        val cost = config.cost
        val span = end - start
        val width = widthOf(start, end)
        if (width > config.maxPx && span > 1) return Double.POSITIVE_INFINITY

        val deviation = ((width - config.targetPx) / config.targetPx).toDouble()
        var c = cost.widthWeight * deviation * deviation
        if (width > config.maxPx) c += cost.overflowPenalty

        val last = tokens[end - 1]
        if (last.isFunctionWord) c += cost.functionWordPenalty
        if (span == 1 && last.length <= ORPHAN_CHARS) c += cost.orphanPenalty
        if (last.trailingPunct.isNotEmpty()) c += cost.punctuationBonus
        if (last.isParagraphEnd) c += cost.paragraphBonus
        return c + crossings * cost.sentenceCrossPenalty
    }

    /** Recorre [from] hacia atrás desde [n] hasta 0 y devuelve los rangos en orden. */
    private fun reconstruct(
        from: IntArray,
        n: Int,
    ): List<IntRange> {
        val ranges = ArrayList<IntRange>()
        var end = n
        while (end > 0) {
            val start = from[end]
            check(start < end) { "el camino no avanza en $end: empieza en $start" }
            ranges += start until end
            end = start
        }
        ranges.reverse()
        return ranges
    }

    private companion object {
        /** Una palabra de hasta tres letras sola en su grupo es una huérfana (docs/04 §4.2). */
        const val ORPHAN_CHARS = 3
    }
}

/** Palabras y cifras del grupo [range]: el denominador del WPM de ese grupo (docs/04 §4.3). */
fun List<Token>.wordsIn(range: IntRange): Int = range.count { this[it].isWord }

/**
 * Letras y cifras del grupo [range], sin los signos pegados: es la `c` de `msGrupo = a + b·c`
 * (docs/04 §4.3). Se cuenta el núcleo y no lo que se pinta, para que la coma de `casa,` no
 * alargue el grupo dos veces — ya lo tiene en cuenta [ChunkCost.punctuationBonus] al elegir el
 * corte.
 */
fun List<Token>.charsIn(range: IntRange): Int = range.sumOf { this[it].length }
