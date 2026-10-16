package app.lectio.feature.experiments

import androidx.lifecycle.SavedStateHandle
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.ClaimExperimentSlot
import app.lectio.domain.CuratedSource
import app.lectio.domain.ExperimentRepository
import app.lectio.domain.ExperimentWriteOutcome
import app.lectio.domain.FatigueRepository
import app.lectio.domain.IdSource
import app.lectio.domain.PlanExperimentSession
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.StartExperimentSession
import app.lectio.domain.TextRepository
import app.lectio.engine.tokenizer.SpanishProfile
import app.lectio.qgen.api.GeneratedQuestion
import app.lectio.qgen.api.GeneratedQuestionSet
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * El informe de un experimento **con los casos de uso de verdad** (`PlanExperimentSession` y
 * `StartExperimentSession`) sobre puertos de mentira: un experimento de B recién preregistrado, sus 24
 * plazas sin cumplir y una biblioteca donde el texto y el trozo de cada plaza existen y tienen una
 * variante curada de calidad A sin usar.
 *
 * **Por qué el plan es el de verdad y no uno de mentira**: lo que el test comprueba es el cable entero
 * —de la tarjeta al caso de uso y de su respuesta a la navegación—, y un plan inventado dejaría fuera la
 * mitad que decide qué plaza toca. `RunSamples.readyPlan` sirve para el mapeo, que es otra cosa.
 */
internal class RunStartRig(record: ExperimentRunRecord = ExperimentSamples.run()) {
    val experiments = FakeExperiments(record, ExperimentSamples.slots(runId = record.id, done = 0))
    val sessions = FakeSessions()
    private val texts = CuratedLibrary()
    private val settings = FixedSettings()
    private val curated = OneUnusedVariant()
    private val runId = record.id

    fun viewModel(): RunViewModel {
        val clock = Clock.fixed(ExperimentSamples.AT, ZoneOffset.UTC)
        val claim = ClaimExperimentSlot(sessions, experiments)
        return RunViewModel(
            savedState = SavedStateHandle(mapOf("runId" to runId)),
            experiments = experiments,
            sessions = sessions,
            // ninguna lectura declaró su fatiga: la fila de fatiga del informe se queda sin valores, que
            // es lo que pasa en una plaza que se abandona antes del resumen
            fatigue = NoFatigue(),
            planExperiment = PlanExperimentSession(
                texts,
                sessions,
                settings,
                experiments,
                curated,
                SpanishProfile(),
                SeedSource { SEED },
            ),
            startExperiment = StartExperimentSession(sessions, experiments, claim, clock, IdSource { NEW_SESSION }),
            clock = clock,
        )
    }

    companion object {
        /** El identificador que le toca a la sesión que se escribe: el arnés reparte uno solo. */
        const val NEW_SESSION = "sesion-nueva"

        /** La sesión que gana la carrera por la plaza en el caso de `SlotTaken`. */
        const val OTHER_SESSION = "sesion-de-otro"

        private const val SEED = 7L
    }
}

/**
 * Las filas de un experimento en memoria. Lo único que decide es lo que decide la base: una plaza
 * cumplida **no se reasigna** (`ALREADY_DONE`), que es la garantía atómica en la que se apoya
 * `StartExperimentSession`.
 */
internal class FakeExperiments(
    private val record: ExperimentRunRecord,
    slots: List<ExperimentSlotRecord>,
) : ExperimentRepository {
    var slots: List<ExperimentSlotRecord> = slots
        private set

    /** Otra lectura cumple la plaza [sessionIndex], como la sesión que gana la carrera. */
    fun fill(
        sessionIndex: Int,
        sessionId: String,
    ) {
        slots = slots.map { if (it.sessionIndex == sessionIndex) it.copy(sessionId = sessionId) else it }
    }

    override suspend fun preregister(
        run: ExperimentRunRecord,
        slots: List<ExperimentSlotRecord>,
    ): Boolean = error("el informe no preregistra nada")

    override suspend fun run(id: String): ExperimentRunRecord? = record.takeIf { it.id == id }

    override suspend fun runInProgress(): ExperimentRunRecord? = record.takeIf { it.endedAt == null }

    override fun observeRuns(): Flow<List<ExperimentRunRecord>> = flowOf(listOf(record))

    override suspend fun slotsOf(runId: String): List<ExperimentSlotRecord> = slots.filter { it.runId == runId }

    override suspend fun nextSlot(runId: String): ExperimentSlotRecord? =
        slotsOf(runId).firstOrNull { it.sessionId == null }

    override suspend fun linkSession(
        slotId: String,
        sessionId: String,
    ): ExperimentWriteOutcome {
        val slot = slots.first { it.id == slotId }
        if (slot.sessionId != null) return ExperimentWriteOutcome.ALREADY_DONE
        fill(slot.sessionIndex, sessionId)
        return ExperimentWriteOutcome.APPLIED
    }

    override suspend fun reservedSegmentIds(): List<String> = slots.filter { it.sessionId == null }.map { it.segmentId }

    override suspend fun finish(
        runId: String,
        endedAt: Instant,
    ): ExperimentWriteOutcome = error("el arnés no cierra el experimento")

    override suspend fun setConclusion(
        runId: String,
        text: String,
    ): ExperimentWriteOutcome = error("el arnés no escribe conclusiones")
}

