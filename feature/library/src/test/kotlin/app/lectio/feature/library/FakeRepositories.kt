package app.lectio.feature.library

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.finishedChunk
import app.lectio.domain.BookmarkRepository
import app.lectio.domain.HighlightRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ScoringAnswer
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import java.lang.reflect.Proxy
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * Los puertos del dominio, de mentira, para probar el ViewModel de la ficha.
 *
 * Solo llevan cuerpo los métodos que la ficha usa de verdad —las notas al pie, la bibliografía y el
 * género—; el resto falla al llamarlo, que es lo que debe pasar si alguien los usa sin pensarlo. El fallo es
 * una excepción y no un `TODO`, para que la prueba de «esto falla y la pantalla lo dice» siga
 * probando lo mismo cuando los casos de uso de la oleada 2 estén escritos.
 */
// el puerto tiene muchas funciones, y cada comportamiento que una prueba cambia es un parámetro con su nombre
@Suppress("TooManyFunctions", "LongParameterList")
internal class FakeTextRepository(
    private val notes: List<String> = emptyList(),
    private val notesFail: Boolean = false,
    private val genreFail: Boolean = false,
    // al final de la lista, para no mover los parámetros posicionales que ya usaban las pruebas
    private val bibliography: List<String> = emptyList(),
    private val bibliographyFail: Boolean = false,
    /** El texto que se observa, con sus [segments]; sin él, observarlo falla y la ficha dice que no se pudo leer. */
    private val record: TextRecord? = null,
    private val segments: List<TextSegmentRecord> = emptyList(),
) : TextRepository {
    /** Lo último que se guardó con [setGenre]; null si no se llamó. */
    var savedGenre: TextGenre? = null
        private set

    override suspend fun notes(id: String): List<String> {
        if (notesFail) error("no se pudieron leer las notas de $id")
        return notes
    }

    /** Como las notas: la bibliografía apartada al importar se guarda en su fichero (docs/10 §64b). */
    override suspend fun bibliography(id: String): List<String> {
        if (bibliographyFail) error("no se pudo leer la bibliografía de $id")
        return bibliography
    }

    override suspend fun setGenre(
        id: String,
        genre: TextGenre,
    ) {
        if (genreFail) error("no se pudo guardar el género de $id")
        savedGenre = genre
    }

    override suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord>,
        notes: List<String>,
        bibliography: List<String>,
    ) = unused()

    override suspend fun findByHash(hash: String): TextRecord? = unused()

    override suspend fun get(id: String): TextRecord? = unused()

    override suspend fun content(id: String): String = unused()

    override suspend fun restoreContent(
        id: String,
        content: String,
        notes: List<String>,
        bibliography: List<String>,
    ): Boolean = unused()

    override suspend fun markOpened(
        id: String,
        at: Instant,
    ) = unused()

    override fun observeAll(): Flow<List<TextRecord>> = unused()

    override fun observe(id: String): Flow<TextRecord?> =
        if (record == null) unused() else flowOf(record.takeIf { it.id == id })

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> = unused()

    override suspend fun segment(id: String): TextSegmentRecord? = unused()

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        if (record == null) unused() else flowOf(segments.filter { it.textId == textId })

    override fun observeChunkCounts(): Flow<Map<String, Int>> = unused()

    override suspend fun replaceSegments(
        textId: String,
        segments: List<TextSegmentRecord>,
    ): Boolean = unused()

    override suspend fun markRemoved(
        id: String,
        at: Instant,
    ) = unused()

    override suspend fun restore(id: String) = unused()

    override suspend fun delete(id: String): Boolean = unused()
}

/**
 * Las sesiones de la ficha. Sin [readings], todo falla, como antes. Con ellas, el texto no tiene sesiones en
 * su fila, sus lecturas son [readings] y sus sesiones, [sessions]; sus trozos leídos son los de las lecturas
 * que los dejaron leídos —completadas o continuaciones terminadas (`finishedChunk`, v11)—, como los cuenta
 * Room; y la última palabra leída de cada trozo (`lastWordReadIn`, el marcador de «Seguir leyendo» y lo que
 * mira «Medir» para saber si un trozo está empezado), la de [lastWords], por el id del trozo, en lugar de
 * sacarla de unos fragmentos que la ficha no lee. [comfortMillis] es el tiempo leído en páginas del texto.
 */
