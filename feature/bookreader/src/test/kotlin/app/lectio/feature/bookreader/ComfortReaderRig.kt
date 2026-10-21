package app.lectio.feature.bookreader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.ComfortPreferences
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
import app.lectio.core.model.TextStyles
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.finishedChunk
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.BookQuizSummary
import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.BookmarkRepository
import app.lectio.domain.ComfortBook
import app.lectio.domain.ComfortEffect
import app.lectio.domain.ComfortHistory
import app.lectio.domain.ComfortOpening
import app.lectio.domain.ComfortPaceSample
import app.lectio.domain.ComfortPresentation
import app.lectio.domain.ComfortSessions
import app.lectio.domain.CoverLookup
import app.lectio.domain.DeviceContext
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FindFirstUnread
import app.lectio.domain.HighlightRepository
import app.lectio.domain.IdSource
import app.lectio.domain.ImportPastedText
import app.lectio.domain.MarkActions
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextMarks
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.PrepareReading
import app.lectio.domain.RecordComfortFragment
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SeedSource
import app.lectio.domain.SegmentPlanner
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StoredBookQuestion
import app.lectio.domain.TextAssetRepository
import app.lectio.domain.TextRepository
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.Heading
import app.lectio.engine.tokenizer.LanguageProfile
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.ComfortGeometry
import app.lectio.feature.bookreader.page.LayoutSpec
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/*
 * El arnés del lector cómodo (`BookReaderViewModel`) en la JVM: los casos de uso de verdad del dominio sobre
 * puertos en memoria, y las páginas de [FakePageSource] en lugar del paginador, que mide con Compose.
 *
 * No son los dobles de `domain/src/test`, que `:feature:*` no ve: son copias pequeñas con la semántica que el KDoc
 * de cada puerto pide —la de `ReaderPorts.kt` de `:feature:reader`— y nada más. Lo que el lector no debería tocar
 * falla si se le llama ([rigUnused]).
 */

/** Un puerto, o la parte de uno, que el lector cómodo no usa: cualquier llamada falla y dice cuál fue. */
internal inline fun <reified T : Any> rigUnused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el lector cómodo no lo usa") } as T

/** Ids `s1`, `s2`…: deterministas. */
internal class RigIds(private val prefix: String) : IdSource {
    private var n = 0

    override fun newId(): String = "$prefix${++n}"
}

/** Un reloj de pared que avanza un segundo cada vez que se le pregunta, y salta cuando el test lo dice. */
internal class RigClock(private var now: Instant = Instant.parse("2026-10-17T09:00:00Z")) : Clock() {
    override fun instant(): Instant = now.also { now = now.plusSeconds(1) }

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId?): Clock = this

    fun advance(by: Duration) {
        now = now.plus(by)
    }
}

/** Los textos, con sus trozos y su cuerpo en memoria. */
internal class RigTexts : TextRepository by rigUnused<TextRepository>() {
    private val records = MutableStateFlow<Map<String, TextRecord>>(emptyMap())
    private val segmentsByText = MutableStateFlow<Map<String, List<TextSegmentRecord>>>(emptyMap())
    private val contents = mutableMapOf<String, String>()

    override suspend fun save(
        record: TextRecord,
        content: String,
        segments: List<TextSegmentRecord>,
        notes: List<String>,
        bibliography: List<String>,
    ) {
        contents[record.id] = content
        segmentsByText.value += record.id to segments
        records.value += record.id to record
    }

    override suspend fun findByHash(hash: String): TextRecord? =
        records.value.values.firstOrNull { it.contentHash == hash }

    override suspend fun get(id: String): TextRecord? = records.value[id]

    override suspend fun content(id: String): String = contents.getValue(id)

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()

    override fun observe(id: String): Flow<TextRecord?> = records.map { it[id] }.distinctUntilChanged()

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> = segmentsByText.value[textId].orEmpty()
        .filter { it.kind == kind }
        .sortedBy { it.orderIndex }

