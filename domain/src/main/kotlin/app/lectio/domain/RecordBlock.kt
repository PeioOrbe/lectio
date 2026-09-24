package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.engine.orp.OrpResolver
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder
import java.time.Clock
import java.time.Instant
import kotlin.math.roundToInt

/** Una interacción del lector durante un bloque, antes de saber el id del bloque. */
data class InteractionDraft(
    val segmentIndex: Int,
    /** Desde el inicio del segmento. */
    val atOffsetNanos: Long,
    val type: InteractionType,
    val wordIndex: Int,
    /** WPM resultante en SPEED_UP/DOWN; palabra de destino en BACK, FORWARD y RESTART; null en pausa y reanudación. */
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
    /** Reloj de pared al abrir el bloque. */
    val startedAt: Instant,
    /** Tiempo de bloque, sin pausas. */
    val activeNanos: Long,
    /** En orden; el primero empieza en el ítem inicial del bloque y en 0. */
    val segments: List<SegmentDraft>,
    val interactions: List<InteractionDraft>,
    val anchors: AnchorTrace,
    /**
     * El periodo de fotograma **medido** mientras se presentaba (`PresentationClock.framePeriod`), la
     * mediana de los intervalos entre fotogramas; null si no se midió —sin bastantes intervalos, o una
     * lectura que no presenta nada, como el modo 1 sin marcapasos—. Va al fragmento como su propia marca
     * (`session_block.framePeriodNanos`): **no** entra en `timingValid`, que se queda como estaba.
     */
    val framePeriodNanos: Long? = null,
)

/**
 * Cierra un bloque (docs/03 §2.4): calcula sus agregados y los de cada segmento, muestrea el
 * timing, actualiza los de la sesión y lo guarda con [SessionRepository.saveBlock]: todo en una
 * transacción salvo las muestras de timing, que van después y aparte. Devuelve la sesión
 * actualizada. El [clock] es el de pared, para `endedAt`: la presentación no lo toca (regla 4).
 */
class RecordBlock(
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        session: SessionRecord,
        progress: SessionProgress,
        outcome: BlockOutcome,
    ): SessionRecord {
        val report = outcome.recorder.report()
        val blockId = ids.newId()
        val tally = progress.addBlock(
            recorder = outcome.recorder,
            segments = outcome.segments,
            activeNanos = outcome.activeNanos,
            jitterP95Nanos = report.p95AbsErrorNanos,
            valid = report.timingValid,
        )
        outcome.interactions.forEach { progress.count(it.type) }
        val block = outcome.toBlockRecord(
            blockId = blockId,
            sessionId = session.id,
            orderIndex = progress.blockCount - 1,
            tally = tally,
            endedAt = clock.instant(),
            spec = outcome.spec,
        )
        val updated = session.withProgress(progress)
        sessions.saveBlock(
            updated,
            block,
            outcome.segmentRecords(blockId),
            outcome.sampleRecords(blockId, session.config.timingSampleRate),
            outcome.eventRecords(blockId),
        )
        return updated
    }

    companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        private const val NANOS_PER_MINUTE = 60_000_000_000.0

        /** `startWordIndex`/`endWordIndex` de un bloque que no llegó a empezar ninguna palabra. */
        const val NO_WORD = -1

        fun wpm(
            words: Int,
            nanos: Long,
        ): Double = if (nanos <= 0L) 0.0 else words * NANOS_PER_MINUTE / nanos

        /**
         * Tiempo nominal en ms, al más cercano: las duraciones del plan se redondean ítem a ítem
         * a nanos, y su suma queda a unos nanos de la cifra exacta (10 palabras a 300 WPM son
         * 2 000 ms, no 1 999).
         */
        fun roundedMillis(nanos: Long): Long = (nanos + NANOS_PER_MILLI / 2) / NANOS_PER_MILLI

        /**
         * El WPM nominal de un bloque (docs/03 §2.3, «el que se pidió»): la media de los WPM de sus
         * segmentos, ponderada por el tiempo nominal que se mostró con cada uno. Las repeticiones
         * cuentan en el tiempo, no en las palabras, así que no puede salir del rango de lo pedido.
         */
        fun nominalWpmOf(
            recorder: TimingRecorder,
            segments: List<SegmentDraft>,
        ): Int {
            var weighted = 0L
            var weight = 0L
            for (seg in segments) {
                val nanos = recorder.nominalNanosShown(seg.index)
                weighted += seg.nominalWpm * nanos
                weight += nanos
            }
            return if (weight <= 0L) 0 else (weighted.toDouble() / weight).roundToInt()
        }

        /** Los agregados de la sesión a partir de lo acumulado hasta ahora. */
        fun SessionRecord.withProgress(progress: SessionProgress): SessionRecord = copy(
            wordsPresented = progress.wordsPresented,
            charsPresented = progress.charsPresented,
            syllablesPresented = progress.syllablesPresented,
            activeMillis = progress.activeNanos / NANOS_PER_MILLI,
            nominalWpm = progress.nominalWpm,
            nominalMillis = roundedMillis(progress.nominalNanos),
            achievedWpm = wpm(progress.wordsPresented, progress.activeNanos),
            backtrackCount = progress.backtrackCount,
            pauseCount = progress.pauseCount,
            speedAdjustCount = progress.speedAdjustCount,
            timingValid = progress.timingValid,
            timingJitterP95Nanos = progress.timingJitterP95Nanos,
        )
    }
}

