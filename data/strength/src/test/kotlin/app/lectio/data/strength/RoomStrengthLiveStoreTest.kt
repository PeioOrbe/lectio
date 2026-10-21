package app.lectio.data.strength

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.StrengthDatabase
import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.CaptureFormat
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.domain.strength.FilePassWrite
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Lo que escribe la sesión en vivo sobre una `strength.db` de verdad (capa D, G816), por los traductores de
 * `StrengthMappers`: una serie cerrada vuelve igual con sus reps y sus dudas, y pone el analizador de la sesión solo la
 * primera vez (G779); una que falla no deja nada a medias; las dudas pendientes se leen, se contestan y se cierran sin
 * contestar; «poco fiable» y el registro definitivo tocan su columna y nada más, sin pisar el analizador que había. Y
 * los pesos corporales, todos. De la revisión de la fase: una respuesta no borra el clip de su serie (L1-1), y el
 * analizador se apunta en cuanto llega, sin series (L2-9). Las consultas en sí las prueba `StrengthDaoTest`, en
 * `:core:database`. Y, desde la capa C, la pasada del fichero: entera o nada, y sin pisar lo que alguien contestó.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomStrengthLiveStoreTest {
    private lateinit var db: StrengthDatabase
    private lateinit var sessions: RoomStrengthSessions
    private lateinit var live: RoomStrengthLiveStore

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java).allowMainThreadQueries().build()
        sessions = RoomStrengthSessions(db.strengthDao())
        live = RoomStrengthLiveStore(db.strengthDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun unaSerieCerradaVuelveIgualConSusRepsYSusDudasYElAnalizadorEsElDeLaPrimera() = runTest {
        val open = session("s1", at(0))
        sessions.create(open)
        val first = set("s1", 0)
        val doubts = listOf(doubt("d1", first, DoubtKind.EXERCISE), doubt("d2", first, DoubtKind.REPS))

        live.closeSet(first, reps(first, 5), doubts, ANALYZER, THRESHOLDS)

        live.setsOf("s1") shouldContainExactly listOf(first)
        live.repsOf(first.id) shouldContainExactly reps(first, 5)
        live.pendingDoubts("s1") shouldContainExactly doubts
        sessions.session("s1") shouldBe open.copy(analyzerId = ANALYZER, analyzerThresholdsHash = THRESHOLDS)

        val second = set("s1", 1)
        live.closeSet(second, reps(second, 3), emptyList(), "replay/16592c4a17e2", "replay")

        live.setsOf("s1") shouldContainExactly listOf(first, second)
        withClue("el analizador de la primera se queda: es el de todas las series que hay (G779)") {
            sessions.session("s1") shouldBe open.copy(analyzerId = ANALYZER, analyzerThresholdsHash = THRESHOLDS)
        }
    }

    @Test
    fun unaSerieQueNoSePuedeEscribirNoDejaNadaAMedias() = runTest {
        sessions.create(session("s1", at(0)))
        val set = set("s1", 0)
        val taken = doubt("d1", set, DoubtKind.REPS)
        live.insertDoubt(taken)

        withClue("la duda choca con una que ya está: ni la serie ni sus reps, ya escritas, se quedan") {
            shouldThrow<SQLiteConstraintException> {
                live.closeSet(set, reps(set, 5), listOf(doubt("d1", set, DoubtKind.LOAD)), ANALYZER, THRESHOLDS)
            }
            live.setsOf("s1").shouldBeEmpty()
            live.repsOf(set.id).shouldBeEmpty()
            live.pendingDoubts("s1") shouldContainExactly listOf(taken)
            sessions.session("s1")?.analyzerId shouldBe null
        }
        withClue("con la duda bien, entra entera") {
            val load = doubt("d2", set, DoubtKind.LOAD)
            live.closeSet(set, reps(set, 5), listOf(load), ANALYZER, THRESHOLDS)
            live.setsOf("s1") shouldContainExactly listOf(set)
            live.pendingDoubts("s1") shouldContainExactly listOf(taken, load)
        }
    }

    /**
     * Una respuesta: lo que cambia de la serie, con el origen nuevo; la duda, contestada. Las que quedan sin contestar
     * se cierran como `UNANSWERED` al final, y las sesiones con alguna pendiente salen cada una una vez, por su
     * comienzo.
     */
    @Test
    fun lasDudasSeContestanSeCierranSinContestarYDicenDeQueSesionesSon() = runTest {
        sessions.create(session("lunes", at(0)))
        sessions.create(session("martes", at(DAY)))
        val monday = set("lunes", 0)
        val tuesday = set("martes", 0)
        val repsDoubt = doubt("d1", tuesday, DoubtKind.REPS)
        val loadDoubt = doubt("d2", tuesday, DoubtKind.LOAD)
        live.closeSet(monday, reps(monday, 5), listOf(doubt("d0", monday, DoubtKind.REPS)), ANALYZER, THRESHOLDS)
        live.closeSet(tuesday, reps(tuesday, 5), listOf(repsDoubt, loadDoubt), ANALYZER, THRESHOLDS)

        live.sessionsWithPendingDoubts() shouldContainExactly listOf("lunes", "martes")

        val corrected = tuesday.copy(repCount = 6, repCountOrigin = FieldOrigin.CORRECTED)
        val answered = repsDoubt.copy(
            answer = StrengthDoubtValues.encodeReps(6),
            outcome = DoubtOutcome.CORRECTED,
            askedAt = at(DAY + 60),
            answeredAt = at(DAY + 75),
        )
        live.updateSet(corrected)
        live.updateDoubt(answered)

        live.setsOf("martes") shouldContainExactly listOf(corrected)
        withClue("sus reps no se tocan") { live.repsOf(tuesday.id) shouldContainExactly reps(tuesday, 5) }
        live.pendingDoubts("martes") shouldContainExactly listOf(loadDoubt)

        live.closePendingDoubts("martes") shouldBe 1

        live.pendingDoubts("martes").shouldBeEmpty()
        db.strengthDao().doubtsOf("martes").map { it.toRecord() } shouldContainExactly
            listOf(loadDoubt.copy(outcome = DoubtOutcome.UNANSWERED), answered)
        withClue("la otra sesión sigue con la suya, y cerrar otra vez no cierra nada") {
            live.sessionsWithPendingDoubts() shouldContainExactly listOf("lunes")
            live.closePendingDoubts("martes") shouldBe 0
        }
    }

    /**
     * Una respuesta que llega después de que la pasada de las definitivas guardara el clip de la serie no lo borra
     * (L1-1): la serie que trae es la copia en memoria de la sesión en vivo, que nació sin clip, y solo se escribe lo
     * que puede cambiar una respuesta. Trae además otros instantes y otras confianzas, que tampoco se escriben.
     */
    @Test
    fun unaRespuestaDespuesDeGuardarElClipNoLoBorra() = runTest {
        sessions.create(session("s1", at(0)))
        val closed = set("s1", 0)
        live.closeSet(closed, reps(closed, 5), emptyList(), ANALYZER, THRESHOLDS)
        db.strengthDao().setClip(closed.id, "20261017_180000-serie-01.mp4", "ab".repeat(32)) shouldBe 1

        live.updateSet(
            closed.copy(
                repCount = 6,
                repCountOrigin = FieldOrigin.CORRECTED,
                startMicros = closed.startMicros + 1,
                repCountConfidence = 0.01,
            ),
        )

        live.setsOf("s1") shouldContainExactly listOf(
            closed.copy(
                repCount = 6,
                repCountOrigin = FieldOrigin.CORRECTED,
                clipName = "20261017_180000-serie-01.mp4",
                clipSha256 = "ab".repeat(32),
            ),
        )
        withClue("una serie que no está no se crea") {
            live.updateSet(set("s1", 1))
            live.setsOf("s1").map { it.id } shouldContainExactly listOf(closed.id)
        }
    }

    /**
     * Una respuesta de la carga y su tramo arrastrado (capa C2a) van juntos por `updateSets`, como `updateSet` cada uno
     * —lo que cambia una respuesta, y nada más—, y una serie arrastrada (`CARRIED`) va y vuelve por los traductores.
     */
    @Test
    fun unaRespuestaYSuTramoVanJuntosYUnaArrastradaVuelveIgual() = runTest {
        sessions.create(session("s1", at(0)))
        val root = set("s1", 0).copy(loadKg = null, loadOrigin = LoadOrigin.UNMEASURED)
        val carried = set("s1", 1).copy(loadKg = null, loadOrigin = LoadOrigin.CARRIED, loadConfidence = 0.99)
        live.closeSet(root, reps(root, 5), emptyList(), ANALYZER, THRESHOLDS)
        live.closeSet(carried, reps(carried, 5), emptyList(), ANALYZER, THRESHOLDS)
        live.setsOf("s1") shouldContainExactly listOf(root, carried)

        live.updateSets(
            listOf(
                root.copy(loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED),
                carried.copy(loadKg = 80.0, repCountConfidence = 0.01),
            ),
        )

        // La arrastrada sigue arrastrada, con la carga de su raíz; la confianza de sus reps no la cambia una respuesta.
        live.setsOf("s1") shouldContainExactly listOf(
            root.copy(loadKg = 80.0, loadOrigin = LoadOrigin.CONFIRMED),
            carried.copy(loadKg = 80.0),
        )
    }

    /**
     * El analizador se apunta en cuanto llega, sin ninguna serie (L2-9); el primero se queda, y la primera serie con
     * otro no lo cambia (G779, G819). Una sesión que no está no cambia nada ni lanza.
     */
    @Test
    fun elAnalizadorSeApuntaAunqueNoHayaSeriesYElPrimeroSeQueda() = runTest {
        val open = session("s1", at(0))
        sessions.create(open)

        live.setAnalyzerIfNone("s1", "replay/16592c4a17e2", "replay")

        val analyzed = open.copy(analyzerId = "replay/16592c4a17e2", analyzerThresholdsHash = "replay")
        sessions.session("s1") shouldBe analyzed
        live.setAnalyzerIfNone("s1", ANALYZER, THRESHOLDS)
        live.closeSet(set("s1", 0), emptyList(), emptyList(), ANALYZER, THRESHOLDS)
        withClue("el primero que llegó se queda") { sessions.session("s1") shouldBe analyzed }
        live.setAnalyzerIfNone("nadie", ANALYZER, THRESHOLDS)
        sessions.session("nadie") shouldBe null
    }

    @Test
    fun pocoFiableYDefinitivoTocanSuColumnaYNoPisanElAnalizadorQueHabia() = runTest {
        val analyzed = session("con-series", at(0))
        val empty = session("sin-series", at(DAY))
        sessions.create(analyzed)
        sessions.create(empty)
        live.closeSet(set("con-series", 0), emptyList(), emptyList(), ANALYZER, THRESHOLDS)

        live.setUnreliable("con-series")
        live.markDefinitive("con-series", at(3_600), "otro", "otros-umbrales")
        live.markDefinitive("sin-series", at(DAY + 3_600), ANALYZER, THRESHOLDS)

        sessions.session("con-series") shouldBe analyzed.copy(
            analyzerId = ANALYZER,
            analyzerThresholdsHash = THRESHOLDS,
            unreliable = true,
            registryState = StrengthRegistryState.DEFINITIVE,
            definitiveAt = at(3_600),
        )
        withClue("una definitiva sin series dice qué análisis dijo que no había ninguna") {
            sessions.session("sin-series") shouldBe empty.copy(
                analyzerId = ANALYZER,
                analyzerThresholdsHash = THRESHOLDS,
                registryState = StrengthRegistryState.DEFINITIVE,
                definitiveAt = at(DAY + 3_600),
            )
        }
        withClue("una sesión que no está no cambia nada ni lanza") {
            live.setUnreliable("nadie")
            live.markDefinitive("nadie", at(1), ANALYZER, THRESHOLDS)
            sessions.session("nadie") shouldBe null
        }
    }

    @Test
    fun laPasadaDelFicheroSustituyeEnteraSinPisarLoContestadoYSoloEntonces() = runTest {
        sessions.create(session("s1", at(0)))
        sessions.finish("s1", at(3_600), StrengthEndReason.USER_STOPPED, 60_000_000L, StrengthUploadState.DONE)
        val provisional = set("s1", 0)
        val pending = doubt("pendiente", provisional, DoubtKind.EXERCISE)
        val answered = doubt("contestada", provisional, DoubtKind.REPS)
            .copy(answer = "5", outcome = DoubtOutcome.CONFIRMED, askedAt = at(20), answeredAt = at(25))
        live.closeSet(provisional, reps(provisional, 5), listOf(pending, answered), "en-vivo", "h-vivo")
        withClue("cerrada, subida entera y provisional: espera la pasada del fichero") {
            sessions.awaitingFilePass().map { it.id } shouldContainExactly listOf("s1")
        }
        val heir = provisional.copy(detectedRepCount = 6, repCount = 6, endMicros = provisional.endMicros + 2_800_000L)
        val next = set("s1", 1)
        val again = doubt("otra-vez", next, DoubtKind.REPS).copy(moment = DoubtMoment.END, reaskOf = "contestada")
        val pass = FilePassWrite(
            sessionId = "s1",
            sets = listOf(heir, next),
            reps = reps(heir, 6) + reps(next, 5),
            supersededDoubtIds = listOf("pendiente", "contestada"),
            newDoubts = listOf(again),
            analyzerId = ANALYZER,
            analyzerThresholdsHash = THRESHOLDS,
            unreliable = false,
            definitiveAt = at(4_000),
        )

        withClue("una duda nueva que no es de las series nuevas no deja nada a medias") {
            shouldThrow<IllegalArgumentException> {
                live.applyFilePass(pass.copy(newDoubts = listOf(again.copy(id = "x", setId = "nadie"))))
            }
            live.setsOf("s1") shouldContainExactly listOf(provisional)
        }
        live.applyFilePass(pass)

        live.setsOf("s1") shouldContainExactly listOf(heir, next)
        live.repsOf(heir.id) shouldContainExactly reps(heir, 6)
        val doubts = live.doubtsOf("s1").associateBy { it.id }
        withClue("la que seguía pendiente pasa a MOOT; la contestada no se toca; la nueva, pendiente") {
            doubts.getValue("pendiente").outcome shouldBe DoubtOutcome.MOOT
            doubts.getValue("contestada") shouldBe answered
            doubts.getValue("otra-vez") shouldBe again
        }
        val row = sessions.session("s1")
        withClue("el analizador es el de la pasada, aunque el directo hubiera puesto otro; y definitiva") {
            row?.analyzerId shouldBe ANALYZER
            row?.analyzerThresholdsHash shouldBe THRESHOLDS
            row?.registryState shouldBe StrengthRegistryState.DEFINITIVE
            row?.definitiveAt shouldBe at(4_000)
            row?.unreliable shouldBe false
        }
        sessions.awaitingFilePass().shouldBeEmpty()
    }

    @Test
    fun losPesosCorporalesSonTodosLosApuntados() = runTest {
        val bodyWeights = RoomBodyWeights(db.strengthDao())
        bodyWeights.entries().shouldBeEmpty()

        val older = BodyWeightRecord(id = "p1", recordedAt = at(0), kg = 78.4)
        val newer = BodyWeightRecord(id = "p2", recordedAt = at(9 * DAY), kg = 77.9)
        listOf(older, newer).forEach { db.strengthDao().insertBodyWeight(it.toEntity()) }

        withClue("todos, del más reciente al más antiguo: cuál vale lo decide el motor") {
            bodyWeights.entries() shouldContainExactly listOf(newer, older)
        }
    }
}