    override suspend fun segment(id: String): TextSegmentRecord? =
        segmentsByText.value.values.flatten().firstOrNull { it.id == id }

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        segmentsByText.map { it[textId].orEmpty() }.distinctUntilChanged()

    /** Cambia la fila de un texto ya guardado —curado, quitado—, con su cuerpo y sus trozos intactos. */
    fun replace(record: TextRecord) {
        records.value += record.id to record
    }
}

/**
 * Las sesiones con sus fragmentos, como Room: el paso 0 de una sesión de un texto es su espejo; cerrar una sesión
 * no suma nada a ningún perfil (el lector cómodo no suma, G578, y el RSVP de los tests no se cierra).
 *
 * Con una [gate] puesta, guardar un fragmento y cerrar una sesión **esperan** a que el test la abra, como una base
 * de verdad que tarda: sin ella, los dobles en memoria no suspenden nunca, y lo pedido queda escrito antes de que
 * nadie mire si se esperó a que lo estuviera.
 */
internal class RigSessions : SessionRepository by rigUnused<SessionRepository>() {
    private val sessions = MutableStateFlow<Map<String, SessionRecord>>(emptyMap())
    private val blockRows = MutableStateFlow<List<BlockRecord>>(emptyList())

    /** Lo que esperan las escrituras de fragmentos y los cierres; null, nada. */
    var gate: CompletableDeferred<Unit>? = null

    /** Todas, en el orden en que se abrieron. */
    val all: List<SessionRecord> get() = sessions.value.values.toList()

    /** Todos los fragmentos, en el orden en que se guardaron. */
    val blocks: List<BlockRecord> get() = blockRows.value

    override suspend fun create(session: SessionRecord) {
        sessions.value += session.id to session
    }

    override suspend fun update(session: SessionRecord) {
        sessions.value += session.id to session
    }

    override suspend fun updateStep(step: SessionStepRecord) = Unit

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        gate?.await()
        val wasOpen = sessions.value[closed.id]?.isOpen == true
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
        gate?.await()
        update(session)
        blockRows.value += block
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> =
        blocks.filter { it.sessionId == sessionId }.sortedBy { it.orderIndex }

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }.sortedByDescending { it.startedAt }
    }.distinctUntilChanged()

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = sessions.map { all ->
        all.values.filter { it.textId == textId && it.finishedChunk }.mapNotNull { it.segmentId }.toSet()
    }.distinctUntilChanged()

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = sessions.map { all ->
        all.values.filter { it.textId == textId }
            .sortedByDescending { it.startedAt }
            .map { SessionStepRecord.mirrorOf(it) }
    }.distinctUntilChanged()

    /** Como `BlockDao.lastEndWordOfSegment`: el `endWordIndex` del fragmento más reciente del trozo. */
    override suspend fun lastWordReadIn(segmentId: String): Int? = blocks
        .filter { it.endWordIndex >= 0 && sessions.value[it.sessionId]?.segmentId == segmentId }
        .maxWithOrNull(compareBy<BlockRecord>({ it.endedAt }, { it.orderIndex }))
        ?.endWordIndex

    override suspend fun openBefore(before: Instant): List<SessionRecord> =
        sessions.value.values.filter { it.isOpen && activityOf(it).isBefore(before) }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> =
        sessions.value.values.filter { it.isOpen && it.appVersionCode != appVersionCode }

    private fun activityOf(session: SessionRecord): Instant =
        (blocks.filter { it.sessionId == session.id }.map { it.endedAt } + session.startedAt).max()
}

internal class RigSettings(initial: UserPreferences) : SettingsRepository {
    private val state = MutableStateFlow(initial)
    override val preferences: Flow<UserPreferences> = state

    val current: UserPreferences get() = state.value

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/** Los marcadores en memoria, en el orden del libro. */
internal class RigBookmarks : BookmarkRepository {
    private val rows = MutableStateFlow<List<BookmarkRecord>>(emptyList())

