package app.lectio.feature.home

import android.util.Log
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.finishedChunk
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.CoverLookup
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.NextStep
import app.lectio.domain.ObserveBookProgress
import app.lectio.domain.ObserveLibrary
import app.lectio.domain.ObserveTextOverview
import app.lectio.domain.PendingOutcomeException
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import app.lectio.engine.adaptive.LevelTable
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * El barrido de pendientes que el inicio lanza al crearse (KDoc de [HomeViewModel] y de
 * `ApplyPendingOutcomes`): corre una vez, un fallo no se lleva el proceso y el registro dice qué
 * sesión lo detuvo, y salir del inicio a mitad no lo corta. Y, desde la fase 9, que «Seguir leyendo» sale
 * del marcador del libro y se mueve con él.
 *
 * Con Robolectric porque lo que se comprueba incluye el registro (`android.util.Log`). Los puertos
 * que el inicio no toca fallan si alguien los llama ([untouched]); `ApplySessionOutcome` es el de
 * verdad, y lo que el test ve de él es la primera consulta que hace, `sessions.get`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ShadowLog.clear()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun crearloNoBarreYCadaVezQuePasaAPrimerPlanoBarreDeNuevo() = runTest(dispatcher) {
        // Crear el ViewModel no basta: la vista previa del atrás predictivo lo crea sin pasar a
        // RESUMED, y con un cuestionario restaurado encima el barrido no debe correr.
        val sessions = HomeSessions()
        val home = viewModel(sessions)
        advanceUntilIdle()
        sessions.sweeps shouldBe 0

        home.onResumed()
        advanceUntilIdle()
        sessions.sweeps shouldBe 1

        // al volver de una fatiga abandonada el ViewModel es el mismo: el barrido corre otra vez
        home.onResumed()
        advanceUntilIdle()
        sessions.sweeps shouldBe 2
    }

    @Test
    fun primeroMiraSiHaySesionQueRetomarYDespuesBarre() = runTest(dispatcher) {
        // las dos escriben el perfil: mirar cierra las caducadas y suma sus totales, y el barrido
        // aplica sus ajustes; a la vez, una podía pisar a la otra
        val sessions = HomeSessions()
        viewModel(sessions).onResumed()
        advanceUntilIdle()

        sessions.calls shouldContainExactly
            listOf("openBefore", "openWithOtherVersion", "latestOpenSince", "closedWithoutOutcome")
    }

    @Test
    fun unBarridoQueFallaNoTumbaLaAppYElRegistroDiceQueSesionLoDetuvo() = runTest(dispatcher) {
        // la sesión no existe cuando ApplySessionOutcome la busca: un fallo como cualquier otro
        val sessions = HomeSessions(pending = listOf(closed("rota")))
        viewModel(sessions).onResumed()
        advanceUntilIdle()

        sessions.lookedUp shouldContainExactly listOf("rota")
        val warning = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }
        warning.msg shouldContain "rota"
        withClue("la excepción va con el registro, con su causa") {
            (warning.throwable as PendingOutcomeException).sessionId shouldBe "rota"
        }
    }

    @Test
    fun limpiarElViewModelAMitadDelBarridoNoLoCorta() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val sessions = HomeSessions(pending = listOf(closed("pendiente")), gate = gate)
        val store = ViewModelStore()
        ViewModelProvider(store, viewModelFactory { initializer { viewModel(sessions) } })[HomeViewModel::class.java]
            .onResumed()
        runCurrent()

        store.clear()
        gate.complete(Unit)
        advanceUntilIdle()

        withClue("tras limpiar el ViewModel, el barrido siguió hasta intentar aplicar la sesión") {
            sessions.lookedUp shouldContainExactly listOf("pendiente")
        }
    }

    @Test
    fun unaSesionConPlanAbiertaSeOfreceConElPasoQueTocaContadoDesdeUno() = runTest(dispatcher) {
        // cuatro pasos hechos de once: toca el quinto (stepIndex 4), «paso 5 de 11»
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 11))
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()

        home.uiState.value.resumePlan shouldBe
            PlanResumeCard(sessionId = "plan", kind = SessionPlanKind.FULL, nextStep = 5, stepCount = 11)
        withClue("una sesión con plan no es una lectura de un texto: no sale en la tarjeta de retomar la lectura") {
            home.uiState.value.resume.shouldBeNull()
        }
    }

    @Test
    fun unaSesionConPlanSinPasosPendientesSeOfreceSinNumeroDePaso() = runTest(dispatcher) {
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 4))
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()

        home.uiState.value.resumePlan shouldBe
            PlanResumeCard(sessionId = "plan", kind = SessionPlanKind.FULL, nextStep = null, stepCount = null)
    }

    /**
     * «Seguir leyendo» sale del marcador (`ObserveBookProgress`, fase 9) y se mueve con él: al guardar un
     * fragmento, la ficha vuelve a emitir y la tarjeta vuelve a preguntar por la última palabra leída.
     * Leídas las 100 primeras palabras del trozo 2, la lectura va por la palabra 600 de 2.500 —la
     * tercera página, el 24 %—; leídas 300, por la 800 —la cuarta, el 32 %—.
     */
    @Test
    fun laTarjetaDeSeguirSaleDelMarcadorYSeMueveConEl() = runTest(dispatcher) {
        val sessions = HalfReadBook.sessions(lastWord = 99)
        val home = homeViewModel(sessions, dispatcher, HalfReadBook.texts())
        backgroundScope.launch { home.uiState.collect {} }
        advanceUntilIdle()

        val card = home.uiState.value.continueReading.shouldNotBeNull()
        card.segmentId shouldBe "k1"
        card.place shouldBe
            BookPlaceLabel(HalfReadBook.CHAPTER, page = 3, pageCount = 10, percent = 24, finished = false)

        // se guarda otro fragmento: el paso del trozo 2 cambia y la última palabra leída pasa a la 299
        sessions.lastWords["k1"] = 299
        sessions.readings.value = HalfReadBook.readings(wordsInSecond = 300)
        advanceUntilIdle()

        home.uiState.value.continueReading?.place shouldBe
            BookPlaceLabel(HalfReadBook.CHAPTER, page = 4, pageCount = 10, percent = 32, finished = false)
        withClue("el marcador se pregunta solo por el trozo que toca") {
            sessions.markerLookups.distinct() shouldContainExactly listOf("k1")
        }
    }

    /**
     * El inicio es el destino de arranque (docs/07 §8): si mirar qué se puede retomar falla —una consulta o
     * el cierre de una caducada—, se registra con su excepción, la tarjeta de retomar se queda vacía aunque
     * antes hubiera una, y el barrido corre igual. Sin el arreglo, la excepción subía a `viewModelScope` y
     * se llevaba el proceso (aquí, el test).
     */
    @Test
    fun siMirarQueSePuedeRetomarFallaElInicioSigueSinTarjetaYBarreIgual() = runTest(dispatcher) {
        val sessions = HomeSessions(open = Samples.planSession(), steps = Samples.planSteps(done = 4, total = 11))
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()
        home.uiState.value.resumePlan.shouldNotBeNull()

        val failure = IllegalStateException("la base no abre")
        sessions.openBeforeFailure = failure
        home.onResumed()
        advanceUntilIdle()

        withClue("lo que no se pudo mirar no se ofrece: la tarjeta de antes desaparece") {
            home.uiState.value.resumePlan.shouldBeNull()
            home.uiState.value.resume.shouldBeNull()
        }
        withClue("el barrido corre igual, en la misma corrutina") { sessions.sweeps shouldBe 2 }
        val warning = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }
        warning.throwable shouldBe failure
    }

    @Test
    fun siCerrarUnaSesionCaducadaFallaElInicioNoMuereYBarreIgual() = runTest(dispatcher) {
        // mirar cierra las caducadas antes de nada: cerrar es la escritura que puede fallar
        val sessions = HomeSessions().apply { expired = listOf(Samples.session().copy(id = "caducada")) }
        val home = viewModel(sessions)
        backgroundScope.launch { home.uiState.collect {} }
        home.onResumed()
        advanceUntilIdle()

        sessions.calls shouldContainExactly listOf("openBefore", "close", "closedWithoutOutcome")
        home.uiState.value.resume.shouldBeNull()
        home.uiState.value.resumePlan.shouldBeNull()
        val warning = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }
        warning.throwable shouldBe sessions.closeFailure
    }

    /**
     * Si la biblioteca no se puede leer, el inicio no muere y tampoco dice «todavía no hay textos», que
     * sería falso: se queda cargando (docs/07 §8 y KDoc de [HomeViewModel]).
     */
    @Test
    fun siLaBibliotecaNoSePuedeLeerElInicioNoMuereNiDiceQueEstaVacia() = runTest(dispatcher) {
        val failure = IllegalStateException("la base no abre")
        val home = homeViewModel(HomeSessions(), dispatcher, HomeTexts(libraryFailure = failure))
        backgroundScope.launch { home.uiState.collect {} }
        advanceUntilIdle()

        withClue("sin biblioteca no hay nada que decir de ella: cargando, nunca vacía") {
            home.uiState.value.loading shouldBe true
            home.uiState.value.empty shouldBe false
        }
        val warning = ShadowLog.getLogsForTag(TAG).single { it.type == Log.WARN }
        warning.throwable shouldBe failure
    }

    /**
     * La ficha del texto con el que se sigue y el perfil que no se pueden leer quitan «Seguir leyendo» y el
     * subtítulo de «Entrenar», y nada más: los textos recientes se siguen viendo.
     */
    @Test
    fun siLaFichaDelLibroOElPerfilNoSePuedenLeerElRestoDelInicioSeVe() = runTest(dispatcher) {
        val home = homeViewModel(
            sessions = HalfReadBook.sessions(lastWord = 99),
            sweepDispatcher = dispatcher,
            texts = HalfReadBook.texts(segmentsFailure = IllegalStateException("la ficha no se lee")),
            profiles = HomeProfiles(failure = IllegalStateException("el perfil no se lee")),
        )
        backgroundScope.launch { home.uiState.collect {} }
        advanceUntilIdle()

        val state = home.uiState.value
        state.loading shouldBe false
        state.recent.map { it.textId } shouldContainExactly listOf(HalfReadBook.TEXT_ID)
        state.continueReading.shouldBeNull()
        state.train.shouldBeNull()
        ShadowLog.getLogsForTag(TAG).count { it.type == Log.WARN } shouldBe 2
    }

    @Test
    fun elRegistroNombraLaSesionQueDetuvoElBarridoOLaConsultaQueFallo() {
        sweepFailureMessage(PendingOutcomeException("s7", IllegalStateException())) shouldContain "s7"
        sweepFailureMessage(IllegalStateException("la base no abre")) shouldContain "antes de aplicar"
    }

    private fun viewModel(sessions: HomeSessions): HomeViewModel = homeViewModel(sessions, dispatcher)

    /** Una sesión cerrada del RSVP, con bucket: el barrido la recoge. */
    private fun closed(id: String): SessionRecord =
        Samples.session().copy(id = id, endedAt = Instant.EPOCH.plusSeconds(SESSION_SECONDS))

    private companion object {
        const val TAG = "Lectio"
        const val SESSION_SECONDS = 90L
    }
}

