package app.lectio.feature.reader.block

import app.lectio.core.model.InteractionType
import app.lectio.domain.InteractionDraft
import app.lectio.domain.SegmentDraft
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.rsvp.RsvpPlan
import app.lectio.engine.scheduling.FrameIntervals
import app.lectio.engine.scheduling.PresentationClock
import app.lectio.engine.scheduling.PresentationScheduler
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.tokenizer.Token
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Los objetos de motor de un bloque en curso: el plan a la velocidad vigente, el planificador del
 * tramo actual, el registro del timing y el reloj (docs/02 §2.2). Cambiar el WPM abre un
 * **segmento** dentro del bloque (G1 revisado): plan y planificador nuevos desde el ítem en curso,
 * el mismo registro y el mismo reloj. Retroceder, avanzar o reiniciar solo abren tramo.
 *
 * Objeto plano, fuera del estado de Compose: el bucle de fotograma lo lee y escribe sin
 * recomponer nada. Solo necesita la línea temporal ([items]), no cómo se dibuja: el mismo sirve
 * para el RSVP, para los grupos y para las zonas de una página.
 *
 * @param startedAt reloj de pared al abrir el bloque: va a `session_block.startedAt`.
 */
class BlockRunner(
    val items: RsvpItems,
    private val tokens: List<Token>,
    initialWpm: Int,
    val frameNanos: Long,
    val firstItem: Int,
    val startedAt: Instant,
) {
    var wpm: Int = initialWpm
        private set

    var plan: RsvpPlan = RsvpPlan.build(tokens, items, initialWpm, firstItem)
        private set

    val recorder = TimingRecorder(items.size, frameNanos)

    /**
     * El reloj, midiendo además el periodo de fotograma **real** (`FrameIntervals`): el jitter del
     * registro no lo ve, porque cuantiza con el periodo declarado (`FramePeriodCheck`). Lo que mida va
     * al fragmento (`session_block.framePeriodNanos`) y no cambia su `timingValid`.
     */
    val clock = PresentationClock(recorder, FrameIntervals())
    val interactions = ArrayList<InteractionDraft>()
    val segments = ArrayList<SegmentDraft>().apply { add(SegmentDraft(0, initialWpm, firstItem, 0L)) }

    /** El bloque ya se guardó: quien lo cierre después no lo guarda otra vez. */
    var closed = false

    /** Mostró algo y aún no se ha guardado: hay bloque que cerrar. */
    val hasUnsavedEvents: Boolean get() = !closed && recorder.eventCount > 0

    private var durations = plan.durationsNanos()
    private var remainingFrom = suffixSums(durations)

    /** Tramo en curso; empieza en [firstItem]. */
    var scheduler: PresentationScheduler = PresentationScheduler(durations, frameNanos, firstItem)
        private set

    init {
        clock.startTramo(scheduler)
    }

    /**
     * Ítem en curso: el primero del tramo que espera al próximo fotograma (un salto o un cambio de
     * velocidad en pausa aún no se ha visto), si no el que está en pantalla, si no el primero del tramo.
     */
    val currentItem: Int
        get() = clock.pendingFirstItem.takeIf { it >= 0 } ?: clock.shownItem.takeIf { it >= 0 } ?: scheduler.firstItem

    val currentWord: Int get() = items.wordIndex[currentItem].coerceAtLeast(0)

    /** Fracción del texto ya cubierta, por ítems: para la barra de progreso. */
    val progress: Float get() = if (items.size == 0) 1f else (currentItem + 1).toFloat() / items.size

    /** Nanosegundos nominales que quedan desde el ítem actual hasta el final del texto, a la velocidad vigente. */
    val remainingNanos: Long get() = remainingFrom[currentItem]

    /**
     * El WPM que resulta de renormalizar desde donde se construyó el plan (§32c): difiere del pedido
     * cuando no hay solución exacta (límite de G2) y entonces se enseña junto a él.
     */
    val resultingWpm: Int get() = plan.nominalWpm().roundToInt()

    private val currentSegment: SegmentDraft get() = segments.last()

    /** Salta al ítem [item]: tramo nuevo desde ahí en el próximo fotograma. Registra la palabra de destino. */
    fun jumpTo(
        item: Int,
        type: InteractionType,
    ) {
        val target = item.coerceIn(0, items.size - 1)
        record(type, valueAfter = items.wordIndex[target].coerceAtLeast(0))
        scheduler = scheduler.from(target)
        clock.startTramo(scheduler)
    }

    /**
     * Cambia la velocidad: registra la interacción en el segmento que acaba, abre otro en el ítem
     * en curso con un plan renormalizado desde ahí, y el tramo nuevo arranca en el próximo
     * fotograma. El reloj de bloque sigue: el segmento empieza en su instante.
     */
    fun changeSpeed(
        newWpm: Int,
        type: InteractionType,
    ) {
        val item = currentItem
        record(type, valueAfter = newWpm)
        wpm = newWpm
        plan = RsvpPlan.build(tokens, items, newWpm, item)
        durations = plan.durationsNanos()
        remainingFrom = suffixSums(durations)
        val start = clock.elapsedNanos
        recorder.beginSegment(start)
        segments += SegmentDraft(segments.size, newWpm, item, start)
        scheduler = PresentationScheduler(durations, frameNanos, item)
        clock.startTramo(scheduler)
    }

    fun record(
        type: InteractionType,
        valueAfter: Int?,
    ) {
        val seg = currentSegment
        interactions += InteractionDraft(seg.index, clock.elapsedNanos - seg.startNanos, type, currentWord, valueAfter)
    }

    /** El primer ítem de la frase a la que pertenece el ítem [item], o de la [back] frases anteriores. */
    fun sentenceStart(
        item: Int,
        back: Int,
    ): Int = unitStart(item, back) { tokens[it].isSentenceStart }

    fun paragraphStart(
        item: Int,
        back: Int,
    ): Int = unitStart(item, back) { t -> t == 0 || tokens[t - 1].isParagraphEnd }

    fun nextSentenceStart(item: Int): Int = nextUnitStart(item) { tokens[it].isSentenceStart }

    fun nextParagraphStart(item: Int): Int = nextUnitStart(item) { t -> t > 0 && tokens[t - 1].isParagraphEnd }

    private inline fun unitStart(
        item: Int,
        back: Int,
        starts: (Int) -> Boolean,
    ): Int {
        var t = items.tokenIndex[item]
        var remaining = back
        while (t > 0) {
            if (starts(t) && tokens[t].isWord) {
                if (remaining == 0) break
                remaining--
            }
            t--
        }
        return items.firstItemOf(t).coerceAtLeast(0)
    }

    /**
     * El primer ítem de la unidad siguiente a la del ítem [item]. Se busca desde el token que sigue
     * al **último** del ítem, no al primero: un grupo puede llevarse por delante un comienzo de
     * frase (docs/10 §50b), y buscar desde dentro del grupo encontraba ese comienzo, cuyo ítem es
     * el mismo grupo, así que avanzar frase repetía el grupo una y otra vez. Sin grupos, el token
     * siguiente al último es el siguiente al primero.
     */
    private inline fun nextUnitStart(
        item: Int,
        starts: (Int) -> Boolean,
    ): Int {
        var t = items.tokenEnd[item]
        while (t < tokens.size && !(starts(t) && tokens[t].isWord)) t++
        return if (t >= tokens.size) items.size - 1 else items.firstItemOf(t).coerceAtLeast(0)
    }

    private companion object {
        /** Suma de duraciones desde cada ítem hasta el final: se calcula al cambiar de plan, se lee por fotograma. */
        fun suffixSums(durations: LongArray): LongArray = LongArray(durations.size + 1).also { a ->
            for (i in durations.indices.reversed()) a[i] = a[i + 1] + durations[i]
        }
    }
}