    val all: List<BookmarkRecord> get() = rows.value

    override fun observeOf(textId: String): Flow<List<BookmarkRecord>> =
        rows.map { all -> all.filter { it.textId == textId }.sortedBy { it.bodyOffset } }

    override suspend fun add(bookmark: BookmarkRecord) {
        rows.value += bookmark
    }

    override suspend fun remove(id: String) {
        rows.value = rows.value.filterNot { it.id == id }
    }
}

/** Los subrayados en memoria, en el orden del libro; después de subrayar solo cambian el color y la nota. */
internal class RigHighlights : HighlightRepository {
    private val rows = MutableStateFlow<List<HighlightRecord>>(emptyList())

    val all: List<HighlightRecord> get() = rows.value

    override fun observeOf(textId: String): Flow<List<HighlightRecord>> = rows.map { all ->
        all.filter { it.textId == textId }.sortedWith(compareBy({ it.startOffset }, { it.endOffset }))
    }

    override suspend fun add(highlight: HighlightRecord) {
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

/** La cola del PC: apunta cada `enqueueRead`. */
internal class RigEnqueuer : BookSummaryEnqueuer by rigUnused<BookSummaryEnqueuer>() {
    val read = mutableListOf<String>()

    override suspend fun enqueueRead(textId: String): Int {
        read += textId
        return 1
    }
}

/** Ningún cuestionario ni pregunta del libro: lo que la oferta lee de este puerto. */
internal class RigNoQuizzes : BookQuizRepository by rigUnused<BookQuizRepository>() {
    override fun observeRemoteQuestionsOf(
        textId: String,
        textHash: String,
    ): Flow<List<StoredBookQuestion>> = flowOf(emptyList())

    override fun observeSummariesOf(textId: String): Flow<List<BookQuizSummary>> = flowOf(emptyList())
}

/**
 * El español de verdad, contando cuántas palabras ha tokenizado quien lo use ([words]): el tokenizador pide las
 * sílabas de cada palabra una vez, así que lo que suba [words] mientras el test mira es lo que se tokenizó entonces.
 */
internal class CountingProfile(private val base: LanguageProfile = SpanishProfile()) : LanguageProfile by base {
    var words = 0
        private set

    override fun syllables(word: String): Int {
        words++
        return base.syllables(word)
    }
}

/** Sin estilos guardados: la página se pinta en redonda (`TextStyles.EMPTY`). */
internal class RigAssets : TextAssetRepository by rigUnused<TextAssetRepository>() {
    override suspend fun stylesOf(textId: String): TextStyles? = null
}

/**
 * El lector cómodo sobre los dobles. Las páginas son de [FakePageSource], de [charsPerPage] caracteres —con la letra
 * de fábrica, 19 sp; con otra, en proporción—, y su margen resuelto sale del ancho de la pantalla: así un cambio de
 * «Aa» o de pantalla da otra fuente y otra presentación, como en la app. [now] es el `nanoTime` del cronómetro: el
 * test lo adelanta para pasar una página con tiempo ([readPage]) o sin él ([skipPage]).
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ComfortReaderRig(
    private val test: TestScope,
    prefs: UserPreferences = UserPreferences(chunkMinWords = 100, chunkMaxWords = 200),
) {
    val clock = RigClock()
    val texts = RigTexts()
    val sessions = RigSessions()
    val settings = RigSettings(prefs)
    val bookmarks = RigBookmarks()
    val highlights = RigHighlights()
    val enqueuer = RigEnqueuer()
    val profile = CountingProfile()
    private val textIds = RigIds("t")
    private val segmentIds = RigIds("k")
    val lifecycle = SessionLifecycle(sessions, clock, RigIds("s"), installedVersionCode = 1)
    val prepare = PrepareReading(texts, settings, profile, SeedSource { SEED })
    private val overview = ObserveTextOverview(texts, sessions)
    val comfort = ComfortSessions(
        prepare = prepare,
        lifecycle = lifecycle,
        record = RecordComfortFragment(sessions, RigIds("b"), clock),
        sessions = sessions,
        enqueuer = enqueuer,
        settings = settings,
        profile = profile,
    )
    val useCases = BookReaderUseCases(
        openBook = OpenComfortBook(texts, RigAssets(), EnsureSegments(texts, settings, profile, textIds), profile),
        comfort = comfort,
        progress = ObserveBookProgress(overview, sessions),
        overview = overview,
        offers = ObserveBookQuizOffer(
            overview,
            RigNoQuizzes(),
            BookGenerationStatus { flowOf(BookGeneration.idle(RemoteModelAccess.OFF)) },
        ),
        marks = ObserveTextMarks(bookmarks, highlights),
        markActions = MarkActions(bookmarks, highlights, RigIds("m"), clock),
        firstUnread = FindFirstUnread(overview, sessions),
        history = object : ComfortHistory {
            override suspend fun recent(
                textId: String,
                limit: Int,
            ): List<ComfortPaceSample> = paceOf(textId, limit)
        },
        profile = profile,
        // sin portadas reales: el índice pinta la generada (G671), y nada de lo que prueba el lector mira la ruta
        covers = CoverLookup { null },
    )

    /** El `nanoTime` del cronómetro del lector, lejos de cero como en un móvil. */
    var now = START_NANOS

    var charsPerPage = CHARS_PER_PAGE

    /** Cuántas páginas de cada capítulo da cortadas cada fuente nueva; null, todas. */
    var cutPages: Map<Int, Int>? = null

    /** Si cada fuente nueva corta las páginas también a mitad de una palabra ([FakePageSource]). */
    var splitWords = false

    /** Lo que lanza cortar las páginas, como un paginador que falla; null, no falla. */
    var pagingFails: Exception? = null

    var device = DeviceContext("rig", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)

    /** Las fuentes de páginas que ha pedido el lector, la última la vigente. */
    val sources = mutableListOf<FakePageSource>()

    /** Lo que el lector pidió a la navegación, en orden. */
    val events = mutableListOf<BookReaderEvent>()

    /** Las sesiones abiertas cuando llegó cada evento: «Entrenar» y «Atrás» esperan a que todo esté escrito. */
    val openAtEvent = mutableListOf<Int>()

    /** Lo que el lector registró al fallar algo. */
    val warnings = mutableListOf<Throwable>()

    fun viewModel(savedState: SavedStateHandle = SavedStateHandle()): BookReaderViewModel {
        val vm = BookReaderViewModel(
            use = useCases,
            settings = settings,
            paginate = ::pages,
            savedState = savedState,
            work = testDispatcher(),
            nanoTime = { now },
            warn = { _, error -> warnings += error },
        )
        test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) {
            vm.events.collect {
                openAtEvent += sessions.all.count { s -> s.isOpen }
                events += it
            }
        }
        return vm
    }

