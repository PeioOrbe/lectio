package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.scheduling.TimingReport
import java.time.Clock
import java.time.Instant

/** Una marca de relectura (docs/10 §58c): cuándo, desde el comienzo de la lectura, y en qué página. */
data class RereadMark(
    val atOffsetNanos: Long,
    /** La primera palabra de la página que estaba a la vista: es todo lo que se sabe sin eye tracking. */
    val firstWordOfPage: Int,
)

/** Lo que deja una lectura del modo 1, con o sin marcapasos. */
data class ConventionalReading(
    val startedAt: Instant,
    /** Tiempo de lectura medido con `System.nanoTime` (regla 4): la medida de este modo. */
    val elapsedNanos: Long,
    val words: Int,
    val chars: Int,
    val syllables: Int,
    val marks: List<RereadMark>,
    /** El marcapasos, si lo hubo: a qué velocidad y cómo se temporizó (docs/07 §2.4). */
    val pacer: PacerOutcome?,
)

/** El marcapasos de una lectura del modo 1: su velocidad, lo que llegó a resaltar y su timing. */
data class PacerOutcome(
    val wpm: Int,
    val itemsShown: Int,
    val nominalNanosShown: Long,
    val timing: TimingReport,
    /**
     * Su línea temporal y lo que registró, para las muestras de timing (docs/03 §2.4). Si el
     * marcapasos deja la sesión fuera del análisis, es lo que dice por qué.
     */
    val timeline: PacerTimeline? = null,
)

/** Lo que hace falta para muestrear el timing del marcapasos igual que el del lector. */
class PacerTimeline(
    val items: RsvpItems,
    val recorder: TimingRecorder,
    val anchors: AnchorTrace,
)

/**
 * Guarda la lectura del modo 1 como **un bloque** (docs/03 §2.4), con sus marcas de relectura.
 *
 * Hasta la fase 4 el modo 1 no guardaba bloques: solo cerraba la sesión con palabras y tiempo. Con
 * las marcas de §58c hace falta, porque `interaction_event` cuelga de un bloque. Lo que dice cada
 * columna de ese bloque, y por qué:
 *
 * - **Las palabras, el tiempo y el WPM son los del lector**, los mismos que la sesión: el marcapasos
 *   se puede seguir o ignorar (docs/07 §2.4), así que lo que mide este modo es cuánto tardó quien lee,
 *   no lo que avanzó el resalte.
 * - **Sin marcapasos, el timing no existe**, y se guarda así: velocidad pedida 0, ningún evento
 *   medido y `timingValid` verdadero, porque no hubo presentación que pudiera salir mal. Es el mismo
 *   criterio que los centinelas de la fase 3: lo que no se midió no se hace pasar por medido.
 * - **Con marcapasos**, la velocidad pedida es la suya y el timing es el de su resalte, que se
 *   temporiza con la misma línea temporal que el RSVP y se puede auditar igual.
 * - **Las marcas no suman a los retrocesos** ([SessionProgress.count] explica por qué).
 * - **Un segmento, el 0**, siempre: las marcas lo nombran (`segmentIndex = 0`), y sin su fila
 *   apuntaban a un tramo que no existía. Con marcapasos lleva además sus muestras de timing, las
 *   mismas que el lector ([presentationSamples]); sin él no hay nada que muestrear (auditoría de
 *   datos de la fase 4).
 */
class RecordConventionalBlock(
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        session: SessionRecord,
        reading: ConventionalReading,
        mode: ReadingMode,
    ): SessionRecord {
        val blockId = ids.newId()
        val pacer = reading.pacer
        val block = BlockRecord(
            id = blockId,
            sessionId = session.id,
            orderIndex = 0,
            kind = BlockKind.REAL_TEXT,
            mode = mode,
            startedAt = reading.startedAt,
            endedAt = clock.instant(),
            nominalWpm = pacer?.wpm ?: NO_REQUESTED_SPEED,
            achievedWpm = RecordBlock.wpm(reading.words, reading.elapsedNanos),
            wordsPresented = reading.words,
            charsPresented = reading.chars,
            syllablesPresented = reading.syllables,
            itemsPresented = pacer?.itemsShown ?: 0,
            activeMillis = reading.elapsedNanos / RecordBlock.NANOS_PER_MILLI,
            nominalMillis = (pacer?.nominalNanosShown ?: 0L) / RecordBlock.NANOS_PER_MILLI,
            backtrackCount = 0,
            timingErrorMeanNanos = pacer?.timing?.meanAbsErrorNanos ?: 0L,
            timingJitterP95Nanos = pacer?.timing?.p95AbsErrorNanos ?: 0L,
            timingValid = pacer?.timing?.timingValid ?: true,
            timingErrorSignedNanos = pacer?.timing?.meanSignedErrorNanos ?: 0L,
            timingEventCount = pacer?.timing?.eventCount ?: 0,
            comprehension = null,
            comprehensionCorrected = null,
            accuracy = null,
            startWordIndex = if (reading.words > 0) 0 else NO_WORD,
            endWordIndex = reading.words - 1,
        )
        val events = reading.marks.map {
            InteractionRecord(
                blockId = blockId,
                segmentIndex = 0,
                atOffsetNanos = it.atOffsetNanos,
                type = InteractionType.REREAD_MARK,
                wordIndex = it.firstWordOfPage,
                valueAfter = null,
            )
        }
        val updated = session.inheriting(block, reading)
        val segment = segmentOf(blockId, block, reading.words)
        val samples = pacer?.timeline?.let {
            presentationSamples(blockId, it.items, it.recorder, it.anchors, session.config.timingSampleRate)
        }.orEmpty()
        sessions.saveBlock(updated, block, segments = listOf(segment), samples = samples, events = events)
        return updated
    }

    /** El único segmento del bloque, el 0: el que nombran las marcas. */
    private fun segmentOf(
        blockId: String,
        block: BlockRecord,
        words: Int,
    ) = BlockSegmentRecord(
        blockId = blockId,
        segmentIndex = 0,
        nominalWpm = block.nominalWpm,
        startItem = 0,
        wordsPresented = words,
        activeMillis = block.activeMillis,
        nominalMillis = block.nominalMillis,
        timingErrorMeanNanos = block.timingErrorMeanNanos,
        timingJitterP95Nanos = block.timingJitterP95Nanos,
    )

    /**
     * La sesión dice lo mismo que su único bloque: la velocidad pedida (0 sin marcapasos) y, con él,
     * su timing. Si no lo heredara, una lectura con el marcapasos a saltos pasaría por válida y
     * entraría en el análisis (revisión de E).
     */
    private fun SessionRecord.inheriting(
        block: BlockRecord,
        reading: ConventionalReading,
    ) = copy(
        nominalWpm = block.nominalWpm,
        wordsPresented = reading.words,
        charsPresented = reading.chars,
        syllablesPresented = reading.syllables,
        activeMillis = block.activeMillis,
        nominalMillis = block.nominalMillis,
        achievedWpm = block.achievedWpm,
        timingJitterP95Nanos = block.timingJitterP95Nanos,
        timingValid = block.timingValid,
    )

    private companion object {
        /** El modo 1 sin marcapasos no pide ninguna velocidad: la pone quien lee. */
        const val NO_REQUESTED_SPEED = 0
        const val NO_WORD = -1
    }
}
