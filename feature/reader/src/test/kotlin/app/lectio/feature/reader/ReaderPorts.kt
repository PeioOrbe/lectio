package app.lectio.feature.reader

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.finishedChunk
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.IdSource
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredBookQuestion
import app.lectio.domain.TextBodyMissingException
import app.lectio.domain.TextRepository
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/*
 * Los puertos del dominio, en memoria, para el arnés del lector. Cada uno implementa solo lo que el
 * lector y sus casos de uso llaman y delega el resto en [untouched], que falla si se le llama: así
 * siguen compilando cuando a un puerto le crecen métodos (la fase 6 está añadiendo los de los pasos),
 * y un método nuevo que el lector empiece a usar sin que el doble lo sepa se nota en el acto.
 *
 * No son los de `domain/src/test`, que `:feature:*` no ve: son copias pequeñas con la semántica que
 * el KDoc de cada puerto pide y nada más.
 */

/** Un puerto, o la parte de uno, que el lector no debería tocar: cualquier llamada falla y dice cuál fue. */
internal inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el lector no lo usa") } as T

/** Los textos importados, con sus trozos; el contenido, en memoria. */
internal class MemoryTexts : TextRepository by untouched<TextRepository>() {
    private val records = MutableStateFlow<Map<String, TextRecord>>(emptyMap())
    private val segmentsByText = MutableStateFlow<Map<String, List<TextSegmentRecord>>>(emptyMap())
    private val contents = mutableMapOf<String, String>()

    /**
     * Los textos cuya fila está y cuyo cuerpo no, como tras restaurar desde la nube sin reimportar (docs/03
     * §5.1): [content] lanza con ellos lo mismo que `FileTextRepository` con el fichero ausente.
     */
    val missingBodies = mutableSetOf<String>()

    override suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord>,
        notes: List<String>,
        bibliography: List<String>,
    ) {
        contents[record.id] = content
        segmentsByText.value += record.id to segments
        records.value += record.id to record
    }

    override suspend fun findByHash(hash: String): TextRecord? =
        records.value.values.firstOrNull { it.contentHash == hash }

    override suspend fun get(id: String): TextRecord? = records.value[id]

    override suspend fun content(id: String): String {
        if (id in missingBodies && id in records.value) throw TextBodyMissingException(id)
        return contents.getValue(id)
    }

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()

    override fun observe(id: String): Flow<TextRecord?> = records.map { it[id] }.distinctUntilChanged()

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> = segmentsByText.value[textId].orEmpty()
        .filter { it.kind == kind }
        .sortedBy { it.orderIndex }

    override suspend fun segment(id: String): TextSegmentRecord? =
        segmentsByText.value.values.flatten().firstOrNull { it.id == id }

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        segmentsByText.map { it[textId].orEmpty() }.distinctUntilChanged()

    /** Cambia la fila de un texto ya guardado —curado, quitado—, con su contenido y sus trozos intactos. */
    fun replace(record: TextRecord) {
        check(record.id in records.value) { "el texto ${record.id} no está guardado" }
        records.value += record.id to record
    }
}

/**
 * Las sesiones, con sus fragmentos (G17) a la vista del test. Nada queda pendiente para el adaptativo
 * (`closedWithoutOutcome` vacío): el barrido de `SuggestedStart` no es cosa del lector. Cerrar una
 * sesión ([close]) suma a los totales de [profiles] si quien cierra lo pide, como la transacción de Room
 * los de `user_profile`.
 *
 * Las sesiones con plan (fase 6) guardan sus pasos aparte ([steps]), con las reglas de escritura que
 * comprueba Room ([SessionWriteRules]): un fragmento de un paso que ya no está pendiente, o de una
 * sesión ya cerrada, no se guarda. Las de un texto tienen su paso 0 guardado, que es su espejo: lo
 * escriben [create], [update], [close] y [saveBlock] con `SessionStepRecord.mirrorOf(session, previous)`,
 * como Room en la misma transacción que la sesión (`insertWithSteps`, `updateMirrored`, `closeMirrored`,
 * `saveBlockMirrored`) y como el `FakeSessionRepository` del dominio. Así `SessionLifecycle.start` puede
 * congelar en él la dificultad del trozo ([updateStep]) y las escrituras siguientes la conservan, y lo
 * que lee los pasos —`stepsFor` en `ApplySessionOutcome`— ve el paso 0 al día y no uno desfasado.
 */
