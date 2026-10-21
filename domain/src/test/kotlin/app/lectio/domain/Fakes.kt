package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.finishedChunk
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Repositorios en memoria para los tests del dominio, con la semántica que el KDoc de los puertos
 * pide a los de verdad: todo o nada al guardar, sin quitados en la biblioteca, segmentos por
 * `orderIndex`, y `replaceSegments` y `delete` que se niegan si hay sesiones. Para saber de las
 * sesiones, el de textos consulta [sessions].
 */
class FakeTextRepository(
    private val sessions: FakeSessionRepository? = null,
) : TextRepository {
    private val records = MutableStateFlow<Map<String, TextRecord>>(emptyMap())
    private val segmentsByText = MutableStateFlow<Map<String, List<TextSegmentRecord>>>(emptyMap())
    val contents = mutableMapOf<String, String>()
    val notesByText = mutableMapOf<String, List<String>>()
    val bibliographyByText = mutableMapOf<String, List<String>>()

    /** Cuántas veces se llamó a [replaceSegments] y a [notes]: para ver que no se repite trabajo. */
    var replaceCalls = 0
        private set
    var notesCalls = 0
        private set

    override suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord>,
        notes: List<String>,
        bibliography: List<String>,
    ) {
        check(records.value.values.none { it.contentHash == record.contentHash }) { "hash repetido" }
        check(segments.all { it.textId == record.id }) { "segmentos de otro texto" }
        contents[record.id] = content
        notesByText[record.id] = notes
        bibliographyByText[record.id] = bibliography
        segmentsByText.value += record.id to segments
        records.value += record.id to record
    }

    /** Como el repositorio de verdad: repone el cuerpo solo si la fila está y el fichero falta. */
    override suspend fun restoreContent(
        id: String,
        content: String,
        notes: List<String>,
        bibliography: List<String>,
    ): Boolean {
        if (id !in records.value || id in contents) return false
        contents[id] = content
        if (notes.isNotEmpty()) notesByText[id] = notes
        if (bibliography.isNotEmpty()) bibliographyByText[id] = bibliography
        return true
    }

    override suspend fun findByHash(hash: String): TextRecord? =
        records.value.values.firstOrNull { it.contentHash == hash }

    override suspend fun get(id: String): TextRecord? = records.value[id]

    override suspend fun content(id: String): String = contents.getValue(id)

    override suspend fun notes(id: String): List<String> {
        notesCalls++
        return notesByText[id].orEmpty()
    }

    override suspend fun bibliography(id: String): List<String> = bibliographyByText[id].orEmpty()

    override suspend fun markOpened(
        id: String,
        at: Instant,
    ) {
        records.value += id to records.value.getValue(id).copy(lastOpenedAt = at)
    }

    override fun observeAll(): Flow<List<TextRecord>> = records.map { all ->
        all.values.filter { it.removedAt == null }
    }

    override fun observe(id: String): Flow<TextRecord?> = records.map { it[id] }.distinctUntilChanged()

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> = segmentsByText.value[textId].orEmpty().filter {
        it.kind == kind
    }.sortedBy { it.orderIndex }

    override suspend fun segment(id: String): TextSegmentRecord? =
        segmentsByText.value.values.flatten().firstOrNull { it.id == id }

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        segmentsByText.map { it[textId].orEmpty() }.distinctUntilChanged()

    override fun observeChunkCounts(): Flow<Map<String, Int>> = segmentsByText.map { all ->
        all.mapValues { (_, segments) -> segments.count { it.kind == SegmentKind.CHUNK } }.filterValues { it > 0 }
    }

    override suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentRecord>,
    ): Boolean {
        replaceCalls++
        val current = segmentsByText.value[textId].orEmpty().map { it.id }.toSet()
        if (sessions?.anyReadSegment(current) == true) return false
        segmentsByText.value += textId to segments
        return true
    }

    override suspend fun markRemoved(
        id: String,
        at: Instant,
    ) {
        val record = records.value.getValue(id)
        check(!record.isCurated) { "un curado no se quita" }
        records.value += id to record.copy(removedAt = at)
    }

    override suspend fun restore(id: String) {
        records.value += id to records.value.getValue(id).copy(removedAt = null)
    }

    override suspend fun delete(id: String): Boolean {
        val record = records.value[id]
        val deletable = record != null && !record.isCurated && sessions?.hasSessions(id) != true
        if (deletable) {
            records.value -= id
            segmentsByText.value -= id
            contents -= id
            notesByText -= id
            bibliographyByText -= id
        }
        return deletable
    }

    override suspend fun setGenre(
        id: String,
        genre: TextGenre,
    ) {
        records.value += id to records.value.getValue(id).copy(genre = genre, genreAssignedBy = AssignedBy.USER)
    }

    /** Pone un texto tal cual, sin pasar por la importación: para los de la fase 1 o los curados. */
    fun put(
        record: TextRecord,
        content: String = "",
        segments: List<TextSegmentRecord> = emptyList(),
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
    ) {
        contents[record.id] = content
        notesByText[record.id] = notes
        bibliographyByText[record.id] = bibliography
        segmentsByText.value += record.id to segments
        records.value += record.id to record
    }

    /** Todo lo guardado, también los quitados. */
    fun stored(id: String): TextRecord? = records.value[id]
}

