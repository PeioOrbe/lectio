package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * Lo leído en páginas entre dos guardados (G584): las palabras **locales** [startWord]..[endWord] de un trozo, las
 * dos incluidas, lo que suman ([counts], de [BodyWordMap.counts]) y el tiempo **activo** que estuvieron a la vista,
 * del cronómetro del lector ([activeNanos], `System.nanoTime` sin el segundo plano ni los paneles, G585).
 */
data class ComfortFragment(
    val startWord: Int,
    val endWord: Int,
    val counts: WordCounts,
    val activeNanos: Long,
) {
    init {
        require(startWord in 0..endWord) { "un fragmento tiene al menos una palabra: $startWord..$endWord" }
        require(activeNanos >= 0) { "el tiempo activo de un fragmento no es negativo: $activeNanos" }
    }
}

/**
 * Guarda un fragmento del lector cómodo (fase 11, G584) en su sesión ([ReadingMode.COMFORT]) y la pone al día, en
 * una transacción ([SessionRepository.saveBlock]). Es el caso de uso propio que pide G584: ni [RecordBlock], que
 * cierra un bloque de RSVP con su línea temporal, ni [RecordConventionalBlock], que guarda la lectura del modo 1
 * entera de una vez, describen una página pasada con tiempo.
 *
 * **Relee la sesión antes de escribir**, y si ya no está abierta devuelve null **sin escribir nada**: la fila que
 * se escribe sale de la que se lee, y una copia vieja de una sesión que otro cerró —el barrido de los 30 minutos
 * (`SessionLifecycle.closeExpired`), el `resumable()` del inicio— la reabriría con sus agregados de antes. Quien
 * llama (`ComfortSitting`) da entonces el run por perdido. Lo mismo si la sesión no existe.
 *
 * Lo que dice cada columna del fragmento, y por qué:
 * - **Modo [ReadingMode.COMFORT] y tipo [BlockKind.REAL_TEXT]**: un texto de verdad, leído en páginas.
 * - **Velocidad pedida 0** (`nominalWpm`, `nominalMillis`) y **sin timing**: nadie pidió un ritmo ni hubo una
 *   presentación que pudiera salir mal, así que `timingValid` es verdadero, ningún evento medido, ningún periodo
 *   de fotograma (`framePeriodNanos` null: no se midió) y ningún ítem. Es el criterio del modo 1 sin marcapasos:
 *   lo que no se midió no se hace pasar por medido.
 * - **`achievedWpm`**, palabras entre tiempo activo: es un **hecho** del fragmento, como en cualquier otro, y **no
 *   se enseña nunca** (CLAUDE.md, regla 2: una lectura en páginas no tiene comprensión medida, y G608 solo da
 *   minutos). Lo lee el paquete de investigación, que lo exporta todo (P4).
 * - **Un segmento, el 0**, como el modo 1: un fragmento sin segmentos sería el único de la base.
 * - **Sin muestras de timing ni eventos**: el lector cómodo no presenta palabras ni las cuenta al paso.
 * - **`orderIndex`**, el mayor de la sesión más uno; **`stepIndex`** 0: una sesión cómoda es de un texto y sus
 *   fragmentos son de su paso 0, el espejo (G580).
 * - **`startedAt`** es el cierre menos el tiempo activo, sin pasar del comienzo de la sesión: la sesión se abre
 *   al pasar la primera página (apertura perezosa, G580), así que el tiempo de esa página es **anterior** a ella,
 *   y un fragmento que empezara antes que su sesión no casaría con ninguna otra fila.
 *
 * La sesión **suma** las palabras, las letras y cifras, las sílabas y el tiempo activo del fragmento, y su
 * `achievedWpm` sale de las sumas, el mismo hecho a su escala; su velocidad pedida sigue siendo 0, la de su
 * apertura. Que una sesión cómoda no sume al perfil ni entre en el análisis lo deciden su cierre
 * (`SessionLifecycle.finish`, G578) y su exclusión (G577), no este guardado.
 */
class RecordComfortFragment(
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    /** La sesión al día, o null sin escribir si [sessionId] no existe o ya no está abierta. */
    suspend operator fun invoke(
        sessionId: String,
        f: ComfortFragment,
    ): SessionRecord? {
        val session = sessions.get(sessionId)?.takeIf { it.isOpen } ?: return null
        require(session.mode == ReadingMode.COMFORT) {
            "la sesión $sessionId es del modo ${session.mode}: un fragmento en páginas solo va a una sesión COMFORT"
        }
        val endedAt = clock.instant()
        val block = blockOf(
            id = ids.newId(),
            session = session,
            orderIndex = sessions.blocksOf(sessionId).maxOfOrNull { it.orderIndex + 1 } ?: 0,
            fragment = f,
            endedAt = endedAt,
        )
        val activeMillis = session.activeMillis + block.activeMillis
        val words = session.wordsPresented + block.wordsPresented
        val updated = session.copy(
            wordsPresented = words,
            charsPresented = session.charsPresented + block.charsPresented,
            syllablesPresented = session.syllablesPresented + block.syllablesPresented,
            activeMillis = activeMillis,
            achievedWpm = RecordBlock.wpm(words, activeMillis * RecordBlock.NANOS_PER_MILLI),
        )
        sessions.saveBlock(updated, block, listOf(segmentOf(block)), samples = emptyList(), events = emptyList())
        return updated
    }

    private fun blockOf(
        id: String,
        session: SessionRecord,
        orderIndex: Int,
        fragment: ComfortFragment,
        endedAt: Instant,
    ): BlockRecord {
        val activeMillis = fragment.activeNanos / RecordBlock.NANOS_PER_MILLI
        val startedAt = maxOf(session.startedAt, endedAt.minus(Duration.ofMillis(activeMillis)))
        return BlockRecord(
            id = id,
            sessionId = session.id,
            orderIndex = orderIndex,
            kind = BlockKind.REAL_TEXT,
            mode = ReadingMode.COMFORT,
            startedAt = startedAt,
            endedAt = endedAt,
            nominalWpm = NO_REQUESTED_SPEED,
            achievedWpm = RecordBlock.wpm(fragment.counts.words, fragment.activeNanos),
            wordsPresented = fragment.counts.words,
            charsPresented = fragment.counts.chars,
            syllablesPresented = fragment.counts.syllables,
            itemsPresented = 0,
            activeMillis = activeMillis,
            nominalMillis = 0L,
            backtrackCount = 0,
            timingErrorMeanNanos = 0L,
            timingJitterP95Nanos = 0L,
            timingValid = true,
            timingErrorSignedNanos = 0L,
            timingEventCount = 0,
            framePeriodNanos = null,
            comprehension = null,
            comprehensionCorrected = null,
            accuracy = null,
            startWordIndex = fragment.startWord,
            endWordIndex = fragment.endWord,
            stepIndex = SessionStepRecord.MIRROR_STEP,
        )
    }

    /** El único segmento del fragmento, el 0, con lo mismo que el fragmento. */
    private fun segmentOf(block: BlockRecord) = BlockSegmentRecord(
        blockId = block.id,
        segmentIndex = 0,
        nominalWpm = block.nominalWpm,
        startItem = 0,
        wordsPresented = block.wordsPresented,
        activeMillis = block.activeMillis,
        nominalMillis = block.nominalMillis,
        timingErrorMeanNanos = block.timingErrorMeanNanos,
        timingJitterP95Nanos = block.timingJitterP95Nanos,
    )

    private companion object {
        /** Leer en páginas no pide ninguna velocidad: la pone quien lee. */
        const val NO_REQUESTED_SPEED = 0
    }
}