internal class MemorySessions(
    private val profiles: MemoryProfiles,
) : SessionRepository by untouched<SessionRepository>() {
    private val sessions = MutableStateFlow<Map<String, SessionRecord>>(emptyMap())
    private val stepRows = MutableStateFlow<Map<Pair<String, Int>, SessionStepRecord>>(emptyMap())
    val blocks = mutableListOf<BlockRecord>()
    val segments = mutableListOf<BlockSegmentRecord>()
    val events = mutableListOf<InteractionRecord>()

    /**
     * Con una compuerta, [saveBlock] la espera antes de escribir: un guardado que tarda, como en Room,
     * para que el test pueda meter algo entre empezar a guardar un fragmento y terminar. Sin ella,
     * guardar no suspende.
     */
    var gate: CompletableDeferred<Unit>? = null

    /**
     * Las escrituras que fallan, como falla Room con el disco lleno o la base bloqueada (docs/07 §8): cada
     * una lanza [WriteFailure] antes de tocar nada. Vacío, todo se guarda.
     */
    val failing = mutableSetOf<Write>()

    /** Lo que [failing] puede romper: abrir una sesión, guardar un fragmento y cerrar una sesión. */
    enum class Write { OPEN, SAVE_BLOCK, CLOSE }

    private fun failIf(write: Write) {
        if (write in failing) throw WriteFailure(write)
    }

    /** Todas, en el orden en que se abrieron. */
    val all: List<SessionRecord> get() = sessions.value.values.toList()

    override suspend fun create(session: SessionRecord) {
        failIf(Write.OPEN)
        sessions.value += session.id to session
        mirror(session)
    }

    override suspend fun update(session: SessionRecord) {
        sessions.value += session.id to session
        mirror(session)
    }

    /** El paso 0 de una sesión `READING`, al día con ella y con lo que ya tenía (`mirrorOf` con `previous`). */
    private fun mirror(session: SessionRecord) {
        if (session.planKind != SessionPlanKind.READING) return
        val key = session.id to SessionStepRecord.MIRROR_STEP
        stepRows.value += key to SessionStepRecord.mirrorOf(session, stepRows.value[key])
    }

    /**
     * Como la transacción de Room (`SessionDao.closeWith`): suma a los totales solo si la fila guardada
     * seguía abierta —la fila, no el registro que trae quien llama— **y** [addToTotals] lo pide. Con
     * [addToTotals] en false —la sesión del lector cómodo (G578)— cierra sin sumar y sin mirar el perfil,
     * como Room y como el `FakeSessionRepository` del dominio. Si hay que sumar y la sesión es de un perfil
     * sin fila, [MemoryProfiles.addClosedSession] falla antes de escribir nada, como Room deshace su
     * transacción.
     */
    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        failIf(Write.CLOSE)
        val wasOpen = sessions.value[closed.id]?.isOpen == true
        if (wasOpen && addToTotals) profiles.addClosedSession(closed)
        update(closed)
        return wasOpen
    }

    /**
     * Las sesiones cuya lectura por id ([get]) falla, como falla Room con la base bloqueada: lanza
     * [IllegalStateException] con el centinela en el mensaje. [all] las sigue viendo, para que el test mire.
     */
    val unreadable = mutableSetOf<String>()

    override suspend fun get(id: String): SessionRecord? {
        check(id !in unreadable) { "$FAILURE_SENTINEL: no se pudo leer $id" }
        return sessions.value[id]
    }

    override fun observeAll(): Flow<List<SessionRecord>> = sessions.map { it.values.toList() }

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        gate?.await()
        failIf(Write.SAVE_BLOCK)
        update(session)
        blocks += block
        this.segments += segments
        this.events += events
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> =
        blocks.filter { it.sessionId == sessionId }.sortedBy { it.orderIndex }

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        SessionWriteRules.requirePlan(session, steps)
        sessions.value += session.id to session
        stepRows.value += steps.associateBy { it.sessionId to it.stepIndex }
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        stepRows.value.values.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = stepRows.value[sessionId to stepIndex]

    override suspend fun updateStep(step: SessionStepRecord) {
        check((step.sessionId to step.stepIndex) in stepRows.value) { "el paso no existe: $step" }
        stepRows.value += (step.sessionId to step.stepIndex) to step
    }

    /**
     * Como `SessionDao.saveStepBlockAndSession`: con la compuerta, como [saveBlock]; y nada si el paso
     * guardado ya no está pendiente o la sesión guardada ya se cerró, que es lo que relee Room dentro de
     * su transacción.
     */
    override suspend fun saveStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
        session: SessionRecord?,
    ) {
        gate?.await()
        failIf(Write.SAVE_BLOCK)
        SessionWriteRules.requireStepBlock(step, block, session)
        val stored = checkNotNull(stepRows.value[step.sessionId to step.stepIndex]) { "el paso no existe: $step" }
        check(stored.status == StepStatus.PENDING) { "el paso ya está ${stored.status}: $step" }
        if (session != null) {
            check(sessions.value[session.id]?.isOpen == true) { "la sesión ${session.id} ya se cerró" }
            sessions.value += session.id to session
        }
        updateStep(step)
        blocks += block
        this.segments += segments
        this.events += events
    }

    override suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord> =
        segments.filter { it.blockId == blockId }

    override suspend fun closedWithoutOutcome(): List<SessionRecord> = emptyList()

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }.sortedByDescending { it.startedAt }
    }.distinctUntilChanged()

    /** Los trozos leídos: completos o terminados por una continuación (`finishedChunk`, v11). */
    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = sessions.map { all ->
        all.values.filter { it.textId == textId && it.finishedChunk }.mapNotNull { it.segmentId }.toSet()
    }.distinctUntilChanged()

    /**
     * Como `BlockDao.lastEndWordOfSegment`: el `endWordIndex` del fragmento más reciente, por `endedAt`,
     * de cualquier paso que leyó [segmentId]; los que no llegaron a ninguna palabra no cuentan.
     */
    override suspend fun lastWordReadIn(segmentId: String): Int? = blocks
        .filter { it.endWordIndex >= 0 && segmentOf(it) == segmentId }
        .maxWithOrNull(compareBy<BlockRecord>({ it.endedAt }, { it.orderIndex }))
        ?.endWordIndex

    /** El trozo del paso de un fragmento: el del paso guardado o, en una sesión de un texto, el de su espejo. */
    private fun segmentOf(block: BlockRecord): String? = stepRows.value[block.sessionId to block.stepIndex]
        ?.segmentId
        ?: sessions.value[block.sessionId]
            ?.takeIf { block.stepIndex == 0 && it.planKind == SessionPlanKind.READING }
            ?.segmentId

    /** Como Room: la sesión abierta con la actividad más reciente, si es de [since] o posterior. */
    override suspend fun latestOpenSince(since: Instant): SessionRecord? = sessions.value.values
        .filter { it.isOpen && !activityOf(it).isBefore(since) }
        .maxByOrNull { activityOf(it) }

    override suspend fun openBefore(before: Instant): List<SessionRecord> = sessions.value.values
        .filter { it.isOpen && activityOf(it).isBefore(before) }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> = sessions.value.values
        .filter { it.isOpen && it.appVersionCode != appVersionCode }

    /** La última actividad guardada (docs/10 §103): el comienzo, el cierre de un fragmento o el final de un paso. */
    private fun activityOf(session: SessionRecord): Instant {
        val fragments = blocks.filter { it.sessionId == session.id }.map { it.endedAt }
        val steps = stepRows.value.values.filter { it.sessionId == session.id }.mapNotNull { it.completedAt }
        return (fragments + steps + session.startedAt).max()
    }

    /** Las del lector son de un texto: sus lecturas son sus pasos 0, espejos de ellas, la más reciente primero. */
    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }
            .sortedByDescending { it.startedAt }
            .map { SessionStepRecord.mirrorOf(it) }
    }.distinctUntilChanged()
}

