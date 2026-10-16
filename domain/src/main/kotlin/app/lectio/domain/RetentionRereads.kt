package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.engine.metrics.RetentionWindows
import java.time.Instant

/*
 * Las sondas de retención **releídas en páginas** (fase 11, G596, decisión del usuario del 16-10-2026).
 *
 * Una sonda diferida pregunta qué queda de una lectura a las 24 h o a los 7 días. Si entre esa lectura y la
 * respuesta el mismo trozo se volvió a leer en el lector cómodo, la respuesta ya no mide solo lo que quedó
 * de aquella lectura: mide también la relectura, y una curva de olvido con esos puntos dentro se aplanaría
 * por algo que no es la memoria de la lectura medida. Por eso esas sondas **no cuentan en la tarjeta de
 * retención, que lo dice** (`LoadRetentionCard`), y en el paquete de investigación van marcadas
 * (`probes.csv`, `reread_in_pages`), donde siguen enteras (P4).
 *
 * **No se guarda nada nuevo**: es un hecho de las sesiones —sus pasos `COMFORT` con su `startedAt` y su
 * trozo—, así que se deduce cada vez, como la contaminación de la línea base, y no puede contradecirlas.
 */

/**
 * Si la sonda [probe] se respondió **después de releer en páginas su trozo**: algún paso del lector cómodo
 * ([ReadingMode.COMFORT]) de [steps] empezó sobre el mismo trozo **después** del fin de la lectura medida por
 * la que pregunta y **antes** de la respuesta (`completedAt`). Una sonda sin responder da false: no hay
 * respuesta que la relectura pudiera ensuciar, y en el censo es una omisión como cualquier otra.
 *
 * - **La lectura medida** es la que encuentra `OpenRetentionProbe`: el paso del fragmento `originBlockId`,
 *   buscado en [blocks], o el paso 0 —el espejo— si la sonda no nombra fragmento, que es el caso de una
 *   sesión de un texto. Si nombra un fragmento que no está en [blocks], o el paso no está en [steps], no se
 *   puede saber qué se leyó y da false: decir «releída» de una sonda cuya lectura no se encuentra sería
 *   inventarlo.
 * - **El fin de esa lectura** es la cita menos el nominal de su ventana (`RetentionWindows`), que es el
 *   origen sobre el que se puso la cita y del que se mide su retraso efectivo; solo si la ventana no tuviera
 *   nominal, el `completedAt` del paso.
 * - **El mismo trozo** es el mismo `segmentId`. Una lectura sin trozo —el texto entero, como se leía en la
 *   fase 1— pregunta por todo el texto, así que cualquier relectura en páginas de ese texto cuenta.
 *
 * [steps] tienen que traer los pasos de la sesión de la sonda y los del lector cómodo, **abiertos o
 * cerrados**: una relectura que se quedó a medias también se leyó. [blocks], los fragmentos de la sesión de
 * la sonda; vacío vale si la sonda no nombra ninguno.
 */
fun rereadInPages(
    probe: RetentionProbeRecord,
    steps: List<SessionStepRecord>,
    blocks: List<BlockRecord>,
): Boolean {
    val answeredAt = probe.completedAt ?: return false
    val reading = measuredReadingOf(probe, steps, blocks)
    val readEnd = reading?.let { readEndOf(probe, it) }
    return reading != null &&
        readEnd != null &&
        steps.any { it.rereadsInPages(reading, after = readEnd, before = answeredAt) }
}

/** Si este paso es una lectura en páginas de lo que leyó [reading] que empezó entre [after] y [before]. */
private fun SessionStepRecord.rereadsInPages(
    reading: SessionStepRecord,
    after: Instant,
    before: Instant,
): Boolean {
    val started = startedAt
    return mode == ReadingMode.COMFORT &&
        started != null &&
        started.isAfter(after) &&
        started.isBefore(before) &&
        readsTheSameAs(reading)
}

