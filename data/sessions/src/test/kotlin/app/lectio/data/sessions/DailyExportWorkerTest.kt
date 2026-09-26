package app.lectio.data.sessions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.lectio.domain.DailyBackupOutcome
import app.lectio.domain.DailyBackupStore
import app.lectio.domain.DataExporter
import app.lectio.domain.ExportFormat
import app.lectio.domain.ExportStateStore
import app.lectio.domain.RunDailyExport
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El trabajo periódico de la copia diaria (docs/03 §5.1 punto 2, docs/10 §24c), **de verdad**: con sus
 * `WorkerParameters` reales y el `RunDailyExport` real, cuyos tres puertos son lo único sustituido —no hay
 * `MediaStore` en un test—.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Que el trabajo llame a la copia y que la copia llegue a escribir.** Hasta esta oleada nadie lo
 *    llamaba: `DecideDailyExport` decidía y no había quien preguntara, así que la copia diaria de docs/10
 *    §24c no existía en la app por mucho que su código estuviera escrito y probado.
 *  - **Que un día sin nada nuevo no escriba nada y tampoco falle.** Un `retry()` aquí duplicaría la
 *    política del reintento, que está en el caso de uso: mañana se vuelve a mirar.
 *  - **Que el trabajo periódico quede puesto una sola vez.** Con dos, la copia se intentaría dos veces al
 *    día; sin ninguno, nunca.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class DailyExportWorkerTest {
    private lateinit var context: Context

    private val ahora = Instant.parse("2026-09-26T10:00:00Z")
    private val reloj = Clock.fixed(ahora, ZoneOffset.UTC)

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun cuandoHayDatosNuevosLaCopiaSeEscribeYQuedaAnotada() = runTest {
        val estado = Estado(actividad = ahora.minusSeconds(3_600), ultimaCopia = null)
        val carpeta = Carpeta()

        val resultado = trabajador(estado, carpeta).doWork()

        resultado shouldBe ListenableWorker.Result.success()
        carpeta.dias shouldBe listOf(LocalDate.of(2026, 9, 26))
        withClue("la marca se anota solo después de escribir, y con el instante del resultado") {
            estado.ultimaCopia shouldBe ahora
        }
    }

    @Test
    fun cuandoNoTocaNoEscribeNadaYTampocoFalla() = runTest {
        // Hoy ya se copió: no hay nada que hacer y no hay nada que reintentar.
        val estado = Estado(actividad = ahora.minusSeconds(7_200), ultimaCopia = ahora.minusSeconds(3_600))
        val carpeta = Carpeta()

        trabajador(estado, carpeta).doWork() shouldBe ListenableWorker.Result.success()

        carpeta.dias shouldBe emptyList()
    }

    @Test
    fun elTrabajoPeriodicoQuedaPuestoUnaSolaVezAunqueLaAppArranqueVariasVeces() {
        val work = WorkManager.getInstance(context)

        DailyExportWorker.enqueue(work)
        DailyExportWorker.enqueue(work)

        val vivos = work.getWorkInfosForUniqueWork(DailyExportWorker.UNIQUE_NAME)
            .get()
            .count { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
        vivos shouldBe 1
    }

    private fun trabajador(
        estado: ExportStateStore,
        carpeta: DailyBackupStore,
    ): DailyExportWorker {
        val export = RunDailyExport(estado, Volcado(), carpeta, ZoneId.of("Europe/Madrid"))
        val fabrica = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = DailyExportWorker(appContext, workerParameters, export, reloj)
        }
        return TestListenableWorkerBuilder<DailyExportWorker>(context)
            .setWorkerFactory(fabrica)
            .build()
    }

    /** La memoria de las copias: «hubo actividad» y «cuándo fue la última», las dos en memoria. */
    private class Estado(
        private val actividad: Instant?,
        var ultimaCopia: Instant?,
    ) : ExportStateStore {
        override suspend fun lastActivityAt(): Instant? = actividad

        override suspend fun lastSuccessfulExportAt(): Instant? = ultimaCopia

        override suspend fun recordSuccessfulExport(at: Instant) {
            ultimaCopia = at
        }
    }

    /** El volcado, que aquí solo escribe algo para que la cuenta de bytes no sea cero. */
    private class Volcado : DataExporter {
        override suspend fun writeTo(
            out: OutputStream,
            format: ExportFormat,
        ) {
            out.write("{}".toByteArray())
        }
    }

    /** La carpeta compartida, sustituida: apunta los días que se le piden y siempre dice que escribió. */
    private class Carpeta : DailyBackupStore {
        val dias = mutableListOf<LocalDate>()

        override val folder: String = "Documents/Lectio"

        override suspend fun write(
            day: LocalDate,
            body: suspend (OutputStream) -> Unit,
        ): DailyBackupOutcome {
            dias += day
            val bytes = ByteArrayOutputStream()
            body(bytes)
            return DailyBackupOutcome.Written(
                displayName = DailyBackupStore.fileNameFor(day),
                completedAt = Instant.parse("2026-09-26T10:00:00Z"),
                bytes = bytes.size().toLong(),
            )
        }
    }
}
