package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.finishedChunk
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.Tokenizer
import java.text.Normalizer
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/*
 * La biblioteca (docs/05 §6, docs/07 §8) y el progreso dentro de cada texto (docs/10 §70d).
 */

/** Un texto de la biblioteca con su progreso. */
data class LibraryEntry(
    val text: TextRecord,
    val chunkCount: Int,
    /** Trozos distintos leídos: de una vez o terminados por una continuación (`finishedChunk`, v11). */
    val chunksRead: Int,
    /** Cuándo empezó su última sesión; null si nunca se leyó. */
    val lastReadAt: Instant?,
    /**
     * Se leyó entero antes de que existieran los trozos: alguna sesión completada suya no tiene
     * `segmentId`, que es como se leía en la fase 1. La interfaz lo dice con esas palabras en lugar de
     * «0 de N trozos, sin terminar», que es lo que enseñaba y no era verdad.
     *
     * No entra en [finished] a propósito: ningún trozo está leído —no se inventan— y releerlo por
     * trozos sigue pendiente, así que el filtro «sin terminar» (`LibraryFilter.unfinishedOnly`) tiene
     * que seguir enseñándolo. Lo que cambia es lo que se dice de él, no si se esconde.
     */
    val readWholeBeforeChunks: Boolean = false,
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

/**
 * La biblioteca filtrada, con el último leído o importado primero: cada texto se ordena por su
 * última sesión o, si no tiene ninguna, por cuándo se importó; a igualdad, por título.
 *
 * La búsqueda (docs/10 §72a) mira el título y el autor sin mayúsculas ni tildes: los dos lados se
 * pasan a NFD y pierden las marcas, así que «garcia» encuentra «García» y «espana», «España». Con
 * varias palabras, tienen que estar todas, en el título o en el autor y en cualquier orden:
 * «márquez cien» encuentra «Cien años de soledad» de García Márquez.
 */
class ObserveLibrary(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
) {
    operator fun invoke(filter: LibraryFilter = LibraryFilter()): Flow<List<LibraryEntry>> {
        val terms = SearchKey.of(filter.query).split(' ').filter { it.isNotEmpty() }
        return combine(
            texts.observeAll(),
            texts.observeChunkCounts(),
            sessions.observeReadingSummaries(),
        ) { all, chunkCounts, summaries ->
            all.asSequence()
                .filter { it.removedAt == null } // el repositorio ya los quita; la regla es de aquí
                .map { text ->
                    val summary = summaries[text.id]
                    LibraryEntry(
                        text = text,
                        chunkCount = chunkCounts[text.id] ?: 0,
                        chunksRead = summary?.completedChunks ?: 0,
                        lastReadAt = summary?.lastReadAt,
                        readWholeBeforeChunks = summary?.readWholeBeforeChunks == true,
                    )
                }
                .filter { filter.accepts(it, terms) }
                .sortedWith(RECENT_FIRST)
                .toList()
        }
    }

    private fun LibraryFilter.accepts(
        entry: LibraryEntry,
        terms: List<String>,
    ): Boolean {
        val text = entry.text
        val searchable = if (terms.isEmpty()) "" else SearchKey.of(text.title + " " + text.author.orEmpty())
        return terms.all { it in searchable } &&
            (genres.isEmpty() || text.genre in genres) &&
            (difficulty == null || text.difficultyScore in difficulty) &&
            !(unfinishedOnly && entry.finished)
    }

    private companion object {
        val RECENT_FIRST: Comparator<LibraryEntry> =
            compareByDescending<LibraryEntry> { maxOf(it.lastReadAt ?: it.text.importedAt, it.text.importedAt) }
                .thenBy { it.text.title }
                .thenBy { it.text.id }
    }
}

/** Título y autor tal como se comparan al buscar: sin tildes ni mayúsculas y con un solo espacio. */
internal object SearchKey {
    private val MARKS = Regex("\\p{M}+")
    private val SPACES = Regex("\\s+")

    fun of(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
        .replace(MARKS, "")
        .lowercase(Locale.ROOT)
        .replace(SPACES, " ")
        .trim()
}

/** Un trozo de un texto y si ya se leyó. */
data class ChunkEntry(
    val segment: TextSegmentRecord,
    /** Posición entre todos los trozos del texto, desde 0. */
    val position: Int,
    /**
     * Leído: algún paso lo vio entero de una vez (`completed`) o lo terminó una continuación que empezó a
     * mitad (`continuedToEnd`, v11). Es el progreso del libro; que se pueda medir es otra cosa.
     */
    val read: Boolean,
)

/** Un capítulo con sus trozos. Si el texto no tiene títulos, uno solo, sin segmento de capítulo. */
data class ChapterEntry(
    /** null en un texto sin títulos. */
    val chapter: TextSegmentRecord?,
    val chunks: List<ChunkEntry>,
)

/**
 * Seguir o repetir (docs/10 §70d: "releer lo de ayer es una prueba de retención gratis"). Esta es la
 * regla, y el único sitio donde se escribe:
 *
 * - [continueWith]: el trozo de la última lectura si quedó a medias **y el trozo sigue sin leer** (se
 *   recuerda dónde te quedaste); si no, el siguiente **sin leer** por `orderIndex` tras el último
 *   leído y, si detrás no queda ninguno, el primero sin leer desde el principio; sin lecturas con
 *   trozo, el primero. Nunca un trozo ya leído. null cuando el texto está terminado.
 * - [repeat]: el último trozo leído; null si no hay ninguno.
 *
 * **Leído** es `finishedChunk` (v11, fase 9): lo vio entero una lectura de una vez (`completed`) o lo
 * terminó una continuación que empezó a mitad (`continuedToEnd`), que es como queda leído un trozo que
 * se retoma otro día. Sin la segunda, leer de corrido dejaría cada trozo retomado sin leer para siempre.
 *
 * «Sin leer» en lugar de «el siguiente» sin más es la precisión que pide repetir: quien relee el trozo
 * de ayer deja esa relectura como última lectura completada, y proponerle entonces el siguiente a ella
 * lo mandaría a un trozo que ya leyó en lugar de a donde se quedó. En una lectura en orden las dos
 * reglas dan lo mismo.
 *
 * La misma precisión vale para la relectura **a medias** (fase 9, docs/05 §5.3): releer a medias un
 * trozo que ya estaba leído no mueve el marcador, porque no es «dónde te quedaste» en el libro, y se
 * sigue por el primer trozo sin leer tras el último leído. Hasta la fase 9 esa relectura era
 * [continueWith], y el lector de corrido y los planes la habrían vuelto a leer; docs/07 §7.1 ya decía
 * que ningún paso relee.
 *
 * **Una lectura es un paso que empezó** (`SessionRepository.observeReadingsOf`), no una sesión (fase 6,
 * revisión de la tarea D1a). En una lectura libre es lo mismo —su paso 0 es espejo de la sesión—, pero
 * una sesión con plan lee varios trozos en sus pasos y su fila no dice cuáles. Tomar solo las filas de
 * las lecturas libres dejaba «Seguir leyendo» clavado en la última de ellas: una libre a medias en
 * el trozo 0 seguía siendo «dónde te quedaste» después de que una sesión completa leyera del 0 al 4, y
 * el paso del nivel de cada plan siguiente volvía a leer el 0. Un paso que no empezó —el del nivel de
 * una completa abandonada en el calentamiento— no es una lectura: no dice dónde te quedaste.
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
    /** Entradas de la bibliografía apartada al importar, como [noteCount] (docs/10 §64b). */
    val bibliographyCount: Int = 0,
    /** Se leyó entero antes de los trozos (ver [LibraryEntry.readWholeBeforeChunks]). */
    val readWholeBeforeChunks: Boolean = false,
)

/**
 * La ficha de un texto, al día: sus capítulos con sus trozos (cada trozo, en el capítulo donde
 * empieza), cuántos se leyeron y qué leer ahora.
 *
 * La propuesta es la de [ReadingSuggestion], donde está escrita la regla de seguir o repetir.
 */
class ObserveTextOverview(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
) {
    /**
     * null si el texto no existe. Un texto sin trozos (de la fase 1) sale con [TextOverview.chapters] vacío.
     *
     * Con [countApart] false, [TextOverview.noteCount] y [TextOverview.bibliographyCount] son 0 y no se leen
     * del disco (G644): la lista de la biblioteca pide el lugar de cada libro que se está leyendo y no enseña
     * esas cuentas, que son dos ficheros por texto en cada suscripción.
     */
    operator fun invoke(
        textId: String,
        countApart: Boolean = true,
    ): Flow<TextOverview?> = flow {
        // ni las notas ni la bibliografía cambian después de importar: se leen del fichero una vez, o ninguna
        var apart: ApartCounts? = if (countApart) null else ApartCounts(notes = 0, bibliography = 0)
        emitAll(
            combine(
                texts.observe(textId),
                texts.observeSegments(textId),
                sessions.observeOfText(textId),
                sessions.observeReadingsOf(textId),
                sessions.observeCompletedSegmentIds(textId),
            ) { text, segments, textSessions, readings, completed ->
                text?.let {
                    val counts = apart ?: ApartCounts(
                        notes = texts.notes(textId).size,
                        bibliography = texts.bibliography(textId).size,
                    ).also { c -> apart = c }
                    TextProgress.overview(it, segments, TextHistory(textSessions, readings, completed), counts)
                }
            },
        )
    }
}

/** Lo que se apartó del cuerpo al importar y solo se cuenta: notas y bibliografía. */
internal data class ApartCounts(
    val notes: Int,
    val bibliography: Int,
)

/**
 * Lo que se sabe de las lecturas de un texto: [sessions], sus sesiones (`session.textId`), para la
 * última y para las de la fase 1; [readings], los pasos que empezaron a leerlo, el más reciente primero
 * (`SessionRepository.observeReadingsOf`), para seguir o repetir; y [completedSegmentIds], sus trozos
 * leídos (completados o terminados por una continuación).
 */
internal class TextHistory(
    val sessions: List<SessionRecord>,
    val readings: List<SessionStepRecord>,
    val completedSegmentIds: Set<String>,
)

/** El cálculo de la ficha, sin flujos: lo que [ObserveTextOverview] hace con cada cambio. */
internal object TextProgress {
    fun overview(
        text: TextRecord,
        segments: List<TextSegmentRecord>,
        history: TextHistory,
        apart: ApartCounts,
    ): TextOverview {
        val entries = segments.filter { it.kind == SegmentKind.CHUNK }
            .sortedBy { it.orderIndex }
            .mapIndexed { i, s -> ChunkEntry(s, position = i, read = s.id in history.completedSegmentIds) }
        val chapters = segments.filter { it.kind == SegmentKind.CHAPTER }.sortedBy { it.orderIndex }
        return TextOverview(
            text = text,
            chapters = group(chapters, entries),
            chunkCount = entries.size,
            chunksRead = entries.count { it.read },
            suggestion = suggest(entries, history.readings),
            lastSession = history.sessions.maxByOrNull { it.startedAt },
            noteCount = apart.notes,
            bibliographyCount = apart.bibliography,
            // una sesión completada sin trozo: el texto entero, como en la fase 1
            readWholeBeforeChunks = history.sessions.any { it.completed && it.segmentId == null },
        )
    }

    /**
     * Cada trozo, en el capítulo donde empieza. Sin capítulos, uno solo sin segmento; un trozo que no
     * cayera en ninguno (no debería pasar: los capítulos cubren el cuerpo) va al final, sin capítulo,
     * para que no desaparezca de la ficha.
     */
    private fun group(
        chapters: List<TextSegmentRecord>,
        entries: List<ChunkEntry>,
    ): List<ChapterEntry> = when {
        entries.isEmpty() -> emptyList()
        chapters.isEmpty() -> listOf(ChapterEntry(chapter = null, chunks = entries))
        else -> groupByChapter(chapters, entries)
    }

    private fun groupByChapter(
        chapters: List<TextSegmentRecord>,
        entries: List<ChunkEntry>,
    ): List<ChapterEntry> {
        val byChapter = List(chapters.size) { ArrayList<ChunkEntry>() }
        val orphans = ArrayList<ChunkEntry>()
        var c = 0
        // trozos y capítulos van en orden de texto: se avanza a la vez por los dos
        for (entry in entries) {
            val at = entry.segment.charStart
            while (c < chapters.lastIndex && at >= chapters[c].charEnd) c++
            if (at >= chapters[c].charStart && at < chapters[c].charEnd) byChapter[c] += entry else orphans += entry
        }
        val grouped = chapters.mapIndexed { i, chapter -> ChapterEntry(chapter, byChapter[i]) }
        return if (orphans.isEmpty()) grouped else grouped + ChapterEntry(chapter = null, chunks = orphans)
    }

    /** [readings]: los pasos que empezaron a leer el texto, en cualquier orden (ver [ReadingSuggestion]). */
    private fun suggest(
        entries: List<ChunkEntry>,
        readings: List<SessionStepRecord>,
    ): ReadingSuggestion {
        val latestFirst = readings.sortedWith(LATEST_FIRST)
        val byId = entries.associateBy { it.segment.id }
        val lastCompleted = latestFirst.firstOrNull { it.finishedChunk && it.segmentId != null }
            ?.segmentId
            ?.let { byId[it] }
        val finished = entries.isNotEmpty() && entries.all { it.read }
        val latest = latestFirst.firstOrNull()
        return ReadingSuggestion(
            continueWith = if (finished) null else continueWith(entries, byId, latest, lastCompleted),
            repeat = lastCompleted,
        )
    }

    /**
     * La última lectura, si quedó a medias sobre un trozo que sigue sin leer, dice dónde te quedaste. Si
     * no (lo dejó leído, es la relectura a medias de uno ya leído o no tiene trozo, como las de la fase
     * 1), el siguiente sin leer tras el último leído; sin ninguno, el primero sin leer. La regla entera y
     * por qué, en [ReadingSuggestion].
     */
    private fun continueWith(
        entries: List<ChunkEntry>,
        byId: Map<String, ChunkEntry>,
        latest: SessionStepRecord?,
        lastCompleted: ChunkEntry?,
    ): ChunkEntry? {
        val unfinished = latest
            ?.takeIf { !it.finishedChunk }
            ?.segmentId
            ?.let { byId[it] }
            ?.takeIf { !it.read } // releer a medias uno ya leído no mueve el marcador (fase 9)
        val afterLast = lastCompleted?.let { done ->
            entries.subList(done.position + 1, entries.size).firstOrNull { !it.read }
        }
        return unfinished ?: afterLast ?: entries.firstOrNull { !it.read }
    }

    /** La lectura más reciente primero: por su comienzo y, dentro de una sesión, por su índice, como en Room. */
    private val LATEST_FIRST: Comparator<SessionStepRecord> =
        compareByDescending<SessionStepRecord> { it.startedAt }.thenByDescending { it.stepIndex }
}

/** Los trozos del texto en su orden, de todos los capítulos. */
internal val TextOverview.chunks: List<ChunkEntry>
    get() = chapters.flatMap { it.chunks }.sortedBy { it.position }

/**
 * El trozo **sin leer** que se propone leer ahora ([ReadingSuggestion.continueWith]) sin los de
 * [reserved], que ya leen otros pasos de la misma sesión con plan: si el propuesto está reservado, el
 * siguiente sin leer ni reservar tras él y, si detrás no queda ninguno, el primero desde el principio,
 * como la regla de seguir. Es el orden de [unreadQueue]: el paso del nivel y los demás pasos leen con
 * la misma regla, y ninguno relee. El propuesto ya nunca es un trozo leído —una relectura a medias no
 * mueve el marcador desde la fase 9—, pero se sigue filtrando aquí: la regla que lo garantiza está en
 * [ReadingSuggestion] y esta no depende de ella.
 */
internal fun TextOverview.nextUnread(reserved: Set<String>): ChunkEntry? {
    val start = suggestion.continueWith ?: return null
    val free = chunks.filter { !it.read && it.segment.id !in reserved }
    return start.takeIf { it in free } ?: free.firstOrNull { it.position > start.position } ?: free.firstOrNull()
}

/**
 * El primer trozo **sin leer** detrás de [segmentId], en el orden del texto: el que el lector de corrido
 * abre al terminar uno (fase 9). null si detrás no queda ninguno —el final del libro, aunque haya
 * trozos sin leer **antes**: de corrido no se vuelve al principio— o si [segmentId] no es un trozo de
 * este texto.
 *
 * Pública porque la llama `:feature:reader`. Se pide sobre una ficha leída **después** de cerrar la
 * sesión del trozo: así ese trozo ya cuenta como leído y no hay que saltarlo a mano.
 */
fun TextOverview.nextToReadAfter(segmentId: String): ChunkEntry? {
    val all = chunks
    val current = all.firstOrNull { it.segment.id == segmentId } ?: return null
    return all.firstOrNull { it.position > current.position && !it.read }
}

/**
 * Los trozos sin leer de un texto, sin los de [reserved], en el orden en que una sesión con plan los
 * leería (docs/07 §7.1): desde el propuesto ([ReadingSuggestion.continueWith]) hasta el
 * final y, detrás, los que quedaron sin leer antes de él, como la regla de seguir y [nextUnread]. El
 * propuesto está siempre sin leer desde la fase 9; si estuviera reservado, la cola empieza en el
 * siguiente libre.
 *
 * Un trozo leído en medio —uno que se leyó desde la ficha, fuera de orden— **no corta** la cola: los que
 * siguen tras él también son de este texto, y los pasos los leen antes de pasar a otro, que puede ser del
 * corpus (revisión de la tarea D1a). Si la cola se cortara, un texto propio con trozos de sobra dejaría
 * al paso de grupos un curado, que queda leído sin una pregunta y ya no sirve para el nivel. Que dos
 * trozos de la cola sean seguidos de verdad lo mira quien busca el par ([PlanChunks]).
 */
internal fun TextOverview.unreadQueue(reserved: Set<String>): List<ChunkEntry> {
    val start = suggestion.continueWith ?: return emptyList()
    val (before, from) = chunks.filter { !it.read && it.segment.id !in reserved }
        .partition { it.position < start.position }
    return from + before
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

/**
 * Quitar un texto de la biblioteca (docs/03 §2.1). Uno del corpus curado no se quita. Uno con
 * sesiones sale de la biblioteca y conserva la fila, porque las sesiones tienen que poder decir qué
 * se leyó; uno sin sesiones se borra entero.
 *
 * Si el repositorio no lo borra porque entre la consulta y el borrado apareció una sesión, se quita
 * en su lugar. Un texto que ya no existe cuenta como borrado: pulsar dos veces no es un error.
 */
class RemoveText(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(textId: String): Removal {
        val text = texts.get(textId) ?: return Removal.DELETED
        return when {
            text.isCurated -> Removal.NOT_ALLOWED
            !sessions.hasSessions(textId) && texts.delete(textId) -> Removal.DELETED
            else -> {
                // ya quitado: se conserva la fecha en que salió
                if (text.removedAt == null) texts.markRemoved(textId, clock.instant())
                Removal.REMOVED
            }
        }
    }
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
 *
 * Los trozos que devuelve son los que quedaron guardados, por `orderIndex`: si el repositorio se
 * niega a cambiarlos (una sesión ya leyó alguno) o otra llamada los guardó antes, son esos. Un texto
 * sin palabras no tiene trozos: devuelve vacío y no guarda nada.
 */
class EnsureSegments(
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    private val profile: LanguageProfile,
    private val ids: IdSource,
) {
    suspend operator fun invoke(textId: String): List<TextSegmentRecord> {
        val existing = texts.segments(textId, SegmentKind.CHUNK)
        if (existing.isNotEmpty()) return existing
        val content = texts.content(textId)
        val tokens = Tokenizer(profile).tokenize(content)
        val chunkConfig = TextImports.chunkConfig(settings.preferences.first())
        val records = SegmentPlanner.plan(ComposedText(content), tokens, profile.lexicon, chunkConfig)
            .toRecords(textId, ids)
        if (records.isNotEmpty()) texts.replaceSegments(textId, records)
        return texts.segments(textId, SegmentKind.CHUNK)
    }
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