/**
 * El fragmento que deja [this] (docs/03 §2.4): sus agregados, su timing y el tramo de palabras que
 * cubrió. Lo comparten [RecordBlock], que guarda el de una sesión de un texto, y [RecordStepBlock],
 * que guarda el de un paso de una sesión con plan con su [stepIndex] y el tipo y el modo del paso
 * ([spec]). [endedAt] es el reloj de pared al cerrarlo: la presentación no lo toca (regla 4).
 */
@Suppress("LongParameterList") // la identidad del fragmento, cada dato con su nombre
internal fun BlockOutcome.toBlockRecord(
    blockId: String,
    sessionId: String,
    orderIndex: Int,
    tally: BlockTally,
    endedAt: Instant,
    spec: BlockSpec,
    stepIndex: Int = SessionStepRecord.MIRROR_STEP,
): BlockRecord {
    val report = recorder.report()
    val shownItems = (0 until items.size).filter { recorder.wasShown(it) }
    // el pasaje son las palabras que empezaron a verse, todas las de cada grupo; un bloque que solo
    // mostró una pausa no cubre ninguna (-1)
    val shownWords = shownItems.flatMap { items.wordsOf(it) }
    return BlockRecord(
        id = blockId,
        sessionId = sessionId,
        orderIndex = orderIndex,
        kind = spec.kind,
        mode = spec.mode,
        startedAt = startedAt,
        endedAt = endedAt,
        nominalWpm = RecordBlock.nominalWpmOf(recorder, segments),
        achievedWpm = RecordBlock.wpm(tally.words, activeNanos),
        wordsPresented = tally.words,
        charsPresented = tally.chars,
        syllablesPresented = tally.syllables,
        itemsPresented = shownItems.size,
        activeMillis = activeNanos / RecordBlock.NANOS_PER_MILLI,
        nominalMillis = RecordBlock.roundedMillis(recorder.nominalNanosShown()),
        backtrackCount = interactions.count { it.type == InteractionType.BACK },
        timingErrorMeanNanos = report.meanAbsErrorNanos,
        timingJitterP95Nanos = report.p95AbsErrorNanos,
        timingValid = report.timingValid,
        timingErrorSignedNanos = report.meanSignedErrorNanos,
        timingEventCount = report.eventCount,
        framePeriodNanos = framePeriodNanos,
        comprehension = null,
        comprehensionCorrected = null,
        accuracy = null,
        startWordIndex = shownWords.minOrNull() ?: RecordBlock.NO_WORD,
        endWordIndex = shownWords.maxOrNull() ?: RecordBlock.NO_WORD,
        stepIndex = stepIndex,
    )
}

