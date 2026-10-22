package app.lectio.data.strength

import android.content.Context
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
import app.lectio.core.model.StrengthEndReason
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthLinkMode
import app.lectio.core.model.StrengthPreferences
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.core.model.StrengthUploadState
import app.lectio.data.export.StrengthExport
import app.lectio.data.export.StrengthTables
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El puerto de la copia de seguridad de la fuerza sobre una `strength.db` de verdad (fase 12, docs/03 §7): lo que el
 * volcado lee, lo que la restauración escribe y cómo lo cuenta, y la transacción dentro de la que el importador mete
 * la de `lectio.db` (docs/09 G768). Que esa transacción envuelva de verdad a la otra lo prueba `RoomDataImporterTest`,
 * en `:data:sessions`, que es donde están las dos bases.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RoomStrengthBackupTest {
    private lateinit var db: StrengthDatabase
    private lateinit var backup: RoomStrengthBackup

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, StrengthDatabase::class.java).allowMainThreadQueries().build()
        backup = RoomStrengthBackup(db)
    }

    @After
    fun close() = db.close()

    @Test
    fun loQueSeEscribeVuelveIgualCampoACampo() = runTest {
        // La ida y la vuelta pasan por los dos traductores de `StrengthMappers`, que son los únicos: un campo que uno
        // de los dos olvide vuelve con su valor por defecto y aquí sale distinto.
        val copia = copia()

        val escritas = backup.write(copia)

        escritas shouldBe StrengthTables.ALL.associateWith { 1 }
        backup.read() shouldBe copia
        backup.sessionIds() shouldBe setOf("fs1")
    }

    @Test
    fun escribirDosVecesNoDuplicaYLaSegundaCuentaCero() = runTest {
        // Quien no está seguro de que la primera restauración funcionó la repite: `IGNORE` deja lo que ya estaba y
        // la cuenta de cada tabla dice cuántas filas entraron de verdad, no cuántas se intentaron.
        backup.write(copia())

        val segunda = backup.write(copia())

        segunda shouldBe StrengthTables.ALL.associateWith { 0 }
        backup.read() shouldBe copia()
    }

    @Test
    fun loQueYaEstaNoSeReescribeAunqueLaCopiaDigaOtraCosa() = runTest {
        // Una restauración no es una fusión (docs/03 §5): la fila de aquí es la más nueva, la de la copia la vieja.
        backup.write(copia())
        val corregida = copia().let { it.copy(sets = it.sets.map { serie -> serie.copy(repCount = 9) }) }

        backup.write(corregida)

        backup.read().sets.single().repCount shouldBe 5
    }

    @Test
    fun siAlgoLanzaDentroDeLaTransaccionNoQuedaNadaEscrito() = runTest {
        // Es la transacción en la que el importador mete la de la lectura: si lo de dentro lanza, lo que la fuerza
        // ya había escrito se deshace con ella.
        shouldThrow<IllegalStateException> {
            backup.withinTransaction {
                backup.write(copia())
                error("la lectura no entra")
            }
        }

        backup.read() shouldBe StrengthExport()
        backup.sessionIds() shouldBe emptySet()
    }

    @Test
    fun laUltimaActividadEsLaDeLaBase() = runTest {
        // Sin nada, nula: un día sin gimnasio no es un día con actividad. Con la copia, la fecha más reciente de las
        // que escribe la fuerza —aquí, la marca de definitivo—, que es lo que la copia diaria compara con la suya.
        backup.latestActivityAt().shouldBeNull()

        backup.write(copia())

        withClue("la más reciente de la sesión, sus dudas y el peso corporal") {
            backup.latestActivityAt() shouldBe T0.plusSeconds(2_480)
        }
    }

    /** Una fila en cada tabla, coherentes entre sí, con nulos donde la tabla los admite. */
    @Suppress("LongMethod") // una fila por tabla, con todos sus campos
    private fun copia(): StrengthExport {
        val capture = CaptureFormat(1080, 1920, 30, 8_000_000, StrengthPreferences.FRONT_LENS)
        val session = StrengthSessionRecord(
            id = "fs1",
            startedAt = T0,
            endedAt = T0.plusSeconds(2_460),
            endReason = StrengthEndReason.USER_STOPPED,
            recordedDurationMicros = 2_460_000_000,
            linkMode = StrengthLinkMode.OFFLINE,
            liveGapCount = 2,
            registryState = StrengthRegistryState.DEFINITIVE,
            definitiveAt = T0.plusSeconds(2_480),
            analyzerId = "fuerza-0.1+pose-x",
            analyzerThresholdsHash = "h-umbrales",
            unreliable = false,
            uploadState = StrengthUploadState.DONE,
            uploadAttempts = 1,
            uploadLastError = null,
            uploadLastAttemptAt = T0.plusSeconds(2_470),
            videoFileName = "fs1.lrec",
            videoDeletedAt = null,
            deviceModel = "samsung SM-X620",
            appVersionCode = 3,
            config = StrengthPreferences().snapshot(capture),
        )
        val set = StrengthSetRecord(
            id = "fset1",
            sessionId = "fs1",
            orderIndex = 0,
            exercise = StrengthExercise.BENCH_PRESS,
            exerciseOrigin = FieldOrigin.CONFIRMED,
            exerciseConfidence = 0.71,
            startMicros = 12_000_000,
            endMicros = 31_500_000,
            detectedRepCount = 5,
            repCount = 5,
            repCountOrigin = FieldOrigin.DETECTED,
            repCountConfidence = 0.94,
            loadKg = null,
            loadOrigin = LoadOrigin.UNMEASURED,
            detectedLoadKg = null,
            loadConfidence = null,
            discsRead = null,
            clipName = null,
            clipSha256 = null,
        )
        val rep = StrengthRepRecord(
            setId = "fset1",
            repIndex = 0,
            startMicros = 12_000_000,
            turnMicros = 13_900_000,
            endMicros = 15_100_000,
            confidence = 0.95,
            bottomReached = true,
            topReached = null,
            meanConcentricVelocityCmPerS = null,
            rangeOfMotionCm = 38.5,
        )
        val doubt = StrengthDoubtRecord(
            id = "fd1",
            sessionId = "fs1",
            setId = "fset1",
            setStartMicros = 12_000_000,
            kind = DoubtKind.EXERCISE,
            raisedBy = DoubtRaisedBy.DETECTOR,
            moment = DoubtMoment.REST,
            confidence = 0.71,
            detected = "BENCH_PRESS",
            answer = "BENCH_PRESS",
            outcome = DoubtOutcome.CONFIRMED,
            askedAt = T0.plusSeconds(40),
            answeredAt = T0.plusSeconds(52),
            reaskOf = null,
        )
        return StrengthExport(
            sessions = listOf(session),
            sets = listOf(set),
            reps = listOf(rep),
            doubts = listOf(doubt),
            bodyWeights = listOf(BodyWeightRecord(id = "bw1", recordedAt = T0.minusSeconds(3_600), kg = 72.5)),
        )
    }

    private companion object {
        val T0: Instant = Instant.parse("2026-10-16T18:00:00Z")
    }
}