@Suppress("TooManyFunctions") // el puerto los tiene; una implementación de mentira los tiene todos
internal class FakeSessionRepository(
    private val readings: List<SessionStepRecord>? = null,
    private val sessions: List<SessionRecord> = emptyList(),
    private val lastWords: Map<String, Int> = emptyMap(),
    private val comfortMillis: Long = 0,
) : SessionRepository {
    override suspend fun create(session: SessionRecord) = unused()

    override suspend fun update(session: SessionRecord) = unused()

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean = unused()

    override fun observeComfortActiveMillis(textId: String): Flow<Long> =
        if (readings == null) unused() else flowOf(comfortMillis)

    override suspend fun get(id: String): SessionRecord? =
        if (readings == null) unused() else sessions.firstOrNull { it.id == id }

    override suspend fun saveBlock(
        session: SessionRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
    ) = unused()

    override suspend fun segmentsOf(blockId: String): List<BlockSegmentRecord> = unused()

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = unused()

    override suspend fun latestOpenSince(since: Instant): SessionRecord? = unused()

    override suspend fun openBefore(before: Instant): List<SessionRecord> = unused()

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> = unused()

    override fun observeAll(): Flow<List<SessionRecord>> = unused()

    override suspend fun ofLevel(levelId: Int): List<SessionRecord> = unused()

    override suspend fun closedWithoutOutcome(): List<SessionRecord> = unused()

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> =
        if (readings == null) unused() else flowOf(emptyList())

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = if (readings == null) {
        unused()
    } else {
        flowOf(readings.filter { it.textId == textId && it.finishedChunk }.mapNotNull { it.segmentId }.toSet())
    }

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> =
        if (readings == null) unused() else flowOf(readings.filter { it.textId == textId })

    override suspend fun lastWordReadIn(segmentId: String): Int? =
        if (readings == null) unused() else lastWords[segmentId]

    override suspend fun hasSessions(textId: String): Boolean = unused()

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = unused()

    override suspend fun pruneSamplesRecordedBefore(before: Instant): Int = unused()

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) = unused()

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        if (readings == null) unused() else readings.filter { it.sessionId == sessionId }

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = unused()

    override fun observeSteps(sessionId: String): Flow<List<SessionStepRecord>> = unused()

    override suspend fun updateStep(step: SessionStepRecord) = unused()

    override suspend fun updateSteps(steps: List<SessionStepRecord>) = unused()

    override suspend fun saveStepBlock(
        step: SessionStepRecord,
        block: BlockRecord,
        segments: List<BlockSegmentRecord>,
        samples: List<PresentationSampleRecord>,
        events: List<InteractionRecord>,
        session: SessionRecord?,
    ) = unused()

    override suspend fun completeQuestionStep(
        step: SessionStepRecord,
        answers: List<AnswerRecord>,
        readingStep: SessionStepRecord?,
        retentionStep: SessionStepRecord?,
    ): Boolean = unused()

    override fun observeForLevelSteps(): Flow<List<SessionStepRecord>> = unused()
}

/**
 * Las respuestas que puntúan de cada lectura, por sesión y paso: lo único que la ficha lee de las
 * preguntas (`ObserveTextReadings`). Lo demás falla al llamarlo, como en los otros puertos.
 */
internal class FakeQuestionRepository(
    private val scoring: Map<Pair<String, Int>, List<ScoringAnswer>> = emptyMap(),
    /** Las respuestas no se pueden leer: las lecturas del texto fallan, y la ficha no debe caer con ellas. */
    private val fail: Boolean = false,
) : QuestionRepository by unusedPort() {
    override suspend fun scoringAnswersOf(
        sessionId: String,
        stepIndex: Int,
    ): List<ScoringAnswer> {
        if (fail) error("no se pudieron leer las respuestas de $sessionId")
        return scoring[sessionId to stepIndex].orEmpty()
    }
}

/**
 * Los marcadores de la ficha: los de [bookmarks], al día, y los que se quitan quedan en [removed]. Poner uno no es
 * de la ficha y falla si alguien lo llama.
 */
internal class FakeBookmarkRepository(
    bookmarks: List<BookmarkRecord> = emptyList(),
) : BookmarkRepository {
    private val state = MutableStateFlow(bookmarks)
    val removed = mutableListOf<String>()

    override fun observeOf(textId: String): Flow<List<BookmarkRecord>> =
        state.map { all -> all.filter { it.textId == textId } }

    override suspend fun add(bookmark: BookmarkRecord) = unused()

    override suspend fun remove(id: String) {
        removed += id
        state.value = state.value.filterNot { it.id == id }
    }
}

/** Los subrayados de la ficha, como [FakeBookmarkRepository]: subrayar o cambiar la nota no es de la ficha. */
internal class FakeHighlightRepository(
    highlights: List<HighlightRecord> = emptyList(),
) : HighlightRepository {
    private val state = MutableStateFlow(highlights)
    val removed = mutableListOf<String>()

    override fun observeOf(textId: String): Flow<List<HighlightRecord>> =
        state.map { all -> all.filter { it.textId == textId } }

    override suspend fun add(highlight: HighlightRecord) = unused()

    override suspend fun update(
        id: String,
        color: HighlightColor,
        note: String?,
        at: Instant,
    ) = unused()

    override suspend fun remove(id: String) {
        removed += id
        state.value = state.value.filterNot { it.id == id }
    }
}

/** Los estilos y las portadas: la ficha solo abre el libro para situar las marcas, y estas pruebas no lo piden. */
internal fun unusedAssets(): TextAssetRepository = unusedPort()

internal class FakeSettingsRepository : SettingsRepository {
    override val preferences: Flow<UserPreferences> get() = unused()

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) = unused()
}

/** Lo que no debería llamarse en estas pruebas. Si se llama, la prueba lo dice en su mensaje. */
private fun unused(): Nothing = error("este puerto no se usa en las pruebas de la biblioteca")

/** Un puerto entero que no debería llamarse: cualquier método falla y dice cuál fue. */
private inline fun <reified T : Any> unusedPort(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name} no se usa en las pruebas de la biblioteca") } as T
