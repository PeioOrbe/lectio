package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder

/** Una interacción del lector durante un bloque, antes de saber el id del bloque. */
data class InteractionDraft(
    val segmentIndex: Int,
    /** Desde el inicio del segmento. */
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    val valueAfter: Int? = null,
)

/** Un segmento del bloque (G1 revisado): desde qué ítem y a qué velocidad, y cuándo empezó en tiempo de bloque. */
data class SegmentDraft(
    val index: Int,
    val nominalWpm: Int,
    val startItem: Int,
    val startNanos: Long,
)

/** Qué bloque es: modo y tipo. */
data class BlockSpec(
    val mode: ReadingMode,
    val kind: BlockKind,
)

/** Qué letra se ancló en cada ítem y con qué estrategia, para auditar el ORP (docs/03 §2.4). */
class AnchorTrace(
    /** Por ítem, la letra ancla que se marcó o [OrpResolver.CENTERED]. */
    val indexByItem: IntArray,
    /** Por ítem, la estrategia con que se resolvió; null si se centró. */
    val strategyIdByItem: Array<String?>,
    /** Por ítem, si el ancla se desplazó porque la palabra no cabía (docs/04 §3.2). */
    val relaxedByItem: BooleanArray,
)

/** Lo que deja un bloque de RSVP al cerrarse: qué se presentó y lo que se registró. */
@Suppress("LongParameterList") // es el inventario de lo que deja un bloque: cada cosa, en su sitio
class BlockOutcome(
    val spec: BlockSpec,
    val items: RsvpItems,
    val recorder: TimingRecorder,
    /** Tiempo de bloque, sin pausas. */
    val activeNanos: Long,
    /** En orden; el primero empieza en el ítem inicial del bloque y en 0. */
    val segments: List<SegmentDraft>,
    val interactions: List<InteractionDraft>,
    val anchors: AnchorTrace,
)

/**
 * Cierra un bloque (docs/03 §2.4): calcula sus agregados y los de cada segmento, muestrea el
 * timing, actualiza los de la sesión y lo guarda todo en una transacción. Devuelve la sesión
 * actualizada.
 */
