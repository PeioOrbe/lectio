package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Repositorios en memoria para los tests del dominio. */
class FakeTextRepository : TextRepository {
    private val records = MutableStateFlow<Map<String, TextRecord>>(emptyMap())
    val contents = mutableMapOf<String, String>()

    override suspend fun save(
        record: TextRecord,
        content: String,
    ) {
        check(records.value.values.none { it.contentHash == record.contentHash }) { "hash repetido" }
        records.value += record.id to record
        contents[record.id] = content
    }

    override suspend fun findByHash(hash: String): TextRecord? =
        records.value.values.firstOrNull { it.contentHash == hash }

    override suspend fun get(id: String): TextRecord? = records.value[id]

    override suspend fun content(id: String): String = contents.getValue(id)

    override suspend fun markOpened(
        id: String,
        at: Instant,
    ) {
        records.value += id to records.value.getValue(id).copy(lastOpenedAt = at)
    }

    override fun observeAll(): Flow<List<TextRecord>> = records.map { it.values.toList() }
}

class FakeSessionRepository : SessionRepository {
    private val sessions = MutableStateFlow<Map<String, SessionRecord>>(emptyMap())
    val blocks = mutableListOf<BlockRecord>()
    val segments = mutableListOf<BlockSegmentRecord>()
    val samples = mutableListOf<PresentationSampleRecord>()
    val events = mutableListOf<InteractionRecord>()

    override suspend fun create(session: SessionRecord) {
        sessions.value += session.id to session
    }

    override suspend fun update(session: SessionRecord) {
        sessions.value += session.id to session
    }

    override suspend fun get(id: String): SessionRecord? = sessions.value[id]

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        update(session)
        blocks += block
        this.segments += segments
        this.samples += samples
        this.events += events
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = blocks.filter { it.sessionId == sessionId }

    override suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord> =
        segments.filter { it.blockId == blockId }

    override suspend fun latestOpenSince(since: Instant): SessionRecord? =
        sessions.value.values.filter { it.isOpen && !it.startedAt.isBefore(since) }.maxByOrNull { it.startedAt }

    override suspend fun openBefore(before: Instant): List<SessionRecord> =
        sessions.value.values.filter { it.isOpen && it.startedAt.isBefore(before) }

    override fun observeAll(): Flow<List<SessionRecord>> =
        sessions.map { it.values.sortedByDescending { s -> s.startedAt } }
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