/**
 * El inicio con los casos de uso de verdad sobre los puertos de mentira; el barrido corre en [sweepDispatcher].
 * Sin [texts], la biblioteca está vacía y no hay nada que seguir. Sin [covers], ningún texto tiene portada real
 * y todas son la generada.
 */
internal fun homeViewModel(
    sessions: HomeSessions,
    sweepDispatcher: CoroutineDispatcher,
    texts: HomeTexts = HomeTexts(),
    profiles: HomeProfiles = HomeProfiles(),
    covers: CoverLookup = CoverLookup { null },
): HomeViewModel {
    val clock = Clock.fixed(Instant.parse("2026-09-21T09:00:00Z"), ZoneOffset.UTC)
    val ids = IdSource { "id" }
    val apply = ApplySessionOutcome(
        sessions, untouched<QuestionRepository>(), untouched<AdaptiveRepository>(), untouched<FatigueRepository>(),
        untouched<LevelRepository>(), profiles, untouched<SettingsRepository>(), clock, ids,
    )
    return HomeViewModel(
        observeLibrary = ObserveLibrary(texts, sessions),
        observeBookProgress = ObserveBookProgress(ObserveTextOverview(texts, sessions), sessions),
        profiles = profiles,
        levelTable = LevelTable(),
        lifecycle = SessionLifecycle(sessions, clock, ids, installedVersionCode = 1),
        nextStep = NextStep(sessions),
        applyPending = ApplyPendingOutcomes(sessions, apply),
        covers = covers,
        sweepDispatcher = sweepDispatcher,
    )
}

