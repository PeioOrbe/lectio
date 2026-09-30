package app.lectio.domain

import app.lectio.core.model.QualityTier
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSummaryRecord
import app.lectio.qgen.api.BookQuestionMarks
import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.GeneratedQuestionSet
import app.lectio.qgen.api.GeneratorIds
import app.lectio.qgen.api.ModelDigest
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.RemoteModelTarget
import java.time.Clock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/**
 * **Una pasada de la cola del modelo del PC** (fase 9, docs/10 §145–§148b): toma la siguiente unidad
 * pendiente ([SummaryQueueOrder]), le pide al PC su resumen y sus preguntas ([BookQuestionModel]) y
 * guarda lo que vuelva, una unidad detrás de otra, hasta que no queda nada, se acaba el tiempo o algo
 * obliga a parar. La llama el trabajador de WorkManager (`SummaryQueueWorker`) con [PASS_BUDGET].
 *
 * **Antes de cada unidad**, en este orden, cualquiera de estos para la pasada:
 *  1. los ajustes no dejan enviar ([RemoteModelAccess.targetOf] nulo) → [QueueStop.NOT_ALLOWED];
 *  2. alguien presenta (la puerta, regla 4) → [QueueStop.PRESENTING];
 *  3. se acabó el presupuesto de la pasada → [QueueStop.BUDGET];
 *  4. no queda ninguna pendiente que se pueda pedir → [QueueStop.EMPTY].
 *
 * **Regla 4.** Ninguna petición sale con la puerta ocupada, y la que está en curso **se cancela** en
 * cuanto alguien empieza a presentar: la llamada corre en carrera con la puerta, y si gana la puerta el
 * adaptador recibe la cancelación y cierra la conexión (ver [BookQuestionModel]). La fila no se toca y no
 * gasta intento —no ha hecho nada mal—, y la pasada para con [QueueStop.PRESENTING]; la cola vuelve a
 * arrancar cuando la puerta se libera (`SummaryQueueGate`). La puerta se mira otra vez **antes de tratar**
 * una respuesta, como pide [PresentationGate]: guardarla también es trabajo, y con alguien midiendo se
 * tira y se vuelve a pedir después. Es más estricto que «mientras se presentan palabras»: entre dos trozos
 * de una lectura de corrido tampoco se llama, porque el resumen de la tanda también sostiene la puerta.
 *
 * **Qué gasta intentos** (ver [ModelOutcome]): un fallo de **transporte** no —el PC apagado, fuera de la
 * red, un tiempo agotado—: la fila espera ([SummaryRepository.markWaiting]) y la pasada para con
 * [QueueStop.UNREACHABLE] para que WorkManager reintente con su backoff. Un modelo que no está en el
 * servidor tampoco, y para sin reintentar ([QueueStop.MODEL_MISSING]). Una respuesta inútil gasta uno, y a
 * los [MAX_ATTEMPTS] la fila queda FAILED; un trozo que no cabe en el contexto queda FAILED a la primera.
 * Una fila FAILED es final en la fase 9.
 *
 * **Lo que se envía** es lo de docs/10 §148b y nada más: por un trozo, su cuerpo **sin `trim`** y los
 * resúmenes anteriores de su capítulo; por un capítulo o por el libro, solo resúmenes
 * (`SummaryPlanner.partsOf`), nunca texto.
 *
 * **Lo que se guarda.** Las preguntas, en `question_set` con [GeneratorIds.REMOTE_LLM], calidad B, sin
 * variante y con la marca del nivel en su versión ([BookQuestionMarks]), que es lo que las deja fuera de
 * la caché del resolutor, de la línea base y de los experimentos (regla 8). La fila, DONE con el modelo
 * que contestó, la versión de los prompts y el conjunto, o sin conjunto y con el porqué si no quedó
 * ninguna pregunta. Cada fila que se cierra —DONE o FAILED— **promueve** lo que desbloquea: el capítulo
 * cuando se cierra su último trozo, el libro cuando se cierra su última unidad.
 *
 * Las marcas de tiempo salen de [clock] y el presupuesto se mide con [timeSource], que es monótono; nada
 * de `currentTimeMillis` (regla 4). Nada de esto temporiza la presentación.
 *
 * Recibe la puerta de la presentación por constructor y nunca lee `PresentationGate.process` (fase 9,
 * arreglo 2).
 */