/**
 * Los tramos del fragmento. Cada uno dura hasta que empieza el siguiente; el último, hasta el final
 * del bloque. Sus palabras son las distintas cuyo ítem inicial apareció en él: se sacan de todas las
 * apariciones (`samples(1)`), que ya llevan su segmento.
 */
internal fun BlockOutcome.segmentRecords(blockId: String): List<BlockSegmentRecord> {
    // con grupos, cada aparición trae todas las palabras del grupo, no solo la primera
    val wordsBySegment = recorder.samples(1)
        .flatMap { s -> items.wordsOf(s.item).map { w -> s.segmentIndex to w } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, words) -> words.distinct().size }
    return segments.mapIndexed { i, seg ->
        val end = segments.getOrNull(i + 1)?.startNanos ?: activeNanos
        val r = recorder.report(seg.index)
        BlockSegmentRecord(
            blockId = blockId,
            segmentIndex = seg.index,
            nominalWpm = seg.nominalWpm,
            startItem = seg.startItem,
            wordsPresented = wordsBySegment[seg.index] ?: 0,
            activeMillis = (end - seg.startNanos) / RecordBlock.NANOS_PER_MILLI,
            nominalMillis = RecordBlock.roundedMillis(recorder.nominalNanosShown(seg.index)),
            timingErrorMeanNanos = r.meanAbsErrorNanos,
            timingJitterP95Nanos = r.p95AbsErrorNanos,
        )
    }
}

/** Las muestras de timing del fragmento: 1 de cada [sampleRate] ítems y las desviadas ([presentationSamples]). */
internal fun BlockOutcome.sampleRecords(
    blockId: String,
    sampleRate: Int,
): List<PresentationSampleRecord> = presentationSamples(blockId, items, recorder, anchors, sampleRate)

/** Las interacciones del fragmento, ya con su id. */
internal fun BlockOutcome.eventRecords(blockId: String): List<InteractionRecord> = interactions.map {
    InteractionRecord(blockId, it.segmentIndex, it.atOffsetNanos, it.type, it.wordIndex, it.valueAfter)
}

/**
 * Las muestras de timing de un bloque (docs/03 §2.4): cada ítem cuyo índice es múltiplo de
 * [sampleRate] en cada aparición, más todas las que se desviaron. La comparten el lector y el
 * marcapasos del modo 1, que se audita igual.
 */
internal fun presentationSamples(
    blockId: String,
    items: RsvpItems,
    recorder: TimingRecorder,
    anchors: AnchorTrace,
    sampleRate: Int,
): List<PresentationSampleRecord> = recorder.samples(sampleRate).map { s ->
    PresentationSampleRecord(
        blockId = blockId,
        segmentIndex = s.segmentIndex,
        itemIndex = s.item,
        wordIndex = items.wordIndex[s.item],
        itemChars = items.itemChars(s.item),
        // las palabras que empiezan en el ítem: n en un grupo. Un 1 fijo aquí haría que cada
        // muestra de un grupo declarara una palabra, y el análisis de timing por palabra de
        // docs/08 §7 quedaría sesgado sin que ningún test lo notara.
        itemWords = items.wordsIn[s.item],
        nominalDurationNanos = s.nominalDurationNanos,
        // el motor marca con -1 lo que no midió; la fila lo guarda como null
        actualDurationNanos = s.actualDurationNanos.takeIf { it >= 0 },
        nominalOnsetNanos = s.nominalOnsetNanos,
        onsetOffsetNanos = s.onsetOffsetNanos,
        orpIndex = anchors.indexByItem[s.item].takeIf { it != OrpResolver.CENTERED },
        orpStrategyId = anchors.strategyIdByItem[s.item],
        anchorRelaxed = anchors.relaxedByItem[s.item],
    )
}