/**
 * Con [adaptive], `closedWithoutOutcome` sabe qué sesiones dejaron ajuste, como la consulta de Room
 * mira `adaptive_update`; sin él, ninguna lo dejó. [profiles] es la fila a la que `close` suma los
 * totales, como la transacción de Room suma los de `user_profile`: el test que los mira pasa la suya.
 *
 * Como Room desde la v7, una sesión `READING` lleva su paso 0 como espejo ([SessionStepRecord.mirrorOf])
 * en cada escritura de la sesión —crearla, ponerla al día, guardar un bloque y cerrarla—, la biblioteca
 * y las guardas de los textos leen los pasos, y la ventana de retomar cuenta desde la última actividad
 * guardada (docs/03 §2.4 y docs/10 §103). Con [questions], las respuestas de [completeQuestionStep]
 * van a sus respuestas, como en Room van a la misma tabla `answer`; sin él, a [answers].
 *
 * Lo que Room comprueba antes de escribir lo comprueba aquí la misma función ([SessionWriteRules]): un
 * doble más permisivo que Room deja pasar en verde un error que en el móvil falla.
 */
@Suppress("TooManyFunctions") // el puerto los tiene; el doble los tiene todos
class FakeSessionRepository(
    private val adaptive: FakeAdaptiveRepository? = null,
    private val profiles: FakeProfileRepository = FakeProfileRepository(),
    private val questions: FakeQuestionRepository? = null,
) : SessionRepository {
    private val sessions = MutableStateFlow<Map<String, SessionRecord>>(emptyMap())
    private val steps = MutableStateFlow<Map<Pair<String, Int>, SessionStepRecord>>(emptyMap())
    val blocks = mutableListOf<BlockRecord>()
    val segments = mutableListOf<BlockSegmentRecord>()
    val samples = mutableListOf<PresentationSampleRecord>()
    val events = mutableListOf<InteractionRecord>()

    /** Las respuestas de [completeQuestionStep] cuando no hay [questions]. */
    val answers = mutableListOf<AnswerRecord>()

    override suspend fun create(session: SessionRecord) {
        SessionWriteRules.requireCreatable(session)
        sessions.value += session.id to session
        mirror(session)
    }

    override suspend fun update(session: SessionRecord) {
        sessions.value += session.id to session
        mirror(session)
    }

    /**
     * Como la transacción de Room: decide la fila guardada, y si hay que sumar y no hay fila del perfil no
     * se toca nada. Con [addToTotals] en false —la sesión del lector cómodo (G578)— cierra sin sumar y no
     * mira el perfil, como `SessionDao.closeWith`. Pasa por [update], que escribe también el paso 0 de una
     * `READING`, como `SessionDao.closeMirrored`.
     */
    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        val wasOpen = sessions.value[closed.id]?.isOpen == true
        if (wasOpen && addToTotals) profiles.addClosedSession(closed)
        update(closed)
        return wasOpen
    }

    override suspend fun get(id: String): SessionRecord? = sessions.value[id]

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        SessionWriteRules.requireSessionBlock(session, block)
        update(session)
        blocks += block
        this.segments += segments
        this.samples += samples
        this.events += events
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = blocks.filter { it.sessionId == sessionId }

    override suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord> =
        segments.filter { it.blockId == blockId }

    override suspend fun latestOpenSince(since: Instant): SessionRecord? = sessions.value.values
        .filter { it.isOpen && !it.completed && !lastActivity(it).isBefore(since) }
        .maxByOrNull { lastActivity(it) }

    override suspend fun openBefore(before: Instant): List<SessionRecord> =
        sessions.value.values.filter { it.isOpen && lastActivity(it).isBefore(before) }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> =
        sessions.value.values.filter { it.isOpen && it.appVersionCode != appVersionCode }

    override fun observeAll(): Flow<List<SessionRecord>> =
        sessions.map { it.values.sortedByDescending { s -> s.startedAt } }

    override suspend fun ofLevel(levelId: Int): List<SessionRecord> = sessions.value.values
        .filter { it.plannedBy == SessionOrigin.LEVEL_PROGRAM && it.levelId == levelId }
        .sortedBy { it.startedAt }

    /** Como la consulta de Room desde la v12: sin las del lector cómodo, que nunca dejan ajuste (G578). */
    override suspend fun closedWithoutOutcome(): List<SessionRecord> {
        val applied = adaptive?.allUpdates().orEmpty().map { it.sessionId }.toSet()
        return sessions.value.values
            .filter { !it.isOpen && it.id !in applied && it.mode != ReadingMode.COMFORT }
            .sortedBy { it.startedAt }
    }

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }.sortedByDescending { it.startedAt }
    }.distinctUntilChanged()

    /** Como `FINISHED_CHUNK` en Room (v11): completados o continuaciones terminadas. */
    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = steps.map { all ->
        all.values.filter { it.textId == textId && it.finishedChunk }.mapNotNull { it.segmentId }.toSet()
    }.distinctUntilChanged()

    /** Como `SessionDao.observeStartedStepsOfText`: los pasos empezados del texto, el más reciente primero. */
    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = steps.map { all ->
        all.values.filter { it.textId == textId && it.startedAt != null }
            .sortedWith(compareByDescending<SessionStepRecord> { it.startedAt }.thenByDescending { it.stepIndex })
    }.distinctUntilChanged()

    /** Como `SessionDao.comfortActiveMillisOf`: el tiempo activo de los pasos `COMFORT` del texto ya `DONE`. */
    override fun observeComfortActiveMillis(textId: String): Flow<Long> = steps.map { all ->
        all.values
            .filter { it.textId == textId && it.mode == ReadingMode.COMFORT && it.status == StepStatus.DONE }
            .sumOf { it.activeMillis }
    }.distinctUntilChanged()

    /**
     * Como `BlockDao.lastEndWordOfSegment`: los fragmentos cuyo **paso** leyó [segmentId] —de cualquier
     * sesión, con plan o sin él—, sin los que no llegaron a ninguna palabra; el `endWordIndex` del más
     * reciente por su cierre y, con el mismo instante, por su orden.
     */
    override suspend fun lastWordReadIn(segmentId: String): Int? = blocks
        .filter { b -> b.endWordIndex >= 0 && steps.value[b.sessionId to b.stepIndex]?.segmentId == segmentId }
        .maxWithOrNull(compareBy<BlockRecord> { it.endedAt }.thenBy { it.orderIndex })
        ?.endWordIndex

    override suspend fun hasSessions(textId: String): Boolean =
        steps.value.values.any { it.textId == textId && protectsItsText(it) } ||
            sessions.value.values.any { it.textId == textId }

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = steps.map { all ->
        all.values.filter { it.textId != null && it.startedAt != null }.groupBy { it.textId!! }
            .mapValues { (_, ofText) ->
                TextReadingSummary(
                    lastReadAt = ofText.maxOf { it.startedAt!! },
                    completedChunks = ofText.filter { it.finishedChunk }.mapNotNull { it.segmentId }.distinct().size,
                    // solo `completed`, como Room: describe las lecturas de la fase 1, sin continuaciones
                    readWholeBeforeChunks = ofText.any { it.completed && it.segmentId == null },
                )
            }
    }

    /** Las muestras cuelgan de bloques: se poda por el cierre del bloque, como `recordedAt`. */
    override suspend fun pruneSamplesRecordedBefore(before: Instant): Int {
        val old = blocks.filter { it.endedAt.isBefore(before) }.map { it.id }.toSet()
        val count = samples.count { it.blockId in old }
        samples.removeAll { it.blockId in old }
        return count
    }

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        SessionWriteRules.requirePlan(session, steps)
        sessions.value += session.id to session
        this.steps.value += steps.associateBy { it.sessionId to it.stepIndex }
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        steps.value.values.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = steps.value[sessionId to stepIndex]

    override fun observeSteps(sessionId: String): Flow<List<SessionStepRecord>> = steps.map { all ->
        all.values.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }
    }.distinctUntilChanged()

    override fun observeForLevelSteps(): Flow<List<SessionStepRecord>> = steps.map { all ->
        all.values.filter { it.forLevel }.sortedWith(compareBy({ it.sessionId }, { it.stepIndex }))
    }.distinctUntilChanged()

    override suspend fun updateStep(step: SessionStepRecord) = updateSteps(listOf(step))

    override suspend fun updateSteps(steps: List<SessionStepRecord>) {
        steps.forEach { check((it.sessionId to it.stepIndex) in this.steps.value) { "el paso no existe: $it" } }
        this.steps.value += steps.associateBy { it.sessionId to it.stepIndex }
    }

    /**
     * Como `SessionDao.saveStepBlockAndSession`: con la sesión, las dos filas o ninguna; y nada si el
     * paso guardado ya no está pendiente o la sesión guardada ya se cerró, que es lo que relee Room
     * dentro de su transacción.
     */
    override suspend fun saveStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
        session: SessionRecord?,
    ) {
        SessionWriteRules.requireStepBlock(step, block, session)
        val stored = checkNotNull(steps.value[step.sessionId to step.stepIndex]) { "el paso no existe: $step" }
        check(stored.status == StepStatus.PENDING) { "el paso ya está ${stored.status}: $step" }
        if (session != null) {
            val open = checkNotNull(sessions.value[session.id]) { "la sesión no existe: ${session.id}" }.isOpen
            check(open) { "la sesión ${session.id} ya se cerró" }
            sessions.value += session.id to session
        }
        updateStep(step)
        blocks += block
        this.segments += segments
        this.samples += samples
        this.events += events
    }

    override suspend fun completeQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireQuestionStep(step, answers, readingStep, retentionStep)
        val stored = checkNotNull(steps.value[step.sessionId to step.stepIndex]) { "el paso no existe: $step" }
        if (stored.status != StepStatus.PENDING) return false
        updateSteps(listOfNotNull(step, readingStep, retentionStep))
        questions?.saveAnswers(answers) ?: this.answers.addAll(answers)
        return true
    }

    /** Si alguna sesión o algún paso leyó o leerá alguno de [segmentIds]: lo que hace negarse a `replaceSegments`. */
    fun anyReadSegment(segmentIds: Set<String>): Boolean = sessions.value.values.any { it.segmentId in segmentIds } ||
        steps.value.values.any { it.segmentId in segmentIds && protectsItsText(it) }

    /**
     * Como `STEP_READ_OR_RESUMABLE` en Room: un paso protege su texto y su trozo si empezó —`startedAt` o
     * algún fragmento suyo— o si su sesión sigue abierta. El que no empezó de una sesión cerrada, no.
     */
    private fun protectsItsText(step: SessionStepRecord): Boolean = step.startedAt != null ||
        blocks.any { it.sessionId == step.sessionId && it.stepIndex == step.stepIndex } ||
        sessions.value[step.sessionId]?.isOpen == true

    /** El paso 0 de una sesión `READING`, como lo escribe Room en la misma transacción que la sesión. */
    private fun mirror(session: SessionRecord) {
        if (session.planKind != SessionPlanKind.READING) return
        val key = session.id to SessionStepRecord.MIRROR_STEP
        steps.value += key to SessionStepRecord.mirrorOf(session, steps.value[key])
    }

    /** El mayor de su comienzo, el cierre de sus bloques y el final de sus pasos (docs/10 §103, precisado). */
    private fun lastActivity(session: SessionRecord): Instant = (
        listOf(session.startedAt) +
            blocks.filter { it.sessionId == session.id }.map { it.endedAt } +
            steps.value.values.filter { it.sessionId == session.id }.mapNotNull { it.completedAt }
        ).max()
}

