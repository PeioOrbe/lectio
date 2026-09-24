package app.lectio.domain

import app.lectio.core.model.AssignedBy
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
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
 */
class FakeSessionRepository(
    private val adaptive: FakeAdaptiveRepository? = null,
    private val profiles: FakeProfileRepository = FakeProfileRepository(),
) : SessionRepository {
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

    /** Como la transacción de Room: decide la fila guardada, y sin fila del perfil no se toca nada. */
    override suspend fun close(closed: SessionRecord): Boolean {
        val wasOpen = sessions.value[closed.id]?.isOpen == true
        if (wasOpen) profiles.addClosedSession(closed)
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

    override suspend fun measuredForAnalysis(): List<SessionRecord> = sessions.value.values
        .filter { !it.isOpen && it.comprehension != null && !it.excludedFromAnalysis }
        .sortedBy { it.startedAt }

    override suspend fun ofLevel(levelId: Int): List<SessionRecord> = sessions.value.values
        .filter { it.plannedBy == SessionOrigin.LEVEL_PROGRAM && it.levelId == levelId }
        .sortedBy { it.startedAt }

    override suspend fun closedWithoutOutcome(): List<SessionRecord> {
        val applied = adaptive?.allUpdates().orEmpty().map { it.sessionId }.toSet()
        return sessions.value.values.filter { !it.isOpen && it.id !in applied }.sortedBy { it.startedAt }
    }

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }.sortedByDescending { it.startedAt }
    }.distinctUntilChanged()

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = sessions.map { all ->
        all.values.filter { it.textId == textId && it.completed }.mapNotNull { it.segmentId }.toSet()
    }.distinctUntilChanged()

    override suspend fun hasSessions(textId: String): Boolean = sessions.value.values.any { it.textId == textId }

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = sessions.map { all ->
        all.values.filter { it.textId != null }.groupBy { it.textId!! }.mapValues { (_, ofText) ->
            TextReadingSummary(
                lastReadAt = ofText.maxOf { it.startedAt },
                completedChunks = ofText.filter { it.completed }.mapNotNull { it.segmentId }.distinct().size,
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

    /** Si alguna sesión leyó alguno de [segmentIds]: lo que hace negarse a `replaceSegments`. */
    fun anyReadSegment(segmentIds: Set<String>): Boolean = sessions.value.values.any { it.segmentId in segmentIds }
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
