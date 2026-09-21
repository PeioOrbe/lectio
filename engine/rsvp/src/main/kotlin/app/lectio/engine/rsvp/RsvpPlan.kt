package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Las duraciones nominales de un bloque a un WPM (docs/04 §2): la disposición de [items] con
 * cada ítem ya medido y el bloque renormalizado desde [normalizedFrom] hasta el final del texto.
 *
 * Las duraciones cubren todos los ítems, también los anteriores a [normalizedFrom], con el
 * mismo factor: si el lector retrocede por delante del comienzo del bloque, esas palabras duran
 * lo mismo que las demás (hueco G1).
 */
class RsvpPlan private constructor(
    val items: RsvpItems,
    val wpm: Int,
    val normalizedFrom: Int,
    /** Duración nominal de cada ítem, en milisegundos y sin redondear. */
    val durationsMillis: DoubleArray,
    /**
     * Cómo se resolvió la temporización de los grupos (docs/04 §4.3), o `null` si la disposición
     * no agrupa. Es lo que permite auditar después qué `b` salió y si el bloque cuadró; no se guarda
     * porque se recalcula igual desde lo guardado ([ChunkFit]).
     */
    val fit: ChunkFit?,
) {
    /** Las duraciones en nanosegundos, para `PresentationScheduler`. El redondeo es de medio nanosegundo. */
    fun durationsNanos(): LongArray = LongArray(durationsMillis.size) {
        (durationsMillis[it] * NANOS_PER_MILLI).roundToLong()
    }

    /**
     * El WPM que resulta de las duraciones nominales de `[from, size)`. Coincide con [wpm] salvo
     * cuando la renormalización no tiene solución exacta ([scaleFactor], [ChunkFit.exact]); es el
     * que se enseña junto al pedido (docs/10 §32c). El WPM real de la sesión es otro: palabras
     * entre tiempo activo medido (docs/04 §2.3).
     */
    fun nominalWpm(from: Int = normalizedFrom): Double {
        var total = 0.0
        for (i in from until items.size) total += durationsMillis[i]
        val words = items.wordCount(from)
        return if (total > 0.0) words * MS_PER_MINUTE / total else wpm.toDouble()
    }

    companion object {
        /**
         * Mide cada ítem de [items] a [wpm], con el modo y los parámetros con que se dispusieron, y
         * renormaliza desde el ítem [from]. Si la disposición agrupa ([RsvpItems.chunkTiming]), el
         * tiempo se reparte con el modelo de docs/04 §4.3 ([grouped]); si no, como siempre: las
         * partes de una palabra partida se reparten su duración por caracteres (hueco G3), las
         * pausas duran lo que dice [pauseMillis], y todo se escala con el mismo factor y se acota.
         */
        fun build(
            tokens: List<Token>,
            items: RsvpItems,
            wpm: Int,
            from: Int = 0,
        ): RsvpPlan {
            require(from in 0..items.size) { "el bloque empieza fuera del texto: $from de ${items.size}" }
            val timing = items.chunkTiming
            if (timing != null) return grouped(tokens, items, wpm, from, timing)

            val mode = items.mode
            val p = items.params
            val raw = DoubleArray(items.size) { i ->
                val token = tokens[items.tokenIndex[i]]
                when (items.kinds[i]) {
                    ItemKind.WORD, ItemKind.SYMBOL -> wordMillis(token, wpm, mode, p)
                    ItemKind.WORD_PART ->
                        wordMillis(token, wpm, mode, p) * (items.charEnd[i] - items.charStart[i]) / token.length
                    ItemKind.SENTENCE_PAUSE, ItemKind.PARAGRAPH_PAUSE -> pauseMillis(token, wpm, mode, p)
                    ItemKind.GROUP -> error("un grupo sin temporización de grupo en el ítem $i")
                }
            }
            val words = items.wordCount(from)
            val k = if (words > 0) scaleFactor(raw, from until items.size, words, wpm, p) else 1.0
            return RsvpPlan(items, wpm, from, scaled(raw, k, wpm, p), fit = null)
        }

        /**
         * El reparto de un bloque agrupado (docs/04 §4.3).
         *
         * **Por qué dura lo mismo que el modo palabra a palabra.** El objetivo es el mismo que en
         * [scaleFactor], `palabras × 60 000 / WPM`, y no depende de cuántos ítems haya: agrupar
         * cambia cómo se reparte el tiempo, no cuánto hay. Esa es la condición del experimento D.
         *
         * **Y cuándo no.** Los dos modos alcanzan ese objetivo en regiones distintas: el palabra a
         * palabra mientras sus ítems quepan en el suelo de 60 ms, y este mientras quepan los costes
         * fijos de aparición. A 900 WPM con grupos de dos, `80 × grupos` puede pasarse del
         * presupuesto aunque el otro modo siga cómodo. Entonces [ChunkFit.exact] es `false` y el
         * bloque sale más lento, nunca más rápido (docs/10 §32c).
         *
         * **Qué se resuelve.** En [ChunkTiming.FixedPlusLinear], la `b`, no un factor sobre el
         * grupo entero: escalar `a + b·c` escalaría también la `a` y el coste fijo dejaría de ser
         * 80 ms. La `b` nunca es negativa: si el coste fijo no cabe se queda en cero, y recortarle
         * tiempo al contenido para cuadrar sería inventarse velocidad. Las pausas conservan su
         * duración, porque doscientos milisegundos de párrafo significan eso. En
         * [ChunkTiming.Proportional] se escala todo por un factor, pausas incluidas, como en el
         * modo palabra a palabra: ahí no hay ningún parámetro con significado propio.
         *
         * **Los topes.** El suelo es el de siempre. El techo de un grupo es `maxFactor × base ×
         * palabras del grupo`: el de una palabra, aplicado a un grupo de seis, lo dejaría más corto
         * que lo que contiene.
         */
        private fun grouped(
            tokens: List<Token>,
            items: RsvpItems,
            wpm: Int,
            from: Int,
            timing: ChunkTiming,
        ): RsvpPlan {
            val shape = GroupShape.of(tokens, items, wpm, timing)
            val target = items.wordCount(from) * baseMillis(wpm)
            val x = if (items.wordCount(from) > 0) shape.solve(from until items.size, target) else shape.neutral
            val durations = DoubleArray(items.size) { shape.duration(it, x) }
            var reached = 0.0
            for (i in from until items.size) reached += durations[i]
            val exact = abs(reached - target) <= TOLERANCE_MILLIS
            val fit = when (timing) {
                is ChunkTiming.FixedPlusLinear ->
                    ChunkFit(timing.fixedCostMillis.toDouble(), linearMillisPerChar = x, scale = 1.0, exact = exact)
                ChunkTiming.Proportional ->
                    ChunkFit(fixedCostMillis = 0.0, linearMillisPerChar = 0.0, scale = x, exact = exact)
            }
            return RsvpPlan(items, wpm, from, durations, fit)
        }

        private const val MS_PER_MINUTE = 60_000.0
        private const val NANOS_PER_MILLI = 1_000_000.0

        /** Medio milisegundo sobre un bloque entero no es una velocidad distinta. */
        private const val TOLERANCE_MILLIS = 0.5
    }
}

