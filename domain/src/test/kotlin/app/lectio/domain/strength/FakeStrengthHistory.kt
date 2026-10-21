package app.lectio.domain.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.engine.strength.SessionRecords
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map

/*
 * Lo que hace falta para probar lo que queda de una sesión (capa E): el registro de `strength.db` en memoria, sobre las
 * mismas filas que escriben la grabación y la sesión en vivo, el PC que corta clips y las sesiones definitivas con sus
 * series.
 */

/**
 * `StrengthHistory` sobre [sessions] y [store], que en la app son las mismas tablas: lo que escribe un puerto se ve por
 * el otro, como en Room. Cada flujo vuelve a emitir cuando cambia cualquiera de los dos, desde una sola lectura de los
 * dos. Las escrituras de [failing] lanzan un `IOException` sin escribir nada, y la de `setClip` número
 * [failingSetClip] (desde 1), también: para ver un fallo a mitad de una sesión.
 */
class FakeStrengthHistory(
    private val sessions: FakeStrengthSessions,
    private val store: FakeStrengthLiveStore,
) : StrengthHistory {
    var failing: Set<String> = emptySet()
    var failingSetClip: Int? = null

    /** Cada escritura que se hizo, por el nombre de su método y en orden. */
    val writes = mutableListOf<String>()

    private var setClips = 0
    private val rows: Flow<Map<String, StrengthSessionRecord>> =
        combine(sessions.changes, store.changes) { all, _ -> all }

    override fun observeSince(from: Instant): Flow<List<SessionRecords>> = rows.map { all ->
        all.values.filter { it.startedAt >= from }.sortedBy { it.startedAt }.map(::recordsOf)
    }

    override fun observeSession(sessionId: String): Flow<SessionDetail?> = rows.map { all ->
        all[sessionId]?.let { SessionDetail(recordsOf(it), store.doubtsOfSession(sessionId)) }
    }

    override fun observeAll(): Flow<List<StrengthSessionRecord>> = rows.map { all ->
        all.values.sortedByDescending { it.startedAt }
    }

    override suspend fun setClip(
        setId: String,
        name: String,
        sha256: String,
    ) {
        setClips++
        if (setClips == failingSetClip) throw IOException("la base no se deja: setClip número $setClips")
        write("setClip")
        store.patchSet(setId) { it.copy(clipName = name, clipSha256 = sha256) }
    }

    override suspend fun markVideoDeleted(
        sessionId: String,
        at: Instant,
    ) {
        write("markVideoDeleted")
        sessions.update(sessionId) { it.copy(videoDeletedAt = at) }
    }

    override suspend fun definitiveWithVideo(): List<SessionRecords> {
        if ("definitiveWithVideo" in failing) throw IOException("la base no se deja: definitiveWithVideo")
        return sessions.all()
            .filter { it.registryState == StrengthRegistryState.DEFINITIVE && it.videoDeletedAt == null }
            .map(::recordsOf)
    }

    private fun recordsOf(session: StrengthSessionRecord): SessionRecords {
        val sets = store.setsOfSession(session.id)
        return SessionRecords(session, sets, sets.flatMap { store.repsOfSet(it.id) })
    }

    private fun write(name: String) {
        if (name in failing) throw IOException("la base no se deja: $name")
        writes += name
    }
}

/** Lo que contesta un PC con la grabación entera: un clip por pedido y en su orden ([clipFor]). */
fun cutAll(requests: List<ClipRequest>): ClipsResult.Cut =
    ClipsResult.Cut(clips = requests.map(::clipFor), missing = emptyList())

/** El clip de [request], con el nombre de `protocol.md` §2.4 y un SHA-256 que sale de ese nombre. */
fun clipFor(request: ClipRequest): CutClip {
    val name = "20261016_200000-serie-${(request.orderIndex + 1).toString().padStart(2, '0')}.mp4"
    return CutClip(setId = request.setId, name = name, bytes = 1_000L, sha256 = sha256Hex(name.encodeToByteArray()))
}

/** Una sesión definitiva y cerrada, con su grabación en la tableta (`<id>.lfz`) y la subida [upload]. */
fun definitiveSession(
    id: String,
    upload: StrengthUploadState = StrengthUploadState.NOT_NEEDED,
    startedAt: Instant = T0,
): StrengthSessionRecord = closedSession(id).copy(
    startedAt = startedAt,
    endedAt = startedAt.plusSeconds(3_600),
    recordedDurationMicros = 3_000 * SECOND,
    linkMode = StrengthLinkMode.LIVE,
    registryState = StrengthRegistryState.DEFINITIVE,
    definitiveAt = startedAt.plusSeconds(3_600),
    analyzerId = ANALYZER.id,
    analyzerThresholdsHash = ANALYZER.thresholdsHash,
    uploadState = upload,
)

/**
 * La serie [orderIndex] de [sessionId], `<sesión>-<puesto>`: cinco sentadillas con 80 kg, de 20 s, una cada dos
 * minutos. Con [clip], ya con el suyo en el PC; con [notASet], una que el usuario dijo que no era una serie.
 */
fun strengthSet(
    sessionId: String,
    orderIndex: Int,
    clip: Boolean = false,
    notASet: Boolean = false,
    exercise: StrengthExercise = StrengthExercise.SQUAT,
): StrengthSetRecord {
    val start = orderIndex * 120 * SECOND
    val existing = if (clip) clipFor(ClipRequest("$sessionId-$orderIndex", orderIndex, start, start)) else null
    return StrengthSetRecord(
        id = "$sessionId-$orderIndex",
        sessionId = sessionId,
        orderIndex = orderIndex,
        exercise = exercise.takeUnless { notASet },
        exerciseOrigin = if (notASet) FieldOrigin.CORRECTED else FieldOrigin.DETECTED,
        exerciseConfidence = 0.97,
        startMicros = start,
        endMicros = start + 20 * SECOND,
        detectedRepCount = 5,
        repCount = 5,
        repCountOrigin = FieldOrigin.DETECTED,
        repCountConfidence = 0.95,
        loadKg = if (exercise == StrengthExercise.PULL_UP) null else 80.0,
        loadOrigin = if (exercise == StrengthExercise.PULL_UP) LoadOrigin.BODY_WEIGHT else LoadOrigin.DETECTED,
        detectedLoadKg = if (exercise == StrengthExercise.PULL_UP) null else 80.0,
        loadConfidence = 0.93,
        discsRead = if (exercise == StrengthExercise.PULL_UP) null else "20+10|20+10",
        clipName = existing?.name,
        clipSha256 = existing?.sha256,
    )
}
