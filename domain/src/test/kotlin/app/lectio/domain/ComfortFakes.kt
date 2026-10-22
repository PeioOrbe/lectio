package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/*
 * Los dobles del lector cómodo (fase 11, capa D) para los tests de `:domain`. Los de `Fakes.kt` se usan tal cual;
 * aquí solo lo que el lector cómodo necesita y no existía: la cola del PC, las marcas, un repositorio de textos que
 * apunta lo que se lee y uno de sesiones que falla cuando se le dice, y un libro a mano con sus trozos medidos por el
 * tokenizador de verdad.
 */

/**
 * La cola del modelo del PC tal como la ve el lector cómodo (G606): apunta cada `enqueueRead` y, con [failing],
 * lanza después de apuntarlo, como una base que no deja escribir la fila. Las otras dos entradas no son del lector
 * cómodo: si alguien las llama, el test falla.
 */
class RecordingEnqueuer : BookSummaryEnqueuer {
    val read = mutableListOf<String>()
    var failing = false

    override suspend fun enqueueRead(textId: String): Int {
        read += textId
        if (failing) throw IOException("la cola no deja escribir")
        return 1
    }

    override suspend fun enqueueAllInPipeline(): Int = error("el lector cómodo no rellena la cola entera")

    override suspend fun enqueueTouchedSince(since: Instant): Int = error("el lector cómodo encola solo lo que lee")
}

/** `bookmark` en memoria, con la semántica del puerto: en el orden del libro y un id repetido falla. */
class FakeBookmarks : BookmarkRepository {
    private val rows = MutableStateFlow<List<BookmarkRecord>>(emptyList())

    /** Todos los marcadores guardados, de cualquier libro. */
    val all: List<BookmarkRecord> get() = rows.value

    override fun observeOf(textId: String): Flow<List<BookmarkRecord>> = rows.map { all ->
        all.filter { it.textId == textId }.sortedWith(compareBy({ it.bodyOffset }, { it.createdAt }))
    }.distinctUntilChanged()

    override suspend fun add(bookmark: BookmarkRecord) {
        check(rows.value.none { it.id == bookmark.id }) { "id repetido: ${bookmark.id}" }
        rows.value += bookmark
    }

    override suspend fun remove(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
}

/** `highlight` en memoria, con la semántica del puerto: en el orden del libro; solo cambian el color y la nota. */
class FakeHighlights : HighlightRepository {
    private val rows = MutableStateFlow<List<HighlightRecord>>(emptyList())

    /** Todos los subrayados guardados, de cualquier libro. */
    val all: List<HighlightRecord> get() = rows.value

    override fun observeOf(textId: String): Flow<List<HighlightRecord>> = rows.map { all ->
        all.filter { it.textId == textId }.sortedWith(compareBy({ it.startOffset }, { it.endOffset }))
    }.distinctUntilChanged()

    override suspend fun add(highlight: HighlightRecord) {
        check(rows.value.none { it.id == highlight.id }) { "id repetido: ${highlight.id}" }
        rows.value += highlight
    }

    override suspend fun update(
        id: String,
        color: HighlightColor,
        note: String?,
        at: Instant,
    ) {
        rows.value = rows.value.map { if (it.id == id) it.copy(color = color, note = note, updatedAt = at) else it }
    }

    override suspend fun remove(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
}

/**
 * Un repositorio de textos que apunta lo que se lee de él ([reads]: `content`, `segments:KIND`, `segment`) y, con
 * [bodyMissing], se queda sin cuerpo como tras restaurar desde la nube; con [failure], `content` lanza esa otra cosa.
 */
class WatchedTexts(
    private val delegate: TextRepository,
) : TextRepository by delegate {
    val reads = mutableListOf<String>()
    var bodyMissing = false
    var failure: Exception? = null

    override suspend fun content(id: String): String {
        reads += "content"
        failure?.let { throw it }
        if (bodyMissing) throw TextBodyMissingException(id)
        return delegate.content(id)
    }

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> {
        reads += "segments:$kind"
        return delegate.segments(textId, kind)
    }

    override suspend fun segment(id: String): TextSegmentRecord? {
        reads += "segment"
        return delegate.segment(id)
    }
}

/**
 * Las sesiones de [delegate] con fallos a demanda, como una base que no deja escribir: con [failCreate] no se crea
 * ninguna sesión y con [failSaveBlock] no se guarda ningún fragmento. Lo demás pasa tal cual.
 */
class FlakySessions(
    private val delegate: FakeSessionRepository,
) : SessionRepository by delegate {
    var failCreate = false
    var failSaveBlock = false

    override suspend fun create(session: SessionRecord) {
        if (failCreate) throw IOException("no se pudo crear la sesión")
        delegate.create(session)
    }

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) {
        if (failSaveBlock) throw IOException("no se pudo guardar el fragmento")
        delegate.saveBlock(session, block, segments, samples, events)
    }
}

/**
 * Un libro a mano: cuatro párrafos con tildes, `¿`, `«` y raya, un trozo por párrafo y, si se piden, dos capítulos
 * —los dos primeros párrafos y los dos últimos—. Las palabras de cada trozo las cuenta el tokenizador de verdad sobre
 * su texto recortado, como `SegmentPlanner` y `PrepareReading`, para que las dos numeraciones casen.
 */
object ComfortBooks {
    const val TEXT = "libro"