/**
 * El fallo de una escritura que [MemorySessions.failing] rompe. Su mensaje lleva un centinela para que el test
 * compruebe que nunca llega a la pantalla: lo que se enseña es una frase, no el mensaje de una excepción.
 */
internal class WriteFailure(
    val write: MemorySessions.Write,
) : IllegalStateException("$FAILURE_SENTINEL: falló $write")

/** Lo que lleva el mensaje de [WriteFailure] y no puede aparecer en ningún estado de la pantalla. */
internal const val FAILURE_SENTINEL = "MENSAJE-INTERNO-DE-ROOM"

internal class MemorySettings(initial: UserPreferences) : SettingsRepository by untouched<SettingsRepository>() {
    private val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state

    /** Lo guardado ahora mismo. */
    val current: UserPreferences get() = state.value

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/**
 * La fila del perfil sembrada, como la deja la migración a la v6. El lector no la escribe: cerrar una
 * sesión con `addToTotals` suma a sus totales desde [MemorySessions.close], como en Room, que lo hace en la
 * misma transacción; una lectura en páginas cierra sin sumar (G578).
 */
internal class MemoryProfiles : ProfileRepository by untouched<ProfileRepository>() {
    private var profile = UserProfileRecord(
        id = SessionLifecycle.LOCAL_PROFILE,
        createdAt = Instant.EPOCH,
        displayName = null,
        baselineWpm = null,
        baselineComprehension = null,
        baselineMeasuredAt = null,
        currentLevel = 1,
        maxWpmEverRecorded = 0,
        bestComprehension = null,
        totalSessions = 0,
        totalActiveMillis = 0,
        totalWordsProcessed = 0,
        preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED,
        fatigueStreak = 0,
    )

    override suspend fun get(id: String): UserProfileRecord? = profile.takeIf { it.id == id }

