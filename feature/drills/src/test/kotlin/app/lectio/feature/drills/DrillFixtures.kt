package app.lectio.feature.drills

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.DrillType
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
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

    /** Una respuesta equivocada: la que daría quien se confunde. */
    fun wrong(answer: AnswerSpec): String = when (answer.format) {
        AnswerFormat.CHOICE, AnswerFormat.POSITION -> answer.options.first { it != answer.expected }
        AnswerFormat.TYPED -> answer.expected.dropLast(1)
        AnswerFormat.MULTI_CHOICE -> answer.options.first { it !in answer.expected.split(AnswerSpec.SEPARATOR) }
    }

    const val START = 5_000_000_000L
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

/** Los pasos de las sesiones, lo único de [SessionRepository] que tocan los ejercicios y el calentamiento. */
class FakeSessions(
    steps: List<SessionStepRecord> = emptyList(),
) : SessionRepository by untouched<SessionRepository>() {
    val steps: MutableMap<Pair<String, Int>, SessionStepRecord> =
        steps.associateBy { it.sessionId to it.stepIndex }.toMutableMap()

    override suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepRecord? = steps[sessionId to stepIndex]

    override suspend fun updateStep(step: SessionStepRecord) {
        checkNotNull(steps[step.sessionId to step.stepIndex]) { "el paso no existe" }
        steps[step.sessionId to step.stepIndex] = step
    }

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> = emptyList()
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
