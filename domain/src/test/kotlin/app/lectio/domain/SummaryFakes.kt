package app.lectio.domain

import app.lectio.core.model.QuestionType
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSummaryRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withRemoteModelConfirmed
import app.lectio.qgen.api.BookQuestionModel
import app.lectio.qgen.api.ChunkDigestRequest
import app.lectio.qgen.api.ConnectionProbe
import app.lectio.qgen.api.DigestRequest
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.ModelDigest
import app.lectio.qgen.api.ModelOutcome
import app.lectio.qgen.api.RemoteModelTarget
import java.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * Los dobles de la cola del modelo del PC (fase 9): la tabla `text_summary` en memoria, un modelo con las
 * respuestas escritas de antemano y un planificador que solo apunta. Los demás puertos son los de
 * `Fakes.kt` (textos, sesiones, preguntas y ajustes), que ya tienen la semántica de los de verdad.
 */

/**
 * `text_summary` en memoria, con la semántica que el KDoc de [SummaryRepository] pide a la de verdad y no
 * una más cómoda:
 *
 * - [enqueue] es `IGNORE`: una unidad que ya tiene fila —por su id **o** por su trío (texto, nivel,
 *   orden), como el índice único— se queda como está, y solo cuentan las nuevas.
 * - [markDone], [markAttempt], [markWaiting] y [markBlocked] **solo prenden sobre filas PENDING**, como el
 *   `WHERE status = 'PENDING'` del DAO, y dicen si prendieron. Un doble que reescribiera una DONE dejaría
 *   pasar en verde el reenvío que la tabla existe para impedir.
 * - [pending] sale en el orden del DAO (texto, nivel, orden), que **no** es el de la cola.
 */
class FakeSummaryRepository(
    initial: List<TextSummaryRecord> = emptyList(),
) : SummaryRepository {
    private val state = MutableStateFlow(initial.associateBy { it.id })

    /** Todas las filas, por texto y unidad. */
    val all: List<TextSummaryRecord> get() = state.value.values.sortedWith(UNIT_ORDER)

    fun row(id: String): TextSummaryRecord? = state.value[id]

    /** Pone filas tal cual, sin pasar por el `IGNORE`: para montar el estado de partida. */
    fun put(vararg rows: TextSummaryRecord) {
        state.value += rows.associateBy { it.id }
    }

    override suspend fun enqueue(rows: List<TextSummaryRecord>): Int {
        var added = 0
        rows.forEach { row ->
            val taken = state.value.values.any { it.id == row.id || it.sameUnitAs(row) }
            if (!taken) {
                state.value += row.id to row
                added++
            }
        }
        return added
    }

    override suspend fun ofText(textId: String): List<TextSummaryRecord> = all.filter { it.textId == textId }

    override fun observeOfText(textId: String): Flow<List<TextSummaryRecord>> = state.map { rows ->
        rows.values.filter { it.textId == textId }.sortedWith(UNIT_ORDER)
    }.distinctUntilChanged()

    override suspend fun pending(): List<TextSummaryRecord> = all.filter { it.status == SummaryStatus.PENDING }

    override suspend fun textIds(): List<String> = all.map { it.textId }.distinct().sorted()

    override suspend fun markDone(
        id: String,
        summary: String,
        model: String,
        promptVersion: String,
        questionSetId: String?,
        note: String?,
        at: Instant,
    ): Boolean = updatePending(id) {
        it.copy(
            status = SummaryStatus.DONE,
            summary = summary,
            model = model,
            promptVersion = promptVersion,
            questionSetId = questionSetId,
            lastError = note,
            lastAttemptAt = at,
            completedAt = at,
        )
    }

    override suspend fun markAttempt(
        id: String,
        attempts: Int,
        failed: Boolean,
        error: String,
        at: Instant,
    ): Boolean = updatePending(id) {
        it.copy(
            attempts = attempts,
            status = if (failed) SummaryStatus.FAILED else SummaryStatus.PENDING,
            lastError = error,
            lastAttemptAt = at,
        )
    }

    override suspend fun markWaiting(
        id: String,
        error: String,
        at: Instant,
    ): Boolean = updatePending(id) { it.copy(lastError = error, lastAttemptAt = at) }

    /** Como el `markBlocked` del DAO: el motivo y nada más, ni intentos ni `lastAttemptAt`. */
    override suspend fun markBlocked(
        id: String,
        error: String,
    ): Boolean = updatePending(id) { it.copy(lastError = error) }

    private fun updatePending(
        id: String,
        change: (TextSummaryRecord) -> TextSummaryRecord,
    ): Boolean {
        val row = state.value[id]?.takeIf { it.status == SummaryStatus.PENDING } ?: return false
        state.value += id to change(row)
        return true
    }

    private companion object {
        /** El orden de las consultas del DAO: texto, nivel (trozo, capítulo, libro) y orden. */
        val UNIT_ORDER = compareBy<TextSummaryRecord>({ it.textId }, { it.level.ordinal }, { it.orderIndex })

        /** El índice único de la tabla: (texto, nivel, orden). */
        fun TextSummaryRecord.sameUnitAs(other: TextSummaryRecord): Boolean =
            textId == other.textId && level == other.level && orderIndex == other.orderIndex
    }
}

