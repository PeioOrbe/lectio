package app.lectio.feature.reader

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookGenerationStatus
import app.lectio.domain.BookProgress
import app.lectio.domain.BookQuizRepository
import app.lectio.domain.CompleteReadingStep
import app.lectio.domain.DeviceContext
import app.lectio.domain.EnsureSegments
import app.lectio.domain.FatigueRepository
import app.lectio.domain.ImportPastedText
import app.lectio.domain.LevelRepository
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveBookQuizOffer
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PrepareReading
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.QuestionRepository
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordBlock
import app.lectio.domain.RecordStepBlock
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SeedSource
import app.lectio.domain.SegmentPlanner
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.naturalParams
import app.lectio.domain.timingMode
import app.lectio.engine.adaptive.LevelTable
import app.lectio.engine.ingest.ChunkConfig
import app.lectio.engine.ingest.ComposedText
import app.lectio.engine.ingest.Heading
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.reader.block.CompiledBlock
import app.lectio.feature.reader.block.Presented
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * El arnés del lector (`ReaderViewModel`) sin emulador: los casos de uso de verdad sobre los puertos en
 * memoria de `ReaderPorts.kt`, y la pantalla sustituida por lo que la pantalla hace.
 *
 * - **Medir el texto** ([compile]): la ruta mide con un `TextMeasurer` y llama a `onCompiled`. Aquí el
 *   texto se dispone con `RsvpItems.layout`, sin medir nada: el ViewModel solo lee de lo compilado la
 *   línea temporal (`items`) y lo que se guarda del ancla, y ninguna de las dos cosas depende de la
 *   geometría. También en el modo 5, que en la app es un `PagedBlock`: lo único que el ViewModel mira
 *   de una página es que lo sea, para no reabrir la sesión por la letra o la guía central.
 * - **El bucle de fotograma** ([frames], [toEnd]): lo que hace `rememberShownItem` en cada `withFrameNanos`,
 *   `runner.clock.onFrame(t)` con fotogramas perfectos, y `BlockEnded` cuando devuelve -1. Solo corre si
 *   la lectura está presentando, como en la pantalla.
 * - **Las corrutinas**: el hilo principal y el trabajo de fondo son el mismo despachador de prueba, así
 *   que [settle] deja al ViewModel quieto antes de mirar.
 * - **La muerte del proceso** ([afterDeath]): el sistema mata la app y la entrada del lector vuelve con un
 *   ViewModel nuevo, la misma ruta y lo que guardó su `SavedStateHandle`, que [viewModel] recibe.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ReaderRig(
    private val test: TestScope,
    prefs: UserPreferences,
) {
    val texts = MemoryTexts()
    val profiles = MemoryProfiles()
    val sessions = MemorySessions(profiles)
    val settings = MemorySettings(prefs)
    val clock = TickingClock()
    private val profile = SpanishProfile()
    private val sessionIds = CountingIds("s")
    private val blockIds = CountingIds("b")
    private val textIds = CountingIds("t")

    /** El `versionCode` de la app que corre: el de [device] y el que el ciclo de vida da por instalado. */
    private var installedVersion = 1

    /**
     * Instala encima la versión [versionCode]: lo que vea un lector creado después, con [viewModel], como
     * tras matar Android el proceso al actualizar. Las sesiones ya guardadas conservan la suya.
     */
    fun updateApp(versionCode: Int) {
        installedVersion = versionCode
        device = device.copy(appVersionCode = versionCode)
    }

    /** Empieza sesiones con plan como «Entrenar» (`StartTrainingSession`), con los ids de las demás. */
    val startTraining = StartTrainingSession(sessions, clock, sessionIds)

    /** El dispositivo que la ruta pasaría al medir: 60 Hz y sin ahorro de batería. */
    var device = DeviceContext("rig", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)

    /**
     * Si la ruta vería un lector de pantalla que explora al tacto (`screenReaderActive`, docs/07 §10) al medir
     * el texto; sin él, como en la mayoría de los móviles.
     */
    var screenReaderActive = false

    /** El adaptativo que consulta la sugerencia de partida (`SuggestedStart`); sin estado, los ajustes. */
    var adaptive: AdaptiveRepository = NoAdaptiveState()

    /**
     * Si los ajustes dejan enviar al modelo del PC, como lo dice la cola (`BookGeneration.access`), sin
     * nada pendiente: lo que decide la oferta del cuestionario del libro en el resumen de la tanda.
     */
    var remoteAccess: RemoteModelAccess = RemoteModelAccess.OFF

    /**
     * Las preguntas del libro y los cuestionarios que lee la oferta (`ObserveBookQuizOffer`): ninguno por
     * defecto. Un test que las necesita —las de un capítulo, fase 11— pone las suyas antes de [viewModel].
     */
    var bookQuizzes: BookQuizRepository = NoBookQuizzes()

    private val segmentIds = CountingIds("k")

    /** Lo que el lector pidió a la navegación, en orden. */
    val events = mutableListOf<ReaderEvent>()

    /**
     * Lo que el lector registró al fallar una escritura (`warn`, que en la app es `Log.w` y aquí no existe:
     * los tests corren en la JVM sin Robolectric), con su mensaje y la excepción, en orden.
     */
    val warnings = mutableListOf<Pair<String, Throwable>>()

    /** El reloj de fotogramas: la base de `System.nanoTime`, lejos de cero como en un móvil. */
    private var frameTime = 5_000_000_000L

    /**
     * El lector con los casos de uso de verdad. Con [collect], sus eventos se recogen desde que nace, como
     * hace la ruta mientras está en pantalla; sin él, nadie escucha hasta [collect], como tras recrearse
     * la actividad.
     */
    fun viewModel(
        collect: Boolean = true,
        savedState: SavedStateHandle = SavedStateHandle(),
    ): ReaderViewModel {
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), NoAdaptiveState(), untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings, clock, CountingIds("u"),
        )
        val prepareReading = PrepareReading(texts, settings, profile, SeedSource { SEED })
        val overview = ObserveTextOverview(texts, sessions)
        val lifecycle = SessionLifecycle(sessions, clock, sessionIds, installedVersion)
        val use = ReaderUseCases(
            prepareReading = prepareReading,
            lifecycle = lifecycle,
            recordBlock = RecordBlock(sessions, blockIds, clock),
            sessions = sessions,
            ensureSegments = EnsureSegments(texts, settings, profile, textIds),
            observeTextOverview = overview,
            suggestedStart = SuggestedStart(adaptive, settings, ApplyPendingOutcomes(sessions, apply)),
            levelTable = LevelTable(),
            steps = StepUseCases(
                prepare = PrepareStepReading(sessions, prepareReading),
                record = RecordStepBlock(sessions, blockIds, clock),
                complete = CompleteReadingStep(sessions, texts, clock),
                abandon = AbandonTrainingSession(sessions, lifecycle),
            ),
            bookProgress = ObserveBookProgress(overview, sessions),
            bookQuizOffer = ObserveBookQuizOffer(
                overview,
                bookQuizzes,
                BookGenerationStatus { flowOf(BookGeneration.idle(remoteAccess)) },
            ),
        )
        val vm = ReaderViewModel(
            use,
            settings,
            clock,
            work = Dispatchers.Main,
            warn = { m, e -> warnings += m to e },
            savedState = savedState,
        )
        if (collect) collect(vm)
        return vm
    }

    /**
     * Lo que recibe la entrada del lector cuando el sistema mata el proceso y vuelve a ella: otro
     * `SavedStateHandle` con lo mismo que guardó el de antes, como el que Android repone desde el `Bundle`.
     * Una copia y no el mismo objeto, para que nada que el ViewModel muerto haga después pueda colarse.
     */
    fun afterDeath(saved: SavedStateHandle): SavedStateHandle =
        SavedStateHandle(saved.keys().associateWith { saved.get<Any>(it) })

    /** Como la ruta: los eventos se recogen mientras el lector está en pantalla. */
    fun collect(vm: ReaderViewModel) {
        test.backgroundScope.launch(UnconfinedTestDispatcher(test.testScheduler)) {
            vm.events.collect { events += it }
        }
    }

    /** Un texto pegado, troceado como lo trocea la importación con los ajustes vigentes. */
    suspend fun import(
        content: String,
        genre: TextGenre = TextGenre.DIVULGACION,
    ): TextRecord = ImportPastedText(texts, settings, profile, clock, textIds)("Texto", content, genre).text

    /**
     * Un libro propio con capítulos titulados, como lo deja la importación de un documento: el cuerpo sin
     * los títulos (docs/10 §65b), y los trozos cortados dentro de cada capítulo con el tamaño de los
     * ajustes. Cada capítulo de [chapters] es su título y cuántos párrafos de [PARAGRAPH_WORDS] palabras
     * lleva.
     */
    suspend fun importBook(
        chapters: List<Pair<String, Int>>,
        genre: TextGenre = TextGenre.DIVULGACION,
    ): TextRecord {
        var n = 0
        val paragraphs = chapters.map { (_, count) -> List(count) { bookParagraph(n++) } }
        val text = import(paragraphs.flatten().joinToString("\n"), genre)
        val body = texts.content(text.id)
        // los párrafos van separados por un salto: cada capítulo empieza donde acaban los de antes
        val starts = paragraphs.runningFold(0) { at, chapter -> at + chapter.sumOf { it.length + 1 } }
        val headings = chapters.mapIndexed { i, (title, _) -> Heading(title, level = 1, bodyOffset = starts[i]) }
        val chunkConfig = settings.current.coherent().let { ChunkConfig(it.chunkMinWords, it.chunkMaxWords) }
        val tokens = Tokenizer(profile).tokenize(body)
        val plan = SegmentPlanner.plan(ComposedText(body, headings), tokens, profile.lexicon, chunkConfig)
        texts.save(text, body, plan.toRecords(text.id, segmentIds))
        return text
    }

    /** La ficha con el marcador y el lugar en el libro, como la leen el inicio y la ficha (`ObserveBookProgress`). */
    suspend fun progressOf(textId: String): BookProgress? =
        ObserveBookProgress(ObserveTextOverview(texts, sessions), sessions)(textId).first()

    /**
     * Lo que hace la ruta al abrir el lector: arrancar, esperar el material, medirlo. Con [startWord], como
     * «Entrenar desde aquí» en el lector en páginas (fase 11).
     */
    @Suppress("LongParameterList") // los argumentos de la ruta del lector, uno a uno
    fun open(
        vm: ReaderViewModel,
        textId: String,
        segmentId: String? = null,
        sessionId: String? = null,
        guided: Boolean = false,
        levelId: Int? = null,
        continuous: Boolean = false,
        startWord: Int? = null,
    ) {
        vm.start(textId, segmentId, sessionId, guided, levelId, continuous = continuous, startWord = startWord)
        settle()
        compile(vm)
    }

    /** Lo que hace la ruta al abrir un paso de una sesión con plan: el texto lo dice el paso. */
    fun openStep(
        vm: ReaderViewModel,
        sessionId: String,
        stepIndex: Int,
    ) {
        vm.start(textId = null, segmentId = null, sessionId = sessionId, stepIndex = stepIndex)
        settle()
        compile(vm)
    }

    /**
     * La pantalla mide el material publicado y se lo devuelve al ViewModel: sin medir por defecto, o con
     * [measure] (las páginas de verdad, bajo Robolectric).
     */
    fun compile(
        vm: ReaderViewModel,
        measure: (ReadingMaterial) -> Presented = ::compiledOf,
    ) {
        val m = checkNotNull(vm.material.value) { "no hay material que medir: ${vm.uiState.value}" }
        vm.onCompiled(measure(m), device, animationsDisabled = false, screenReaderActive = screenReaderActive)
        settle()
    }

    fun settle() = test.advanceUntilIdle()

    /** La cuenta atrás termina y empieza a presentar. */
    fun go(vm: ReaderViewModel) {
        vm.onIntent(ReaderIntent.CountdownFinished)
        settle()
    }

    /**
     * [n] fotogramas del bucle; si el texto termina antes, `BlockEnded` y nada más. Con [everyNanos], los
     * fotogramas llegan a ese ritmo y no al declarado: es un display que va a otro refresco del que dice.
     */
    fun frames(
        vm: ReaderViewModel,
        n: Int,
        everyNanos: Long? = null,
    ) {
        repeat(n) { if (!frame(vm, everyNanos = everyNanos)) return }
    }

    /**
     * Fotogramas hasta el final del texto. Sin [settle], `BlockEnded` llega y el lector se queda guardando:
     * lo que se mande después llega mientras cierra la lectura.
     */
    fun toEnd(
        vm: ReaderViewModel,
        settle: Boolean = true,
    ) {
        var guard = MAX_FRAMES
        while (frame(vm, settle)) check(--guard > 0) { "el texto no termina" }
    }

    /** Un fotograma, si la lectura está presentando; false si no lo estaba o si el texto terminó en él. */
    private fun frame(
        vm: ReaderViewModel,
        settleAtEnd: Boolean = true,
        everyNanos: Long? = null,
    ): Boolean {
        val s = (vm.uiState.value as? ReaderUiState.Reading)?.takeIf { it.presenting } ?: return false
        val shown = s.runner.clock.onFrame(frameTime)
        frameTime += everyNanos ?: s.runner.frameNanos
        if (shown < 0) {
            vm.onIntent(ReaderIntent.BlockEnded)
            if (settleAtEnd) settle()
        }
        return shown >= 0
    }

    /** Pasa [n] intents seguidos y deja que terminen. */
    fun send(
        vm: ReaderViewModel,
        vararg intents: ReaderIntent,
    ) {
        intents.forEach(vm::onIntent)
        settle()
    }

    companion object {
        const val SEED = 7L
        private const val MAX_FRAMES = 1_000_000

        /** Las palabras de un párrafo de [bookParagraph]: cinco frases de diez. */
        const val PARAGRAPH_WORDS = 50
        private const val SENTENCES = 5
        private const val SENTENCE_WORDS = PARAGRAPH_WORDS / SENTENCES

        private val VOCABULARY = listOf(
            "la", "lectura", "atenta", "pide", "calma", "y", "tiempo", "para", "cada", "idea",
            "que", "vuelve", "sobre", "lo", "leído", "con", "otra", "mirada", "más", "lenta",
        )

        /**
         * El párrafo [n] de un libro de prueba: [PARAGRAPH_WORDS] palabras, sin cifras ni signos que el
         * tokenizador pudiera contar de otra manera, así que sus trozos salen del tamaño que se espera.
         */
        fun bookParagraph(n: Int): String = (0 until SENTENCES).joinToString(" ") { s ->
            (0 until SENTENCE_WORDS)
                .joinToString(" ") { w -> VOCABULARY[(n * 7 + s * 3 + w) % VOCABULARY.size] }
                .replaceFirstChar { it.uppercase() } + "."
        }

        /**
         * Lo compilado sin medir: la línea temporal de palabra a palabra y un ancla centrada en cada
         * ítem. Sirve también para el modo 5, que en la app es una página (ver la cabecera).
         */
        fun compiledOf(m: ReadingMaterial): CompiledBlock {
            val items = RsvpItems.layout(m.tokens, m.snapshot.timingMode(), m.snapshot.naturalParams())
            val n = items.size
            return CompiledBlock(
                items = items,
                display = Array(n) { "" },
                layouts = emptyArray(),
                anchorDisplayIndex = IntArray(n) { -1 },
                anchorCoreIndex = IntArray(n) { -1 },
                anchorStrategyId = arrayOfNulls(n),
                offsetPx = FloatArray(n),
                anchorRelaxed = BooleanArray(n),
                anchorGlyphLeftPx = FloatArray(n),
                anchorGlyphRightPx = FloatArray(n),
            )
        }
    }
}

/**
 * Un test del lector: el hilo principal es un despachador de prueba (el de `viewModelScope`) y [body]
 * recibe el arnés ya montado sobre él.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun readerTest(
    prefs: UserPreferences = UserPreferences(),
    body: suspend CoroutineScope.(ReaderRig) -> Unit,
) {
    val main = StandardTestDispatcher()
    Dispatchers.setMain(main)
    try {
        runTest(main) { body(ReaderRig(this, prefs)) }
    } finally {
        Dispatchers.resetMain()
    }
}
