package app.lectio.feature.drills

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.domain.DeviceContext
import app.lectio.domain.DrillRepository
import app.lectio.domain.FinishedDrillRun
import app.lectio.domain.IdSource
import app.lectio.domain.RecordDrillRun
import app.lectio.domain.SessionRepository
import app.lectio.domain.SessionWriteRules
import app.lectio.domain.SettingsRepository
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillPassResult
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.stimulus.AnswerFormat
import app.lectio.engine.drills.stimulus.AnswerSpec
import app.lectio.engine.drills.stimulus.WordPool
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Lo que comparten los tests de los ejercicios: palabras, un móvil, pasadas del motor de verdad y dobles. */
object DrillFixtures {
    const val FRAME_NANOS = 16_666_666L

    val WORDS = WordPool(
        "es-prueba-ejercicios-v1",
        (
            "sol mar luz pan voz red pez paz ley rey mes fin gas sal sur col mil cal bar ojo oro uva ave " +
                "casa mesa silla perro gato libro mano lado vida agua tren nube hoja rosa lago piso roca pato " +
                "lobo nido caja vaso copa mapa nota idea cena hilo foco dedo cama boca paso nave peso vino " +
                "árbol mujer calle papel noche playa campo fuego tarde carta plaza verde cielo fruta perla " +
                "pluma barco ruido suelo madre padre tigre joven fecha banco puerta camino jardín ventana " +
                "ciudad bosque tiempo cuerpo pueblo sonido orilla música montaña escuela familia palabra"
            ).split(" "),
    )

    /** Un móvil de 1080 px a 420 ppp y 35 cm, como el de los tests del motor. */
    val PHONE = FieldGeometry(
        pxPerMm = FieldGeometry.pxPerMmFromDpi(420.0),
        eyeDistanceCm = 35.0,
        widthPx = 1_080,
        marginPx = 24,
        charWidthPx = 40.0,
    )

    val DEVICE =
        DeviceContext(deviceModel = "test", appVersionCode = 1, displayRefreshHz = 60f, powerSaveActive = false)

    val CLOCK: Clock = Clock.fixed(Instant.ofEpochSecond(1_000), ZoneOffset.UTC)

    /** Una pasada de [type] contestada por [answer], con cada ensayo presentado con vsync perfecto. */
    fun pass(
        type: DrillType,
        level: Int = 1,
        seed: Long = 20_260_923L,
        answer: (DrillTrial) -> String? = { it.answer.expected },
    ): DrillPassResult {
        val pass = DrillPass(DrillConfig.defaultFor(type, level, PHONE), seed, WORDS, FRAME_NANOS)
        var now = START
        while (true) {
            val trial = pass.nextTrial() ?: break
            val run = trial.newRun()
            while (run.onFrame(now) >= 0) now += FRAME_NANOS
            pass.submit(trial, run.evaluate(), answer(trial), RESPONSE_MILLIS)
        }
        return pass.result()
    }

    /** [pass] guardada como pasada libre terminada en el segundo [second]. */
    suspend fun saved(
        pass: DrillPassResult,
        second: Long,
        drills: FakeDrills = FakeDrills(),
    ): DrillResultRecord {
        val clock = Clock.fixed(Instant.ofEpochSecond(second), ZoneOffset.UTC)
        val record = RecordDrillRun(drills, untouched(), IdSource { "r$second" }, clock)
        return checkNotNull(record(FinishedDrillRun(pass, Instant.ofEpochSecond(second - 1), 1L, DEVICE)))
    }

    /**
     * Una sesión completa ([SessionPlanKind.FULL]) abierta en [startedAt], como la escribe
     * `StartTrainingSession`: la fila de la sesión de un ejercicio en una sesión con plan. [endedAt] la da
     * por cerrada.
     */
    fun session(
        id: String,
        startedAt: Instant = CLOCK.instant(),
        endedAt: Instant? = null,
    ) = SessionRecord(
        id = id, profileId = "local", startedAt = startedAt, endedAt = endedAt,
        mode = ReadingMode.ADAPTIVE, textId = null, segmentId = null, levelId = 1,
        plannedBy = SessionOrigin.LEVEL_PROGRAM, role = "STANDARD", experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "inflesz_v1",
        wordsPresented = 0, charsPresented = 0, syllablesPresented = 0, activeMillis = 0L, nominalWpm = 260,
        nominalMillis = 0L, achievedWpm = 0.0, comprehension = null, comprehensionCorrected = null,
        effectiveWpm = null, scoreFormulaId = "NONE", retentionImmediate = null, backtrackCount = 0,
        pauseCount = 0, speedAdjustCount = 0, completed = false, timingValid = true, extractionQualityLow = false,
        powerSaveActive = false, excludedFromAnalysis = true, timingJitterP95Nanos = 0L, displayRefreshHz = 60f,
        deviceModel = "test", appVersionCode = VERSION,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
        planKind = SessionPlanKind.FULL,
    )

    /** Una respuesta equivocada: la que daría quien se confunde. */
    fun wrong(answer: AnswerSpec): String = when (answer.format) {
        AnswerFormat.CHOICE, AnswerFormat.POSITION -> answer.options.first { it != answer.expected }
        AnswerFormat.TYPED -> answer.expected.dropLast(1)
        AnswerFormat.MULTI_CHOICE -> answer.options.first { it !in answer.expected.split(AnswerSpec.SEPARATOR) }
    }