/**
 * El modelo del PC con las respuestas escritas de antemano, en cola: cada llamada a [digestChunk] o a
 * [digest] gasta la siguiente. Apunta cada petición y a qué servidor fue, y puede **quedarse colgado hasta
 * que lo cancelen** ([hang]), que es como se ve que la cola cancela una llamada en curso: [cancelled]
 * cuenta las que acabaron así.
 *
 * Una llamada sin respuesta escrita falla en voz alta: una petición que el test no esperaba es un fallo.
 */
class ScriptedBookQuestionModel : BookQuestionModel {
    private sealed interface Step {
        data class Reply(val outcome: ModelOutcome) : Step

        data object Hang : Step
    }

    private val script = ArrayDeque<Step>()

    /** Las peticiones de trozo ([ChunkDigestRequest]) y de capítulo o libro ([DigestRequest]), en orden. */
    val requests = mutableListOf<Any>()

    /** A qué servidor fue cada una de [requests]. */
    val targets = mutableListOf<RemoteModelTarget>()

    val chunkRequests: List<ChunkDigestRequest> get() = requests.filterIsInstance<ChunkDigestRequest>()
    val digestRequests: List<DigestRequest> get() = requests.filterIsInstance<DigestRequest>()

    /** Las llamadas que se quedaron colgadas y acabaron canceladas. */
    var cancelled = 0
        private set

    /** Se ejecuta en cada llamada, antes de contestar: para mover un reloj de prueba o la puerta. */
    var onCall: () -> Unit = {}

    /** Lo que contesta «Probar conexión», y a qué servidores se preguntó. */
    var probeResult: ConnectionProbe = ConnectionProbe.Ready(serverVersion = "0.12.3", model = "qwen3.5:9b")
    val probed = mutableListOf<RemoteModelTarget>()

    fun reply(vararg outcomes: ModelOutcome): ScriptedBookQuestionModel = apply {
        outcomes.forEach { script.addLast(Step.Reply(it)) }
    }

    fun hang(): ScriptedBookQuestionModel = apply { script.addLast(Step.Hang) }

    override suspend fun digestChunk(
        target: RemoteModelTarget,
        request: ChunkDigestRequest,
    ): ModelOutcome = answer(target, request)

    override suspend fun digest(
        target: RemoteModelTarget,
        request: DigestRequest,
    ): ModelOutcome = answer(target, request)

    override suspend fun probe(target: RemoteModelTarget): ConnectionProbe {
        probed += target
        return probeResult
    }

    private suspend fun answer(
        target: RemoteModelTarget,
        request: Any,
    ): ModelOutcome {
        requests += request
        targets += target
        onCall()
        return when (val step = checkNotNull(script.removeFirstOrNull()) { "petición sin respuesta: $request" }) {
            is Step.Reply -> step.outcome
            Step.Hang -> try {
                awaitCancellation()
            } finally {
                cancelled++
            }
        }
    }
}

/** El trabajo de fondo, sin trabajo: cuenta cuántas veces se le pidió cada cosa. */
class RecordingSummaryScheduler : SummaryQueueScheduler {
    var kicks = 0
        private set
    var continued = 0
        private set
    var cancels = 0
        private set

    override suspend fun kick() {
        kicks++
    }

    override suspend fun continueAfterCurrent() {
        continued++
    }

    override suspend fun cancel() {
        cancels++
    }
}

/**
 * Un libro de prueba para la cola: «Diario del faro», dos capítulos de dos trozos cada uno, con su cuerpo.
 * El primer trozo empieza con blancos, que **no** se recortan al enviarlo (docs/06 §2.2).
 *
 * Sus segmentos llevan el id del texto delante (`faro-k0`, `faro-c1`), porque `FakeTextRepository.segment`
 * busca por id entre todos los textos.
 */
object SummaryBook {
    const val ID = "faro"
    val READ_AT: Instant = Instant.parse("2026-09-30T09:00:00Z")
    val NOW: Instant = Instant.parse("2026-09-30T10:00:00Z")

    /** El instante en que se confirmó el aviso en [ready]. */
    val ACCEPTED_AT: Instant = Instant.parse("2026-09-30T08:00:00Z")

    val bodies = listOf(
        "  El faro de la isla llevaba años apagado. ",
        "La guardesa subió la escalera con una lámpara. ",
        "En el pueblo nadie recordaba quién lo había construido. ",
        "Al amanecer, la luz volvió a girar sobre el mar.",
    )

