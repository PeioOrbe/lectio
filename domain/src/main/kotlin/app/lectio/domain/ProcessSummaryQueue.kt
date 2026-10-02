package app.lectio.domain

import app.lectio.core.model.QualityTier
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.coherent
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
import java.time.Instant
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
 *  4. no queda ninguna pendiente que se pueda pedir → [QueueStop.EMPTY], o [QueueStop.SERVER_ERROR] si en
 *     esta pasada se saltó algún texto porque su PC contestó con un error. Una fila encolada antes de
 *     confirmar el aviso y de un libro no leído desde entonces no se puede pedir ([SummaryConsent], docs/10
 *     §147): se queda en la cola sin tocarla.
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
 * **Qué gasta intentos y qué para la pasada** (ver [ModelOutcome]; R1 de la revisión de la fase 9). Lo que
 * no es culpa de la fila no gasta ninguno, y la fila espera ([SummaryRepository.markWaiting]) con su motivo:
 *  - la conexión no se abrió —el PC apagado o fuera de la red— → la pasada para con
 *    [QueueStop.UNREACHABLE], y WorkManager reintenta con su backoff;
 *  - el PC contestó con un 5xx o no terminó dentro del plazo de lectura → `SERVER_ERROR`, y la pasada
 *    **salta ese texto y sigue con los demás**: puede ser cosa de esa unidad, y una sola no puede parar la
 *    cola de todos. En las pasadas siguientes ese texto va detrás ([SummaryQueueOrder]);
 *  - el servidor no tiene el modelo → para con [QueueStop.MODEL_MISSING], que se reintenta con backoff;
 *  - lo que contesta no es un Ollama que entienda la petición → para con [QueueStop.SERVER_INCOMPATIBLE],
 *    que no se reintenta: falla igual con todas las filas hasta que cambie algo.
 *
 * Una respuesta inútil gasta uno, y a los [MAX_ATTEMPTS] la fila queda FAILED; un trozo que no cabe en el
 * contexto queda FAILED a la primera. Una unidad que WorkManager corta por tiempo también gasta uno
 * ([spendInterruptedUnit], R2): si no, una que no cabe en su ventana se pediría para siempre. El cuerpo del
 * texto que falta no es un intento: la fila espera sin instante de intento ([SummaryRepository.markBlocked]).
 * Una fila FAILED es final en la fase 9.
 *
 * **Lo que se envía** es lo de docs/10 §148b y nada más: por un trozo, su cuerpo **sin `trim`** y los
 * resúmenes anteriores de su capítulo; por un capítulo o por el libro, solo resúmenes
 * (`SummaryPlanner.partsOf`), nunca texto.
 *
 * **Lo que se guarda.** Las preguntas, en `question_set` con [GeneratorIds.REMOTE_LLM], calidad B, sin
 * variante y con la marca del nivel y del texto en su versión ([BookQuestionMarks]), que es lo que las deja
 * fuera de la caché del resolutor, de la línea base y de los experimentos (regla 8), y lo que impide que dos
 * textos con un trozo idéntico compartan conjunto (R4). La fila, DONE con el modelo que contestó, la versión
 * de los prompts y el conjunto, o sin conjunto y con el porqué si no quedó ninguna pregunta. Cada fila que
 * se cierra —DONE o FAILED— **promueve** lo que desbloquea: el capítulo cuando se cierra su último trozo, el
 * libro cuando se cierra su última unidad.
 *
 * Las marcas de tiempo salen de [clock] y el presupuesto se mide con [timeSource], que es monótono; nada
 * de `currentTimeMillis` (regla 4). Nada de esto temporiza la presentación.
 *
 * Recibe la puerta de la presentación por constructor y nunca lee `PresentationGate.process` (fase 9,
 * arreglo 2).
 */
