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
 *
 * Una sesión abierta antes de que `charsPresented` pasara a contar solo letras y cifras
 * ([SessionProgress]) trae la unidad vieja (la longitud del núcleo, guiones y signos internos
 * incluidos) y aquí se repone tal cual, así que al retomarla su fila mezcla las dos unidades. En la
 * base de datos sin publicar solo afecta a las sesiones de la fase 1 del móvil del usuario, y solo si
 * se retoman dentro de los 30 minutos (docs/10 §103d); el desajuste se acepta hasta la fase 3, que es
 * cuando las sesiones cuentan (CLAUDE.md). Queda anotado en docs/03 §2.3 con el commit del cambio.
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