/**
 * Las sesiones que el inicio ve: [open] como la que se puede retomar, con sus pasos [steps] si tiene plan, y
 * [pending] como cerradas sin ajuste. Cuenta los barridos y apunta cada sesión que se busca y no es la
 * abierta: buscarla es lo primero que hace aplicarla, y como aquí no existe, aplicarla falla justo después.
 *
 * Lo que la ficha del texto con el que se sigue necesita (fase 9): [readings], los pasos que empezaron a
 * leer cada texto —cambiarlos es guardar un fragmento—, [summaries] para la biblioteca y [lastWords], la
 * última palabra leída de cada trozo (`lastWordReadIn`, que el inicio pregunta desde que la tarjeta sale de
 * `ObserveBookProgress`).
 *
 * Y los fallos de la base que el inicio no debe dejar subir (C10): [openBeforeFailure] hace fallar la
 * consulta de las caducadas, y cerrar una de [expired] falla siempre con [closeFailure].
 */
@Suppress("LongParameterList") // cada puerto de mentira con su nombre
internal class HomeSessions(
    private val pending: List<SessionRecord> = emptyList(),
    private val gate: CompletableDeferred<Unit>? = null,
    private val open: SessionRecord? = null,
    private val steps: List<SessionStepRecord> = emptyList(),
    val readings: MutableStateFlow<List<SessionStepRecord>> = MutableStateFlow(emptyList()),
    private val summaries: Map<String, TextReadingSummary> = emptyMap(),
    val lastWords: MutableMap<String, Int> = mutableMapOf(),
) : SessionRepository by untouched<SessionRepository>() {
    var sweeps = 0
        private set
    val lookedUp = mutableListOf<String>()

    /** Las consultas de sesiones en el orden en que llegan: el inicio mira y después barre. */
    val calls = mutableListOf<String>()

    /** Los trozos por cuya última palabra se ha preguntado, en orden. */
    val markerLookups = mutableListOf<String>()

    override suspend fun closedWithoutOutcome(): List<SessionRecord> {
        sweeps++
        calls += "closedWithoutOutcome"
        gate?.await()
        return pending
    }

    override suspend fun get(id: String): SessionRecord? {
        if (open?.id == id) return open
        lookedUp += id
        return null
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        steps.filter { it.sessionId == sessionId }

    /** Si no es null, mirar las abiertas caducadas lanza esta excepción. */
    var openBeforeFailure: Throwable? = null

    /** Las abiertas caducadas que mirar encuentra y trata de cerrar. */
    var expired: List<SessionRecord> = emptyList()

    /** Lo que lanza cerrar una sesión: el inicio solo cierra al mirar, y aquí cerrar falla siempre. */
    val closeFailure = IllegalStateException("la base no deja cerrar")

    override suspend fun openBefore(before: Instant): List<SessionRecord> {
        calls += "openBefore"
        openBeforeFailure?.let { throw it }
        return expired
    }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> {
        calls += "openWithOtherVersion"
        return listOfNotNull(open?.takeIf { it.isOpen && it.appVersionCode != appVersionCode })
    }

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        calls += "close"
        throw closeFailure
    }

    override suspend fun latestOpenSince(since: Instant): SessionRecord? {
        calls += "latestOpenSince"
        return open
    }

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = flowOf(summaries)

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = flowOf(emptyList())

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> =
        readings.map { all -> all.filter { it.textId == textId } }

    /** Leído es `finishedChunk`: completado o terminado por una continuación, como en Room (v11). */
    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = readings.map { all ->
        all.filter { it.textId == textId && it.finishedChunk }.mapNotNull { it.segmentId }.toSet()
    }

    override suspend fun lastWordReadIn(segmentId: String): Int? {
        markerLookups += segmentId
        return lastWords[segmentId]
    }
}