    /** Un despachador del planificador del test: lo que corre en él, corre al asentar ([settle]). */
    fun testDispatcher(): TestDispatcher = StandardTestDispatcher(test.testScheduler)

    /** Lo que hace la ruta al abrir: arrancar, medir la pantalla y decir el dispositivo. */
    fun open(
        vm: BookReaderViewModel,
        textId: String,
        bodyOffset: Int? = null,
        width: Int = PHONE_WIDTH_PX,
    ) {
        vm.start(textId, bodyOffset)
        vm.onIntent(BookReaderIntent.Layout(screen(width)))
        vm.onIntent(BookReaderIntent.Device(device))
        settle()
    }

    fun screen(width: Int = PHONE_WIDTH_PX): LayoutSpec = LayoutSpec(
        widthPx = width,
        heightPx = PHONE_HEIGHT_PX,
        density = DENSITY,
        cutoutTopPx = 0,
        cutoutBottomPx = 0,
        comfort = ComfortPreferences(),
        tablet = false,
    )

    fun settle() = test.runCurrent()

    fun send(
        vm: BookReaderViewModel,
        vararg intents: BookReaderIntent,
    ) {
        intents.forEach(vm::onIntent)
        settle()
    }

    /** Lee la página a la vista con tiempo de sobra y pasa a la siguiente. */
    fun readPage(vm: BookReaderViewModel) {
        now += READ_NANOS
        send(vm, BookReaderIntent.Next)
    }

