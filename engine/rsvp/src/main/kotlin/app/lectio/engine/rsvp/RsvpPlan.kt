package app.lectio.engine.rsvp

import app.lectio.engine.tokenizer.Token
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
) {
    /** Las duraciones en nanosegundos, para `PresentationScheduler`. El redondeo es de medio nanosegundo. */
    fun durationsNanos(): LongArray = LongArray(durationsMillis.size) {
        (durationsMillis[it] * NANOS_PER_MILLI).roundToLong()
    }

    /**
     * El WPM que resulta de las duraciones nominales de `[from, size)`. Coincide con [wpm] salvo
     * cuando la renormalización no tiene solución exacta ([scaleFactor]); es el que se enseña
     * junto al pedido (docs/10 §32c). El WPM real de la sesión es otro: palabras entre tiempo
     * activo medido (docs/04 §2.3).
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
         * renormaliza desde el ítem [from]. Las partes de una
         * palabra partida se reparten su duración por caracteres (hueco G3); las pausas duran lo
         * que dice [pauseMillis]. Después todo se escala con el mismo factor y se acota.
         */
        fun build(
            tokens: List<Token>,
            items: RsvpItems,
            wpm: Int,
            from: Int = 0,
        ): RsvpPlan {
            val mode = items.mode
            val p = items.params
            require(from in 0..items.size) { "el bloque empieza fuera del texto: $from de ${items.size}" }
            val raw = DoubleArray(items.size) { i ->
                val token = tokens[items.tokenIndex[i]]
                when (items.kinds[i]) {
                    ItemKind.WORD, ItemKind.SYMBOL -> wordMillis(token, wpm, mode, p)
                    ItemKind.WORD_PART ->
                        wordMillis(token, wpm, mode, p) * (items.charEnd[i] - items.charStart[i]) / token.length
                    ItemKind.SENTENCE_PAUSE, ItemKind.PARAGRAPH_PAUSE -> pauseMillis(token, wpm, mode, p)
                }
            }
            val words = items.wordCount(from)
            val k = if (words > 0) scaleFactor(raw, from until items.size, words, wpm, p) else 1.0
            return RsvpPlan(items, wpm, from, scaled(raw, k, wpm, p))
        }

        private const val MS_PER_MINUTE = 60_000.0
        private const val NANOS_PER_MILLI = 1_000_000.0
    }
}
