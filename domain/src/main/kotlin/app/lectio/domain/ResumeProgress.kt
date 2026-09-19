package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SessionRecord

/**
 * Reconstruye el [SessionProgress] de una sesión que se retoma (docs/10 §103d) a partir de lo
 * que se guardó: los bloques dicen qué tramo de palabras cubrió cada uno (para saber por dónde
 * seguir) y la sesión trae sus recuentos, que se reponen tal cual y no se vuelven a contar. El
 * WPM nominal guardado entra en la media con el tiempo nominal de la sesión como peso, el mismo
 * con que se calculó. Devuelve la palabra por la que seguir: la siguiente a la última que llegó
 * a verse.
 */
fun SessionProgress.restore(
    session: SessionRecord,
    blocks: List<BlockRecord>,
): Int {
    blocks.forEach { markSeen(it.startWordIndex, it.endWordIndex) }
    restoreAggregates(
        ProgressAggregates(
            activeNanos = session.activeMillis * RecordBlock.NANOS_PER_MILLI,
            words = session.wordsPresented,
            chars = session.charsPresented,
            syllables = session.syllablesPresented,
            nominalWpm = session.nominalWpm,
            weightNanos = session.nominalMillis * RecordBlock.NANOS_PER_MILLI,
            backtracks = session.backtrackCount,
            pauses = session.pauseCount,
            speedAdjusts = session.speedAdjustCount,
            blocks = blocks.size,
            timingValid = session.timingValid,
            jitterP95Nanos = session.timingJitterP95Nanos,
        ),
    )
    val next = blocks.maxOfOrNull { it.endWordIndex + 1 } ?: 0
    return next.coerceIn(0, (wordCount - 1).coerceAtLeast(0))
}
