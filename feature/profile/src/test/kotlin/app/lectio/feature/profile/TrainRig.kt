package app.lectio.feature.profile

import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.model.AdaptiveStateRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.domain.AdaptiveRepository
import app.lectio.domain.ApplyPendingOutcomes
import app.lectio.domain.ApplySessionOutcome
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.PlanProgramSession
import app.lectio.domain.PlanTrainingSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.QuestionRepository
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.SuggestedStart
import app.lectio.domain.TextReadingSummary
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.SpanishProfile
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * «Entrenar» con los casos de uso de verdad (`PlanTrainingSession`, `StartTrainingSession`) sobre una
 * biblioteca de un solo texto propio de tres trozos, en el nivel 1: da para la corta (que lee un trozo en
 * el texto del nivel) y no para la completa (que lee cuatro más el del nivel, dos seguidos).
 *
 * @param prefs los ajustes, que dicen la sesión que sale elegida.
 * @param fatigueStreak la racha de fatiga visual del perfil.
 * @param streakAfterSweep la racha que deja el barrido de pendientes: la de una sesión cerrada con la fatiga
 *   alta que ningún barrido había aplicado todavía. Null si no hay ninguna pendiente.
 */
internal class TrainRig(
    prefs: UserPreferences = UserPreferences(),
    fatigueStreak: Int = 0,
    private val streakAfterSweep: Int? = null,
) {
    /** La racha que guarda el perfil ahora mismo. */
    var streak: Int = fatigueStreak
        private set

    val sessions = TrainSessions(onSweep = { streakAfterSweep?.let { streak = it } })
    private val texts = OneText()

    /** Los ajustes guardados: «Entrenar» solo escribe el libro elegido. */
    val stored = MutableStateFlow(prefs)
    private val settings = object : SettingsRepository {
        override val preferences: Flow<UserPreferences> = stored

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            stored.value = transform(stored.value)
        }
    }
    private val profiles = object : ProfileRepository by untouched<ProfileRepository>() {
        override suspend fun get(id: String): UserProfileRecord =
            Samples.profile(currentLevel = 1).copy(fatigueStreak = streak)
    }
    private val adaptive = object : AdaptiveRepository by untouched<AdaptiveRepository>() {
        override suspend fun get(bucket: AdaptiveBucket): AdaptiveStateRecord? = null
    }

    fun viewModel(): TrainViewModel {
        val clock = Clock.fixed(Instant.parse("2026-09-24T09:00:00Z"), ZoneOffset.UTC)
        val apply = ApplySessionOutcome(
            sessions, untouched<QuestionRepository>(), adaptive, untouched<FatigueRepository>(),
            untouched<LevelRepository>(), profiles, settings, clock, IdSource { "ajuste" },
        )
        val pending = ApplyPendingOutcomes(sessions, apply)
        val suggested = SuggestedStart(adaptive, settings, pending)
        // Sin experimentos: este arnés prueba la pantalla «Entrenar», y la reserva de una plaza es del
        // dominio y tiene su test allí. Va explícito porque el parámetro ya no tiene valor por defecto.
        val program = PlanProgramSession(texts, sessions, profiles, experiments = null)
        val seeds = SeedSource { 7L }
        return TrainViewModel(
            plan = PlanTrainingSession(texts, sessions, settings, program, suggested, SpanishProfile(), seeds),
            startSession = StartTrainingSession(sessions, clock, IdSource { "sesion" }),
            settings = settings,
            profiles = profiles,
            applyPending = pending,
        )
    }
}

/** Un texto propio de tres trozos sin leer, y nada más en la biblioteca. */
private class OneText : TextRepository by untouched<TextRepository>() {
    private val text: TextRecord = TrainSamples.text()
    private val segments = List(3) { i ->
        TrainSamples.chunk(i, total = 3, chapter = "", words = 480).segment.copy(kind = SegmentKind.CHUNK)
    }

    override fun observeAll(): Flow<List<TextRecord>> = flowOf(listOf(text))

    override fun observeChunkCounts(): Flow<Map<String, Int>> = flowOf(mapOf(text.id to segments.size))

    override fun observe(id: String): Flow<TextRecord?> = flowOf(text.takeIf { it.id == id })

    override fun observeSegments(textId: String): Flow<List<TextSegmentRecord>> = flowOf(segments)

    override suspend fun notes(id: String): List<String> = emptyList()

    override suspend fun bibliography(id: String): List<String> = emptyList()

    override suspend fun get(id: String): TextRecord? = text.takeIf { it.id == id }

    override suspend fun segment(id: String): TextSegmentRecord? = segments.firstOrNull { it.id == id }
}

/**
 * Ninguna sesión todavía; guarda las que se empiezan, o falla si [failCreate]. El barrido de pendientes no
 * encuentra ninguna, pero avisa con [onSweep] de que ha barrido. Con [hold], la primera consulta de las
 * sesiones espera a que se complete: es una planificación que se queda a medias.
 */
internal class TrainSessions(
    private val onSweep: () -> Unit = {},
) : SessionRepository by untouched<SessionRepository>() {
    val created = mutableListOf<Pair<SessionRecord, List<SessionStepRecord>>>()
    var failCreate = false
    var hold: CompletableDeferred<Unit>? = null
    private val all = MutableStateFlow<List<SessionRecord>>(emptyList())

    override fun observeAll(): Flow<List<SessionRecord>> = flow {
        hold?.let { gate ->
            hold = null
            gate.await()
        }
        emitAll(all)
    }

    override fun observeReadingSummaries(): Flow<Map<String, TextReadingSummary>> = flowOf(emptyMap())

    override fun observeOfText(textId: String): Flow<List<SessionRecord>> = flowOf(emptyList())

    override fun observeReadingsOf(textId: String): Flow<List<SessionStepRecord>> = flowOf(emptyList())

    override fun observeCompletedSegmentIds(textId: String): Flow<Set<String>> = flowOf(emptySet())

    override suspend fun closedWithoutOutcome(): List<SessionRecord> {
        onSweep()
        return emptyList()
    }

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        check(!failCreate) { "la base no escribe" }
        created += session to steps
        all.value = all.value + session
    }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        created.firstOrNull { it.first.id == sessionId }?.second.orEmpty()
}

/** Un puerto que «Entrenar» no debería tocar aquí: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test no lo espera") } as T