/**
 * `retention_probe` en memoria (docs/03 §2.5), con la semántica que el KDoc de [RetentionRepository]
 * pide a la de verdad y no una más cómoda:
 *
 * - [save] **se traga la sonda repetida sin pisar la que hay**, como el índice único de
 *   `(originSessionId, delayBucket)` y `RoomRetentionRepository`. Pisarla perdería un punto medido.
 * - [markNotified] y [markCompleted] solo prenden si el campo seguía nulo, y devuelven cuál de las dos
 *   cosas pasó. Una sonda que no existe da [ProbeWriteOutcome.ALREADY_DONE], igual que una ya cerrada:
 *   los dos casos cambian cero filas en Room y aquí tampoco se distinguen.
 * - [elapsedProbes] **filtra por tiempo** y clasifica con [ElapsedProbe.of], y [observeCurvePoints]
 *   reparte con [RetentionCurvePoint.of]: las dos fábricas son las del puerto, así que este doble no
 *   puede repartir los casos de otra manera que Room. Es lo que hace útil un test de dominio sobre ellas.
 *
 * **Registra todas las llamadas que recibe**, prendan o no ([notified], [completed]), porque lo que hay
 * que poder comprobar de una sonda es que se cierra una vez y con qué puntuación; si hace falta saber
 * cuál prendió, el estado lo dice ([get]) y el resultado también.
 */
