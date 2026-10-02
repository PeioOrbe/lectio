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
 * de cada nivel, y una FAILED no cuenta —es final en la fase 9 y sus preguntas no llegan nunca—. Tampoco
 * una PENDING **retenida** (docs/10 §147 y G467): encolada antes de confirmar el aviso, de un libro no leído
 * desde entonces ([SummaryConsent.sendable]). La pasada no la pide, así que no espera al PC sino a que se
 * vuelva a leer el libro; para el libro y sus capítulos vale como una unidad que no se cerrará.
 *
 * **[BookGeneration.bookPending]** es la fila del libro PENDING o, **sin fila todavía**, el libro terminado
 * —todos sus trozos leídos, como `TextOverview` (`chunksRead == chunkCount > 0`)— y con nivel de libro
 * (`BookOutline.hasBookLevel`). En ese segundo caso nadie ha encolado aún el libro, y decir que falta solo
 * es verdad si **va a llegar**; si no, la ficha lo diría para siempre. Por eso exige además:
 *  - que el texto pueda ir al PC (`SummaryPlanner.isEligible`);
 *  - que sus trozos **vayan a entrar en la cola**: los que ya tienen fila están, y los leídos sin fila solo
 *    entran si su última lectura es de después de encender la función (`enqueueTouchedSince`, con
 *    `remoteLlmAcceptedAt`, y su relleno). `enqueueAllInPipeline` promueve capítulos y libro pero ya no
 *    rellena trozos (R3 de la revisión de la fase 9): un libro leído entero, o acabado de leer, con la
 *    función apagada y no tocado después no se envía (decisión de la fase 9), y no espera a nada;
 *  - y que sus unidades no lo bloqueen: un capítulo en el que fallaron todos los trozos no tendrá nunca
 *    resumen ni fila, y sin él el libro no se encola (`SummaryPlanner.missingRows`); tampoco si fallaron
 *    todas sus unidades. Lo que no ha terminado y va a entrar —PENDING, o leído y sin fila de un libro tocado
 *    después de encender la función— cuenta como que puede salir bien.
 *
 * **Sin el cuerpo del texto** (R1 de la revisión de la fase 9), sus trozos no esperan al PC: esperan a que
 * se vuelva a importar el original. El cuerpo es del texto y no de la fila, y la pasada solo lo descubre
 * con el primer trozo pendiente del texto —el que pide primero ([SummaryQueueOrder]), al que apunta
 * `CONTENT_MISSING`— antes de saltarse el texto entero. Así que, si ese trozo está en `CONTENT_MISSING`,
 * **todos** los trozos pendientes del texto van a [BookGeneration.chunksWithoutBody] y ninguno a
 * [BookGeneration.chunksPending]; y si no lo está —la pasada ya pudo leer el cuerpo—, una marca que quede en
 * otro trozo es de antes y no cuenta. Tampoco hacen llegar el libro: sin el cuerpo no se cierran.
 *
 * **[BookGeneration.lastProblem]**, como lo define su KDoc: el código del `lastError` de la fila con el
 * `lastAttemptAt` más reciente (`ProcessSummaryQueue.codeOf`). Una fila en `CONTENT_MISSING` no cuenta
 * como intento: conserva el `lastAttemptAt` de uno anterior, pero su motivo ya no es el de ese intento.
 */
