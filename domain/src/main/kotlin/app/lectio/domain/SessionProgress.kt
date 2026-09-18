package app.lectio.domain

import app.lectio.core.model.InteractionType
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.Token

/**
 * Lo que una sesión acumula bloque a bloque (docs/03 §2.3): qué palabras llegaron a verse, el
 * tiempo activo, los retrocesos, las pausas y los cambios de velocidad. Releer cuesta tiempo pero
 * no suma palabras (hueco G1): [wordsPresented] cuenta palabras distintas.
 *
 * Vive en el ViewModel del lector mientras dura la sesión; [RecordBlock] lo lee al cerrar cada
 * bloque y [SessionLifecycle.finish] al cerrar la sesión.
 */
class SessionProgress(
    private val tokens: List<Token>,
    private val items: RsvpItems,
) {
    private val words: List<Token> = tokens.filter { it.isWord }
    private val shown = BooleanArray(words.size)

    var activeNanos: Long = 0L
        private set
    var backtrackCount: Int = 0
        private set
    var pauseCount: Int = 0
        private set
    var speedAdjustCount: Int = 0
        private set
    var blockCount: Int = 0
        private set
    var timingValid: Boolean = true
        private set
    var timingJitterP95Nanos: Long = 0L
        private set

    /** Suma de la duración nominal de todo lo presentado: con [wordsPresented] da el WPM nominal de la sesión. */
    var nominalNanos: Long = 0L
        private set

    val wordCount: Int get() = words.size
    val wordsPresented: Int get() = shown.count { it }
    val charsPresented: Int get() = words.indices.filter { shown[it] }.sumOf { words[it].length }
    val syllablesPresented: Int get() = words.indices.filter { shown[it] }.sumOf { words[it].syllables }

    /** Palabras del texto entero que aún no se han visto; -1 si se vieron todas. */
    val firstUnseenWord: Int get() = shown.indexOfFirst { !it }

    /** Índice de la última palabra que se ha visto, o -1. */
    val lastSeenWord: Int get() = shown.indexOfLast { it }

    /** Marca como vistas las palabras [from]..[to], ambas incluidas: para retomar una sesión. */
    fun markSeen(
        from: Int,
        to: Int,
    ) {
        for (w in from.coerceAtLeast(0)..to.coerceAtMost(words.size - 1)) shown[w] = true
    }

    /** Repone los agregados guardados de una sesión que se retoma. */
    fun restoreAggregates(a: ProgressAggregates) {
        activeNanos = a.activeNanos
        nominalNanos = a.nominalNanos
        backtrackCount = a.backtracks
        pauseCount = a.pauses
        speedAdjustCount = a.speedAdjusts
        blockCount = a.blocks
        timingValid = a.timingValid
        timingJitterP95Nanos = a.jitterP95Nanos
    }

    fun count(type: InteractionType) {
        when (type) {
            InteractionType.BACK -> backtrackCount++
            InteractionType.PAUSE -> pauseCount++
            InteractionType.SPEED_UP, InteractionType.SPEED_DOWN -> speedAdjustCount++
            InteractionType.RESUME, InteractionType.FORWARD, InteractionType.RESTART -> Unit
        }
    }

    /** Incorpora un bloque cerrado. Devuelve cuántas palabras distintas vio ese bloque. */
    fun addBlock(
        recorder: TimingRecorder,
        activeNanos: Long,
        nominalNanos: Long,
        jitterP95Nanos: Long,
        valid: Boolean,
    ): Int {
        var newInBlock = 0
        val seenInBlock = BooleanArray(words.size)
        for (i in 0 until items.size) {
            val w = items.wordIndex[i]
            if (w >= 0 && recorder.wasShown(i) && !seenInBlock[w]) {
                seenInBlock[w] = true
                newInBlock++
                shown[w] = true
            }
        }
        this.activeNanos += activeNanos
        this.nominalNanos += nominalNanos
        blockCount++
        timingValid = timingValid && valid
        timingJitterP95Nanos = maxOf(timingJitterP95Nanos, jitterP95Nanos)
        return newInBlock
    }
}

/** Lo acumulado por una sesión, tal como se guardó (docs/03 §2.3). */
data class ProgressAggregates(
    val activeNanos: Long,
    val nominalNanos: Long,
    val backtracks: Int,
    val pauses: Int,
    val speedAdjusts: Int,
    val blocks: Int,
    val timingValid: Boolean,
    val jitterP95Nanos: Long,
)
