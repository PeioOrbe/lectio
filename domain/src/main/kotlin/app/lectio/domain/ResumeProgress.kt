package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SessionRecord

/**
 * Reconstruye el [SessionProgress] de una sesión que se retoma (docs/10 §103d) a partir de lo
 * que se guardó: los bloques dicen qué tramo de palabras cubrió cada uno y los agregados de la
 * sesión, el resto. Devuelve también la palabra por la que seguir: la siguiente a la última que
 * llegó a verse.
 */
fun SessionProgress.restore(
    session: SessionRecord,
    blocks: List<BlockRecord>,
): Int {
    blocks.forEach { markSeen(it.startWordIndex, it.endWordIndex) }
    restoreAggregates(
        ProgressAggregates(
            activeNanos = session.activeMillis * RecordBlock.NANOS_PER_MILLI,
            nominalNanos = if (session.nominalWpm > 0) {
                session.wordsPresented * NANOS_PER_MINUTE / session.nominalWpm
            } else {
                0L
            },
            backtracks = session.backtrackCount,
            pauses = session.pauseCount,
            speedAdjusts = session.speedAdjustCount,
            blocks = blocks.size,
            timingValid = session.timingValid,
            jitterP95Nanos = session.timingJitterP95Nanos,
        ),
    )
    val next = blocks.maxOfOrNull { it.endWordIndex + 1 } ?: 0
    return next.coerceAtMost((wordCount - 1).coerceAtLeast(0))
}

private const val NANOS_PER_MINUTE = 60_000_000_000L
