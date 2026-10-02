package app.lectio.feature.profile

import app.lectio.core.model.LevelProgressRecord
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.UserProfileRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.domain.ChangeCurrentLevel
import app.lectio.domain.CuratedSource
import app.lectio.domain.IdSource
import app.lectio.domain.LevelRepository
import app.lectio.domain.ObserveLevelStatus
import app.lectio.domain.PlanBaselineSession
import app.lectio.domain.ProfileRepository
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartTrainingSession
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestionSet
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * El perfil con los casos de uso de verdad —`ObserveLevelStatus`, `ChangeCurrentLevel`,
 * `PlanBaselineSession` y `StartTrainingSession`— sobre puertos en memoria: un corpus con los textos
 * reservados para la línea base que se pidan (docs/06 §2.2), de un solo trozo y sin leer, y el nivel 1
 * vigente y abierto, con los demás cerrados.
 *
 * Las sesiones son las de [TrainSessions], sin tocarlas: guardan las que se empiezan, o fallan con
 * `failCreate`. Lo único que el perfil lee de más —los pasos del nivel— va aparte, vacío.
 *
 * Ninguna variante curada está firmada (A5): la pasada se puede hacer y no va a poder medirse, que es lo de
 * hoy.
 *
 * @param reservedGenres el género de cada texto reservado; la ronda pide dos de géneros distintos
 *   (docs/10 §84b).
 */
internal class ProfileRig(
    reservedGenres: List<TextGenre> = listOf(TextGenre.DIVULGACION, TextGenre.NARRATIVA_SENCILLA),
) {
    val sessions = TrainSessions()
    val texts = ReservedTexts(reservedGenres)

    /** El perfil guardado; [ProfileRepository.setCurrentLevel] lo cambia y deja el nivel en [levelChanges]. */
    val profile = MutableStateFlow(Samples.profile(currentLevel = 1))
    val levelChanges = mutableListOf<Int>()

    /** Con esto a true, leer los niveles falla: el perfil entero no se puede leer. */
    var brokenLevels = false

    private val clock = Clock.fixed(Instant.parse("2026-09-24T09:00:00Z"), ZoneOffset.UTC)

    /** Las de [TrainSessions], con los pasos del nivel que lee `ObserveLevelStatus`: ninguno. */
    private val sessionPort = object : SessionRepository by sessions {
        override fun observeForLevelSteps(): Flow<List<SessionStepRecord>> = flowOf(emptyList())
    }

    private val settings = object : SettingsRepository {
        override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) = error("no se escribe")
    }

    private val profiles = object : ProfileRepository by refused<ProfileRepository>() {
        override fun observe(id: String): Flow<UserProfileRecord?> = profile

        override suspend fun get(id: String): UserProfileRecord = profile.value

        override suspend fun setCurrentLevel(
            id: String,
            levelId: Int,
        ) {
            levelChanges += levelId
            profile.value = profile.value.copy(currentLevel = levelId)
        }
    }

    /** Los nueve niveles como los siembra la base: el 1 abierto al instalar, los demás cerrados. */
    private val rows: List<LevelProgressRecord> = (1..LEVELS).map { Samples.status(it, current = it == 1).progress }

    private val levels = object : LevelRepository by refused<LevelRepository>() {
        override fun observeAll(): Flow<List<LevelProgressRecord>> = flow {
            check(!brokenLevels) { "la base no abre" }
            emit(rows)
        }

        override suspend fun get(levelId: Int): LevelProgressRecord? = rows.firstOrNull { it.levelId == levelId }
    }

    /** Ninguna variante curada firmada (A5): la comprensión saldría «sin medir». */
    private val curated = object : CuratedSource by refused<CuratedSource>() {
        override suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet? = null
    }

    fun viewModel(): ProfileViewModel = ProfileViewModel(
        observeLevelStatus = ObserveLevelStatus(sessionPort, levels, profiles),
        changeLevel = ChangeCurrentLevel(levels, profiles),
        planBaseline = PlanBaselineSession(
            texts,
            sessionPort,
            settings,
            profiles,
            curated,
            clock,
            SpanishProfile(),
            SeedSource { 7L },
        ),
        startSession = StartTrainingSession(sessionPort, clock, IdSource { "linea-base" }),
    )

    private companion object {
        const val LEVELS = 9
    }
}

/**
 * Los textos del corpus reservados para la línea base, uno por género pedido, cada uno de un solo trozo.
 * [failReads] hace fallar la lectura de sus trozos; [cancelReads], que se cancele. Las dos van en
 * [segments], que el plan llama directamente desde su corrutina, y no dentro de un flujo combinado, donde
 * una cancelación de una de sus fuentes no llegaría tal cual a quien lee.
 *
 * [reads] cuenta las lecturas de trozos: cada planificación de la línea base lee una por texto reservado,
 * así que dice cuántas veces se planificó, que es lo que solo el cerrojo del perfil puede limitar.
 */
internal class ReservedTexts(genres: List<TextGenre>) : TextRepository by refused<TextRepository>() {
    var failReads = false
    var cancelReads = false
    var reads = 0
        private set

    private val reserved: List<TextRecord> = genres.mapIndexed { i, genre ->
        TrainSamples.text(id = "base-$i", title = "Reservado $i").copy(
            genre = genre,
            isCurated = true,
            reservedFor = CorpusReservation.BASELINE.name,
        )
    }

    private val chunks: Map<String, TextSegmentRecord> = reserved.associate { text ->
        text.id to TrainSamples.chunk(0, total = 1, chapter = "", words = 600, textRecord = text)
            .segment.copy(id = "${text.id}-k0", contentHash = "${text.id}-k0")
    }

    override fun observeAll(): Flow<List<TextRecord>> = flowOf(reserved)

    override fun observeChunkCounts(): Flow<Map<String, Int>> = flowOf(reserved.associate { it.id to 1 })

    override suspend fun segments(
        textId: String,
        kind: SegmentKind,
    ): List<TextSegmentRecord> {
        reads++
        if (cancelReads) throw CancellationException("la lectura se canceló")
        check(!failReads) { "la biblioteca no abre" }
        return listOfNotNull(chunks[textId]?.takeIf { it.kind == kind })
    }
}

/** Un puerto que el perfil no debería tocar aquí: cualquier llamada falla y dice cuál fue. */
private inline fun <reified T : Any> refused(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test del perfil no lo espera") } as T