/**
 * Los textos de la biblioteca y sus segmentos; sin ninguno, la biblioteca está vacía. Con [libraryFailure],
 * la lista de textos falla al leerse; con [segmentsFailure], los segmentos de un texto, que es lo que lee
 * su ficha y no la biblioteca.
 */
internal class HomeTexts(
    private val texts: List<TextRecord> = emptyList(),
    private val segments: List<TextSegmentRecord> = emptyList(),
    private val libraryFailure: Throwable? = null,
    private val segmentsFailure: Throwable? = null,
) : TextRepository by untouched<TextRepository>() {
    override fun observeAll(): Flow<List<TextRecord>> = failing<List<TextRecord>>(libraryFailure) ?: flowOf(texts)

    override fun observe(id: String): Flow<TextRecord?> = flowOf(texts.firstOrNull { it.id == id })

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> =
        failing<List<TextSegmentRecord>>(segmentsFailure) ?: flowOf(segments.filter { it.textId == textId })

    override fun observeChunkCounts(): Flow<Map<String, Int>> =
        flowOf(segments.filter { it.kind == SegmentKind.CHUNK }.groupingBy { it.textId }.eachCount())

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()
}

/**
 * El libro de las pruebas de «Seguir leyendo» (fase 9): un PDF de diez páginas —una cada 250 palabras—
 * con cinco trozos de 500 palabras en un solo capítulo con título; el trozo 1 leído entero y el 2
 * empezado. `texts(curated = true)` lo hace del corpus.
 */
