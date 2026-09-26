package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.entity.AnswerEntity
import app.lectio.core.database.entity.QuestionEntity
import app.lectio.core.database.entity.QuestionSetEntity
import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QualityTier
import app.lectio.core.model.QuestionType
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.TextGenre
import app.lectio.core.model.UserPreferences
import app.lectio.engine.metrics.RetentionWindows
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Las dos consultas del panel sobre Room (docs/07 §8, fase 7).
 *
 * Lo que **solo** se puede comprobar aquí, y es la razón de que este test exista además de los del
 * dominio:
 * - Que `observeSteps` traiga **todos** los pasos y no solo los que leen: sin los pasos `TEST`, el panel
 *   no sabe cuántos ítems midieron una lectura (G51) ni cuántas retenciones se pidieron, que es el
 *   denominador de docs/07 §8.2.
 * - Que la consulta de las respuestas con instante **deje fuera la trampa** (docs/06 §3.1) y **filtre por
 *   ventana**: si se colara la trampa, la comprensión de una retención saldría con un ítem de más; si no
 *   filtrara, una respuesta de 24 h entraría en la curva de los diez minutos con el retraso equivocado.
 * - Que `answeredAt` viaje: es de donde sale el retraso de las dos ventanas sin cita, y una fila anterior
 *   a la v7 lo trae nulo, que es «sin plazo conocido» y no un cero.
 * - Que el `JOIN` con `question` y el orden por conjunto y `orderIndex` compilen y devuelvan lo que dicen.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomDashboardRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var repo: RoomDashboardRepository

    private val leido = Instant.parse("2026-09-25T18:00:00Z")

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        repo = RoomDashboardRepository(db.dashboardDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun traeTodosLosPasosTambienLosQueNoLeen() = runTest {
        guardaSesion()

        val pasos = repo.observeSteps().first()

        pasos.map { it.stepIndex } shouldContainExactly listOf(0, 1)
        pasos.first { it.stepIndex == 1 }.kind shouldBe BlockKind.TEST
        // el paso de preguntas es el que dice cuántos ítems midieron la lectura (G51)
        pasos.first { it.stepIndex == 1 }.questionCount shouldBe 4
    }

    @Test
    fun lasRespuestasConInstanteDejanFueraLaTrampa() = runTest {
        guardaSesion()
        guardaPreguntas(trampa = true)
        guardaRespuestas(DelayBucket.IMMEDIATE, aciertos = 4, conTrampa = true)

        val respuestas = repo.observeUnscheduledRetentionAnswers().first()

        // cuatro que puntúan; la trampa acertada no está, porque no mide comprensión
        respuestas.size shouldBe 4
        respuestas.forEach { it.isCorrect shouldBe true }
    }

    @Test
    fun soloVienenLasVentanasSinCitaConSuInstante() = runTest {
        guardaSesion()
        guardaPreguntas()
        guardaRespuestas(DelayBucket.IMMEDIATE, aciertos = 4)
        guardaRespuestas(DelayBucket.MIN_10, aciertos = 2, desfase = 600_000)
        guardaRespuestas(DelayBucket.HOURS_24, aciertos = 2, desfase = 86_400_000)

        val respuestas = repo.observeUnscheduledRetentionAnswers().first()

        respuestas.map { it.delayBucket }.distinct().sortedBy { it.ordinal } shouldContainExactly
            listOf(DelayBucket.IMMEDIATE, DelayBucket.MIN_10)
        // el orden de la consulta no separa por ventana: se busca la de la inmediata a propósito
        respuestas.first { it.delayBucket == DelayBucket.IMMEDIATE }.answeredAt shouldBe leido.plusMillis(1_000)
        respuestas.all { it.stepIndex == 0 } shouldBe true
    }

    /**
     * El **contrato** y no la lista literal: la consulta pide las ventanas que no son una cita, que son
     * exactamente las que `RetentionWindows` deja sin nominal (docs/06 §7). Escrito contra el dueño de esa
     * distinción, el día que `DelayBucket` traiga una ventana nueva —o que una pase a ser una cita— este
     * test lo dice; con la lista copiada aquí, la curva de docs/07 §8.2 se quedaría callada con una
     * ventana de menos o con una cuyo retraso no se puede calcular desde `answer`.
     */
    @Test
    fun vienenLasVentanasSinNominalYSoloEsas() = runTest {
        guardaSesion()
        guardaPreguntas()
        DelayBucket.entries.forEach { bucket -> guardaRespuestas(bucket, aciertos = 1) }

        val ventanas = repo.observeUnscheduledRetentionAnswers().first()
            .map { it.delayBucket }
            .distinct()
            .sortedBy { it.ordinal }

        ventanas shouldContainExactly DelayBucket.entries.filter { RetentionWindows.nominalOf(it) == null }
    }

    @Test
    fun unaRespuestaSinAnsweredAtVieneConNuloQueNoEsUnCero() = runTest {
        guardaSesion()
        guardaPreguntas()
        guardaRespuestas(DelayBucket.IMMEDIATE, aciertos = 1, instante = null)

        repo.observeUnscheduledRetentionAnswers().first().single().answeredAt.shouldBeNull()
    }

    @Test
    fun sinRespuestasLaConsultaNoDevuelveNadaEnVezDeFallar() = runTest {
        guardaSesion()

        repo.observeUnscheduledRetentionAnswers().first().shouldBeEmpty()
    }

    // --- filas de prueba ---

    private suspend fun guardaSesion() {
        val sesion = session("s1")
        db.sessionDao().insertWithSteps(
            sesion.toEntity(),
            listOf(lectura(sesion).toEntity(), preguntas(sesion).toEntity()),
        )
    }

    private suspend fun guardaPreguntas(trampa: Boolean = false) {
        val items = (0 until ITEMS).map { i -> question("q$i", i, esTrampa = false) } +
            if (trampa) listOf(question("qt", ITEMS, esTrampa = true)) else emptyList()
        db.questionDao().upsert(
            QuestionSetEntity(
                id = SET,
                segmentId = null,
                segmentHash = "h1",
                generatorId = "LOCAL_HEURISTIC",
                generatorVersion = "1",
                qualityTier = QualityTier.C,
                variant = null,
                createdAt = leido,
                language = "es",
            ),
            items,
        )
    }

    private suspend fun guardaRespuestas(
        bucket: DelayBucket,
        aciertos: Int,
        desfase: Long = 0L,
        conTrampa: Boolean = false,
        instante: Instant? = leido.plusMillis(1_000),
    ) {
        val respuestas = (0 until aciertos).map { i ->
            answer("q$i", bucket, instante?.plusMillis(desfase))
        } + if (conTrampa) listOf(answer("qt", bucket, instante?.plusMillis(desfase))) else emptyList()
        db.answerDao().insertAnswers(respuestas)
    }

    private fun answer(
        questionId: String,
        bucket: DelayBucket,
        instante: Instant?,
    ) = AnswerEntity(
        sessionId = "s1",
        blockId = null,
        questionId = questionId,
        selectedIndex = 0,
        isCorrect = true,
        responseMillis = 1_000,
        confidence = null,
        delayBucket = bucket,
        stepIndex = 0,
        answeredAt = instante,
    )

    private fun question(
        id: String,
        orderIndex: Int,
        esTrampa: Boolean,
    ) = QuestionEntity(
        id = id,
        questionSetId = SET,
        orderIndex = orderIndex,
        type = QuestionType.LITERAL,
        stem = "¿…?",
        options = listOf("a", "b", "c", "d"),
        correctIndex = 0,
        optionCount = 4,
        sourceCharStart = null,
        sourceCharEnd = null,
        isTrap = esTrampa,
        discriminationHint = null,
    )

    /** El paso de lectura: una sesión con plan, para que su paso 0 no sea el espejo de la sesión. */
    private fun lectura(session: SessionRecord) = SessionStepRecord(
        sessionId = session.id,
        stepIndex = 0,
        kind = BlockKind.RSVP,
        mode = ReadingMode.RSVP,
        status = StepStatus.DONE,
        textId = "t1",
        segmentId = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "d1",
        targetWpm = 400,
        config = session.config,
        startedAt = leido.minusSeconds(60),
        completedAt = leido,
        completed = true,
        wordsPresented = 400,
        nominalWpm = 400,
        achievedWpm = 400.0,
        excludedFromAnalysis = false,
        comprehension = 0.75,
        comprehensionCorrected = 0.667,
        effectiveWpm = 266.8,
    )

    private fun preguntas(session: SessionRecord) = SessionStepRecord(
        sessionId = session.id,
        stepIndex = 1,
        kind = BlockKind.TEST,
        mode = ReadingMode.COMPREHENSION_TEST,
        status = StepStatus.DONE,
        aboutStepIndex = 0,
        delayBucket = DelayBucket.IMMEDIATE,
        questionCount = ITEMS,
        config = session.config,
    )

    private fun session(id: String) = SessionRecord(
        id = id,
        profileId = "local",
        startedAt = leido.minusSeconds(120),
        endedAt = leido,
        mode = ReadingMode.ADAPTIVE,
        textId = null,
        segmentId = null,
        levelId = 1,
        plannedBy = SessionOrigin.LEVEL_PROGRAM,
        role = SessionRole.STANDARD.name,
        experimentRunId = null,
        experimentArm = null,
        textGenre = TextGenre.DIVULGACION,
        textDifficultyScore = 0.5,
        difficultyFormulaId = "d1",
        wordsPresented = 400,
        charsPresented = 2_000,
        syllablesPresented = 900,
        activeMillis = 60_000,
        nominalWpm = 400,
        nominalMillis = 60_000,
        achievedWpm = 400.0,
        comprehension = null,
        comprehensionCorrected = null,
        effectiveWpm = null,
        scoreFormulaId = "NONE",
        retentionImmediate = null,
        backtrackCount = 0,
        pauseCount = 0,
        speedAdjustCount = 0,
        completed = true,
        timingValid = true,
        extractionQualityLow = false,
        powerSaveActive = false,
        excludedFromAnalysis = false,
        timingJitterP95Nanos = 0,
        displayRefreshHz = 60f,
        deviceModel = "test",
        appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null),
        planKind = SessionPlanKind.FULL,
    )

    private companion object {
        const val SET = "set1"
        const val ITEMS = 4
    }
}