    val content: String = bodies.joinToString("")

    val text: TextRecord = TestRecords.text(ID, title = "Diario del faro")

    val chunks: List<TextSegmentRecord> = chunksOf(ID)

    val chapters: List<TextSegmentRecord> = chaptersOf(ID)

    /** Los cuatro trozos del libro, para el texto [textId]: `$textId-k0`… con su hash `hash-$textId-k0`. */
    fun chunksOf(textId: String): List<TextSegmentRecord> = bodies.indices.map { i ->
        val start = bodies.take(i).sumOf { it.length }
        TestRecords.segment("$textId-k$i", textId, SegmentKind.CHUNK, i, start, start + bodies[i].length)
    }

    /** «Uno» con los trozos 0 y 1, y «Dos» con el 2 y el 3, para el texto [textId]. */
    fun chaptersOf(textId: String): List<TextSegmentRecord> {
        val split = chunksOf(textId)[2].charStart
        return listOf(
            TestRecords.segment("$textId-c0", textId, SegmentKind.CHAPTER, 0, 0, split, "Uno"),
            TestRecords.segment("$textId-c1", textId, SegmentKind.CHAPTER, 1, split, content.length, "Dos"),
        )
    }

    /** Los ajustes con el envío confirmado para el PC de la red local, como los deja Ajustes. */
    val ready: UserPreferences =
        UserPreferences().withRemoteModelConfirmed("192.168.1.20", "192.168.1.20:11434", ACCEPTED_AT).coherent()

    /** Encendida y con el aviso confirmado para otro servidor: se encola, no se envía. */
    val notConfirmed: UserPreferences = ready.copy(remoteLlmServerUrl = "http://192.168.1.21:11434")

    /** Mete [record] en [texts] con el cuerpo de este libro y sus segmentos, con el id de [record]. */
    fun putInto(
        texts: FakeTextRepository,
        record: TextRecord = text,
    ) = texts.put(record, content, chaptersOf(record.id) + chunksOf(record.id))

    /**
     * Una fila de [textId] tal como la dejaría la cola: con resumen si es DONE, con los intentos agotados si
     * es FAILED. Los segmentos y los hashes son los de este libro (`faro-k0`, `hash-faro-k0`).
     */
    @Suppress("LongParameterList") // cada campo que un test cambia, con su valor neutro
    fun row(
        level: SummaryLevel,
        orderIndex: Int,
        status: SummaryStatus = SummaryStatus.PENDING,
        textId: String = ID,
        lastError: String? = null,
        lastAttemptAt: Instant? = null,
    ): TextSummaryRecord {
        val segmentId = when (level) {
            SummaryLevel.CHUNK -> "$textId-k$orderIndex"
            SummaryLevel.CHAPTER -> "$textId-c$orderIndex"
            SummaryLevel.BOOK -> null
        }
        return TextSummaryRecord(
            id = SummaryPlanner.idOf(textId, level, orderIndex),
            textId = textId,
            level = level,
            segmentId = segmentId,
            orderIndex = orderIndex,
            segmentHash = segmentId?.let { "hash-$it" } ?: "hash-$textId",
            status = status,
            attempts = if (status == SummaryStatus.FAILED) ProcessSummaryQueue.MAX_ATTEMPTS else 0,
            lastError = lastError,
            summary = if (status == SummaryStatus.DONE) "resumen de $level $orderIndex" else null,
            model = if (status == SummaryStatus.DONE) "qwen3.5:9b" else null,
            promptVersion = if (status == SummaryStatus.DONE) "ollama-p1" else null,
            enqueuedAt = READ_AT,
            lastAttemptAt = lastAttemptAt,
            completedAt = if (status == SummaryStatus.PENDING) null else lastAttemptAt,
            questionSetId = null,
        )
    }

    /** Una pregunta de inferencia con evidencia sobre el cuerpo del trozo. */
    fun question(stem: String = "¿Por qué subió la guardesa al faro?"): GeneratedQuestion = GeneratedQuestion(
        type = QuestionType.INFERENCE,
        stem = stem,
        options = listOf("Para encender la luz", "Para ver el pueblo", "Para esconderse", "Para pescar"),
        correctIndex = 0,
        sourceCharStart = 0,
        sourceCharEnd = 20,
    )

    /** Lo que devuelve el PC cuando todo va bien: un resumen y sus preguntas, ya filtradas. */
    fun done(
        summary: String,
        questions: List<GeneratedQuestion> = listOf(question()),
        discarded: Map<String, Int> = emptyMap(),
        model: String = "qwen3.5:9b-q4_K_M",
    ): ModelOutcome = ModelOutcome.Done(
        ModelDigest(
            summary = summary,
            questions = questions,
            model = model,
            promptVersion = "ollama-p1",
            discarded = discarded,
        ),
    )
}