    const val BODY: String = "Era una noche fría de invierno en la sierra.\n" +
        "La ciudad dormía bajo la nieve, y nadie salía.\n" +
        "¿Quién llamaba a la puerta a esas horas?\n" +
        "—Nadie —dijo el viejo, «nadie llama ya».\n"

    /** Dónde empieza cada párrafo de [BODY]. */
    val PARAGRAPHS: List<Int> =
        listOf(0) + BODY.indices.filter { BODY[it] == '\n' && it < BODY.lastIndex }.map { it + 1 }

    private val tokenizer = Tokenizer(SpanishProfile())

    /** Los trozos de [body] que empiezan en [starts], con sus palabras contadas como las cuenta el lector. */
    fun chunks(
        body: String = BODY,
        starts: List<Int> = PARAGRAPHS,
        textId: String = TEXT,
    ): List<TextSegmentRecord> = starts.mapIndexed { i, start ->
        val end = starts.getOrNull(i + 1) ?: body.length
        val words = tokenizer.tokenize(body.substring(start, end).trim()).count { it.isWord }
        TestRecords.segment("$textId-k$i", textId, SegmentKind.CHUNK, i, start, end).copy(wordCount = words)
    }

    /** Los capítulos de [body] que empiezan en [starts], con su etiqueta. */
    fun chapters(
        body: String = BODY,
        starts: List<Int> = listOf(0, PARAGRAPHS[2]),
        textId: String = TEXT,
    ): List<TextSegmentRecord> = starts.mapIndexed { i, start ->
        val end = starts.getOrNull(i + 1) ?: body.length
        TestRecords.segment("$textId-c$i", textId, SegmentKind.CHAPTER, i, start, end, label = "Capítulo ${i + 1}")
    }
}

/**
 * El lector cómodo sobre los dobles: un libro de [ComfortBooks] guardado, las sesiones con su reloj de pared que
 * avanza cuando el test lo dice, la cola del PC y [comfort], con las piezas de verdad. [repo] es [sessions] con los
 * fallos de [FlakySessions]: lo usan todas las piezas, y el test mira [sessions].
 */
class ComfortWorld(
    prefs: UserPreferences = UserPreferences(),
) {
    val clock = SteppingClock(Instant.parse("2026-10-17T09:00:00Z"))
    val seeds = CountingSeeds()
    val sessions = FakeSessionRepository()
    val repo = FlakySessions(sessions)
    val texts = FakeTextRepository(sessions)
    val settings = FakeSettingsRepository(prefs)
    val enqueuer = RecordingEnqueuer()
    val profile = SpanishProfile()
    val lifecycle = SessionLifecycle(repo, clock, CountingIds("s"), installedVersionCode = 1)
    val prepare = PrepareReading(texts, settings, profile, seeds)
    val comfort = ComfortSessions(
        prepare = prepare,
        lifecycle = lifecycle,
        record = RecordComfortFragment(repo, CountingIds("b"), clock),
        sessions = repo,
        enqueuer = enqueuer,
        settings = settings,
        profile = profile,
    )
    val chunks: List<TextSegmentRecord> = ComfortBooks.chunks()
    val words = BodyWordMap(ComfortBooks.BODY, chunks, profile)

    init {
        texts.put(TestRecords.text(ComfortBooks.TEXT), ComfortBooks.BODY, chunks + ComfortBooks.chapters())
    }

    /** Una tanda nueva, o la que continúa [sittingId]. */
    fun sitting(sittingId: String? = null): ComfortSitting = comfort.sittingFor(ComfortBooks.TEXT, words, sittingId)
}