/**
 * La duración de cada ítem de una disposición agrupada como `clamp(fijo + x · variable)`, con `x`
 * el parámetro que se resuelve: la `b` en el modelo lineal y el factor de escala en el
 * proporcional. Con `variable ≥ 0` la suma crece con `x`, que es lo que necesita la bisección.
 */
private class GroupShape(
    private val fixed: DoubleArray,
    private val variable: DoubleArray,
    private val floor: Double,
    private val ceiling: DoubleArray,
    /** El valor de `x` que no toca nada, para un tramo sin palabras. */
    val neutral: Double,
) {
    fun duration(
        i: Int,
        x: Double,
    ): Double = (fixed[i] + x * variable[i]).coerceIn(floor, ceiling[i])

    private fun total(
        range: IntRange,
        x: Double,
    ): Double {
        var sum = 0.0
        for (i in range) sum += duration(i, x)
        return sum
    }

    /**
     * El `x` con el que `range` suma [target]. Si ni con `x = 0` se baja de él, 0: no hay solución
     * y el bloque durará de más. Si ni con el techo se llega —no pasa con el techo por palabra
     * contenida, pero sería una configuración rota—, el mayor `x` probado: tampoco hay solución, y
     * el plan lo dirá con `exact = false` en vez de romper la lectura.
     */
    fun solve(
        range: IntRange,
        target: Double,
    ): Double {
        if (total(range, 0.0) >= target) return 0.0
        var hi = 1.0
        var doublings = 0
        while (total(range, hi) < target && doublings < MAX_DOUBLINGS) {
            hi *= 2
            doublings++
        }
        var lo = 0.0
        repeat(BISECTIONS) {
            val mid = (lo + hi) / 2
            if (total(range, mid) < target) lo = mid else hi = mid
        }
        return hi
    }

    companion object {
        fun of(
            tokens: List<Token>,
            items: RsvpItems,
            wpm: Int,
            timing: ChunkTiming,
        ): GroupShape {
            val n = items.size
            val p = items.params
            val mode = items.mode
            val base = baseMillis(wpm)
            val fixed = DoubleArray(n)
            val variable = DoubleArray(n)
            val ceiling = DoubleArray(n)
            val a = (timing as? ChunkTiming.FixedPlusLinear)?.fixedCostMillis?.toDouble()
            for (i in 0 until n) {
                val token = tokens[items.tokenIndex[i]]
                val kind = items.kinds[i]
                ceiling[i] = base * p.maxFactor * maxOf(items.wordsIn[i], 1)
                // la fracción de la palabra que ocupa un trozo; 1 en todo lo demás
                val share = if (kind == ItemKind.WORD_PART) {
                    (items.charEnd[i] - items.charStart[i]).toDouble() / token.length
                } else {
                    1.0
                }
                val pause = kind == ItemKind.SENTENCE_PAUSE || kind == ItemKind.PARAGRAPH_PAUSE
                when {
                    pause && a != null -> fixed[i] = pauseMillis(token, wpm, mode, p)
                    pause -> variable[i] = pauseMillis(token, wpm, mode, p)
                    a != null -> {
                        fixed[i] = a * share
                        variable[i] = items.groupChars[i].toDouble()
                    }
                    else -> variable[i] = individualMillis(tokens, items, i, wpm) * share
                }
            }
            val neutral = if (a != null) 0.0 else 1.0
            return GroupShape(fixed, variable, p.minMs.toDouble(), ceiling, neutral)
        }

        /** La suma de las duraciones individuales de los tokens del ítem, como si se presentaran de uno en uno. */
        private fun individualMillis(
            tokens: List<Token>,
            items: RsvpItems,
            i: Int,
            wpm: Int,
        ): Double {
            var sum = 0.0
            for (t in items.tokenIndex[i] until items.tokenEnd[i]) {
                val token = tokens[t]
                if (token.kind != Token.Kind.PARAGRAPH_BREAK) sum += wordMillis(token, wpm, items.mode, items.params)
            }
            return sum
        }

        /** Las mismas 50 bisecciones que la renormalización de docs/04 §2.3: error despreciable. */
        private const val BISECTIONS = 50

        /** Con el techo por palabra contenida siempre hay solución; el tope es una red, no un plan. */
        private const val MAX_DOUBLINGS = 64
    }
}
