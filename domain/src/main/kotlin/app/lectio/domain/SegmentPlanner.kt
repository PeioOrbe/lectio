package app.lectio.domain

import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.difficulty.TextMetrics
import app.lectio.engine.difficulty.difficultyScore
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.TrainingChunker
import app.lectio.engine.tokenizer.Lexicon
import app.lectio.engine.tokenizer.Token
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Un segmento tal como quedaría al guardar el texto: todo lo de [TextSegmentRecord] menos los
 * identificadores, que se ponen al guardar.
 */
data class PlannedSegment(
    val kind: SegmentKind,
    /**
     * El título del capítulo (o del capítulo del trozo). Vacío en dos casos: en un texto sin títulos,
     * y en el capítulo anterior al primer título de uno que sí los tiene, con los trozos que caen en
     * él (el preámbulo de un libro es un capítulo real y sin etiqueta).
     */
    val label: String,
    val orderIndex: Int,
    val charStart: Int,
    val charEnd: Int,
    val wordCount: Int,
    val syllableCount: Int,
    val difficultyScore: Double,
    /** SHA-256 de `body.substring(charStart, charEnd).trim()`: la caché de preguntas (docs/06 §1). */
    val contentHash: String,
    /**
     * Letras y cifras, como `TextMetrics.charCount`; no es `charEnd - charStart`. [SegmentPlanner] lo
     * mide siempre: el centinela -1 es solo para un segmento construido sin medir, como los de las
     * pruebas de las pantallas.
     */
    val charCount: Int = ImportProvenance.UNKNOWN_COUNT,
)

/** Capítulos y trozos de un texto (docs/03 §2.1, docs/05 §5). */
data class SegmentPlan(
    /** Vacío si el texto no tiene títulos: entonces los trozos cubren el texto entero. */
    val chapters: List<PlannedSegment>,
    /** Cubren el cuerpo sin huecos y nunca cruzan un capítulo. */
    val chunks: List<PlannedSegment>,
) {
    fun toRecords(
        textId: String,
        ids: IdSource,
    ): List<TextSegmentRecord> = (chapters + chunks).map {
        TextSegmentRecord(
            id = ids.newId(),
            textId = textId,
            kind = it.kind,
            label = it.label,
            orderIndex = it.orderIndex,
            charStart = it.charStart,
            charEnd = it.charEnd,
            contentHash = it.contentHash,
            wordCount = it.wordCount,
            charCount = it.charCount,
            syllableCount = it.syllableCount,
            difficultyScore = it.difficultyScore,
            genreOverride = null,
            hasQuestionSet = false,
        )
    }
}

/**
 * Parte un texto compuesto en capítulos y trozos de entrenamiento.
 *
 * - **Capítulos**: cada título del nivel más alto que aparece en el texto abre uno, hasta el
 *   siguiente de ese nivel o el final; los de nivel inferior no cortan capítulos. Lo que haya antes
 *   del primer título es un capítulo sin etiqueta. Títulos seguidos del mismo nivel sin cuerpo entre
 *   ellos («Parte I» y «Capítulo 1») dan un solo capítulo con las etiquetas unidas por « · ». Un
 *   capítulo sin palabras no se guarda.
 * - **Trozos**: [TrainingChunker] sobre cada capítulo, con la configuración de los ajustes (docs/10
 *   §68d); la etiqueta de cada trozo es la de su capítulo.
 * - **Medidas** de cada segmento: palabras, caracteres y sílabas de sus tokens, y la dificultad con
 *   `TextMetrics.of` sobre esos tokens y el léxico en uso ("un libro no es homogéneo", docs/03 §2.1).
 *
 * Tres precisiones que la regla no decía, para que los trozos cubran el cuerpo entero sin huecos:
 *
 * - «Sin cuerpo entre ellos» es **sin palabras**: dos títulos separados solo por un `* * *` también
 *   se unen. Así no puede quedar ningún capítulo sin palabras entre dos que sí las tienen.
 * - Lo de antes del primer título, si no tiene palabras (un adorno, un `* * *`), no es capítulo: pasa
 *   al principio del primero, para que sus caracteres sigan dentro de algún trozo.
 * - Un título al final, sin palabras detrás, no da capítulo: lo que haya desde él pasa al anterior.
 *
 * Un texto con títulos pero sin ninguna palabra no tiene capítulos ni trozos. Todo es lineal en el
 * tamaño del texto: los tokens de cada segmento se buscan por bisección y se miden una sola vez.
 *
 * Es `suspend` y comprueba la cancelación segmento a segmento: la revisión recompone al vuelo
 * (docs/05 §4) y el troceado de un libro entero no puede seguir corriendo cuando a quien lo pidió ya
 * no le sirve.
 */
object SegmentPlanner {
    /** El separador de las etiquetas de títulos seguidos del mismo nivel. */
    const val LABEL_SEPARATOR: String = " · "