    /** Pasa la página a la vista sin tiempo para leerla: un salto (G581). */
    fun skipPage(vm: BookReaderViewModel) {
        now += SKIP_NANOS
        send(vm, BookReaderIntent.Next)
    }

    /**
     * Un libro propio con capítulos titulados, como lo deja la importación de un documento: el cuerpo sin los
     * títulos, y los trozos cortados dentro de cada capítulo con el tamaño de los ajustes. Cada capítulo de
     * [chapters] es su título y cuántos párrafos de [PARAGRAPH_WORDS] palabras lleva.
     */
    suspend fun importBook(chapters: List<Pair<String, Int>> = BOOK): TextRecord {
        var n = 0
        val paragraphs = chapters.map { (_, count) -> List(count) { paragraph(n++) } }
        val importer = ImportPastedText(texts, settings, profile, clock, textIds)
        val text = importer("Libro", paragraphs.flatten().joinToString("\n"), TextGenre.DIVULGACION).text
        val body = texts.content(text.id)
        val starts = paragraphs.runningFold(0) { at, chapter -> at + chapter.sumOf { it.length + 1 } }
        val headings = chapters.mapIndexed { i, (title, _) -> Heading(title, level = 1, bodyOffset = starts[i]) }
        val config = settings.current.coherent().let { ChunkConfig(it.chunkMinWords, it.chunkMaxWords) }
        val tokens = Tokenizer(profile).tokenize(body)
        val plan = SegmentPlanner.plan(ComposedText(body, headings), tokens, profile.lexicon, config)
        texts.save(text, body, plan.toRecords(text.id, segmentIds))
        return text
    }

    /** Los trozos del texto, por su orden. */
    suspend fun chunks(textId: String): List<TextSegmentRecord> = texts.segments(textId, SegmentKind.CHUNK)

    /** La palabra global del marcador del libro, como la dicen el inicio y la ficha; null terminado. */
    suspend fun markerWord(textId: String): Int? {
        val position = useCases.progress(textId).first()?.position ?: return null
        val before = chunks(textId).takeWhile { it.id != position.chunk.segment.id }.sumOf { it.wordCount }
        return before + position.word
    }

    /** Una sesión cómoda escrita por la tanda de verdad, como si se hubiera leído en otra apertura. */
    suspend fun readInAnotherSitting(
        textId: String,
        chunk: Int,
        words: IntRange,
        finish: Boolean,
    ) {
        val book = (useCases.openBook(textId) as ComfortOpening.Ready).book
        val sitting = comfort.sittingFor(textId, book.words, null)
        val p = ComfortPresentation(ComfortPreferences(), MARGIN_DP)
        val wholeChunk = words.first == 0 && words.last == book.chunks[chunk].wordCount - 1
        val effects = listOfNotNull(
            ComfortEffect.Open(RUN, chunk, words.first),
            ComfortEffect.Save(RUN, chunk, words.first, words.last, READ_NANOS),
            if (finish) ComfortEffect.Finish(RUN, wholeChunk, !wholeChunk) else null,
        )
        sitting.apply(effects, p, device)
    }

    /** El libro abierto como lo abre el lector: sus palabras, sus capítulos y sus trozos. */
    suspend fun book(textId: String): ComfortBook = (useCases.openBook(textId) as ComfortOpening.Ready).book