/** Un día, en segundos. */
private const val DAY = 86_400L

private val T0: Instant = Instant.parse("2026-10-17T18:00:00Z")

private fun at(seconds: Long): Instant = T0.plusSeconds(seconds)

/** El analizador y los umbrales de `analyzer.json` (`pc/fuerza/protocol.md` §5.4). */
private const val ANALYZER = "fuerza-0.2+pose-x"
private const val THRESHOLDS = "h-umbrales-1"

/** Una sesión recién abierta, en directo, como la escribe `StartStrengthSession`. */
private fun session(
    id: String,
    startedAt: Instant,
) = StrengthSessionRecord(
    id = id, startedAt = startedAt, endedAt = null, endReason = null, recordedDurationMicros = null,
    linkMode = StrengthLinkMode.LIVE, liveGapCount = 0, registryState = StrengthRegistryState.PROVISIONAL,
    definitiveAt = null, analyzerId = null, analyzerThresholdsHash = null, unreliable = false,
    uploadState = StrengthUploadState.PENDING, uploadAttempts = 0, uploadLastError = null, uploadLastAttemptAt = null,
    videoFileName = "$id.lfz", videoDeletedAt = null, deviceModel = "samsung SM-X620", appVersionCode = 3,
    config = StrengthPreferences().snapshot(CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)),
)

