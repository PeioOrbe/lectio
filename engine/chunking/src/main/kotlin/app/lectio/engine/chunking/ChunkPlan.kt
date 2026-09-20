package app.lectio.engine.chunking

import app.lectio.engine.rsvp.NaturalParams
import app.lectio.engine.rsvp.TimingMode
import app.lectio.engine.rsvp.baseMillis
import app.lectio.engine.rsvp.wordMillis
import app.lectio.engine.tokenizer.Token
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * El material ya agrupado que se va a temporizar: el texto original —al que apuntan los offsets de
 * los tokens—, sus tokens y los grupos que eligió el [Chunker]. Van juntos porque por separado no
 * significan nada: un rango sin sus tokens no tiene palabras, y unos tokens sin su texto no tienen
 * letras.
 */
data class ChunkedText(
    val text: String,
    val tokens: List<Token>,
    val chunks: List<IntRange>,
)

/**
 * Cómo quedó resuelta la temporización de un bloque. Se guarda porque es lo que permite responder,
 * dos años después, por qué aquel grupo duró lo que duró.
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

/** Las duraciones nominales de un bloque agrupado (docs/04 §4.3). Lo construye [ChunkTimer]. */
class ChunkPlan internal constructor(
    val wpm: Int,
    val words: Int,
    val timing: ChunkTiming,
    val fit: ChunkFit,
    /** Lo que dura cada grupo, en milisegundos y sin redondear. */
    val groupMillis: DoubleArray,
    /**
     * La pausa que sigue a cada grupo, 0 donde no hay. Son ítems propios, con su punto de fijación
     * y su raya de párrafo (docs/04 §2.2, hueco G2): no se suman al grupo, se presentan aparte.
     */
    val pauseMillis: DoubleArray,
) {
    fun totalMillis(): Double = groupMillis.sum() + pauseMillis.sum()

    /**
     * El WPM que resulta de estas duraciones. Coincide con [wpm] cuando [ChunkFit.exact]; si no,
     * es menor, y es el que se enseña al lado del pedido (docs/10 §32c).
     */
    fun nominalWpm(): Double {
        val total = totalMillis()
        return if (total > 0.0 && words > 0) words * MS_PER_MINUTE / total else wpm.toDouble()
    }

    /** Las duraciones de los grupos en nanosegundos, para `PresentationScheduler`. */
    fun groupNanos(): LongArray = LongArray(groupMillis.size) { (groupMillis[it] * NANOS_PER_MILLI).roundToLong() }

    private companion object {
        const val MS_PER_MINUTE = 60_000.0
        const val NANOS_PER_MILLI = 1_000_000.0
    }
}

