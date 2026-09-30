package app.lectio.domain

import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * **Lo que el modelo del PC tiene todavía por hacer de un libro**, al día (fase 9, arreglo 6): lo que
 * enseñan la ficha y el cuestionario del libro mientras esperan (área 3). Es el [BookGenerationStatus] de
 * la app, sobre las filas de `text_summary` ([SummaryRepository.observeOfText]), lo leído del texto y los
 * ajustes. **Solo lee la base, nunca la red.** Las reglas, en [BookGenerationRules].
 *
 * Vuelve a emitir cuando cambia algo de lo que mira —las filas, el texto, sus segmentos, sus lecturas y
 * los ajustes—, y solo si cambia el resultado.
 */
class ObserveBookGeneration(
    private val summaries: SummaryRepository,
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
) : BookGenerationStatus {
    override fun observe(textId: String): Flow<BookGeneration> = combine(
        summaries.observeOfText(textId),
        texts.observe(textId),
        texts.observeSegments(textId),
        readingOf(textId),
        settings.preferences,
    ) { rows, text, segments, reading, preferences ->
        BookGenerationRules.of(rows, text, BookOutline.of(segments), reading, preferences)
    }.distinctUntilChanged()

    private fun readingOf(textId: String): Flow<BookReading> = combine(
        sessions.observeCompletedSegmentIds(textId),
        sessions.observeReadingsOf(textId),
    ) { completed, readings ->
        BookReading(completedChunkIds = completed, lastReadAt = readings.mapNotNull { it.startedAt }.maxOrNull())
    }
}

/**
 * Lo leído de un texto que importa a la cola: sus trozos leídos enteros y cuándo empezó su última lectura,
 * que es lo que mira `EnqueueBookSummaries.enqueueTouchedSince` (`TextReadingSummary.lastReadAt`).
 */
internal data class BookReading(
    val completedChunkIds: Set<String>,
    val lastReadAt: Instant?,
)

/**
 * Las reglas de [BookGeneration], sin flujos: lo que [ObserveBookGeneration] calcula con cada cambio.
 *
 * **Los recuentos son los de la cola y nada más**, porque lo que no está en ella no se puede decir que
 * espere en ella (P1): [BookGeneration.chunksPending] y [BookGeneration.chaptersPending] son filas PENDING
 * de cada nivel, y una FAILED no cuenta —es final en la fase 9 y sus preguntas no llegan nunca—.
 *
 * **[BookGeneration.bookPending]** es la fila del libro PENDING o, **sin fila todavía**, el libro terminado
 * —todos sus trozos leídos, como `TextOverview` (`chunksRead == chunkCount > 0`)— y con nivel de libro
 * (`BookOutline.hasBookLevel`). En ese segundo caso nadie ha encolado aún el libro, y decir que falta solo
 * es verdad si **va a llegar**; si no, la ficha lo diría para siempre. Por eso exige además:
 *  - que el texto pueda ir al PC (`SummaryPlanner.isEligible`);
 *  - que el texto **vaya a entrar en la cola**: ya tiene alguna fila (lo recoge
 *    `EnqueueBookSummaries.enqueueAllInPipeline`), o su última lectura es de después de encender la función
 *    (`enqueueTouchedSince`, con `remoteLlmAcceptedAt`). Un libro leído entero antes de encenderla y no
 *    tocado después no se envía (decisión de la fase 9), y no espera a nada;
 *  - y que sus unidades no lo bloqueen: un capítulo en el que fallaron todos los trozos no tendrá nunca
 *    resumen ni fila, y sin él el libro no se encola (`SummaryPlanner.missingRows`); tampoco si fallaron
 *    todas sus unidades. Lo que no ha terminado —PENDING, o leído y sin fila— cuenta como que puede salir
 *    bien.
 *
 * **[BookGeneration.lastAttemptReachedServer]**, como lo define su KDoc: el `lastError` de la fila con el
 * `lastAttemptAt` más reciente empieza o no por `UNREACHABLE` (`ProcessSummaryQueue.UNREACHABLE`).
 */
internal object BookGenerationRules {
    fun of(
        rows: List<TextSummaryRecord>,
        text: TextRecord?,
        outline: BookOutline,
        reading: BookReading,
        preferences: UserPreferences,
    ): BookGeneration {
        val book = rows.firstOrNull { it.level == SummaryLevel.BOOK }
        return BookGeneration(
            chunksPending = rows.pendingOf(SummaryLevel.CHUNK),
            chaptersPending = rows.pendingOf(SummaryLevel.CHAPTER),
            bookPending = if (book != null) {
                book.status == SummaryStatus.PENDING
            } else {
                bookComing(rows, text, outline, reading, preferences)
            },
            lastAttemptReachedServer = rows
                .filter { it.lastAttemptAt != null }
                .maxWithOrNull(compareBy<TextSummaryRecord> { it.lastAttemptAt }.thenBy { it.id })
                ?.let { latest -> latest.lastError?.startsWith(ProcessSummaryQueue.UNREACHABLE) != true },
            access = RemoteModelAccess.of(preferences),
        )
    }

    /** El libro sin fila: terminado, con nivel de libro, camino de la cola y sin nada que lo bloquee. */
    private fun bookComing(
        rows: List<TextSummaryRecord>,
        text: TextRecord?,
        outline: BookOutline,
        reading: BookReading,
        preferences: UserPreferences,
    ): Boolean {
        val finished = outline.chunks.isNotEmpty() && outline.chunks.all { it.id in reading.completedChunkIds }
        val acceptedAt = preferences.coherent().remoteLlmAcceptedAt
        val readSinceAccepted = acceptedAt != null && reading.lastReadAt?.isBefore(acceptedAt) == false
        return when {
            text == null || !SummaryPlanner.isEligible(text) -> false
            !finished || !outline.hasBookLevel -> false
            rows.isEmpty() && !readSinceAccepted -> false
            else -> canReachBook(outline, rows)
        }
    }

    /**
     * Si, con todos los trozos leídos, el libro todavía puede encolarse: todas sus unidades pueden llegar a
     * tener fila y alguna puede acabar DONE. Sin nivel de capítulo las unidades son los trozos, que tendrán
     * fila todos, porque están leídos.
     */
    private fun canReachBook(
        outline: BookOutline,
        rows: List<TextSummaryRecord>,
    ): Boolean {
        val byUnit = rows.associateBy { it.level to it.orderIndex }

        fun mayEndDone(
            level: SummaryLevel,
            orderIndex: Int,
        ): Boolean = byUnit[level to orderIndex]?.status != SummaryStatus.FAILED

        if (!outline.hasChapterLevel) return outline.chunks.any { mayEndDone(SummaryLevel.CHUNK, it.orderIndex) }
        // por capítulo: null si no tendrá fila nunca; si no, si puede acabar DONE
        val chapters = outline.chapters.mapIndexed { i, chapter ->
            val row = byUnit[SummaryLevel.CHAPTER to chapter.orderIndex]
            when {
                row != null -> row.status != SummaryStatus.FAILED
                outline.chunksOfChapter(i).any { mayEndDone(SummaryLevel.CHUNK, it.orderIndex) } -> true
                else -> null
            }
        }
        return chapters.none { it == null } && chapters.any { it == true }
    }

    private fun List<TextSummaryRecord>.pendingOf(level: SummaryLevel): Int =
        count { it.level == level && it.status == SummaryStatus.PENDING }
}
