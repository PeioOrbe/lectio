package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.scheduling.TimingRecorder

/** Una interacción del lector durante un bloque, antes de saber el id del bloque. */
data class InteractionDraft(
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    val valueAfter: Int? = null,
)

/** Qué bloque es: modo, tipo y la velocidad que se pidió. */
data class BlockSpec(
    val mode: ReadingMode,
    val kind: BlockKind,
    val nominalWpm: Int,
)

/** Qué letra se ancló en cada ítem, para auditar el ORP (docs/03 §2.4). */
class AnchorTrace(
    /** Por ítem, la letra ancla que se marcó o [OrpResolver.CENTERED]. */
    val indexByItem: IntArray,
    /** Por ítem, si el ancla se desplazó porque la palabra no cabía (docs/04 §3.2). */
    val relaxedByItem: BooleanArray,
)

/** Lo que deja un bloque de RSVP al cerrarse: el plan que se presentó y lo que se registró. */
class BlockOutcome(
    val spec: BlockSpec,
    val plan: RsvpPlan,
    val recorder: TimingRecorder,
    /** Tiempo de bloque, sin pausas. */
    val activeNanos: Long,
    val interactions: List<InteractionDraft>,
    val anchors: AnchorTrace,
)

/**
 * Cierra un bloque (docs/03 §2.4): calcula sus agregados, muestrea el timing, actualiza los de la
 * sesión y lo guarda todo en una transacción. Devuelve la sesión actualizada.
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
        val items = outcome.plan.items
        val blockId = ids.newId()
        val wordsInBlock = progress.addBlock(
            recorder = outcome.recorder,
            activeNanos = outcome.activeNanos,
            nominalNanos = nominalNanosShown(outcome),
            jitterP95Nanos = report.p95AbsErrorNanos,
            valid = report.timingValid,
        )
        outcome.interactions.forEach { progress.count(it.type) }

        val shownItems = (0 until items.size).filter { outcome.recorder.wasShown(it) }
        val block = BlockRecord(
            id = blockId,
            sessionId = session.id,
            orderIndex = progress.blockCount - 1,
            kind = outcome.spec.kind,
            mode = outcome.spec.mode,
            nominalWpm = outcome.spec.nominalWpm,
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
        val samples = outcome.recorder.samples(session.config.timingSampleRate).map { s ->
            PresentationSampleRecord(
                blockId = blockId,
                itemIndex = s.item,
                wordIndex = items.wordIndex[s.item],
                itemChars = items.charEnd[s.item] - items.charStart[s.item],
                itemWords = if (items.startsWord(s.item)) 1 else 0,
                nominalDurationNanos = s.nominalDurationNanos,
                actualDurationNanos = s.actualDurationNanos,
                nominalOnsetNanos = s.nominalOnsetNanos,
                onsetOffsetNanos = s.onsetOffsetNanos,
                orpIndex = outcome.anchors.indexByItem[s.item].takeIf { it != OrpResolver.CENTERED },
                anchorRelaxed = outcome.anchors.relaxedByItem[s.item],
            )
        }
        val events = outcome.interactions.map {
            InteractionRecord(blockId, it.atOffsetNanos, it.type, it.wordIndex, it.valueAfter)
        }
        val updated = session.withProgress(progress)
        sessions.saveBlock(updated, block, samples, events)
        return updated
    }

    /** Duración nominal de los ítems que llegaron a verse, para el WPM nominal de la sesión. */
    private fun nominalNanosShown(outcome: BlockOutcome): Long {
        val durations = outcome.plan.durationsNanos()
        var total = 0L
        for (i in durations.indices) if (outcome.recorder.wasShown(i)) total += durations[i]
        return total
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
