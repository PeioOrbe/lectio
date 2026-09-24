package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/*
 * Puertos del dominio (docs/02 §2): los implementa data/, que depende de aquí y no al revés.
 */

/**
 * La biblioteca (docs/03 §2.1). Los metadatos y los segmentos en Room; el contenido, las notas al
 * pie y la bibliografía apartadas, en ficheros (`texts/{id}.txt`, `texts/{id}.notes.txt` y
 * `texts/{id}.bibliography.txt`).
 */
@Suppress("TooManyFunctions") // un repositorio por agregado: el texto con sus segmentos y sus ficheros
interface TextRepository {
    /**
     * Guarda metadatos, contenido, segmentos, notas y bibliografía, todo o nada (fase 2): no puede
     * quedar un texto a medio trocear ni un fichero sin fila. Falla si ya hay un texto con el mismo
     * `contentHash`.
     */
    suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord> = emptyList(),
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
    )

    /** También los quitados de la biblioteca: reimportar el mismo contenido no lo duplica. */
    suspend fun findByHash(hash: String): TextRecord?

    /** También los quitados: una sesión antigua tiene que poder decir qué leyó. */
    suspend fun get(id: String): TextRecord?

    /** El texto limpio entero. */
    suspend fun content(id: String): String

    /** Las notas al pie apartadas al importar (docs/10 §63b), una por elemento; vacío si no hay. */
    suspend fun notes(id: String): List<String>

    /**
     * La bibliografía apartada al importar (docs/10 §64b), una entrada por elemento; vacío si no hay.
     * Se guarda como las notas: es lo único que la cadena de limpiadores quitaba del cuerpo sin
     * dejarlo en ninguna parte, y un texto importado no se puede volver a extraer del original,
     * porque el fichero no se copia (docs/10 §28a).
     */
    suspend fun bibliography(id: String): List<String>

    /**
     * Repone el contenido de un texto cuya fila existe y cuyo fichero falta, y devuelve si lo escribió.
     *
     * Pasa al restaurar desde la nube: `lectio.db` trae las filas de `text` y `text_segment` con sus
     * sesiones, pero `filesDir/texts/` queda fuera del respaldo, porque con treinta libros se pasa el
     * límite de 25 MB de Auto Backup y entonces no se respalda nada, ni el histórico (docs/03 §5.1).
     * Reimportar el mismo documento da el mismo `contentHash` y encuentra la fila, así que sin esto no
     * habría forma de recuperar el cuerpo. No toca la fila ni los segmentos: los offsets de los trozos
     * siguen valiendo, porque el contenido es el mismo, y por eso solo escribe si el fichero falta.
     */
    suspend fun restoreContent(
        id: String,
        content: String,
        notes: List<String> = emptyList(),
        bibliography: List<String> = emptyList(),
    ): Boolean

    suspend fun markOpened(
        id: String,
        at: Instant,
    )

    /** La biblioteca: sin los quitados. */
    fun observeAll(): Flow<List<TextRecord>>

    fun observe(id: String): Flow<TextRecord?>

    /** Los segmentos de un tipo, por `orderIndex`. */
    suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord>

    suspend fun segment(id: String): TextSegmentRecord?

    /** Capítulos y trozos de un texto, al día. */
    fun observeSegments(textId: String): Flow<List<TextSegmentRecord>>

    /** Cuántos trozos tiene cada texto de la biblioteca (id → trozos), en una sola consulta. */
    fun observeChunkCounts(): Flow<Map<String, Int>>

    /**
     * Cambia los segmentos de un texto por [segments], solo si ninguna sesión leyó todavía ninguno:
     * volver a trocear dejaría huérfano el `segmentId` de esas sesiones. Devuelve si los cambió.
     */
    suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentRecord>,
    ): Boolean

    /** Quita el texto de la biblioteca y conserva la fila (borrado lógico, docs/03 §2.1). Los curados no. */
    suspend fun markRemoved(
        id: String,
        at: Instant,
    )

    /** Lo devuelve a la biblioteca. */
    suspend fun restore(id: String)

    /**
     * Borra fila, segmentos, contenido, notas y bibliografía. Solo si no tiene sesiones ni es curado:
     * si no, no hace nada y devuelve false.
     */
    suspend fun delete(id: String): Boolean

    /** Un género puesto o corregido a mano (docs/05 §6): [TextRecord.genreAssignedBy] pasa a `USER`. */
    suspend fun setGenre(
        id: String,
        genre: TextGenre,
    )
}

/** Las sesiones y todo lo que cuelga de ellas (docs/03 §2.3 y §2.4). */
@Suppress("TooManyFunctions") // un repositorio por agregado: la sesión, sus bloques y su progreso por texto
interface SessionRepository {
    suspend fun create(session: SessionRecord)

    suspend fun update(session: SessionRecord)

