package app.lectio.feature.reader

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.IdSource
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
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

    override suspend fun content(id: String): String = contents.getValue(id)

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
}

/**
 * Las sesiones, con sus fragmentos (G17) a la vista del test. Nada queda pendiente para el adaptativo
 * (`closedWithoutOutcome` vacío): el barrido de `SuggestedStart` no es cosa del lector. Cerrar una
 * sesión ([close]) suma a los totales de [profiles], como la transacción de Room los de `user_profile`.
 *
 * Las sesiones con plan (fase 6) guardan sus pasos aparte ([steps]), con las reglas de escritura que
 * comprueba Room ([SessionWriteRules]): un fragmento de un paso que ya no está pendiente, o de una
 * sesión ya cerrada, no se guarda. Las de un texto no tienen pasos aquí: su paso 0 es su espejo.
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

    /** Todas, en el orden en que se abrieron. */
    val all: List<SessionRecord> get() = sessions.value.values.toList()

    override suspend fun create(session: SessionRecord) {
        sessions.value += session.id to session
    }

    override suspend fun update(session: SessionRecord) {
        sessions.value += session.id to session
    }

    /**
     * Como la transacción de Room (`SessionRepository.close`): suma a los totales solo si la fila guardada
     * seguía abierta —la fila, no el registro que trae quien llama—, y sin fila del perfil no toca nada.
     */
    override suspend fun close(closed: SessionRecord): Boolean {
        val wasOpen = sessions.value[closed.id]?.isOpen == true
        if (wasOpen) profiles.addClosedSession(closed)
        update(closed)
        return wasOpen
    }

    override suspend fun get(id: String): SessionRecord? = sessions.value[id]

    override fun observeAll(): Flow<List<SessionRecord>> = sessions.map { it.values.toList() }

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        gate?.await()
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

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = sessions.map { all ->
        all.values.filter { it.textId == textId && it.completed }.mapNotNull { it.segmentId }.toSet()
    }.distinctUntilChanged()

    /** Las del lector son de un texto: sus lecturas son sus pasos 0, espejos de ellas, la más reciente primero. */
    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }
            .sortedByDescending { it.startedAt }
            .map { SessionStepRecord.mirrorOf(it) }
    }.distinctUntilChanged()
}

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
 * sesión suma a sus totales desde [MemorySessions.close], como en Room, que lo hace en la misma transacción.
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
}