@Suppress("LongParameterList") // los cuatro puertos que lee y escribe, el modelo, la puerta y los dos relojes
class ProcessSummaryQueue(
    private val summaries: SummaryRepository,
    private val texts: TextRepository,
    private val questions: QuestionRepository,
    private val model: BookQuestionModel,
    private val settings: SettingsRepository,
    private val gate: PresentationGate,
    private val clock: Clock,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : SummaryQueueRunner {

    override suspend fun run(budget: Duration): QueuePass {
        val started = timeSource.markNow()
        val skipped = mutableSetOf<String>()
        var processed = 0
        while (true) {
            val step = turn(started, budget, skipped)
            if (step.counted) processed++
            step.stop?.let { return QueuePass(processed, it) }
        }
    }

    /**
     * Las comprobaciones de antes de cada unidad y, si pasan, la unidad. Los ajustes se releen cada vez:
     * apagar la función o cambiar de servidor a mitad de una pasada la para en la unidad siguiente.
     */
    private suspend fun turn(
        started: TimeMark,
        budget: Duration,
        skipped: MutableSet<String>,
    ): Turn {
        val target = RemoteModelAccess.targetOf(settings.preferences.first())
        val blocked = when {
            target == null -> QueueStop.NOT_ALLOWED
            gate.isPresenting -> QueueStop.PRESENTING
            started.elapsedNow() >= budget -> QueueStop.BUDGET
            else -> null
        }
        if (blocked != null || target == null) return Turn.stop(blocked ?: QueueStop.NOT_ALLOWED)
        return SummaryQueueOrder.next(summaries.pending(), skipped)
            ?.let { unit(it, target, skipped) }
            ?: Turn.stop(QueueStop.EMPTY)
    }

    /**
     * Una unidad: su texto, lo que se le envía, la llamada en carrera con la puerta y lo que se hace con la
     * respuesta. Un texto que ya no existe o que ya no puede ir al PC (`SummaryPlanner.isEligible`: quitado,
     * del corpus o reservado) se salta entero en esta pasada, sin tocar sus filas; lo mismo uno cuyo cuerpo
     * no se puede leer, que deja su fila esperando.
     */
    private suspend fun unit(
        row: TextSummaryRecord,
        target: RemoteModelTarget,
        skipped: MutableSet<String>,
    ): Turn {
        val text = texts.get(row.textId)?.takeIf { SummaryPlanner.isEligible(it) }
        if (text == null) {
            skipped += row.textId
            return Turn.SKIPPED
        }
        val book = Book(text, texts.outlineOf(text.id))
        val prepared = if (row.level == SummaryLevel.CHUNK) chunkRequest(row, book) else digestRequest(row, book)
        return when (prepared) {
            is Prepared.Wait -> {
                summaries.markWaiting(row.id, prepared.error, clock.instant())
                skipped += row.textId
                Turn.SKIPPED
            }
            is Prepared.Fail -> {
                close(row, book, attempts = row.attempts, error = prepared.error)
                Turn.COUNTED
            }
            is Prepared.Ask -> whileNobodyPresents { prepared.call(target) }
                ?.let { treat(row, book, it) }
                ?: Turn.stop(QueueStop.PRESENTING)
        }
    }

    /**
     * Un trozo: su cuerpo **sin `trim`** (`contenido.substring(charStart, charEnd)`, la unidad de los offsets
     * de la evidencia, docs/06 §2.2), el título de su capítulo y los resúmenes anteriores de ese capítulo.
     * Si el cuerpo del texto no se puede leer —el fichero falta tras una restauración—, la fila espera; si el
     * trozo ya no existe o ya no es el que se encoló —su hash cambió, o no cabe en el cuerpo—, no se le
     * podrá pedir nunca y queda FAILED.
     */
    private suspend fun chunkRequest(
        row: TextSummaryRecord,
        book: Book,
    ): Prepared {
        val content = texts.contentOrNull(book.text.id)
        val segment = row.segmentId?.let { texts.segment(it) }?.takeIf { it.kind == SegmentKind.CHUNK }
        return when {
            content == null -> Prepared.Wait(CONTENT_MISSING)
            segment == null -> Prepared.Fail(SEGMENT_MISSING)
            segment.contentHash != row.segmentHash || !segment.fitsIn(content) -> Prepared.Fail(SEGMENT_CHANGED)
            else -> {
                val request = ChunkDigestRequest(
                    body = content.substring(segment.charStart, segment.charEnd),
                    chapterLabel = book.outline.chapterLabel(book.outline.chapterIndexOf(segment)),
                    previousSummaries = SummaryPlanner.previousSummaries(row, book.outline, book.rows()),
                    language = book.text.language,
                    segmentHash = row.segmentHash,
                    attempt = row.attempts,
                )
                Prepared.Ask { target -> model.digestChunk(target, request) }
            }
        }
    }

    /**
     * Un capítulo o el libro: **solo los resúmenes** de sus partes cerradas (`SummaryPlanner.partsOf`).
     * Sin ninguna —fallaron todas, o el capítulo ya no está— no hay nada que resumir, y queda FAILED.
     */
    private suspend fun digestRequest(
        row: TextSummaryRecord,
        book: Book,
    ): Prepared {
        val parts = SummaryPlanner.partsOf(row, book.outline, book.rows())
        if (parts.isEmpty()) return Prepared.Fail(NOTHING_TO_SUMMARIZE)
        val chapterLabel = if (row.level == SummaryLevel.CHAPTER) {
            book.outline.chapterLabel(book.outline.chapters.indexOfFirst { it.orderIndex == row.orderIndex })
        } else {
            ""
        }
        val request = DigestRequest(
            level = row.level,
            bookTitle = book.text.title,
            chapterLabel = chapterLabel,
            parts = parts,
            language = book.text.language,
            segmentHash = row.segmentHash,
            attempt = row.attempts,
        )
        return Prepared.Ask { target -> model.digest(target, request) }
    }

    /** Lo que se hace con cada respuesta del PC, ya con la puerta libre. */
    private suspend fun treat(
        row: TextSummaryRecord,
        book: Book,
        outcome: ModelOutcome,
    ): Turn = when (outcome) {
        is ModelOutcome.Done -> {
            done(row, book, outcome.digest)
            Turn.COUNTED
        }
        is ModelOutcome.Unreachable -> {
            summaries.markWaiting(row.id, noteOf(UNREACHABLE, outcome.reason), clock.instant())
            Turn.stop(QueueStop.UNREACHABLE, counted = true)
        }
        is ModelOutcome.ModelMissing -> {
            summaries.markWaiting(row.id, noteOf(MODEL_MISSING, outcome.model), clock.instant())
            Turn.stop(QueueStop.MODEL_MISSING, counted = true)
        }
        // el adaptador aplica también la política de red: si dice que no, son los ajustes y no la fila
        is ModelOutcome.NotAllowed -> Turn.stop(QueueStop.NOT_ALLOWED)
        is ModelOutcome.Unusable -> {
            val attempts = row.attempts + 1
            val error = noteOf(UNUSABLE, outcome.reason)
            if (attempts >= MAX_ATTEMPTS) {
                close(row, book, attempts, error)
            } else {
                summaries.markAttempt(row.id, attempts, failed = false, error = error, at = clock.instant())
            }
            Turn.COUNTED
        }
        is ModelOutcome.TooLong -> {
            val sizes = "${outcome.estimatedTokens}/${outcome.budgetTokens}"
            close(row, book, attempts = row.attempts + 1, error = noteOf(TOO_LONG, sizes))
            Turn.COUNTED
        }
    }

    /**
     * Cierra [row] con lo que devolvió el modelo: sus preguntas, si quedó alguna, en un conjunto del libro;
     * la fila DONE con el resumen, el modelo que contestó, la versión de los prompts y el conjunto, o sin
     * conjunto y con el porqué (`NO_QUESTIONS: KEY_MISMATCH=1, …`); y lo que eso desbloquea.
     */
    private suspend fun done(
        row: TextSummaryRecord,
        book: Book,
        digest: ModelDigest,
    ) {
        val setId = digest.questions.takeIf { it.isNotEmpty() }?.let { written ->
            val set = GeneratedQuestionSet(
                segmentHash = row.segmentHash,
                generatorId = GeneratorIds.REMOTE_LLM,
                generatorVersion = BookQuestionMarks.versionOf(digest.promptVersion, digest.model, row.level),
                qualityTier = QualityTier.B,
                language = book.text.language,
                questions = written,
                variant = null,
            )
            questions.persist(set, segmentId = row.segmentId).set.id
        }
        summaries.markDone(
            id = row.id,
            summary = digest.summary,
            model = digest.model,
            promptVersion = digest.promptVersion,
            questionSetId = setId,
            note = if (setId == null) noQuestionsNote(digest.discarded) else null,
            at = clock.instant(),
        )
        promote(book)
    }

    /** [row] FAILED con [attempts] gastados, y lo que eso desbloquea: un capítulo se resume sin ella. */
    private suspend fun close(
        row: TextSummaryRecord,
        book: Book,
        attempts: Int,
        error: String,
    ) {
        summaries.markAttempt(row.id, attempts, failed = true, error = error, at = clock.instant())
        promote(book)
    }

    /**
     * Encola los capítulos y el libro que la fila recién cerrada desbloquea (`SummaryPlanner.missingRows`
     * sobre las filas de ahora). **Sin trozos leídos**, a propósito: los trozos los encola quien sabe qué se
     * leyó (`EnqueueBookSummaries`); aquí solo sube de nivel lo que ya está en la cola.
     */
    private suspend fun promote(book: Book) {
        val rows = SummaryPlanner.missingRows(book.text, book.outline, emptySet(), book.rows(), clock.instant())
        if (rows.isNotEmpty()) summaries.enqueue(rows)
    }

    /**
     * [call] en carrera con la puerta de la presentación: su respuesta, o null si alguien presentaba antes
     * de empezar, empezó a presentar mientras tanto —y entonces la llamada se cancela— o presenta cuando la
     * respuesta vuelve. El vigilante se suscribe **antes** de lanzar la llamada: con la puerta ya ocupada, la
     * petición no llega a salir.
     */
    private suspend fun whileNobodyPresents(call: suspend () -> ModelOutcome): ModelOutcome? = coroutineScope {
        val busy = async(start = CoroutineStart.UNDISPATCHED) { gate.presenting.first { it } }
        val outcome = if (busy.isCompleted) {
            null
        } else {
            val answer = async(start = CoroutineStart.UNDISPATCHED) { call() }
            select<ModelOutcome?> {
                answer.onAwait { it }
                busy.onAwait { null }
            }
        }
        coroutineContext.cancelChildren()
        outcome
    }?.takeUnless { gate.isPresenting }

    /** El texto de la unidad y su estructura. Las filas se releen cuando hacen falta, porque cambian. */
    private inner class Book(
        val text: TextRecord,
        val outline: BookOutline,
    ) {
        suspend fun rows(): List<TextSummaryRecord> = summaries.ofText(text.id)
    }

    /** Qué se hace con una unidad antes de llamar al PC. */
    private sealed interface Prepared {
        /** No se puede pedir **ahora**: la fila espera y el texto se salta en esta pasada. */
        data class Wait(val error: String) : Prepared

        /** No se podrá pedir **nunca**: la fila queda FAILED sin llamar al PC. */
        data class Fail(val error: String) : Prepared

        /** La petición, lista para salir hacia el servidor que digan los ajustes. */
        class Ask(val call: suspend (RemoteModelTarget) -> ModelOutcome) : Prepared
    }

    /** Cómo acabó una unidad: si cuenta en [QueuePass.processed] y si para la pasada. */
    private data class Turn(
        val counted: Boolean,
        val stop: QueueStop? = null,
    ) {
        companion object {
            /** Saltada sin cerrarla ni pedirla: no cuenta. */
            val SKIPPED = Turn(counted = false)

            /** Cerrada o pedida, y la pasada sigue. */
            val COUNTED = Turn(counted = true)

            fun stop(
                stop: QueueStop,
                counted: Boolean = false,
            ) = Turn(counted, stop)
        }
    }

    companion object {
        /**
         * Los intentos de **contenido** que admite una fila antes de quedar FAILED. Una cifra 🟦 (docs/01):
         * cada uno lleva una semilla distinta (el intento entra en ella), y tres dan margen a una salida mala
         * sin gastar la GPU del PC en un trozo que el modelo no sabe resumir.
         */
        const val MAX_ATTEMPTS = 3

        /**
         * Lo que dura una pasada como mucho, por debajo de los 10 minutos que WorkManager deja a un trabajo:
         * una llamada puede tardar hasta 3 (`:qgen:remote`), y el presupuesto solo se mira entre dos
         * unidades. Con cola por delante sigue otra pasada ([QueueStop.BUDGET]). Una cifra 🟦.
         */
        val PASS_BUDGET: Duration = 6.minutes

        /**
         * Los motivos que la pasada escribe en `lastError`, delante de su detalle (`"UNREACHABLE: …"`).
         * Acaban guardados en la fila y en el volcado, así que no cambian. [UNREACHABLE] lo lee además
         * `ObserveBookGeneration` para decir que el último intento no llegó al PC.
         */
        const val UNREACHABLE = "UNREACHABLE"

        /** El servidor contesta y no tiene el modelo: `"MODEL_MISSING: <modelo>"`. No gasta intento. */
        const val MODEL_MISSING = "MODEL_MISSING"

        /** Una respuesta que no sirve (JSON roto, resumen vacío, un 4xx): gasta un intento. */
        const val UNUSABLE = "UNUSABLE"

        /** El trozo no cabe en el contexto: `"TOO_LONG: estimados/presupuesto"`, en tokens. FAILED directo. */
        const val TOO_LONG = "TOO_LONG"

        /** Una fila DONE sin ninguna pregunta utilizable, con los motivos de descarte detrás. */
        const val NO_QUESTIONS = "NO_QUESTIONS"

        /** El cuerpo del texto no se pudo leer: la fila espera, sin gastar intento. */
        const val CONTENT_MISSING = "CONTENT_MISSING"

        /** El trozo de la fila ya no existe: FAILED sin llamar al PC. */
        const val SEGMENT_MISSING = "SEGMENT_MISSING"

        /** El trozo ya no es el que se encoló (otro hash, o no cabe en el cuerpo): FAILED sin llamar al PC. */
        const val SEGMENT_CHANGED = "SEGMENT_CHANGED"

        /** Un capítulo o el libro sin ninguna parte resumida: FAILED sin llamar al PC. */
        const val NOTHING_TO_SUMMARIZE = "NOTHING_TO_SUMMARIZE"

        /** `"CÓDIGO: detalle"`, o el código solo si no hay detalle. */
        internal fun noteOf(
            code: String,
            detail: String,
        ): String = if (detail.isBlank()) code else "$code: $detail"

        /**
         * Por qué una unidad terminó sin preguntas: `NO_QUESTIONS: KEY_MISMATCH=1, QUOTE_NOT_FOUND=2`, con los
         * motivos por orden alfabético para que la misma respuesta deje siempre la misma nota.
         */
        internal fun noQuestionsNote(discarded: Map<String, Int>): String = noteOf(
            NO_QUESTIONS,
            discarded.entries.sortedBy { it.key }.joinToString(", ") { "${it.key}=${it.value}" },
        )

        /** Si el trozo cabe entero en el cuerpo del texto; si no, el cuerpo no es el que se troceó. */
        private fun TextSegmentRecord.fitsIn(content: String): Boolean =
            charStart in 0..charEnd && charEnd <= content.length
    }
}

/**
 * Capítulos y trozos de un texto como los ve la cola del modelo del PC. Lo usan quien encola
 * (`EnqueueBookSummaries`) y la pasada ([ProcessSummaryQueue]), que tienen que ver el mismo libro.
 */
internal suspend fun TextRepository.outlineOf(textId: String): BookOutline = BookOutline(
    chapters = segments(textId, SegmentKind.CHAPTER),
    chunks = segments(textId, SegmentKind.CHUNK),
)

/** El cuerpo de un texto, o null si no se puede leer; la cancelación sigue su camino. */
private suspend fun TextRepository.contentOrNull(textId: String): String? = runCatching { content(textId) }
    .onFailure { if (it !is Exception || it is CancellationException) throw it }
    .getOrNull()
