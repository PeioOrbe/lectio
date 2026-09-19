package app.lectio.domain

import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.tokenizer.LanguageProfile
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/*
 * La biblioteca (docs/05 §6, docs/07 §8) y el progreso dentro de cada texto (docs/10 §70d).
 */

/** Un texto de la biblioteca con su progreso. */
data class LibraryEntry(
    val text: TextRecord,
    val chunkCount: Int,
    /** Trozos distintos leídos enteros. */
    val chunksRead: Int,
    /** Cuándo empezó su última sesión; null si nunca se leyó. */
    val lastReadAt: Instant?,
) {
    val finished: Boolean get() = chunkCount > 0 && chunksRead >= chunkCount
}

/**
 * Filtros de la biblioteca (docs/05 §6). "Tiene preguntas" llega con la fase 3. La búsqueda es por
 * título y autor (docs/10 §72a), sin distinguir mayúsculas ni tildes.
 */
data class LibraryFilter(
    val query: String = "",
    /** Vacío = todos. */
    val genres: Set<TextGenre> = emptySet(),
    /** Dificultad compuesta 0..1 (docs/04 §5.3); null = cualquiera. */
    val difficulty: ClosedFloatingPointRange<Double>? = null,
    val unfinishedOnly: Boolean = false,
)

/** La biblioteca filtrada, con el último leído o importado primero. */
class ObserveLibrary(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
) {
    operator fun invoke(filter: LibraryFilter = LibraryFilter()): Flow<List<LibraryEntry>> = TODO("oleada 2")
}

/** Un trozo de un texto y si ya se leyó entero. */
data class ChunkEntry(
    val segment: TextSegmentRecord,
    /** Posición entre todos los trozos del texto, desde 0. */
    val position: Int,
    val read: Boolean,
)

/** Un capítulo con sus trozos. Si el texto no tiene títulos, uno solo, sin segmento de capítulo. */
data class ChapterEntry(
    /** null en un texto sin títulos. */
    val chapter: TextSegmentRecord?,
    val chunks: List<ChunkEntry>,
)

/**
 * Seguir o repetir (docs/10 §70d: "releer lo de ayer es una prueba de retención gratis").
 *
 * - [continueWith]: el trozo de la última sesión si quedó a medias (se recuerda dónde te quedaste);
 *   si se completó, el siguiente por orden; sin sesiones con trozo, el primero. null cuando el texto
 *   está terminado.
 * - [repeat]: el trozo de la última sesión completada; null si no hay ninguna.
 */
data class ReadingSuggestion(
    val continueWith: ChunkEntry?,
    val repeat: ChunkEntry?,
)

/** La ficha de un texto: sus capítulos y trozos, el progreso y qué leer ahora. */
data class TextOverview(
    val text: TextRecord,
    val chapters: List<ChapterEntry>,
    val chunkCount: Int,
    val chunksRead: Int,
    val suggestion: ReadingSuggestion,
    val lastSession: SessionRecord?,
    /** Notas al pie apartadas al importar: se pueden consultar, no se leen (docs/10 §63b). */
    val noteCount: Int,
)

class ObserveTextOverview(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
) {
    /** null si el texto no existe. Un texto sin trozos (de la fase 1) sale con [TextOverview.chapters] vacío. */
    operator fun invoke(textId: String): Flow<TextOverview?> = TODO("oleada 2")
}

/** Qué pasó al quitar un texto (docs/03 §2.1). */
enum class Removal {
    /** Tenía sesiones: sale de la biblioteca y la fila se queda. */
    REMOVED,

    /** No tenía ninguna: se borró entero, fila, segmentos y ficheros. */
    DELETED,

    /** Es del corpus curado: no se quita. */
    NOT_ALLOWED,
}

class RemoveText(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(textId: String): Removal = TODO("oleada 2")
}

/** Un género corregido a mano en la ficha del texto (docs/05 §6): pasa a `USER`. */
class ChangeGenre(private val texts: TextRepository) {
    suspend operator fun invoke(
        textId: String,
        genre: TextGenre,
    ) = texts.setGenre(textId, genre)
}

/**
 * Los textos de la fase 1 se guardaron sin trozos. Antes de leer uno por trozos, se trocea con
 * [SegmentPlanner] (sin títulos: un texto pegado no los tiene) y el tamaño de los ajustes, y se
 * guardan con `replaceSegments`. Si ya tiene trozos no hace nada. Devuelve los trozos del texto.
 */
class EnsureSegments(
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val ids: IdSource,
) {
    suspend operator fun invoke(textId: String): List<TextSegmentRecord> = TODO("oleada 2")
}

/** La poda de las muestras de timing (docs/10 §29b): lo grabado hace más de [RETENTION]. */
class PruneTimingSamples(
    private val sessions: SessionRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(): Int = sessions.pruneSamplesRecordedBefore(clock.instant().minus(RETENTION))

    companion object {
        /** 6 meses, contados como 183 días. */
        val RETENTION: Duration = Duration.ofDays(183)
    }
}