    /** Lo que suma el cierre de una sesión: una más, su tiempo activo y sus palabras (docs/03 §2.8). */
    fun addClosedSession(closed: SessionRecord) {
        check(closed.profileId == profile.id) { "el perfil ${closed.profileId} no tiene fila" }
        profile = profile.copy(
            totalSessions = profile.totalSessions + 1,
            totalActiveMillis = profile.totalActiveMillis + closed.activeMillis,
            totalWordsProcessed = profile.totalWordsProcessed + closed.wordsPresented,
        )
    }
}

/** Un adaptativo sin estado en ningún bucket: la sugerencia es el WPM inicial de los ajustes (docs/07 §2.4). */
internal class NoAdaptiveState : AdaptiveRepository by untouched<AdaptiveRepository>() {
    override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord? = null
}

/** Ids `s1`, `s2`…: deterministas. */
internal class CountingIds(private val prefix: String) : IdSource {
    private var n = 0

    override fun newId(): String = "$prefix${++n}"
}

/**
 * Un reloj de pared que avanza un segundo cada vez que se le pregunta: los `startedAt` salen en el
 * orden en que se abrieron las sesiones, que es lo que la biblioteca usa para proponer el trozo siguiente.
 */
internal class TickingClock(private var now: Instant = Instant.parse("2026-09-23T09:00:00Z")) : Clock() {
    override fun instant(): Instant = now.also { now = now.plusSeconds(1) }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    /** Salta [by] hacia delante: «otro día», o pasada la ventana de retomar (docs/10 §103). */
    fun advance(by: Duration) {
        now = now.plus(by)
    }
}

/**
 * Las preguntas del libro de ningún texto y ningún cuestionario: lo que la oferta del lector lee de este
 * puerto. Si se ofrece o no lo deciden el texto y el acceso (`BookGeneration.access`), como en la ficha.
 */
internal class NoBookQuizzes : BookQuizRepository by untouched<BookQuizRepository>() {
    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> = flowOf(emptyList())

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> = flowOf(emptyList())
}

/**
 * Un adaptativo con estado en cada bucket cuyo último ajuste **anuncia un sondeo** (docs/04 §6.5): el
 * objetivo del bucket es [targetWpm] y el sondeo, [probeWpm]. Cuenta cuántas veces se le pregunta, que es
 * cuántas veces se pidió la sugerencia de partida (`SuggestedStart`), y si se leyó el anuncio.
 */
internal class AnnouncedProbe(
    private val targetWpm: Int,
    private val probeWpm: Int,
) : AdaptiveRepository by untouched<AdaptiveRepository>() {
    /** Estados pedidos: uno por sugerencia. */
    var stateReads = 0
        private set

    /** Anuncios leídos: solo los lee una sugerencia que admite sondeo. */
    var announcementReads = 0
        private set

    override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord {
        stateReads++
        return AdaptiveStateRecord(
            bucket = bucket,
            priorAsymptote = PRIOR_ASYMPTOTE,
            priorW50 = W50,
            priorSlope = SLOPE,
            w50 = W50,
            slope = SLOPE,
            asymptote = PRIOR_ASYMPTOTE,
            fitConfidence = CONFIDENCE,
            observationCount = OBSERVATIONS,
            currentTargetWpm = targetWpm,
            sustainableWpm = targetWpm,
            sustainableWpmError = ERROR_WPM,
            plateauDetected = false,
            plateauWpm = null,
            lastComprehension = null,
            consecutiveHighComprehension = 0,
            consecutiveLowComprehension = 0,
            sessionsSinceProbe = OBSERVATIONS,
            fatigueCap = null,
            updatedAt = Instant.EPOCH,
        )
    }

    override suspend fun updatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> {
        announcementReads++
        val announcement = AdaptiveUpdateRecord(
            id = "anuncio",
            sessionId = "anterior",
            bucket = bucket,
            observedWpm = null,
            observedComprehensionRaw = null,
            observedComprehensionCorrected = null,
            observationWeight = 0.0,
            reason = "NOT_MEASURED",
            targetBefore = targetWpm,
            targetAfter = targetWpm,
            sustainableWpm = null,
            sustainableWpmError = null,
            fitConfidence = CONFIDENCE,
            observationCount = OBSERVATIONS,
            curveActive = false,
            plateauDetected = false,
            probeNext = true,
            probeWpm = probeWpm,
            fatigueAdvice = emptyList(),
            plateauAdvice = emptyList(),
            recordedAt = Instant.EPOCH,
        )
        return listOf(announcement).take(limit)
    }

    private companion object {
        const val PRIOR_ASYMPTOTE = 0.9
        const val W50 = 500.0
        const val SLOPE = 0.01
        const val CONFIDENCE = 0.5
        const val OBSERVATIONS = 5
        const val ERROR_WPM = 20
    }
}