/** La serie [orderIndex] de [sessionId]: cinco sentadillas con 80 kg leídos en los discos, todo dado por seguro. */
private fun set(
    sessionId: String,
    orderIndex: Int,
) = StrengthSetRecord(
    id = "$sessionId-$orderIndex", sessionId = sessionId, orderIndex = orderIndex, exercise = StrengthExercise.SQUAT,
    exerciseOrigin = FieldOrigin.DETECTED, exerciseConfidence = 0.97,
    startMicros = 4_000_000L + orderIndex * 41_000_000L, endMicros = 17_600_000L + orderIndex * 41_000_000L,
    detectedRepCount = 5, repCount = 5, repCountOrigin = FieldOrigin.DETECTED, repCountConfidence = 0.95,
    loadKg = 80.0, loadOrigin = LoadOrigin.DETECTED, detectedLoadKg = 80.0, loadConfidence = 0.93,
    discsRead = StrengthDoubtValues.encodeDiscs(DISCS, DISCS), clipName = null, clipSha256 = null,
)

/** 20 + 10 kg por lado, de dentro afuera. */
private val DISCS = listOf(20.0, 10.0)

/** Las [count] reps de [set], cada 2,8 s desde su inicio, como en `guion-dos-series.jsonl`. */
private fun reps(
    set: StrengthSetRecord,
    count: Int,
): List<StrengthRepRecord> = (0 until count).map { k ->
    val start = set.startMicros + k * 2_800_000L
    StrengthRepRecord(
        setId = set.id, repIndex = k, startMicros = start, turnMicros = start + 1_200_000L,
        endMicros = start + 2_400_000L, confidence = 0.95, bottomReached = null, topReached = true,
        meanConcentricVelocityCmPerS = 41.5, rangeOfMotionCm = null,
    )
}

/** Una duda del detector como la escribe la sesión en vivo al cerrar [set]: pendiente, sin enseñar, en el descanso. */
private fun doubt(
    id: String,
    set: StrengthSetRecord,
    kind: DoubtKind,
): StrengthDoubtRecord {
    val detected = when (kind) {
        DoubtKind.REPS -> StrengthDoubtValues.encodeReps(set.repCount)
        DoubtKind.LOAD -> set.detectedLoadKg?.let(StrengthDoubtValues::encodeLoad)
        DoubtKind.EXERCISE -> StrengthDoubtValues.encodeExercise(set.exercise)
    }
    return StrengthDoubtRecord(
        id = id, sessionId = set.sessionId, setId = set.id, setStartMicros = set.startMicros, kind = kind,
        raisedBy = DoubtRaisedBy.DETECTOR, moment = DoubtMoment.REST, confidence = 0.55, detected = detected,
        answer = null, outcome = DoubtOutcome.PENDING, askedAt = null, answeredAt = null, reaskOf = null,
    )
}