/**
 * Las sesiones que se escriben, tal cual: es lo que el test mira para saber qué se guardó.
 *
 * Los fragmentos los lee el informe para el periodo de fotograma medido (`blocksOf`): [blocks] dice los de
 * cada sesión, vacío si no se pone nada, y [blocksAsked] apunta de qué sesiones se pidieron, que es lo que
 * prueba que el informe los recibe.
 */
internal class FakeSessions : SessionRepository by untouched<SessionRepository>() {
    val created = mutableListOf<Pair<SessionRecord, List<SessionStepRecord>>>()
    val blocks = mutableMapOf<String, List<BlockRecord>>()
    val blocksAsked = mutableListOf<String>()

    override suspend fun get(id: String): SessionRecord? = created.firstOrNull { it.first.id == id }?.first

    override suspend fun stepsOf(sessionId: String): List<SessionStepRecord> =
        created.firstOrNull { it.first.id == sessionId }?.second.orEmpty()

    override suspend fun blocksOf(sessionId: String): List<BlockRecord> {
        blocksAsked += sessionId
        return blocks[sessionId].orEmpty()
    }

    override suspend fun createWithSteps(
        session: SessionRecord,
        steps: List<SessionStepRecord>,
    ) {
        created += session to steps
    }
}

/** Ninguna sesión declaró su fatiga visual: `null` es «no se preguntó», y no un cero. */
private class NoFatigue : FatigueRepository by untouched<FatigueRepository>() {
    override suspend fun get(sessionId: String): FatigueReportRecord? = null
}

/** El texto y el trozo que cada plaza reserva, con los identificadores que `slots` les pone. */
private class CuratedLibrary : TextRepository by untouched<TextRepository>() {
    override suspend fun get(id: String): TextRecord? = indexOf(id)?.let { ExperimentSamples.text(it) }

    override suspend fun segment(id: String): TextSegmentRecord? = indexOf(id)?.let { ExperimentSamples.segment(it) }

    /** «texto-3» y «trozo-3» son la plaza 3: el número es lo único que hay que sacar. */
    private fun indexOf(id: String): Int? = id.substringAfterLast('-').toIntOrNull()
}

private class FixedSettings : SettingsRepository {
    override val preferences: Flow<UserPreferences> = flowOf(UserPreferences())

    override suspend fun update(transform: (UserPreferences) -> UserPreferences) = error("no se escriben ajustes")
}

/** A cada trozo le queda una variante de calidad A sin usar: sin ella el plan no podría medir (regla 8). */
private class OneUnusedVariant : CuratedSource {
    override suspend fun find(segment: TextSegmentRecord): GeneratedQuestionSet = questionSet(segment)

    override suspend fun findUnused(segment: TextSegmentRecord): GeneratedQuestionSet = questionSet(segment)

    private fun questionSet(segment: TextSegmentRecord) = GeneratedQuestionSet(
        segmentHash = segment.contentHash,
        generatorId = "curated",
        generatorVersion = "1",
        qualityTier = QualityTier.A,
        language = "es",
        questions = listOf(
            GeneratedQuestion(
                type = QuestionType.MAIN_IDEA,
                stem = "¿De qué habla el texto?",
                options = listOf("De lo que dice", "De otra cosa"),
                correctIndex = 0,
            ),
        ),
        variant = "A",
    )
}

/** Un puerto que el informe no debería tocar aquí: cualquier llamada falla y dice cuál fue. */
internal inline fun <reified T : Any> untouched(): T = Proxy.newProxyInstance(
    T::class.java.classLoader,
    arrayOf(T::class.java),
) { _, method, _ -> error("${T::class.simpleName}.${method.name}: el test no lo espera") } as T
