package app.lectio.domain

import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSummaryRecord
import app.lectio.qgen.api.DigestPart
import java.time.Instant

/**
 * **Qué se encola y con qué se pide** en la cola del modelo del PC (fase 9, docs/10 §145–§148b). Sin
 * puertos ni reloj: recibe el texto, su [BookOutline], lo leído y las filas que ya hay, y devuelve filas
 * o partes. Lo usan `EnqueueBookSummaries` para encolar y `ProcessSummaryQueue` para construir cada
 * petición y para promover lo que una unidad recién cerrada desbloquea.
 *
 * La regla de fondo es la del encargo: un capítulo se resume **cuando todos sus trozos están leídos y
 * resumidos**, y el libro cuando lo están todas sus unidades. «Resumido» es una fila **terminal** —DONE
 * o FAILED— con al menos una DONE entre ellas: un trozo que el modelo no pudo resumir no bloquea para
 * siempre su capítulo, que se resume con los que sí terminaron; pero un capítulo en el que no terminó
 * ninguno no tiene nada con qué resumirse. La consecuencia literal, decidida al abrir la fase: **un trozo
 * que nunca se leyó entero bloquea su capítulo**, y con él el libro. Lo leído se puede preguntar igual.
 *
 * El orden de la cola basta para respetar estas dependencias ([SummaryQueueOrder]): un capítulo o el
 * libro solo llega a encolarse con todas sus partes ya cerradas.
 */
object SummaryPlanner {
    /**
     * Los resúmenes anteriores del mismo capítulo que acompañan a un trozo, como mucho. docs/10 §148b dice
     * «el resumen de lo anterior»: uno solo pierde el hilo y tres caben de sobra en el contexto. Es una
     * cifra 🟦 (docs/01).
     */
    const val MAX_PREVIOUS_SUMMARIES = 3

    /**
     * Cómo se llama al modelo una parte sin título: «Parte 2» de un capítulo, «Capítulo 3» de un libro
     * cuyo capítulo no tiene etiqueta. En español como los prompts (el modelo escribe en el idioma del
     * texto); van al PC, no a la pantalla.
     */
    private const val PART_LABEL = "Parte"

    /** Ver [PART_LABEL]. */
    private const val CHAPTER_LABEL = "Capítulo"

    /** El `orderIndex` del libro, que no es ningún segmento: una sola fila por texto. */
    private const val BOOK_ORDER = 0

    /**
     * `"$textId/$level/$orderIndex"`, con el nivel por su nombre: el id de la fila de esa unidad.
     * Determinista, para que encolar la misma unidad dos veces choque con la que ya está (`IGNORE`) en vez
     * de crear otra. El libro va con `orderIndex` 0.
     */
    fun idOf(
        textId: String,
        level: SummaryLevel,
        orderIndex: Int,
    ): String = "$textId/${level.name}/$orderIndex"

    /**
     * Si un texto puede ir al modelo del PC: **propio**, no reservado para la línea base ni para la
     * transferencia, y en la biblioteca. Un texto curado ya tiene sus preguntas, revisadas por una
     * persona; uno reservado tiene que llegar virgen a su medida (docs/06 §2.2); y uno quitado no se lee.
     * Lo miran la cola, para no encolarlo, y la ficha, para no ofrecer unas preguntas que no van a llegar.
     */
    fun isEligible(text: TextRecord): Boolean = !text.isCurated && text.trainable && text.removedAt == null

    /**
     * Las filas nuevas que le faltan a [text], todas [SummaryStatus.PENDING], sin intentos y encoladas en
     * [now]; vacío si el texto no es elegible ([isEligible]).
     *
     *  1. **Un trozo** por cada uno de [completedChunkIds] sin fila: los leídos enteros, también los de
     *     antes de encolar el texto por primera vez.
     *  2. **Un capítulo**, si hay nivel de capítulo, por cada uno sin fila cuyos trozos tengan **todos**
     *     fila terminal en [existing] y al menos una DONE. Las filas nuevas del punto 1 no cuentan: nacen
     *     PENDING.
     *  3. **El libro**, si hay nivel de libro y no tiene fila, cuando lo mismo vale para todas sus unidades:
     *     sus capítulos, o sus trozos si no hay nivel de capítulo.
     *
     * Una unidad que ya tiene fila no vuelve a salir, esté como esté: lo que ya se envió no se reenvía, y
     * una fila FAILED es final.
     */
    fun missingRows(
        text: TextRecord,
        outline: BookOutline,
        completedChunkIds: Set<String>,
        existing: List<TextSummaryRecord>,
        now: Instant,
    ): List<TextSummaryRecord> {
        if (!isEligible(text)) return emptyList()
        val rows = existing.filter { it.textId == text.id }.associateBy { it.id }

        fun rowOf(
            level: SummaryLevel,
            segment: TextSegmentRecord,
        ) = rows[idOf(text.id, level, segment.orderIndex)]

        val chunks = outline.chunks
            .filter { it.id in completedChunkIds && rowOf(SummaryLevel.CHUNK, it) == null }
            .map { text.pendingRow(SummaryLevel.CHUNK, it, now) }
        val chapters: List<TextSummaryRecord> = if (!outline.hasChapterLevel) {
            emptyList()
        } else {
            outline.chapters
                .filterIndexed { i, chapter ->
                    rowOf(SummaryLevel.CHAPTER, chapter) == null &&
                        isReady(outline.chunksOfChapter(i).map { rowOf(SummaryLevel.CHUNK, it) })
                }
                .map { text.pendingRow(SummaryLevel.CHAPTER, it, now) }
        }
        val units = if (outline.hasChapterLevel) {
            outline.chapters.map { rowOf(SummaryLevel.CHAPTER, it) }
        } else {
            outline.chunks.map { rowOf(SummaryLevel.CHUNK, it) }
        }
        val bookMissing = rows[idOf(text.id, SummaryLevel.BOOK, BOOK_ORDER)] == null
        val book = listOfNotNull(
            text.pendingRow(SummaryLevel.BOOK, segment = null, now = now)
                .takeIf { outline.hasBookLevel && bookMissing && isReady(units) },
        )
        return chunks + chapters + book
    }