internal object BookGenerationRules {
    fun of(
        rows: List<TextSummaryRecord>,
        text: TextRecord?,
        outline: BookOutline,
        reading: BookReading,
        preferences: UserPreferences,
    ): BookGeneration {
        val held = heldOf(rows, reading, preferences)
        val live = rows.filterNot { it.id in held }
        val book = rows.firstOrNull { it.level == SummaryLevel.BOOK }
        val pendingChunks = live.pendingOf(SummaryLevel.CHUNK)
        val bodyMissing = pendingChunks.minByOrNull { it.orderIndex }?.isWithoutBody() == true
        val latest = rows
            .filter { it.lastAttemptAt != null && !it.isWithoutBody() }
            .maxWithOrNull(compareBy<TextSummaryRecord> { it.lastAttemptAt }.thenBy { it.id })
        return BookGeneration(
            chunksPending = if (bodyMissing) 0 else pendingChunks.size,
            chaptersPending = live.pendingOf(SummaryLevel.CHAPTER).size,
            bookPending = if (book != null) {
                book.status == SummaryStatus.PENDING && book.id !in held
            } else {
                bookComing(rows, held, text, outline, reading, preferences, bodyMissing)
            },
            chunksWithoutBody = if (bodyMissing) pendingChunks.size else 0,
            lastProblem = latest?.let { problemOf(it.lastError) },
            attempted = latest != null,
            access = RemoteModelAccess.of(preferences),
            held = held.size,
        )
    }

    /**
     * Qué dice de su intento el `lastError` de una fila, por su código. Null si el PC la procesó —DONE, con
     * o sin preguntas, o una respuesta inútil o cortada por tiempo, que gastan intento— o si no hay motivo.
     */
    fun problemOf(lastError: String?): QueueProblem? = when (ProcessSummaryQueue.codeOf(lastError)) {
        ProcessSummaryQueue.UNREACHABLE -> QueueProblem.UNREACHABLE
        ProcessSummaryQueue.SERVER_ERROR -> QueueProblem.SERVER_ERROR
        ProcessSummaryQueue.SERVER_INCOMPATIBLE -> QueueProblem.SERVER_INCOMPATIBLE
        ProcessSummaryQueue.MODEL_MISSING -> QueueProblem.MODEL_MISSING
        in NOT_SENDABLE_CODES -> QueueProblem.NOT_SENDABLE
        else -> null
    }

    /** Lo que el móvil cierra sin enviar nada al PC ([QueueProblem.NOT_SENDABLE]). */
    private val NOT_SENDABLE_CODES = setOf<String?>(
        ProcessSummaryQueue.TOO_LONG,
        ProcessSummaryQueue.SEGMENT_MISSING,
        ProcessSummaryQueue.SEGMENT_CHANGED,
        ProcessSummaryQueue.NOTHING_TO_SUMMARIZE,
    )

    /**
     * Las filas PENDING **retenidas** (docs/10 §147 y G467): encoladas antes de confirmar el aviso, de un libro
     * que no se ha leído desde entonces ([SummaryConsent.sendable]). Siguen en la cola, pero la pasada no las
     * pide, así que no esperan al PC: esperan a que vuelvas a leer el libro, y decir otra cosa sería falso (P1).
     */
    private fun heldOf(
        rows: List<TextSummaryRecord>,
        reading: BookReading,
        preferences: UserPreferences,
    ): Set<String> {
        val acceptedAt = preferences.coherent().remoteLlmAcceptedAt
        return rows
            .filter { it.status == SummaryStatus.PENDING }
            .filterNot { SummaryConsent.sendable(it, reading.lastReadAt, acceptedAt) }
            .mapTo(mutableSetOf()) { it.id }
    }

    /** El libro sin fila: terminado, con nivel de libro, camino de la cola y sin nada que lo bloquee. */
    @Suppress("LongParameterList") // las cinco fuentes de BookGenerationRules.of, las retenidas y el cuerpo
    private fun bookComing(
        rows: List<TextSummaryRecord>,
        held: Set<String>,
        text: TextRecord?,
        outline: BookOutline,
        reading: BookReading,
        preferences: UserPreferences,
        bodyMissing: Boolean,
    ): Boolean {
        val finished = outline.chunks.isNotEmpty() && outline.chunks.all { it.id in reading.completedChunkIds }
        val acceptedAt = preferences.coherent().remoteLlmAcceptedAt
        val readSinceAccepted = acceptedAt != null && reading.lastReadAt?.isBefore(acceptedAt) == false
        return when {
            text == null || !SummaryPlanner.isEligible(text) -> false
            !finished || !outline.hasBookLevel -> false
            else -> canReachBook(
                outline = outline,
                rows = rows,
                held = held,
                unqueuedWillCome = readSinceAccepted,
                bodyMissing = bodyMissing,
            )
        }
    }