class RecordBlock(
    private val sessions: SessionRepository,
    private val ids: IdSource,
) {
    suspend operator fun invoke(
        session: SessionRecord,
        progress: SessionProgress,
        outcome: BlockOutcome,
    ): SessionRecord {
        val report = outcome.recorder.report()
        val blockId = ids.newId()
        val wordsInBlock = progress.addBlock(
            recorder = outcome.recorder,
            activeNanos = outcome.activeNanos,
            nominalNanos = outcome.recorder.nominalNanosShown(),
            jitterP95Nanos = report.p95AbsErrorNanos,
            valid = report.timingValid,
        )
        outcome.interactions.forEach { progress.count(it.type) }
        val block = blockRecord(blockId, session.id, progress.blockCount - 1, wordsInBlock, outcome)
        val events = outcome.interactions.map {
            InteractionRecord(blockId, it.segmentIndex, it.atOffsetNanos, it.type, it.wordIndex, it.valueAfter)
        }
        val updated = session.withProgress(progress)
        sessions.saveBlock(
            updated,
            block,
            segmentRecords(blockId, outcome),
            sampleRecords(blockId, outcome, session.config.timingSampleRate),
            events,
        )
        return updated
    }

    private fun blockRecord(
        blockId: String,
        sessionId: String,
        orderIndex: Int,
        wordsInBlock: Int,
        outcome: BlockOutcome,
    ): BlockRecord {
        val report = outcome.recorder.report()
        val items = outcome.items
        val shownItems = (0 until items.size).filter { outcome.recorder.wasShown(it) }
        return BlockRecord(
            id = blockId,
            sessionId = sessionId,
            orderIndex = orderIndex,
            kind = outcome.spec.kind,
            mode = outcome.spec.mode,
            nominalWpm = wpm(wordsInBlock, outcome.recorder.nominalNanosShown()).toInt(),
            achievedWpm = wpm(wordsInBlock, outcome.activeNanos),
            wordsPresented = wordsInBlock,
            itemsPresented = shownItems.size,
            activeMillis = outcome.activeNanos / NANOS_PER_MILLI,
            backtrackCount = outcome.interactions.count { it.type == InteractionType.BACK },
            timingErrorMeanNanos = report.meanAbsErrorNanos,
            timingJitterP95Nanos = report.p95AbsErrorNanos,
            comprehension = null,
            comprehensionCorrected = null,
            accuracy = null,
            startWordIndex = shownItems.minOfOrNull { items.wordIndex[it] }?.coerceAtLeast(0) ?: 0,
            endWordIndex = shownItems.maxOfOrNull { items.wordIndex[it] }?.coerceAtLeast(0) ?: 0,
        )
    }

    /** Cada segmento dura hasta que empieza el siguiente; el último, hasta el final del bloque. */
    private fun segmentRecords(
        blockId: String,
        outcome: BlockOutcome,
    ): List<BlockSegmentRecord> = outcome.segments.mapIndexed { i, seg ->
        val end = outcome.segments.getOrNull(i + 1)?.startNanos ?: outcome.activeNanos
        val r = outcome.recorder.report(seg.index)
        BlockSegmentRecord(
            blockId = blockId,
            segmentIndex = seg.index,
            nominalWpm = seg.nominalWpm,
            startItem = seg.startItem,
            activeMillis = (end - seg.startNanos) / NANOS_PER_MILLI,
            timingErrorMeanNanos = r.meanAbsErrorNanos,
            timingJitterP95Nanos = r.p95AbsErrorNanos,
        )
    }

    private fun sampleRecords(
        blockId: String,
        outcome: BlockOutcome,
        sampleRate: Int,
    ): List<PresentationSampleRecord> {
        val items = outcome.items
        return outcome.recorder.samples(sampleRate).map { s ->
            PresentationSampleRecord(
                blockId = blockId,
                segmentIndex = s.segmentIndex,
                itemIndex = s.item,
                wordIndex = items.wordIndex[s.item],
                itemChars = items.charEnd[s.item] - items.charStart[s.item],
                itemWords = if (items.startsWord(s.item)) 1 else 0,
                nominalDurationNanos = s.nominalDurationNanos,
                actualDurationNanos = s.actualDurationNanos,
                nominalOnsetNanos = s.nominalOnsetNanos,
                onsetOffsetNanos = s.onsetOffsetNanos,
                orpIndex = outcome.anchors.indexByItem[s.item].takeIf { it != OrpResolver.CENTERED },
                orpStrategyId = outcome.anchors.strategyIdByItem[s.item],
                anchorRelaxed = outcome.anchors.relaxedByItem[s.item],
            )
        }
    }

    companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        private const val NANOS_PER_MINUTE = 60_000_000_000.0

        fun wpm(
            words: Int,
            nanos: Long,
        ): Double = if (nanos <= 0L) 0.0 else words * NANOS_PER_MINUTE / nanos

        /** Los agregados de la sesión a partir de lo acumulado hasta ahora. */
        fun SessionRecord.withProgress(progress: SessionProgress): SessionRecord = copy(
            wordsPresented = progress.wordsPresented,
            charsPresented = progress.charsPresented,
            syllablesPresented = progress.syllablesPresented,
            activeMillis = progress.activeNanos / NANOS_PER_MILLI,
            nominalWpm = wpm(progress.wordsPresented, progress.nominalNanos).toInt(),
            achievedWpm = wpm(progress.wordsPresented, progress.activeNanos),
            backtrackCount = progress.backtrackCount,
            pauseCount = progress.pauseCount,
            speedAdjustCount = progress.speedAdjustCount,
            timingValid = progress.timingValid,
            timingJitterP95Nanos = progress.timingJitterP95Nanos,
        )
    }
}