// LongParameterList: los cinco puertos que lee y escribe, el modelo, la puerta y los dos relojes.
// TooManyFunctions: un paso de la pasada por función —turno, qué se puede enviar, unidad, petición, respuesta,
// intento y promoción—, cada uno con su nombre.
@Suppress("LongParameterList", "TooManyFunctions")
class ProcessSummaryQueue(
    private val summaries: SummaryRepository,
    private val texts: TextRepository,
    private val questions: QuestionRepository,
    private val model: BookQuestionModel,
    private val settings: SettingsRepository,
    private val gate: PresentationGate,
    private val clock: Clock,
    private val sessions: SessionRepository,
    private val timeSource: TimeSource = TimeSource.Monotonic,
) : SummaryQueueRunner {

    /** La unidad cuya llamada al PC está en curso, con su libro; null mientras no se espera al PC. */
    @Volatile
    private var inFlight: InFlight? = null

    /**
     * **La unidad en curso** (R2 de la revisión de la fase 9): la fila tal como se pidió, mientras la pasada
     * espera la respuesta del PC, y null el resto del tiempo. Si la pasada se cancela a mitad de la llamada
     * se queda puesta, que es lo que deja a [spendInterruptedUnit] saber a quién cobrarle el intento.
     */
    val inProgress: TextSummaryRecord?
        get() = inFlight?.row

    override suspend fun run(budget: Duration): QueuePass {
        inFlight = null
        val started = timeSource.markNow()
        val skipped = mutableSetOf<String>()
        var processed = 0
        var serverError = false
        while (true) {
            val step = turn(started, budget, skipped)
            if (step.counted) processed++
            if (step.serverError) serverError = true
            step.stop?.let { stop ->
                // sin nada más que pedir, pero con textos saltados porque su PC contestó con un error:
                // esperar sí sirve, y quien reintenta es el backoff de WorkManager
                val end = if (stop == QueueStop.EMPTY && serverError) QueueStop.SERVER_ERROR else stop
                return QueuePass(processed, end)
            }
        }
    }

    /**
     * La unidad en curso gasta un intento de contenido con `TIMED_OUT`, y a los [MAX_ATTEMPTS] queda FAILED
     * y promueve lo que desbloquea, como una respuesta inútil. Lo llama el trabajador cuando WorkManager
     * para la pasada por tiempo (`STOP_REASON_TIMEOUT`); con la unidad ya cerrada por otro camino la
     * escritura no prende, como todas las de [SummaryRepository].
     */
    override suspend fun spendInterruptedUnit(): Boolean {
        val interrupted = inFlight ?: return false
        inFlight = null
        val row = interrupted.row
        val attempts = row.attempts + 1
        attempt(row, interrupted.book, attempts, noteOf(TIMED_OUT, ""), failed = attempts >= MAX_ATTEMPTS)
        return true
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
        val preferences = settings.preferences.first()
        val target = RemoteModelAccess.targetOf(preferences)
        val blocked = when {
            target == null -> QueueStop.NOT_ALLOWED
            gate.isPresenting -> QueueStop.PRESENTING
            started.elapsedNow() >= budget -> QueueStop.BUDGET
            else -> null
        }
        if (blocked != null || target == null) return Turn.stop(blocked ?: QueueStop.NOT_ALLOWED)
        return SummaryQueueOrder.next(sendable(preferences.coherent().remoteLlmAcceptedAt), skipped)
            ?.let { unit(it, target, skipped) }
            ?: Turn.stop(QueueStop.EMPTY)
    }

    /**
     * Las filas pendientes que pueden salir hacia el PC ([SummaryConsent.sendable], docs/10 §147 y G467): una
     * encolada antes de confirmar el aviso —apagar la función deja las filas donde estaban, y una restauración
     * puede traerlas— solo sale si su libro se ha leído desde entonces. Las retenidas **no se tocan**: ni
     * intento, ni `lastError`, ni cuentan como `SERVER_ERROR`; si solo quedan ellas, la pasada para con
     * [QueueStop.EMPTY]. Sin [acceptedAt] no se filtra nada: lo que ya estaba en la cola sigue su curso.
     */
    private suspend fun sendable(acceptedAt: Instant?): List<TextSummaryRecord> {
        val pending = summaries.pending()
        if (acceptedAt == null) return pending
        val lastRead = sessions.observeReadingSummaries().first()
        return pending.filter { SummaryConsent.sendable(it, lastRead[it.textId]?.lastReadAt, acceptedAt) }
    }

    /**
     * Una unidad: su texto, lo que se le envía, la llamada en carrera con la puerta y lo que se hace con la
     * respuesta. Un texto que ya no existe o que ya no puede ir al PC (`SummaryPlanner.isEligible`: quitado,
     * del corpus o reservado) se salta entero en esta pasada, sin tocar sus filas; lo mismo uno cuyo cuerpo
     * no se puede leer, que deja su fila esperando sin intento.
     *
     * Mientras dura la llamada, la unidad está en curso ([inProgress]). Si la llamada vuelve —con respuesta
     * o cortada por la puerta— deja de estarlo; si la pasada se cancela, sigue puesta a propósito (R2).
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
                summaries.markBlocked(row.id, prepared.error)
                skipped += row.textId
                Turn.SKIPPED
            }
            is Prepared.Fail -> {
                attempt(row, book, attempts = row.attempts, error = prepared.error, failed = true)
                Turn.COUNTED
            }
            is Prepared.Ask -> {
                inFlight = InFlight(row, book)
                val outcome = gate.whileNobodyPresents { prepared.call(target) }
                inFlight = null
                outcome?.let { treat(row, book, it, skipped) } ?: Turn.stop(QueueStop.PRESENTING)
            }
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

    /**
     * Lo que se hace con cada respuesta del PC, ya con la puerta libre. Los tres fallos que no son de la
     * fila —no se abrió la conexión, el PC contestó con un error, el servidor no entiende la petición o no
     * tiene el modelo— esperan sin gastar intento y se distinguen por su código en `lastError`, que es de
     * donde la ficha y el cuestionario sacan qué decir ([BookGeneration.lastProblem]).
     */
    private suspend fun treat(
        row: TextSummaryRecord,
        book: Book,
        outcome: ModelOutcome,
        skipped: MutableSet<String>,
    ): Turn = when (outcome) {
        is ModelOutcome.Done -> {
            done(row, book, outcome.digest)
            Turn.COUNTED
        }
        // el PC contestó, así que puede ser cosa de esta unidad: se salta su texto y los demás siguen (R1)
        is ModelOutcome.Unreachable -> if (outcome.reachedServer) {
            summaries.markWaiting(row.id, noteOf(SERVER_ERROR, outcome.reason), clock.instant())
            skipped += row.textId
            Turn.SERVER_ERROR
        } else {
            summaries.markWaiting(row.id, noteOf(UNREACHABLE, outcome.reason), clock.instant())
            Turn.stop(QueueStop.UNREACHABLE, counted = true)
        }
        is ModelOutcome.ModelMissing -> {
            summaries.markWaiting(row.id, noteOf(MODEL_MISSING, outcome.model), clock.instant())
            Turn.stop(QueueStop.MODEL_MISSING, counted = true)
        }
        is ModelOutcome.ServerIncompatible -> {
            summaries.markWaiting(row.id, noteOf(SERVER_INCOMPATIBLE, outcome.detail), clock.instant())
            Turn.stop(QueueStop.SERVER_INCOMPATIBLE, counted = true)
        }
        // el adaptador aplica también la política de red: si dice que no, son los ajustes y no la fila
        is ModelOutcome.NotAllowed -> Turn.stop(QueueStop.NOT_ALLOWED)
        is ModelOutcome.Unusable -> {
            val attempts = row.attempts + 1
            attempt(row, book, attempts, noteOf(UNUSABLE, outcome.reason), failed = attempts >= MAX_ATTEMPTS)
            Turn.COUNTED
        }
        is ModelOutcome.TooLong -> {
            val sizes = "${outcome.estimatedTokens}/${outcome.budgetTokens}"
            attempt(row, book, attempts = row.attempts + 1, error = noteOf(TOO_LONG, sizes), failed = true)
            Turn.COUNTED
        }
    }

    /**
     * Cierra [row] con lo que devolvió el modelo: sus preguntas, si quedó alguna, en un conjunto del libro;
     * la fila DONE con el resumen, el modelo que contestó, la versión de los prompts y el conjunto, o sin
     * conjunto y con el porqué (`NO_QUESTIONS: KEY_MISMATCH=1, …`); y lo que eso desbloquea.
     *
     * La versión del conjunto lleva el texto de la fila (R4): el identificador de un conjunto sale del
     * generador, la versión y el hash del trozo, y dos textos con un trozo idéntico —el mismo PDF importado
     * dos veces con otro rango de páginas— darían el mismo; `persist` reescribiría el del primero con el
     * `segmentId` del segundo, y el primero perdería sus preguntas para siempre.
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
                generatorVersion = BookQuestionMarks.versionOf(
                    digest.promptVersion,
                    digest.model,
                    row.level,
                    row.textId,
                ),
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

    /**
     * Un intento que no sirvió: [attempts] gastados en total y [error] en la fila. Con [failed], la fila
     * queda FAILED —se acabaron los intentos, o no se le podrá pedir nunca— y se promueve lo que eso
     * desbloquea: un capítulo se resume sin ella.
     */
    private suspend fun attempt(
        row: TextSummaryRecord,
        book: Book,
        attempts: Int,
        error: String,
        failed: Boolean,
    ) {
        summaries.markAttempt(row.id, attempts, failed = failed, error = error, at = clock.instant())
        if (failed) promote(book)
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

    /** El texto de la unidad y su estructura. Las filas se releen cuando hacen falta, porque cambian. */
    private inner class Book(
        val text: TextRecord,
        val outline: BookOutline,
    ) {
        suspend fun rows(): List<TextSummaryRecord> = summaries.ofText(text.id)
    }

    /** La unidad en curso y su libro, para cobrarle el intento si WorkManager corta la pasada (R2). */
    private class InFlight(
        val row: TextSummaryRecord,
        val book: Book,
    )

    /** Qué se hace con una unidad antes de llamar al PC. */
    private sealed interface Prepared {
        /** No se puede pedir **ahora**: la fila espera, sin intento, y el texto se salta en esta pasada. */
        data class Wait(val error: String) : Prepared

        /** No se podrá pedir **nunca**: la fila queda FAILED sin llamar al PC. */
        data class Fail(val error: String) : Prepared

        /** La petición, lista para salir hacia el servidor que digan los ajustes. */
        class Ask(val call: suspend (RemoteModelTarget) -> ModelOutcome) : Prepared
    }

    /**
     * Cómo acabó una unidad: si cuenta en [QueuePass.processed], si para la pasada y si su PC contestó con
     * un error, que al final de la pasada decide si se reintenta ([QueueStop.SERVER_ERROR]).
     */
    private data class Turn(
        val counted: Boolean,
        val stop: QueueStop? = null,
        val serverError: Boolean = false,
    ) {
        companion object {
            /** Saltada sin cerrarla ni pedirla: no cuenta. */
            val SKIPPED = Turn(counted = false)

            /** Cerrada o pedida, y la pasada sigue. */
            val COUNTED = Turn(counted = true)

            /** Pedida, su PC contestó con un error y su texto se salta en esta pasada; las demás siguen. */
            val SERVER_ERROR = Turn(counted = true, serverError = true)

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
         * Lo que dura una pasada como mucho **entre unidades**: el presupuesto solo se mira antes de empezar
         * una, así que no acota lo que dura la que está en curso. Una cifra 🟦, por debajo de los 10 minutos
         * que WorkManager deja a un trabajo; con cola por delante sigue otra pasada ([QueueStop.BUDGET]).
         *
         * Una unidad no es una llamada (R2 de la revisión de la fase 9). Con los plazos de `:qgen:remote`
         * —3 s para conectar en cada llamada, 180 s de lectura para resumir o condensar y 60 s para cada
         * comprobación de clave—:
         *  - **un trozo** son el resumen y una comprobación por pregunta, dos como mucho: hasta ~5 minutos;
         *  - **un capítulo o el libro**, además, hasta tres rondas de condensación antes, con una llamada de
         *    hasta 180 s por lote y sin tope en el número de lotes.
         *
         * Así que una unidad que empieza cerca del final de los 6 minutos, o una condensación larga en un PC
         * lento, puede pasar de los 10. Entonces WorkManager para el trabajo, la unidad en curso gasta un
         * intento ([spendInterruptedUnit]) y, a los [MAX_ATTEMPTS], queda FAILED en vez de pedirse otra vez
         * desde cero en cada pasada.
         */
        val PASS_BUDGET: Duration = 6.minutes

        /**
         * Los motivos que la pasada escribe en `lastError`, delante de su detalle (`"UNREACHABLE: …"`).
         * Acaban guardados en la fila y en el volcado, así que no cambian. Los lee `ObserveBookGeneration`
         * para decir qué le pasó al último intento ([BookGeneration.lastProblem]), por su código ([codeOf]).
         *
         * Este, la conexión con el PC no se abrió: apagado, fuera de la red, sin ruta o el plazo de conexión.
         * No gasta intento, y para la pasada.
         */
        const val UNREACHABLE = "UNREACHABLE"

        /**
         * El PC aceptó la conexión y contestó un 5xx o no terminó dentro del plazo de lectura:
         * `"SERVER_ERROR: HTTP 500"`. No gasta intento; su texto se salta en esta pasada y va detrás en las
         * siguientes.
         */
        const val SERVER_ERROR = "SERVER_ERROR"

        /**
         * Lo que contesta en la dirección de Ajustes no es un Ollama que entienda la petición:
         * `"SERVER_INCOMPATIBLE: HTTP 401"`. No gasta intento, y para la pasada sin reintento.
         */
        const val SERVER_INCOMPATIBLE = "SERVER_INCOMPATIBLE"

        /** El servidor contesta y no tiene el modelo: `"MODEL_MISSING: <modelo>"`. No gasta intento. */
        const val MODEL_MISSING = "MODEL_MISSING"

        /** Una respuesta que no sirve (JSON roto, resumen vacío, un 400): gasta un intento. */
        const val UNUSABLE = "UNUSABLE"

        /** WorkManager paró la pasada por tiempo con esta unidad en curso: gasta un intento (R2). */
        const val TIMED_OUT = "TIMED_OUT"

        /** El trozo no cabe en el contexto: `"TOO_LONG: estimados/presupuesto"`, en tokens. FAILED directo. */
        const val TOO_LONG = "TOO_LONG"

        /** Una fila DONE sin ninguna pregunta utilizable, con los motivos de descarte detrás. */
        const val NO_QUESTIONS = "NO_QUESTIONS"

        /**
         * El cuerpo del texto no se pudo leer: la fila espera sin gastar intento **y sin instante de
         * intento** ([SummaryRepository.markBlocked]), porque no salió nada hacia el PC.
         */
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
         * El código de una nota de [noteOf] —lo que va antes de los primeros dos puntos—, o null sin nota. Por
         * el código y no por el prefijo: el detalle puede traer otros dos puntos (`MODEL_MISSING: qwen3.5:9b`).
         */
        internal fun codeOf(note: String?): String? = note?.substringBefore(':')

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

/**
 * [call] en carrera con la puerta de la presentación: su respuesta, o null si alguien presentaba antes
 * de empezar, empezó a presentar mientras tanto —y entonces la llamada se cancela— o presenta cuando la
 * respuesta vuelve. El vigilante se suscribe **antes** de lanzar la llamada: con la puerta ya ocupada, la
 * petición no llega a salir.
 */
private suspend fun PresentationGate.whileNobodyPresents(call: suspend () -> ModelOutcome): ModelOutcome? =
    coroutineScope {
        val busy = async(start = CoroutineStart.UNDISPATCHED) { presenting.first { it } }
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
    }?.takeUnless { isPresenting }
