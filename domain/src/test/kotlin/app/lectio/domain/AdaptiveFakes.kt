package app.lectio.domain

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.AdaptiveUpdateRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.SessionRecord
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

/**
 * [commitSession] escribe la racha en [profiles], como la transacción de Room la de `user_profile`: sin
 * él, un arnés que cierre una sesión falla, en vez de dejar la racha sin escribir en silencio.
 */
class FakeAdaptiveRepository(
    private val profiles: FakeProfileRepository? = null,
) : AdaptiveRepository {
    private val states = MutableStateFlow<Map<AdaptiveBucket, AdaptiveStateRecord>>(emptyMap())
    private val updates = MutableStateFlow<List<AdaptiveUpdateRecord>>(emptyList())

    /** Cuántas veces se llamó a [commitSession]: una por sesión cerrada, toque los buckets que toque. */
    var sessionCommits = 0
        private set

    /**
     * Como la transacción de Room: primero comprueba todo —ids y pares de sesión y bucket nuevos, el
     * perfil con fila— y solo entonces escribe; si algo no entra, no queda nada.
     */
    override suspend fun commitSession(commit: AdaptiveCommit) {
        val linked = checkNotNull(profiles) { "el arnés cierra una sesión sin enlazar el perfil" }
        checkNotNull(linked.get(commit.profileId)) { "el perfil ${commit.profileId} no tiene fila" }
        commit.buckets.forEach { (_, update) ->
            check(updates.value.none { it.id == update.id }) { "ajuste repetido: ${update.id}" }
            check(updates.value.none { it.sessionId == update.sessionId && it.bucket == update.bucket }) {
                "la sesión ${update.sessionId} ya dejó su ajuste en ${update.bucket}"
            }
        }
        check(commit.buckets.map { it.update.id }.distinct().size == commit.buckets.size) { "ajuste repetido" }
        sessionCommits++
        commit.buckets.forEach { (state, update) ->
            updates.value += update
            states.value += state.bucket to state
        }
        linked.setFatigueStreak(commit.profileId, commit.fatigueStreak)
    }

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
        // como la consulta de Room: la más reciente primero y, a igual instante, la última guardada
        updates.value.withIndex().filter { it.value.bucket == bucket }
            .sortedWith(
                compareByDescending<IndexedValue<AdaptiveUpdateRecord>> { it.value.recordedAt }
                    .thenByDescending { it.index },
            )
            .map { it.value }
}

/**
 * Los nueve niveles desde el principio, el 1 abierto en [unlockedAt], como deja la base al nacer.
 * [commitProgress] sube el vigente en [profiles], como la transacción de Room sube el de la fila del
 * perfil; sin él, un arnés que abra un nivel falla, en vez de dejar el vigente sin subir en silencio.
 */
class FakeLevelRepository(
    unlockedAt: Instant = Instant.EPOCH,
    private val profiles: FakeProfileRepository? = null,
) : LevelRepository {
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

    /** Como la transacción de Room: si el nivel no tiene fila, no se toca nada. */
    override suspend fun commitProgress(
        progress: LevelProgressRecord,
        unlock: LevelUnlock?,
    ): Boolean {
        check(progress.levelId in levels.value) { "el nivel ${progress.levelId} no tiene fila" }
        val next = unlock?.let { levels.value[it.levelId] }?.takeIf { it.unlockedAt == null }
        if (unlock == null || next == null) {
            levels.value += progress.levelId to progress
            return false
        }
        val linked = checkNotNull(profiles) { "el arnés abre un nivel sin enlazar el perfil" }
        levels.value += progress.levelId to progress
        levels.value += next.levelId to next.copy(unlockedAt = unlock.at)
        linked.promote(unlock.profileId, from = progress.levelId, to = next.levelId)
        return true
    }

    /** Pone una fila tal cual, para preparar un caso: la app solo escribe con [commitProgress]. */
    fun update(record: LevelProgressRecord) {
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

    override suspend fun setCurrentLevel(
        id: String,
        levelId: Int,
    ) = change(id) { it.copy(currentLevel = levelId) }

    override suspend fun setFatigueStreak(
        id: String,
        streak: Int,
    ) = change(id) { it.copy(fatigueStreak = streak) }

    /** Como `MAX` en la base: cada máximo sube si lo superan y no baja. */
    override suspend fun recordResult(
        id: String,
        achievedWpm: Int,
        comprehension: Double,
    ) = change(id) {
        it.copy(
            maxWpmEverRecorded = maxOf(it.maxWpmEverRecorded, achievedWpm),
            bestComprehension = maxOf(it.bestComprehension ?: comprehension, comprehension),
        )
    }

    /**
     * Como la sentencia de la base: solo escribe si no había línea base (docs/10 §85b). [baselineWrites]
     * cuenta las llamadas —no las escrituras—: la regla vive en el repositorio de verdad
     * (`RoomProfileRepository`, probado en `:data:sessions`), y lo que un test de `:domain` puede
     * comprobar de [RecordBaseline] es que con la línea base ya escrita no vuelva a pedirla.
     */
    var baselineWrites = 0
        private set

    override suspend fun recordBaseline(
        id: String,
        wpm: Int,
        comprehension: Double,
        measuredAt: Instant,
    ): Boolean {
        baselineWrites++
        val current = checkNotNull(profiles.value[id]) { "el perfil $id no tiene fila" }
        if (current.baselineMeasuredAt != null) return false
        profiles.value += id to current.copy(
            baselineWpm = wpm,
            baselineComprehension = comprehension,
            baselineMeasuredAt = measuredAt,
        )
        return true
    }

    /** Lo que suma el cierre de una sesión (`SessionRepository.close`), en la fila de su perfil. */
    fun addClosedSession(closed: SessionRecord) = change(closed.profileId) {
        it.copy(
            totalSessions = it.totalSessions + 1,
            totalActiveMillis = it.totalActiveMillis + closed.activeMillis,
            totalWordsProcessed = it.totalWordsProcessed + closed.wordsPresented,
        )
    }

    /** Lo que sube el vigente al abrir un nivel (`LevelRepository.commitProgress`): solo si seguía en [from]. */
    fun promote(
        id: String,
        from: Int,
        to: Int,
    ) = change(id) { if (it.currentLevel == from) it.copy(currentLevel = to) else it }

    /** Pone el perfil tal cual, para preparar un caso: la app solo escribe por columnas. */
    fun update(record: UserProfileRecord) = change(record.id) { record }

    private fun change(
        id: String,
        transform: (UserProfileRecord) -> UserProfileRecord,
    ) {
        val current = checkNotNull(profiles.value[id]) { "el perfil $id no tiene fila" }
        profiles.value += id to transform(current)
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