    /**
     * Si, con todos los trozos leídos, el libro todavía puede encolarse: todas sus unidades pueden llegar a
     * cerrarse con fila y alguna puede acabar DONE.
     *
     * Un trozo leído **sin fila** solo la tendrá si el texto se leyó después de encender la función
     * ([unqueuedWillCome]: lo encuentra `enqueueTouchedSince`, con su relleno); `enqueueAllInPipeline` ya no
     * rellena trozos (R3 de la revisión de la fase 9), así que el de un libro leído con la función apagada y
     * no tocado después no entrará nunca, y bloquea su capítulo. Una fila **retenida** ([held], docs/10 §147)
     * vale lo mismo: está en la cola, pero no saldrá mientras no se vuelva a leer el libro, así que no se cerrará.
     * Y **sin el cuerpo del texto** ([bodyMissing]) ningún trozo sin cerrar se cerrará.
     */
    private fun canReachBook(
        outline: BookOutline,
        rows: List<TextSummaryRecord>,
        held: Set<String>,
        unqueuedWillCome: Boolean,
        bodyMissing: Boolean,
    ): Boolean {
        val ends = UnitEnds(rows.associateBy { it.level to it.orderIndex }, held, unqueuedWillCome, bodyMissing)
        val units = if (!outline.hasChapterLevel) {
            outline.chunks.map { ends.chunk(it.orderIndex) }
        } else {
            outline.chapters.mapIndexed { i, chapter ->
                ends.chapter(chapter.orderIndex, outline.chunksOfChapter(i).map { ends.chunk(it.orderIndex) })
            }
        }
        return units.none { it == null } && units.any { it == true }
    }

    /**
     * Cómo acaba cada unidad del libro, para [canReachBook]: `null` si no se cerrará nunca; si no, si puede
     * acabar DONE. Va aparte para que cada regla se lea sola —y para no pasar del límite de complejidad de
     * detekt, que cuenta las funciones locales dentro de la que las contiene—.
     */
    private class UnitEnds(
        private val byUnit: Map<Pair<SummaryLevel, Int>, TextSummaryRecord>,
        private val held: Set<String>,
        private val unqueuedWillCome: Boolean,
        private val bodyMissing: Boolean,
    ) {
        fun chunk(orderIndex: Int): Boolean? {
            val row = byUnit[SummaryLevel.CHUNK to orderIndex]
            return when {
                row?.status == SummaryStatus.DONE -> true
                row?.status == SummaryStatus.FAILED -> false
                bodyMissing || (row == null && !unqueuedWillCome) || (row != null && row.id in held) -> null
                else -> true
            }
        }

        /**
         * Un capítulo sin fila la tendrá si todos sus trozos se cierran y alguno acaba DONE
         * (`SummaryPlanner.missingRows`); si no, no la tendrá nunca. Uno retenido no saldrá.
         */
        fun chapter(
            orderIndex: Int,
            chunkEnds: List<Boolean?>,
        ): Boolean? {
            val row = byUnit[SummaryLevel.CHAPTER to orderIndex]
            return when {
                row != null && row.id in held -> null
                row != null -> row.status != SummaryStatus.FAILED
                chunkEnds.any { it == null } || chunkEnds.none { it == true } -> null
                else -> true
            }
        }
    }

    private fun List<TextSummaryRecord>.pendingOf(level: SummaryLevel): List<TextSummaryRecord> =
        filter { it.level == level && it.status == SummaryStatus.PENDING }

    /** Una fila que la pasada dejó esperando porque falta el cuerpo del texto. */
    private fun TextSummaryRecord.isWithoutBody(): Boolean =
        status == SummaryStatus.PENDING && ProcessSummaryQueue.codeOf(lastError) == ProcessSummaryQueue.CONTENT_MISSING
}