/**
 * Reparte el tiempo entre los grupos de un bloque (docs/04 §4.3).
 *
 * ## Por qué el modo 4 y el modo 2 duran lo mismo
 *
 * El experimento D compara la lectura por grupos con la lectura palabra a palabra al mismo WPM
 * nominal, así que los dos bloques tienen que durar lo mismo o la comparación no dice nada.
 *
 * Eso no se consigue afinando una fórmula, sino apuntando al mismo sitio: igual que
 * `Durations.scaleFactor` en `:engine:rsvp`, el objetivo del bloque es `palabras × 60 000 / WPM`,
 * **y no depende de cuántos ítems haya**. Agrupar cambia cómo se reparte el tiempo; no cuánto hay.
 * Por eso la igualdad sale de la definición y no de un ajuste, y por eso vale también cuando el
 * modo 2 mete pausas de frase que el modo 4 no tiene: las pausas mueven el reparto, no el total.
 *
 * **La igualdad tiene una precondición, y conviene decirla.** Los dos modos alcanzan ese objetivo
 * en regiones distintas: el modo 2 mientras sus ítems quepan en el suelo de 60 ms, y este mientras
 * quepan los costes fijos de aparición, `a × grupos`. A 900 WPM con grupos de dos palabras,
 * `80 × G` puede pasarse del presupuesto aunque el modo 2 siga cómodo. Cuando eso pasa,
 * [ChunkFit.exact] es `false` y el bloque sale más lento, nunca más rápido.
 *
 * ## Qué se resuelve, y qué no
 *
 * En [ChunkTiming.FixedPlusLinear] lo que se resuelve es la **`b`**, no un factor de escala sobre
 * el grupo entero. Escalar `a + b·c` escalaría también la `a`, y entonces el coste fijo de
 * aparición dejaría de ser 80 ms y dejaría de significar nada. La `a` se queda quieta y la `b`
 * absorbe lo que haga falta; como `Σ clamp(a + b·c)` crece con `b`, la bisección la encuentra.
 * La `b` **nunca es negativa**: si el coste fijo no cabe, se queda en cero y el bloque dura de más.
 * Recortarle tiempo al contenido para cuadrar sería inventarse velocidad.
 *
 * En [ChunkTiming.Proportional] se escala todo por un factor, como en el modo palabra a palabra:
 * ahí no hay ningún parámetro con significado propio que proteger.
 *
 * ## Los topes
 *
 * El suelo es el mismo de siempre, [NaturalParams.minMs]. El techo **no**: el tope relativo de una
 * palabra (`maxFactor × base`) aplicado a un grupo de seis lo dejaría más corto que las palabras
 * que contiene. Aquí el techo de un grupo es `maxFactor × base × palabras del grupo`, el mismo
 * tope por palabra contenida. Con él `Σ techos ≥ objetivo` siempre, así que el techo no puede ser
 * la causa de que un bloque no cuadre; solo el suelo o el coste fijo.
 */
