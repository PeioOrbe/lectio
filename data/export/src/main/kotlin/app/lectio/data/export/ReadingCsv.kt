package app.lectio.data.export

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord

/**
 * `blocks.csv`: cada fragmento de lectura con su `step_index` (docs/03 §5).
 *
 * Un paso de lectura interrumpido deja **varios** fragmentos (G17), así que `step_index` no es
 * decorativo: es lo que permite volver a juntarlos. Sumar `active_millis` de las filas de un mismo
 * `(session_id, step_index)` da el tiempo del paso; contarlas da cuántas veces se cortó.
 *
 * `timing_error_signed_nanos` va con su signo a propósito: `timing_error_mean_nanos` es el valor
 * absoluto y no distingue ir por delante de ir por detrás, que en una presentación son problemas
 * distintos.
 */
object BlockCsv {
    val HEADER = listOf(
        "block_id",
        "session_id",
        "step_index",
        "order_index",
        "kind",
        "mode",
        "started_at",
        "ended_at",
        "nominal_wpm",
        "achieved_wpm",
        "words_presented",
        "chars_presented",
        "syllables_presented",
        "items_presented",
        "active_millis",
        "nominal_millis",
        "backtrack_count",
        "timing_error_mean_nanos",
        "timing_error_signed_nanos",
        "timing_jitter_p95_nanos",
        "timing_event_count",
        "timing_valid",
        "frame_period_nanos",
        "comprehension",
        "comprehension_corrected",
        "comprehension_measured",
        "accuracy",
        "start_word_index",
        "end_word_index",
    )

    fun row(block: BlockRecord): List<String> = CsvRow()
        .text(block.id)
        .text(block.sessionId)
        .int(block.stepIndex)
        .int(block.orderIndex)
        .text(block.kind.name)
        .text(block.mode.name)
        .text(block.startedAt.toString())
        .text(block.endedAt.toString())
        .int(block.nominalWpm)
        .number(block.achievedWpm, decimals = 1)
        .int(block.wordsPresented)
        .int(block.charsPresented)
        .int(block.syllablesPresented)
        .int(block.itemsPresented)
        .long(block.activeMillis)
        .long(block.nominalMillis)
        .int(block.backtrackCount)
        .long(block.timingErrorMeanNanos)
        .long(block.timingErrorSignedNanos)
        .long(block.timingJitterP95Nanos)
        .int(block.timingEventCount)
        .flag(block.timingValid)
        .long(block.framePeriodNanos)
        .number(block.comprehension)
        .number(block.comprehensionCorrected)
        .flag(block.comprehension != null)
        .number(block.accuracy)
        .int(block.startWordIndex)
        .int(block.endWordIndex)
        .build()

    fun file(blocks: List<BlockRecord>): String = Csv.file(HEADER, blocks.map { row(it) })
}

/**
 * `segments.csv`: los tramos a velocidad constante de cada fragmento (G1 revisado).
 *
 * **Hace falta para poder leer `timing.csv` y `events.csv`**, y por eso docs/03 §5 lo nombra: los
 * instantes de esos dos ficheros son relativos al comienzo de **su segmento**, no al del bloque ni
 * al del reloj. Sin esta tabla, un `at_offset_nanos` de 3 s no se puede situar en ninguna parte.
 */
object SegmentCsv {
    val HEADER = listOf(
        "block_id",
        "segment_index",
        "nominal_wpm",
        "start_item",
        "words_presented",
        "active_millis",
        "nominal_millis",
        "timing_error_mean_nanos",
        "timing_jitter_p95_nanos",
    )

    fun row(segment: BlockSegmentRecord): List<String> = CsvRow()
        .text(segment.blockId)
        .int(segment.segmentIndex)
        .int(segment.nominalWpm)
        .int(segment.startItem)
        .int(segment.wordsPresented)
        .long(segment.activeMillis)
        .long(segment.nominalMillis)
        .long(segment.timingErrorMeanNanos)
        .long(segment.timingJitterP95Nanos)
        .build()

    fun file(segments: List<BlockSegmentRecord>): String = Csv.file(HEADER, segments.map { row(it) })
}

/**
 * `events.csv`: lo que el lector tocó durante un bloque —pausas, saltos y cambios de velocidad—.
 *
 * `value_after` significa cosas distintas según el tipo, y el diccionario lo dice: el WPM resultante
 * en `SPEED_UP`/`SPEED_DOWN`, la palabra de destino en `BACK`, `FORWARD` y `RESTART`, y vacío en
 * `PAUSE` y `RESUME`. Una columna con tres significados es fea, pero la alternativa —tres columnas
 * vacías casi siempre— se lee peor, y este fichero lo abre quien ya tiene el diccionario delante.
 */
object EventCsv {
    val HEADER = listOf(
        "block_id",
        "segment_index",
        "at_offset_nanos",
        "type",
        "word_index",
        "value_after",
    )

    fun row(event: InteractionRecord): List<String> = CsvRow()
        .text(event.blockId)
        .int(event.segmentIndex)
        .long(event.atOffsetNanos)
        .text(event.type.name)
        .int(event.wordIndex)
        .int(event.valueAfter)
        .build()

    fun file(events: List<InteractionRecord>): String = Csv.file(HEADER, events.map { row(it) })
}

/**
 * `timing.csv`: una fila por ítem presentado, con lo que se pidió y lo que se midió.
 *
 * Es el fichero con el que se comprueba la regla 4 desde fuera de la app: `actual_duration_nanos`
 * frente a `nominal_duration_nanos`, y `onset_offset_nanos` como desvío del instante previsto. Sale
 * de `timing.db`, que **no se respalda en la nube** (docs/03 §5.1), así que una exportación es la
 * única copia que sobrevive a un cambio de móvil.
 *
 * `actual_duration_nanos` vacío no es un cero: significa que esa aparición no se pudo medir —la cortó
 * un salto, o seguía en pantalla al cerrar el bloque—.
 */
object TimingCsv {
    val HEADER = listOf(
        "block_id",
        "segment_index",
        "item_index",
        "word_index",
        "item_chars",
        "item_words",
        "nominal_duration_nanos",
        "actual_duration_nanos",
        "nominal_onset_nanos",
        "onset_offset_nanos",
        "orp_index",
        "orp_strategy_id",
        "anchor_relaxed",
    )

    fun row(sample: PresentationSampleRecord): List<String> = CsvRow()
        .text(sample.blockId)
        .int(sample.segmentIndex)
        .int(sample.itemIndex)
        .int(sample.wordIndex)
        .int(sample.itemChars)
        .int(sample.itemWords)
        .long(sample.nominalDurationNanos)
        .long(sample.actualDurationNanos)
        .long(sample.nominalOnsetNanos)
        .long(sample.onsetOffsetNanos)
        .int(sample.orpIndex)
        .text(sample.orpStrategyId)
        .flag(sample.anchorRelaxed)
        .build()

    fun file(samples: List<PresentationSampleRecord>): String = Csv.file(HEADER, samples.map { row(it) })
}
