package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.UserProfileRecord
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/*
 * Los cuatro repositorios del adaptativo en memoria (docs/03 §2.6–§2.8 y §6), con la semántica que
 * el KDoc de los puertos pide a los de Room: un ajuste no se reescribe y hay uno por sesión y
 * bucket; los niveles y el perfil existen desde el principio y solo se actualizan; y las listas
 * «más reciente primero» lo son por `recordedAt`.
 */

class FakeFatigueRepository : FatigueRepository {
    private val reports = MutableStateFlow<Map<String, FatigueReportRecord>>(emptyMap())

    override suspend fun save(report: FatigueReportRecord) {
        reports.value += report.sessionId to report
    }

    override suspend fun get(sessionId: String): FatigueReportRecord? = reports.value[sessionId]

    override suspend fun latest(
        limit: Int,
        upTo: Instant,
    ): List<FatigueReportRecord> =
        reports.value.values.filter { !it.recordedAt.isAfter(upTo) }.sortedByDescending { it.recordedAt }.take(limit)

    override fun observeAll(): Flow<List<FatigueReportRecord>> =
        reports.map { all -> all.values.sortedByDescending { it.recordedAt } }
}

class FakeAdaptiveRepository : AdaptiveRepository {
    private val states = MutableStateFlow<Map<AdaptiveBucket, AdaptiveStateRecord>>(emptyMap())
    private val updates = MutableStateFlow<List<AdaptiveUpdateRecord>>(emptyList())

    override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord? = states.value[bucket]

    override suspend fun upsert(state: AdaptiveStateRecord) {
        states.value += state.bucket to state
    }

    override fun observeStates(): Flow<List<AdaptiveStateRecord>> = states.map { it.values.toList() }

    /** Como la tabla: un id repetido o una segunda fila de la misma sesión en el mismo bucket fallan. */
    override suspend fun recordUpdate(update: AdaptiveUpdateRecord) {
        check(updates.value.none { it.id == update.id }) { "ajuste repetido: ${update.id}" }
        check(updates.value.none { it.sessionId == update.sessionId && it.bucket == update.bucket }) {
            "la sesión ${update.sessionId} ya dejó su ajuste en ${update.bucket}"
        }
        updates.value += update
    }

    /** Como la transacción de Room: si el ajuste no entra, el estado no se toca. */
    override suspend fun commit(
        state: AdaptiveStateRecord,
        update: AdaptiveUpdateRecord,
    ) {
        recordUpdate(update)
        upsert(state)
    }

    override suspend fun updateOf(
        sessionId: String,
        bucket: AdaptiveBucket,
    ): AdaptiveUpdateRecord? = updates.value.firstOrNull { it.sessionId == sessionId && it.bucket == bucket }

    override suspend fun updatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> = ofBucket(bucket).take(limit)

    override suspend fun observedUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> = ofBucket(bucket).filter { it.observedWpm != null }.take(limit)

    override suspend fun sustainableUpdatesOf(
        bucket: AdaptiveBucket,
        limit: Int,
    ): List<AdaptiveUpdateRecord> = ofBucket(bucket)
        .filter { it.observedWpm != null && it.curveActive && it.sustainableWpm != null }
        .take(limit)

    override fun observeUpdates(bucket: AdaptiveBucket): Flow<List<AdaptiveUpdateRecord>> =
        updates.map { ofBucket(bucket) }

    /** Todos los ajustes guardados, en el orden en que se guardaron. */
    fun allUpdates(): List<AdaptiveUpdateRecord> = updates.value

    private fun ofBucket(bucket: AdaptiveBucket): List<AdaptiveUpdateRecord> =
        updates.value.filter { it.bucket == bucket }.sortedByDescending { it.recordedAt }
}

/** Los nueve niveles desde el principio, el 1 abierto en [unlockedAt], como deja la base al nacer. */
class FakeLevelRepository(unlockedAt: Instant = Instant.EPOCH) : LevelRepository {
    private val levels = MutableStateFlow(
        (1..LEVEL_COUNT).associateWith { id ->
            LevelProgressRecord(
                levelId = id,
                unlockedAt = unlockedAt.takeIf { id == 1 },
                completedAt = null,
                sessionsCompleted = 0,
                bestComprehension = null,
                bestSustainableWpm = null,
            )
        },
    )

    override fun observeAll(): Flow<List<LevelProgressRecord>> = levels.map { it.values.sortedBy { l -> l.levelId } }

    override suspend fun get(levelId: Int): LevelProgressRecord? = levels.value[levelId]

    override suspend fun update(record: LevelProgressRecord) {
        check(record.levelId in levels.value) { "el nivel ${record.levelId} no tiene fila" }
        levels.value += record.levelId to record
    }

    private companion object {
        const val LEVEL_COUNT = 9
    }
}

/**
 * El perfil `local` desde el principio, con todo a cero como lo deja la base al nacer, o sin fila si
 * [seeded] es falso: es el caso de una base sin sembrar, en el que quien lo necesita tiene que fallar.
 */
class FakeProfileRepository(
    seeded: Boolean = true,
    baselineWpm: Int? = null,
    createdAt: Instant = Instant.EPOCH,
) : ProfileRepository {
    private val profiles = MutableStateFlow<Map<String, UserProfileRecord>>(
        if (!seeded) {
            emptyMap()
        } else {
            mapOf(
                SessionLifecycle.LOCAL_PROFILE to UserProfileRecord(
                    id = SessionLifecycle.LOCAL_PROFILE,
                    createdAt = createdAt,
                    displayName = null,
                    baselineWpm = baselineWpm,
                    baselineComprehension = baselineWpm?.let { 0.9 },
                    baselineMeasuredAt = baselineWpm?.let { createdAt },
                    currentLevel = 1,
                    maxWpmEverRecorded = 0,
                    bestComprehension = null,
                    totalSessions = 0,
                    totalActiveMillis = 0,
                    totalWordsProcessed = 0,
                    preferredWordsPerFixation = UserProfileRecord.WORDS_PER_FIXATION_NOT_ASKED,
                    fatigueStreak = 0,
                ),
            )
        },
    )

    override fun observe(id: String): Flow<UserProfileRecord?> = profiles.map { it[id] }

    override suspend fun get(id: String): UserProfileRecord? = profiles.value[id]

    override suspend fun update(record: UserProfileRecord) {
        check(record.id in profiles.value) { "el perfil ${record.id} no tiene fila" }
        profiles.value += record.id to record
    }

    /** El perfil local tal como está, para las comprobaciones. */
    suspend fun local(): UserProfileRecord = get(SessionLifecycle.LOCAL_PROFILE)!!
}

/** Un reloj que avanza cuando el test lo dice: cada sesión cierra después de la anterior. */
class MutableClock(private var now: Instant) : Clock() {
    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    fun advance(by: Duration) {
        now = now.plus(by)
    }
}