    /**
     * Los resúmenes que acompañan a un trozo ([row], de nivel [SummaryLevel.CHUNK]): los de los trozos
     * **de su mismo capítulo** con `orderIndex` menor y fila DONE, los [MAX_PREVIOUS_SUMMARIES] últimos y
     * del más antiguo al más reciente. Los de otro capítulo no, que son otra historia; los que fallaron o
     * no se leyeron dejan un hueco, no se inventan.
     *
     * Vacío si el trozo ya no está en [outline].
     */
    fun previousSummaries(
        row: TextSummaryRecord,
        outline: BookOutline,
        rows: List<TextSummaryRecord>,
    ): List<String> {
        require(row.level == SummaryLevel.CHUNK) { "solo un trozo lleva resúmenes anteriores: ${row.id}" }
        val chunk = outline.chunks.firstOrNull { it.orderIndex == row.orderIndex } ?: return emptyList()
        val done = doneOf(row.textId, SummaryLevel.CHUNK, rows)
        return outline.chunksOfChapter(outline.chapterIndexOf(chunk))
            .filter { it.orderIndex < row.orderIndex }
            .mapNotNull { done[it.orderIndex] }
            .takeLast(MAX_PREVIOUS_SUMMARIES)
    }

    /**
     * Lo que se envía por un capítulo o por el libro ([row]): **solo resúmenes**, nunca texto (docs/10
     * §148b), en el orden del libro y solo de las partes DONE.
     *
     *  - **Un capítulo**: los de sus trozos, «Parte n» según su posición en el capítulo.
     *  - **El libro**: los de sus capítulos, con su título o «Capítulo n» si no lo tiene; sin nivel de
     *    capítulo, los de sus trozos, «Parte n».
     *
     * Una parte que falló deja su número sin usar: «Parte 1» y «Parte 3» dicen que falta algo en medio.
     * Vacío si no queda ninguna, y entonces no hay nada que resumir.
     */
    fun partsOf(
        row: TextSummaryRecord,
        outline: BookOutline,
        rows: List<TextSummaryRecord>,
    ): List<DigestPart> {
        require(row.level != SummaryLevel.CHUNK) { "un trozo se resume desde su cuerpo, no desde partes: ${row.id}" }
        val chunks = doneOf(row.textId, SummaryLevel.CHUNK, rows)
        return when {
            row.level == SummaryLevel.CHAPTER -> {
                val chapter = outline.chapters.indexOfFirst { it.orderIndex == row.orderIndex }
                if (chapter < 0) emptyList() else numberedParts(outline.chunksOfChapter(chapter), chunks)
            }
            outline.hasChapterLevel -> {
                val chapters = doneOf(row.textId, SummaryLevel.CHAPTER, rows)
                outline.chapters.mapIndexedNotNull { i, chapter ->
                    val label = outline.chapterLabel(i).ifBlank { "$CHAPTER_LABEL ${i + 1}" }
                    chapters[chapter.orderIndex]?.let { DigestPart(label = label, summary = it) }
                }
            }
            else -> numberedParts(outline.chunks, chunks)
        }
    }

    /** Todas las filas existen, todas son terminales y al menos una terminó con resumen. */
    private fun isReady(rows: List<TextSummaryRecord?>): Boolean =
        rows.all { it != null && it.status != SummaryStatus.PENDING } &&
            rows.any { it?.status == SummaryStatus.DONE }

    /** Los resúmenes DONE de un nivel de [textId], por `orderIndex`. */
    private fun doneOf(
        textId: String,
        level: SummaryLevel,
        rows: List<TextSummaryRecord>,
    ): Map<Int, String> = rows
        .filter { it.textId == textId && it.level == level && it.status == SummaryStatus.DONE }
        .mapNotNull { row -> row.summary?.let { row.orderIndex to it } }
        .toMap()

    /** «Parte n» por la posición de cada trozo en [chunks], solo de los que tienen resumen en [done]. */
    private fun numberedParts(
        chunks: List<TextSegmentRecord>,
        done: Map<Int, String>,
    ): List<DigestPart> = chunks.mapIndexedNotNull { i, chunk ->
        done[chunk.orderIndex]?.let { DigestPart(label = "$PART_LABEL ${i + 1}", summary = it) }
    }

    /**
     * Una fila recién encolada de [level]: del segmento que se pasa o, en el libro, del texto entero
     * (`segmentId` nulo, `orderIndex` 0 y el `contentHash` del texto). Todo lo que deja el modelo, a null.
     */
    private fun TextRecord.pendingRow(
        level: SummaryLevel,
        segment: TextSegmentRecord?,
        now: Instant,
    ): TextSummaryRecord {
        val orderIndex = segment?.orderIndex ?: BOOK_ORDER
        return TextSummaryRecord(
            id = idOf(id, level, orderIndex),
            textId = id,
            level = level,
            segmentId = segment?.id,
            orderIndex = orderIndex,
            segmentHash = segment?.contentHash ?: contentHash,
            status = SummaryStatus.PENDING,
            attempts = 0,
            lastError = null,
            summary = null,
            model = null,
            promptVersion = null,
            enqueuedAt = now,
            lastAttemptAt = null,
            completedAt = null,
            questionSetId = null,
        )
    }
}