/**
 * Los identificadores de las sondas de [probes] que se respondieron después de releer su trozo en páginas
 * ([rereadInPages]), con [steps] —todos los pasos, abiertos o cerrados— y los fragmentos que haga falta
 * pedir a [sessions]. Es lo que usa la tarjeta de retención (`LoadRetentionCard`).
 *
 * Los fragmentos de una sesión solo se piden cuando hacen falta, y una vez por sesión: si ningún paso del
 * lector cómodo empezó entre el fin de la lectura de una sonda y su respuesta ([mayBeRereadInPages]), esa
 * sonda no se releyó, sea del trozo que sea; y una sonda que no nombra fragmento no los necesita. Sin
 * lecturas en páginas no se pide nada, que es el caso de todo el historial anterior a la fase 11.
 */
internal suspend fun rereadInPagesAmong(
    probes: List<RetentionProbeRecord>,
    steps: List<SessionStepRecord>,
    sessions: SessionRepository,
): Set<String> {
    val comfortStarts = steps.filter { it.mode == ReadingMode.COMFORT }.mapNotNull { it.startedAt }
    if (comfortStarts.isEmpty()) return emptySet()
    val blocksBySession = mutableMapOf<String, List<BlockRecord>>()
    return probes
        .filter { probe -> mayBeRereadInPages(probe, comfortStarts) }
        .filter { probe ->
            val blocks = if (probe.originBlockId == null) {
                emptyList()
            } else {
                blocksBySession.getOrPut(probe.originSessionId) { sessions.blocksOf(probe.originSessionId) }
            }
            rereadInPages(probe, steps, blocks)
        }
        .mapTo(mutableSetOf()) { it.id }
}

/**
 * Si **puede** que [probe] se releyera en páginas, mirando solo los instantes de [comfortStarts]: algún
 * paso del lector cómodo empezó entre el fin de su lectura y su respuesta, sea del trozo que sea. Es el
 * filtro barato con el que [rereadInPagesAmong] decide a qué sondas les pide sus fragmentos; no decide
 * nada por sí solo.
 */
private fun mayBeRereadInPages(
    probe: RetentionProbeRecord,
    comfortStarts: List<Instant>,
): Boolean {
    val answeredAt = probe.completedAt ?: return false
    val readEnd = scheduledReadEndOf(probe)
    // sin nominal no se sabe dónde acaba la lectura sin mirar su paso: puede, y lo decide rereadInPages
    return readEnd == null ||
        comfortStarts.any { it.isAfter(readEnd) && it.isBefore(answeredAt) }
}

/**
 * El fin de la lectura por la que pregunta [probe]: la cita menos el nominal de su ventana, que es el origen
 * sobre el que `ScheduleRetention` la puso; null si la ventana no es una cita.
 */
private fun scheduledReadEndOf(probe: RetentionProbeRecord): Instant? =
    RetentionWindows.nominalOf(probe.delayBucket)?.let { probe.scheduledFor.minus(it) }

/** [scheduledReadEndOf] o, si la ventana no tiene nominal, el `completedAt` de [reading]. */
private fun readEndOf(
    probe: RetentionProbeRecord,
    reading: SessionStepRecord,
): Instant? = scheduledReadEndOf(probe) ?: reading.completedAt

/** El paso de lectura por el que pregunta [probe], como lo encuentra `OpenRetentionProbe`; null si no está. */
private fun measuredReadingOf(
    probe: RetentionProbeRecord,
    steps: List<SessionStepRecord>,
    blocks: List<BlockRecord>,
): SessionStepRecord? {
    val blockId = probe.originBlockId
    val stepIndex = if (blockId == null) {
        SessionStepRecord.MIRROR_STEP
    } else {
        blocks.firstOrNull { it.id == blockId && it.sessionId == probe.originSessionId }?.stepIndex ?: return null
    }
    return steps.firstOrNull { it.sessionId == probe.originSessionId && it.stepIndex == stepIndex }
}

/**
 * Si este paso lee lo mismo que [reading]: su trozo, o su texto si [reading] lo leyó entero, sin trozo. Un
 * paso de [reading] que no nombra ni trozo ni texto —el calentamiento de un plan— no lee nada, y nada lo
 * relee.
 */
private fun SessionStepRecord.readsTheSameAs(reading: SessionStepRecord): Boolean {
    val segment = reading.segmentId
    val text = reading.textId
    return when {
        segment != null -> segmentId == segment
        text != null -> textId == text
        else -> false
    }
}