internal object HalfReadBook {
    const val TEXT_ID = "t"
    const val CHAPTER = "Capítulo 1"
    private const val CHUNKS = 5
    private const val PAGES = 10
    private const val WORDS_PER_PAGE = 250
    private val FIRST_READ = Instant.parse("2026-09-20T18:00:00Z")
    private val SECOND_READ = Instant.parse("2026-09-21T08:30:00Z")

    fun texts(
        curated: Boolean = false,
        segmentsFailure: Throwable? = null,
    ) = HomeTexts(
        texts = listOf(Samples.paged(Samples.text(id = TEXT_ID, curated = curated), PAGES, WORDS_PER_PAGE)),
        segments = Samples.chunkSegments(TEXT_ID, CHUNKS, CHAPTER) +
            Samples.chapterSegment(TEXT_ID, CHAPTER, CHUNKS),
        segmentsFailure = segmentsFailure,
    )

    /** El paso del trozo 1, completado, y el del 2, a medias con [wordsInSecond] palabras vistas. */
    fun readings(wordsInSecond: Int = 100): List<SessionStepRecord> = listOf(
        Samples.reading("k0", FIRST_READ, completed = true),
        Samples.reading("k1", SECOND_READ, wordsPresented = wordsInSecond),
    )

    /**
     * Las sesiones con este libro a medias: [lastWord] es la última palabra leída del trozo 2, y [open],
     * la sesión que se puede retomar.
     */
    fun sessions(
        lastWord: Int,
        open: SessionRecord? = null,
    ) = HomeSessions(
        open = open,
        readings = MutableStateFlow(readings()),
        summaries = mapOf(TEXT_ID to TextReadingSummary(lastReadAt = SECOND_READ, completedChunks = 1)),
        lastWords = mutableMapOf("k1" to lastWord),
    )
}

/** Sin perfil; con [failure], leerlo falla. */
internal class HomeProfiles(
    private val failure: Throwable? = null,
) : ProfileRepository by untouched<ProfileRepository>() {
    override fun observe(id: String): Flow<UserProfileRecord?> = failing<UserProfileRecord?>(failure) ?: flowOf(null)
}

/** Un flujo que falla con [failure] al coleccionarse, o null si no hay fallo que simular. */
private fun <T> failing(failure: Throwable?): Flow<T>? = failure?.let { cause -> flow { throw cause } }

/** Un puerto que el inicio no debería tocar: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el inicio no lo usa") } as T
