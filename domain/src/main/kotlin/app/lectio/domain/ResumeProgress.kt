package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord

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
 *
 * Es la de una sesión de un texto, cuyos bloques son todos de su paso 0. La de un paso de una sesión
 * con plan es [restoreStep].
 *
 * Una sesión cuyo primer fragmento con palabras empieza en N > 0 es una **continuación** (fase 9): la
 * de «Seguir leyendo» otro día, la de G12 o la de un cambio de refresco (G18). Al abrirse heredó como
 * vistas las palabras 0..N−1 sin contarlas (`markSeen`), y aquí se heredan igual: sin ellas, la
 * continuación retomada dentro de los 30 minutos no podría llegar nunca a ver el trozo entero, y no
 * quedaría terminada ([SessionLifecycle.finish] con `continuedToEnd`). Una sesión que empezó en 0 no
 * cambia. Los fragmentos sin palabra (`RecordBlock.NO_WORD`) no dicen dónde empezó y no cuentan.
 *
 * Un fragmento guarda solo sus extremos, así que aquí se marcan vistas todas las palabras de entre
 * ellos, también las que un salto hacia delante (→) dejó sin ver. Por dónde seguir no cambia por eso,
 * pero la lectura ya no se puede dar por completa: si los extremos marcan más palabras de las que la
 * fila dice que se vieron —las heredadas más `session.wordsPresented`—, el progreso lo anota y
 * [SessionProgress.sawEverything] queda en false (G18, `SessionProgress.noteRestoredCoverage`). Sin
 * esto, la misma lectura con un salto salía incompleta en memoria y completa si el sistema mataba el
 * proceso entre medias.
 */
fun SessionProgress.restore(
    session: SessionRecord,
    blocks: List<BlockRecord>,
): Int {
    val inherited = continuationStartOf(blocks) ?: 0
    if (inherited > 0) markSeen(0, inherited - 1)
    blocks.forEach { markSeen(it.startWordIndex, it.endWordIndex) }
    noteRestoredCoverage(counted = inherited + session.wordsPresented, fragments = blocks)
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
    return nextWordAfter(blocks, wordCount)
}

/**
 * Reconstruye el progreso de **un paso** de lectura de una sesión con plan que se retoma
 * (docs/02 §4): el progreso es del texto del paso, así que solo cuentan los
 * fragmentos de ese paso —los de [fragments] que no lo sean se ignoran— y los recuentos son los del
 * paso, no los de la sesión, que suma varios textos. Marcar vistas las palabras de otro paso sería
 * marcar palabras de otro trozo con los índices de este.
 *
 * Las pausas y los cambios de velocidad empiezan en cero: el paso no los guarda (docs/03 §2.4), y
 * `RecordStepBlock` los suma a la sesión fragmento a fragmento, desde los eventos de cada uno.
 * Devuelve la palabra por la que seguir, como [restore], y anota igual que él el salto que los extremos
 * de los fragmentos esconden, contra `step.wordsPresented` (un paso nunca continúa otra lectura).
 */
fun SessionProgress.restoreStep(
    step: SessionStepRecord,
    fragments: List<BlockRecord>,
): Int {
    val own = fragments.filter { it.sessionId == step.sessionId && it.stepIndex == step.stepIndex }
    own.forEach { markSeen(it.startWordIndex, it.endWordIndex) }
    noteRestoredCoverage(counted = step.wordsPresented, fragments = own)
    restoreAggregates(
        ProgressAggregates(
            activeNanos = step.activeMillis * RecordBlock.NANOS_PER_MILLI,
            words = step.wordsPresented,
            chars = step.charsPresented,
            syllables = step.syllablesPresented,
            nominalWpm = step.nominalWpm,
            weightNanos = step.nominalMillis * RecordBlock.NANOS_PER_MILLI,
            backtracks = step.backtrackCount,
            pauses = 0,
            speedAdjusts = 0,
            blocks = own.size,
            timingValid = step.timingValid,
            jitterP95Nanos = step.timingJitterP95Nanos,
        ),
    )
    return nextWordAfter(own, wordCount)
}

/**
 * Dónde empezó una **continuación** (fase 9): la primera palabra del primer fragmento de [blocks] (por
 * `orderIndex`) que llegó a ver alguna, si es mayor que 0; null si la lectura empezó en 0 o si ningún
 * fragmento vio nada. Un fragmento guarda la menor palabra que vio (`RecordBlock`), así que un
 * retroceso dentro del primero lo acerca a 0 y la herencia es menor, nunca de palabras que no se
 * saltaron. Es lo que [restore] hereda como visto, y lo que el lector toma como palabra de partida
 * de una sesión que retoma (`?: 0`).
 */
fun continuationStartOf(blocks: List<BlockRecord>): Int? = blocks
    .filter { it.startWordIndex >= 0 }
    .minByOrNull { it.orderIndex }
    ?.startWordIndex
    ?.takeIf { it > 0 }

/**
 * La palabra por la que sigue una lectura que se retoma: la siguiente a la mayor que llegó a verse
 * en [blocks], dentro del texto de [wordCount] palabras; 0 sin bloques.
 */
internal fun nextWordAfter(
    blocks: List<BlockRecord>,
    wordCount: Int,
): Int {
    val next = blocks.maxOfOrNull { it.endWordIndex + 1 } ?: 0
    return next.coerceIn(0, (wordCount - 1).coerceAtLeast(0))
}