class FakeRetentionRepository(
    initial: List<RetentionProbeRecord> = emptyList(),
) : RetentionRepository {
    private val state = MutableStateFlow(initial.associateBy { it.id })

    /** Las que [save] llegó a escribir: la repetida no está, como en Room. */
    val saved = mutableListOf<RetentionProbeRecord>()

    /** Cada [markNotified] tal como llegó, en orden, haya prendido o no. */
    val notified = mutableListOf<Pair<String, Instant>>()

    /** Cada [markCompleted] tal como llegó, en orden, haya prendido o no. */
    val completed = mutableListOf<ProbeCompletion>()

    override suspend fun save(probe: RetentionProbeRecord) {
        val repetida = state.value.values.any {
            it.originSessionId == probe.originSessionId && it.delayBucket == probe.delayBucket
        }
        if (repetida) return
        state.value += probe.id to probe
        saved += probe
    }

    override suspend fun get(id: String): RetentionProbeRecord? = state.value[id]

    override suspend fun probesOf(sessionId: String): List<RetentionProbeRecord> =
        state.value.values.filter { it.originSessionId == sessionId }.sortedBy { it.scheduledFor }

    override suspend fun due(now: Instant): List<RetentionProbeRecord> = pending().filter { it.scheduledFor <= now }

    override suspend fun pending(): List<RetentionProbeRecord> = sinResponder(state.value)

    override fun observePending(): Flow<List<RetentionProbeRecord>> =
        state.map { sinResponder(it) }.distinctUntilChanged()

    /**
     * Las respondidas, con puntuación y sin ella: una sonda que se respondió sin nada que puntuar es
     * [RetentionCurvePoint.Unscored] y no desaparece, que es el fallo de P1 que tenía la consulta.
     *
     * Sin el filtro de `excludedFromAnalysis` de la consulta de verdad: esa columna es de `session` y
     * aquí no hay sesiones. Un test de ese filtro (docs/09 G57) tiene que ir contra Room.
     */
    override fun observeCurvePoints(): Flow<List<RetentionCurvePoint>> = state.map { all ->
        all.values.filter { it.completedAt != null }
            .sortedByDescending { it.completedAt }
            .map { RetentionCurvePoint.of(it) }
    }.distinctUntilChanged()

    /** Solo las citas que ya llegaron a [asOf], acotadas por [since] y clasificadas como en Room. */
    override suspend fun elapsedProbes(
        asOf: Instant,
        since: Instant?,
        limit: Int,
    ): List<ElapsedProbe> {
        require(limit > 0) { "un historial de $limit sondas no está acotado" }
        return state.value.values
            .filter { !it.scheduledFor.isAfter(asOf) && (since == null || !it.scheduledFor.isBefore(since)) }
            .sortedByDescending { it.scheduledFor }
            .take(limit)
            .map { ElapsedProbe.of(it, asOf) }
    }

    override suspend fun markNotified(
        id: String,
        at: Instant,
    ): ProbeWriteOutcome {
        notified += id to at
        val probe = state.value[id]
        if (probe == null || probe.notifiedAt != null) return ProbeWriteOutcome.ALREADY_DONE
        state.value += id to probe.copy(notifiedAt = at)
        return ProbeWriteOutcome.APPLIED
    }

    override suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ): ProbeWriteOutcome {
        completed += ProbeCompletion(id, at, score)
        val probe = state.value[id]
        if (probe == null || probe.completedAt != null) return ProbeWriteOutcome.ALREADY_DONE
        state.value += id to probe.copy(completedAt = at, score = score)
        return ProbeWriteOutcome.APPLIED
    }

    private fun sinResponder(all: Map<String, RetentionProbeRecord>): List<RetentionProbeRecord> =
        all.values.filter { it.completedAt == null }.sortedBy { it.scheduledFor }
}