    const val START = 5_000_000_000L

    /** La versión de la app con que se abren las sesiones de [session] y la que los tests dan por instalada. */
    const val VERSION = 1
    private const val RESPONSE_MILLIS = 700L
}

/** Los ejercicios en memoria, con la semántica del puerto y la misma regla de escritura que Room. */
class FakeDrills(private val sessions: FakeSessions? = null) : DrillRepository {
    private val results = MutableStateFlow<List<DrillResultRecord>>(emptyList())
    val trials = mutableListOf<DrillTrialRecord>()
    val blocks = mutableListOf<BlockRecord>()

    val all: List<DrillResultRecord> get() = results.value

    override suspend fun saveRun(
        result: DrillResultRecord,
        trials: List<DrillTrialRecord>,
        block: BlockRecord?,
        step: SessionStepRecord?,
    ): Boolean {
        SessionWriteRules.requireDrillRun(result, trials, block, step)
        if (step != null) {
            val stored = checkNotNull(sessions?.step(step.sessionId, step.stepIndex)) { "el paso no existe" }
            if (stored.status != StepStatus.PENDING) return false
            sessions?.updateStep(step)
        }
        block?.let { blocks += it }
        results.value += result
        this.trials += trials
        return true
    }

    override suspend fun get(id: String): DrillResultRecord? = results.value.firstOrNull { it.id == id }

    override suspend fun history(type: DrillType): List<DrillResultRecord> =
        results.value.filter { it.drillType == type }.sortedBy { it.completedAt }

    override fun observeHistory(type: DrillType): Flow<List<DrillResultRecord>> =
        results.map { all -> all.filter { it.drillType == type }.sortedBy { it.completedAt } }

    override suspend fun ofSession(sessionId: String): List<DrillResultRecord> =
        results.value.filter { it.sessionId == sessionId }

    override suspend fun trialsOf(resultId: String): List<DrillTrialRecord> = trials.filter {
        it.drillResultId == resultId
    }
}

/**
 * Las sesiones y sus pasos, lo único de [SessionRepository] que tocan los ejercicios y el calentamiento.
 *
 * Cada sesión que nombran los [steps] está **abierta** desde el instante del reloj de los tests, con la
 * versión de la app [DrillFixtures.VERSION], salvo que [sessions] diga otra cosa. [openBefore] sigue la
 * regla de actividad de docs/10 §103 (b+d, precisada en la fase 6), como Room y los dobles del dominio y del
 * lector: la última actividad es el mayor de su comienzo, el cierre de sus fragmentos y el final de sus
 * pasos. [close] guarda la fila cerrada, como el puerto, y
 * [closes] cuenta las que estaban abiertas.
 */
class FakeSessions(
    steps: List<SessionStepRecord> = emptyList(),
    sessions: List<SessionRecord> = steps.map { it.sessionId }.distinct().map { DrillFixtures.session(it) },
) : SessionRepository by untouched<SessionRepository>() {
    val steps: MutableMap<Pair<String, Int>, SessionStepRecord> =
        steps.associateBy { it.sessionId to it.stepIndex }.toMutableMap()

    val sessions: MutableMap<String, SessionRecord> = sessions.associateBy { it.id }.toMutableMap()

    /** Los fragmentos guardados, para la actividad de [openBefore]; los escribe quien los necesite. */
    val blocks = mutableListOf<BlockRecord>()

    var closes = 0
        private set

    override suspend fun get(id: String): SessionRecord? = sessions[id]

    override suspend fun openBefore(before: Instant): List<SessionRecord> =
        sessions.values.filter { it.isOpen && lastActivity(it).isBefore(before) }

    override suspend fun openWithOtherVersion(appVersionCode: Int): List<SessionRecord> =
        sessions.values.filter { it.isOpen && it.appVersionCode != appVersionCode }

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        steps.values.filter { it.sessionId == sessionId }.sortedBy { it.stepIndex }

    override suspend fun close(
        closed: SessionRecord,
        addToTotals: Boolean,
    ): Boolean {
        val wasOpen = sessions[closed.id]?.isOpen == true
        sessions[closed.id] = closed
        if (wasOpen) closes++
        return wasOpen
    }

    /** El mayor de su comienzo, el cierre de sus fragmentos y el final de sus pasos (docs/10 §103). */
    private fun lastActivity(session: SessionRecord): Instant = (
        listOf(session.startedAt) +
            blocks.filter { it.sessionId == session.id }.map { it.endedAt } +
            steps.values.filter { it.sessionId == session.id }.mapNotNull { it.completedAt }
        ).max()

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = steps[sessionId to stepIndex]

    override suspend fun updateStep(step: SessionStepRecord) {
        checkNotNull(steps[step.sessionId to step.stepIndex]) { "el paso no existe" }
        steps[step.sessionId to step.stepIndex] = step
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = blocks.filter { it.sessionId == sessionId }
}

class FakeSettings(initial: UserPreferences = UserPreferences()) : SettingsRepository {
    private val state = MutableStateFlow(initial)

    override val preferences: Flow<UserPreferences> = state

    val current: UserPreferences get() = state.value

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
        state.value = transform(state.value)
    }
}

/** Un puerto que falla si se usa: lo que el test no espera que se toque. */
inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: los ejercicios no lo usan") } as T