class ChunkTimer(
    private val timing: ChunkTiming,
    private val mode: TimingMode,
    private val params: NaturalParams,
) {
    /**
     * Mide los grupos de [material] a [wpm].
     *
     * [pauseAfterMillis], si se pasa, es la pausa en bruto que sigue a cada grupo. Conserva su
     * duración y **no se escala**, porque doscientos milisegundos de párrafo significan doscientos
     * milisegundos. Es la diferencia con el modo palabra a palabra, donde la pausa sí se escala con
     * el resto (`Durations.scaled`): allí no hay ningún parámetro fijo que proteger. Si las pausas
     * ya se comen el tiempo del bloque, los grupos se quedan en su coste de aparición y el plan
     * sale con [ChunkFit.exact] a `false`.
     */
    fun plan(
        material: ChunkedText,
        wpm: Int,
        pauseAfterMillis: DoubleArray? = null,
    ): ChunkPlan {
        val (text, tokens, chunks) = material
        require(pauseAfterMillis == null || pauseAfterMillis.size == chunks.size) {
            "una pausa por grupo: ${pauseAfterMillis?.size} para ${chunks.size} grupos"
        }
        val n = chunks.size
        val base = baseMillis(wpm)
        val floor = params.minMs.toDouble()

        val words = IntArray(n) { tokens.wordsIn(chunks[it]) }
        val chars = IntArray(n) { tokens.charsIn(text, chunks[it]) }
        val ceiling = DoubleArray(n) { base * params.maxFactor * maxOf(words[it], 1) }
        val pauses = DoubleArray(n) { i ->
            val raw = pauseAfterMillis?.get(i) ?: 0.0
            if (raw > 0.0) raw.coerceIn(floor, base * params.maxFactor) else 0.0
        }

        val totalWords = words.sum()
        val target = totalWords * base - pauses.sum()
        val shape = shapeOf(material, wpm, chars)
        val solution = solve(target, n, shape, floor, ceiling)
        val groups = DoubleArray(n) { shape(it, solution).coerceIn(floor, ceiling[it]) }

        return ChunkPlan(
            wpm = wpm,
            words = totalWords,
            timing = timing,
            fit = fitOf(solution, exact = abs(groups.sum() - target) <= TOLERANCE_MILLIS),
            groupMillis = groups,
            pauseMillis = pauses,
        )
    }

    /**
     * La forma de la duración de cada grupo en función del parámetro que se resuelve: la `b` en el
     * modelo lineal, el factor de escala en el proporcional. Crece con él en los dos casos, que es
     * lo que la bisección necesita.
     */
    private fun shapeOf(
        material: ChunkedText,
        wpm: Int,
        chars: IntArray,
    ): (Int, Double) -> Double = when (timing) {
        is ChunkTiming.FixedPlusLinear -> linearShape(timing.fixedCostMillis.toDouble(), chars)
        ChunkTiming.Proportional -> proportionalShape(
            DoubleArray(material.chunks.size) { individualMillis(material.tokens, material.chunks[it], wpm) },
        )
    }

    /** La suma de las duraciones individuales del grupo, como si se presentaran una a una. */
    private fun individualMillis(
        tokens: List<Token>,
        range: IntRange,
        wpm: Int,
    ): Double {
        var sum = 0.0
        for (i in range) {
            val token = tokens[i]
            if (token.kind == Token.Kind.PARAGRAPH_BREAK) continue
            sum += wordMillis(token, wpm, mode, params)
        }
        return sum
    }

    private fun fitOf(
        solution: Double,
        exact: Boolean,
    ): ChunkFit = when (timing) {
        is ChunkTiming.FixedPlusLinear ->
            ChunkFit(timing.fixedCostMillis.toDouble(), solution, scale = 1.0, exact = exact)

        ChunkTiming.Proportional ->
            ChunkFit(fixedCostMillis = 0.0, linearMillisPerChar = 0.0, scale = solution, exact = exact)
    }

    private companion object {
        /** `a + b · caracteres`: la `a` se queda quieta y la `b` es lo que se resuelve. */
        fun linearShape(
            fixed: Double,
            chars: IntArray,
        ): (Int, Double) -> Double = { i, b -> fixed + b * chars[i] }

        /** Las duraciones individuales escaladas por un factor, como en el modo palabra a palabra. */
        fun proportionalShape(raw: DoubleArray): (Int, Double) -> Double = { i, k -> raw[i] * k }

        /**
         * El valor del parámetro con el que la suma acotada de los grupos llega a [target]. La
         * suma crece con él, así que la bisección lo encuentra. Devuelve 0 cuando ni con el
         * parámetro a cero se baja de [target]: no hay solución y el bloque durará de más.
         */
        fun solve(
            target: Double,
            n: Int,
            shape: (Int, Double) -> Double,
            floor: Double,
            ceiling: DoubleArray,
        ): Double {
            fun total(x: Double): Double {
                var sum = 0.0
                for (i in 0 until n) sum += shape(i, x).coerceIn(floor, ceiling[i])
                return sum
            }
            if (total(0.0) >= target) return 0.0

            var hi = 1.0
            var doublings = 0
            while (total(hi) < target && doublings < MAX_DOUBLINGS) {
                hi *= 2
                doublings++
            }
            check(total(hi) >= target) {
                "el techo de los grupos no alcanza $target ms: ${total(hi)} ms con el parámetro en $hi"
            }

            var lo = 0.0
            repeat(BISECTIONS) {
                val mid = (lo + hi) / 2
                if (total(mid) < target) lo = mid else hi = mid
            }
            return hi
        }

        /** Las mismas 50 bisecciones que la renormalización de docs/04 §2.3: error despreciable. */
        const val BISECTIONS = 50

        /** Con el techo por palabra contenida siempre hay solución; el tope es una red, no un plan. */
        const val MAX_DOUBLINGS = 64

        /** Medio milisegundo sobre un bloque entero no es una velocidad distinta. */
        const val TOLERANCE_MILLIS = 0.5
    }
}