    suspend fun plan(
        composed: ComposedText,
        tokens: List<Token>,
        lexicon: Lexicon,
        chunkConfig: ChunkConfig,
    ): SegmentPlan {
        val body = composed.body
        val index = TokenIndex(tokens)
        val chapters = chapterRanges(composed, index)
        currentCoroutineContext().ensureActive()
        val chunks = TrainingChunker.chunk(body, tokens, chapters.map { it.start until it.end }, chunkConfig)
        currentCoroutineContext().ensureActive()
        val measure = SegmentMeasure(body, tokens, index, lexicon)
        var chapter = 0
        return SegmentPlan(
            chapters = chapters.mapIndexed { i, c ->
                currentCoroutineContext().ensureActive()
                measure(SegmentKind.CHAPTER, c.label, i, c.start, c.end)
            },
            chunks = chunks.mapIndexed { i, c ->
                currentCoroutineContext().ensureActive()
                // trozos y capítulos van en orden: el capítulo de cada trozo se busca avanzando
                while (chapter < chapters.lastIndex && c.charStart >= chapters[chapter].end) chapter++
                measure(SegmentKind.CHUNK, chapters.getOrNull(chapter)?.label.orEmpty(), i, c.charStart, c.charEnd)
            },
        )
    }

    /** Un capítulo antes de medirlo: `[start, end)` del cuerpo. */
    private data class ChapterRange(
        val label: String,
        val start: Int,
        val end: Int,
    )

    /** Los capítulos de [composed], contiguos, en orden y cubriendo el cuerpo; vacío sin títulos. */
    private fun chapterRanges(
        composed: ComposedText,
        index: TokenIndex,
    ): List<ChapterRange> {
        val body = composed.body
        if (composed.headings.isEmpty()) return emptyList()
        val top = composed.headings.minOf { it.level }
        // los títulos del nivel más alto, unidos cuando no hay palabras entre uno y el siguiente
        val opened = ArrayList<ChapterRange>()
        for (h in composed.headings.filter { it.level == top }.sortedBy { it.bodyOffset }) {
            val offset = h.bodyOffset.coerceIn(0, body.length)
            val last = opened.lastOrNull()
            if (last != null && !index.hasWordIn(last.start, offset)) {
                opened[opened.lastIndex] = last.copy(label = last.label + LABEL_SEPARATOR + h.text)
            } else {
                opened += ChapterRange(h.text, offset, body.length)
            }
        }
        val ranges = ArrayList<ChapterRange>(opened.size + 1)
        val first = opened.first().start
        if (index.hasWordIn(0, first)) ranges += ChapterRange(label = "", start = 0, end = first)
        opened.forEachIndexed { i, c ->
            val start = if (ranges.isEmpty()) 0 else c.start
            ranges += c.copy(start = start, end = opened.getOrNull(i + 1)?.start ?: body.length)
        }
        // solo el último puede quedar sin palabras: cualquier otro se habría unido con el siguiente
        val last = ranges.last()
        if (!index.hasWordIn(last.start, last.end)) {
            ranges.removeAt(ranges.lastIndex)
            if (ranges.isNotEmpty()) ranges[ranges.lastIndex] = ranges.last().copy(end = body.length)
        }
        return ranges
    }
}

/** Los inicios de los tokens y de las palabras, para buscar los de un rango por bisección. */
internal class TokenIndex(tokens: List<Token>) {
    private val starts = IntArray(tokens.size) { tokens[it].start }
    private val wordStarts = tokens.filter { it.isWord }.map { it.start }.toIntArray()

    /** Los índices `[first, last]` de los tokens que empiezan en `[charStart, charEnd)`. */
    fun tokensIn(
        charStart: Int,
        charEnd: Int,
    ): IntRange = lowerBound(starts, charStart) until lowerBound(starts, charEnd)

    /** Si alguna palabra empieza en `[charStart, charEnd)`. */
    fun hasWordIn(
        charStart: Int,
        charEnd: Int,
    ): Boolean {
        val i = lowerBound(wordStarts, charStart)
        return i < wordStarts.size && wordStarts[i] < charEnd
    }

    /** El primer índice de [sorted] cuyo valor no es menor que [value]. */
    private fun lowerBound(
        sorted: IntArray,
        value: Int,
    ): Int {
        var lo = 0
        var hi = sorted.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (sorted[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }
}

/** Mide un segmento sobre sus tokens y lo convierte en [PlannedSegment]. */
private class SegmentMeasure(
    private val body: String,
    private val tokens: List<Token>,
    private val index: TokenIndex,
    private val lexicon: Lexicon,
) {
    operator fun invoke(
        kind: SegmentKind,
        label: String,
        orderIndex: Int,
        charStart: Int,
        charEnd: Int,
    ): PlannedSegment {
        val range = index.tokensIn(charStart, charEnd)
        val metrics = TextMetrics.of(body, tokens.subList(range.first, range.last + 1), lexicon)
        return PlannedSegment(
            kind = kind,
            label = label,
            orderIndex = orderIndex,
            charStart = charStart,
            charEnd = charEnd,
            wordCount = metrics.wordCount,
            syllableCount = metrics.syllableCount,
            difficultyScore = difficultyScore(metrics),
            contentHash = ContentHash.sha256(body.substring(charStart, charEnd).trim()),
            charCount = metrics.charCount,
        )
    }
}