    private fun pages(
        input: BookLayoutInput,
        spec: LayoutSpec,
        ignored: CoroutineScope,
    ): FakePageSource {
        pagingFails?.let { throw it }
        val chars = (charsPerPage * DEFAULT_FONT_SP / spec.comfort.fontSizeSp).toInt()
        val geometry = ComfortGeometry(
            columnPx = spec.widthPx.toFloat(),
            leftPx = 0f,
            topPx = 0f,
            bottomPx = 0f,
            pageHeightPx = spec.heightPx.toFloat(),
            marginDp = spec.widthPx / MARGIN_DIVISOR,
        )
        return FakePageSource(input, geometry, chars, cutPages, splitWords).also { sources += it }
    }

    private fun paceOf(
        textId: String,
        limit: Int,
    ): List<ComfortPaceSample> = sessions.blocks
        .filter { b -> sessions.all.any { it.id == b.sessionId && it.textId == textId } }
        .reversed()
        .take(limit)
        .map { ComfortPaceSample(it.wordsPresented, it.activeMillis) }

    companion object {
        const val SEED = 7L
        const val START_NANOS = 5_000_000_000L
        const val CHARS_PER_PAGE = 120
        const val DEFAULT_FONT_SP = 19f

        /** Una página leída con calma: medio minuto. */
        const val READ_NANOS = 30_000_000_000L

        /** Una página pasada de un toque: un milisegundo. */
        const val SKIP_NANOS = 1_000_000L
        const val PHONE_WIDTH_PX = 1_080
        const val TABLET_WIDTH_PX = 1_800
        const val PHONE_HEIGHT_PX = 2_340
        const val DENSITY = 2.625f
        const val MARGIN_DIVISOR = 40
        const val MARGIN_DP = 27
        private const val RUN = 1L

        /** Dos capítulos de cuatro párrafos de [PARAGRAPH_WORDS] palabras. */
        val BOOK: List<Pair<String, Int>> = listOf("Primero" to 4, "Segundo" to 4)

        /** Las palabras de un párrafo de [paragraph]: cinco frases de diez. */
        const val PARAGRAPH_WORDS = 50
        private const val SENTENCES = 5
        private const val SENTENCE_WORDS = PARAGRAPH_WORDS / SENTENCES

        private val VOCABULARY = listOf(
            "la", "lectura", "atenta", "pide", "calma", "y", "tiempo", "para", "cada", "idea",
            "que", "vuelve", "sobre", "lo", "leído", "con", "otra", "mirada", "más", "lenta",
        )

        /** El párrafo [n]: palabras sin cifras ni signos que el tokenizador pudiera contar de otra manera. */
        fun paragraph(n: Int): String = (0 until SENTENCES).joinToString(" ") { s ->
            (0 until SENTENCE_WORDS)
                .joinToString(" ") { w -> VOCABULARY[(n * 7 + s * 3 + w) % VOCABULARY.size] }
                .replaceFirstChar { it.uppercase() } + "."
        }
    }
}

/** El estado de lectura, o falla diciendo cuál era. */
internal fun BookReaderViewModel.reading(): BookReaderUiState.Reading =
    uiState.value as? BookReaderUiState.Reading ?: error("el lector no está leyendo: ${uiState.value}")

/**
 * Un test del lector cómodo: el hilo principal es un despachador de prueba (el de `viewModelScope`) y [body]
 * recibe el arnés montado sobre él. Al acabar, nada de lo que el lector hizo puede haber fallado en silencio: lo
 * que registró ([ComfortReaderRig.warnings]) hace fallar el test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun comfortReaderTest(body: suspend TestScope.(ComfortReaderRig) -> Unit) {
    val main = StandardTestDispatcher()
    Dispatchers.setMain(main)
    try {
        runTest(main) {
            val rig = ComfortReaderRig(this)
            body(rig)
            withClue("lo que el lector registró al fallar") { rig.warnings.shouldBeEmpty() }
        }
    } finally {
        Dispatchers.resetMain()
    }
}