    /**
     * Guarda [closed] —la sesión ya cerrada— y, si la base la tenía todavía abierta, la suma a los
     * totales de su perfil (docs/03 §2.8: sesiones, tiempo activo y palabras), **en una
     * transacción**. Devuelve si la sumó: cerrar otra vez una ya cerrada la guarda y no suma, y lo
     * que decide es la fila, no el registro que trae quien llama, que puede venir de antes de que otro
     * la cerrara. Sin fila del perfil falla sin tocar nada.
     *
     * Eran dos escrituras sueltas, y una muerte del proceso entre las dos dejaba la sesión cerrada
     * sin sumar: ningún cierre posterior la encontraba abierta, y los totales se quedaban para
     * siempre por debajo de los que calcula la consulta de siembra de la v6.
     */
    suspend fun close(closed: SessionRecord): Boolean

    suspend fun get(id: String): SessionRecord?

    /**
     * Un bloque se guarda entero: sus segmentos y eventos y la sesión al día, en una transacción. Las
     * muestras de timing pueden ir aparte y después (docs/03 §5.1): un bloque guardado puede quedarse
     * sin ellas, pero no hay muestras de un bloque que no se guardó.
     */
    suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    )

    suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord>

    suspend fun blocksOf(sessionId: String): List<BlockRecord>

    /** La última sesión abierta empezada desde [since], si la hay. */
    suspend fun latestOpenSince(since: Instant): SessionRecord?

    /** Las sesiones abiertas empezadas antes de [before]. */
    suspend fun openBefore(before: Instant): List<SessionRecord>

    fun observeAll(): Flow<List<SessionRecord>>

    // --- para el adaptativo y los niveles (fase 5) ---

    /**
     * Las sesiones que son una observación: cerradas, con comprensión medida y no excluidas del
     * análisis, de la más antigua a la más reciente. El reparto por bucket (docs/10 §92b) se hace en
     * Kotlin con `ModeFamily.of` y `GenreFamily.of` sobre `mode` y `textGenre`.
     */
    suspend fun measuredForAnalysis(): List<SessionRecord>

    /** Las que planificó el programa de un nivel (`plannedBy = LEVEL_PROGRAM`), de la más antigua a la más reciente. */
    suspend fun ofLevel(levelId: Int): List<SessionRecord>

    /**
     * Las sesiones cerradas que todavía no dejaron ajuste en `adaptive_update`, de la más antigua a
     * la más reciente: lo que `ApplyPendingOutcomes` pasa por el adaptativo en orden. Vienen también
     * las de un modo sin familia (docs/10 §92b), que nunca dejan ajuste: quien llama las filtra.
     */
    suspend fun closedWithoutOutcome(): List<SessionRecord>

    // --- por texto: biblioteca y progreso (docs/10 §70d, fase 2) ---

    /** Las sesiones de un texto, la más reciente primero. */
    fun observeOfText(textId: String): Flow<List<SessionRecord>>

    /** Los trozos leídos enteros de un texto (`segmentId` de sus sesiones completadas), al día. */
    fun observeCompletedSegmentIds(textId: String): Flow<Set<String>>

    /** Si el texto tiene alguna sesión: decide entre quitarlo de la biblioteca o borrarlo. */
    suspend fun hasSessions(textId: String): Boolean

    /** Para la biblioteca: por cada texto con alguna sesión, su última lectura y sus trozos leídos. */
    fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>>

    /**
     * Borra de `timing.db` las muestras grabadas antes de [before] (docs/10 §29b: se podan a los 6
     * meses). Los agregados de timing de cada bloque siguen en `lectio.db`. Devuelve cuántas borró.
     */
    suspend fun pruneSamplesRecordedBefore(before: Instant): Int
}

/** Lo que la biblioteca necesita saber de las sesiones de un texto (docs/05 §6). */
data class TextReadingSummary(
    /** Cuándo empezó su última sesión, acabada o no. */
    val lastReadAt: Instant,
    /** Trozos distintos leídos enteros (sesiones completadas con `segmentId`). */
    val completedChunks: Int,
    /**
     * Si alguna sesión completada leyó el texto entero, sin trozo: así se leía en la fase 1. No suma
     * trozos leídos —no hay ninguno—, y sin esto el texto saldría como «0 de N trozos» y sin terminar
     * (ver [LibraryEntry.readWholeBeforeChunks]).
     */
    val readWholeBeforeChunks: Boolean = false,
)

/** Identificadores nuevos. Inyectable para que los tests sean deterministas. */
fun interface IdSource {
    fun newId(): String
}

object UuidIdSource : IdSource {
    override fun newId(): String = UUID.randomUUID().toString()
}

/**
 * Semillas para lo que sortea (CLAUDE.md: nada de aleatoriedad sin semilla). La semilla se guarda
 * en la sesión, así que da igual de dónde salga mientras quede registrada.
 */
fun interface SeedSource {
    fun nextSeed(): Long
}

object NanoTimeSeedSource : SeedSource {
    override fun nextSeed(): Long = System.nanoTime()
}

/** Lo que la sesión registra del dispositivo (docs/03 §2.3); lo rellena la interfaz. */
data class DeviceContext(
    val deviceModel: String,
    val appVersionCode: Int,
    val displayRefreshHz: Float,
    /** Con el ahorro de batería activo el refresco baja y la sesión no vale para análisis (docs/10 §106d). */
    val powerSaveActive: Boolean,
)