/**
 * Un [RetentionRepository.markCompleted] tal como lo recibió [FakeRetentionRepository].
 *
 * Lleva la puntuación y no solo el identificador porque el `null` es el dato interesante: una sonda
 * respondida sin nada que puntuar se cierra **sin** puntuación, y eso es «sin medir» y no un cero
 * (docs/00 P1).
 */
data class ProbeCompletion(
    val id: String,
    val at: Instant,
    val score: Double?,
)

/**
 * Una cita tal como llegó a [RecordingScheduler], **con su ventana**.
 *
 * La ventana está aquí porque es parte de la identidad del trabajo encolado, y el doble la tiraba: con
 * un `probeId to at` una sonda encolada bajo la ventana equivocada dejaba los tests en verde, aunque el
 * aviso saliera diciendo «7 días» de una prueba de 24 h. Es un [DelayBucket] y no su nombre porque lo
 * que se compara es lo que se pasó, sin traducciones por medio.
 */
data class ScheduledProbe(
    val probeId: String,
    val bucket: DelayBucket,
    val at: Instant,
)

/** La cola del sistema, sin cola: guarda qué citas se pusieron —enteras— y cuáles se quitaron. */
class RecordingScheduler : RetentionScheduler {
    val scheduled = mutableListOf<ScheduledProbe>()
    val cancelled = mutableListOf<String>()

    override suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    ) {
        scheduled += ScheduledProbe(probeId, bucket, at)
    }

    override suspend fun cancel(probeId: String) {
        cancelled += probeId
    }
}

class FakeSettingsRepository(
    initial: UserPreferences = UserPreferences(),
) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/** Ids `t1`, `t2`… y semillas 1, 2…: deterministas. */
class CountingIds(
    private val prefix: String = "id",
) : IdSource {
    private var n = 0

    override fun newId(): String = "$prefix${++n}"
}

class CountingSeeds : SeedSource {
    var n = 0L

    override fun nextSeed(): Long = ++n
}

fun fixedClock(epochMillis: Long): Clock = Clock.fixed(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC)
