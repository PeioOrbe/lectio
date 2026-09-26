package app.lectio.data.sessions

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Data
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import app.lectio.core.database.LectioDatabase
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SettingsRepository
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El trabajador del aviso de una sonda (docs/06 §7, docs/09 G294), **de verdad**: con sus
 * `WorkerParameters` reales (`androidx.work:work-testing`), su `Result` real y el repositorio de Room de
 * verdad, no un doble. Lo único sustituido es el aviso del sistema, porque el permiso de notificaciones no
 * se concede ni se retira desde un test.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Sin permiso no se avisa y `notifiedAt` se queda nulo.** Es el caso que hace honesta la tasa de
 *    respuesta: el censo del dashboard lee `notifiedAt` nulo como «la cita venció y nadie avisó» y
 *    `notifiedAt` puesto como «avisó y no contestó» (docs/09 G316). Un `markNotified` de consolación
 *    convertiría un fallo de la app en una omisión del lector, y no lo vería nadie más.
 *  - **Una sonda ya avisada no se vuelve a avisar**: la app pide una prueba una vez y no insiste
 *    (docs/06 §7), y un trabajo se puede repetir.
 *  - **Una sonda ya respondida no se avisa**: la cola es una copia de trabajo y puede ir por detrás.
 *  - **Nada de esto es un fallo del trabajo**: `retry()` volvería a pedir lo mismo en las mismas
 *    condiciones.
 *  - **Con las pruebas diferidas apagadas no se avisa**, aunque el trabajo estuviera encolado. Es el
 *    último cerrojo del interruptor (`RetentionQueueGate`): quien lo apaga anoche no quiere el aviso de
 *    mañana a las 9:00, y lo que cancela la cola no puede alcanzar a un trabajo que el sistema ya había
 *    empezado a ejecutar.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class RetentionProbeWorkerTest {
    private lateinit var context: Context
    private lateinit var db: LectioDatabase
    private lateinit var probes: RoomRetentionRepository

    private val cita = Instant.parse("2026-09-25T18:00:00Z")
    private val ahora = cita.plusSeconds(3_600)
    private val reloj = Clock.fixed(ahora, ZoneOffset.UTC)

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        probes = RoomRetentionRepository(db.retentionDao())
    }

    @After
    fun close() = db.close()

    @Test
    fun avisaUnaSondaPendienteYDejaConstanciaDelAviso() = runTest {
        probes.save(sonda())
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        val resultado = trabajador(avisos).doWork()

        resultado shouldBe ListenableWorker.Result.success()
        avisos.intentos shouldContainExactly listOf("p1")
        withClue("y la marca es la del reloj del trabajador, no la de la cita") {
            probes.get("p1")?.notifiedAt shouldBe ahora
        }
    }

    @Test
    fun sinPermisoDeNotificacionesNoSeAvisaYNotifiedAtSeQuedaNulo() = runTest {
        // El caso de G316. Si esto se rompiera, el censo contaría como omisión del lector una prueba que
        // nadie le pidió, y la tasa de respuesta mediría el permiso en vez de la memoria.
        probes.save(sonda())
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.BLOCKED_BY_SYSTEM)

        val resultado = trabajador(avisos).doWork()

        withClue("y no es un fallo del trabajo: reintentar no concede el permiso") {
            resultado shouldBe ListenableWorker.Result.success()
        }
        avisos.intentos shouldContainExactly listOf("p1")
        probes.get("p1")?.notifiedAt shouldBe null
    }

    @Test
    fun unaVentanaQueNoSeAvisaTampocoMarcaNada() = runTest {
        // Ninguna fila debería llevar IMMEDIATE ni MIN_10 —esas dos ocurren dentro de la sesión—, y si
        // una la lleva, el aviso no se inventa un texto sin ventana ni se marca como dado.
        probes.save(sonda(bucket = DelayBucket.MIN_10))
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.NO_ALERT_FOR_WINDOW)

        trabajador(avisos).doWork() shouldBe ListenableWorker.Result.success()

        probes.get("p1")?.notifiedAt shouldBe null
    }

    @Test
    fun unaSondaYaRespondidaNoSeAvisa() = runTest {
        probes.save(sonda())
        probes.markCompleted("p1", at = cita.plusSeconds(60), score = 0.75)
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        trabajador(avisos).doWork() shouldBe ListenableWorker.Result.success()

        avisos.intentos.shouldBeEmpty()
    }

    @Test
    fun unaSondaYaAvisadaNoSeVuelveAAvisar() = runTest {
        // Un trabajo se puede repetir (una reposición de la cola, un reintento del sistema), y la app
        // pide la prueba una vez y no insiste (docs/06 §7).
        probes.save(sonda())
        probes.markNotified("p1", at = cita)
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        trabajador(avisos).doWork() shouldBe ListenableWorker.Result.success()

        avisos.intentos.shouldBeEmpty()
        withClue("y la marca del primer aviso no se mueve") { probes.get("p1")?.notifiedAt shouldBe cita }
    }

    @Test
    fun unaSondaQueNoEstaEnLaBaseNoEsUnFallo() = runTest {
        // Una restauración que no trajo la fila, o un borrado: no hay nada de lo que avisar y nada que
        // reintentar.
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        trabajador(avisos).doWork() shouldBe ListenableWorker.Result.success()

        avisos.intentos.shouldBeEmpty()
    }

    @Test
    fun unTrabajoSinIdentificadorDeSondaSiEsUnFallo() = runTest {
        // Esto sí es un error de programación y no un estado del mundo: que se vea.
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        trabajador(avisos, datos = Data.EMPTY).doWork() shouldBe ListenableWorker.Result.failure()
    }

    @Test
    fun conLasSondasApagadasNoSeAvisaAunqueElTrabajoEstuvieraEncolado() = runTest {
        // El defecto que esto arregla: el lector apaga las pruebas diferidas por la noche y el aviso de
        // mañana a las 9:00 llega igual, porque el trabajo ya estaba en la cola.
        probes.save(sonda())
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)
        val apagadas = UserPreferences(deferredRetentionEnabled = false, deferredRetentionNotificationHour = 9)

        trabajador(avisos, ajustes = apagadas).doWork() shouldBe ListenableWorker.Result.success()

        avisos.intentos.shouldBeEmpty()
        withClue("y notifiedAt se queda nulo: nadie avisó, así que no es una omisión del lector (G316)") {
            probes.get("p1")?.notifiedAt shouldBe null
        }
    }

    @Test
    fun sinHoraDeAvisoTampocoSeAvisa() = runTest {
        // El valor de fábrica (docs/10 §141b): las sondas están puestas y se responden desde la app, pero
        // nadie interrumpe. Si la hora se quitó después de encolar el trabajo, este es el cerrojo.
        probes.save(sonda())
        val avisos = AvisoDeMentirijillas(ProbeAlertOutcome.POSTED)

        trabajador(avisos, ajustes = UserPreferences()).doWork() shouldBe ListenableWorker.Result.success()

        avisos.intentos.shouldBeEmpty()
        probes.get("p1")?.notifiedAt shouldBe null
    }

    /**
     * El trabajador real, construido por una `WorkerFactory` de test porque `@HiltWorker` no entrega el
     * grafo en un test unitario. Lo que se prueba es su código, con sus `WorkerParameters` de verdad.
     *
     * [ajustes] trae por defecto las sondas encendidas **con hora de aviso**, que es el único estado en el
     * que hay algo que avisar: los demás tests miran qué pasa con la sonda, no con el interruptor.
     */
    private fun trabajador(
        avisos: ProbeNotifier,
        datos: Data = workDataOf(RetentionProbeWorker.KEY_PROBE_ID to "p1"),
        ajustes: UserPreferences = UserPreferences(deferredRetentionNotificationHour = 9),
    ): RetentionProbeWorker {
        val fabrica = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker =
                RetentionProbeWorker(appContext, workerParameters, probes, avisos, Ajustes(ajustes), reloj)
        }
        return TestListenableWorkerBuilder<RetentionProbeWorker>(context, inputData = datos)
            .setWorkerFactory(fabrica)
            .build()
    }

    private fun sonda(
        id: String = "p1",
        bucket: DelayBucket = DelayBucket.HOURS_24,
    ) = RetentionProbeRecord(
        id = id,
        originSessionId = "s1",
        originBlockId = null,
        scheduledFor = cita,
        completedAt = null,
        delayBucket = bucket,
        score = null,
        questionSetId = "qs-$id",
        notifiedAt = null,
    )

    /**
     * El aviso del sistema, sustituido: apunta **todos** los intentos —también los que no salen— para que
     * los tests puedan distinguir «no se intentó» de «se intentó y el sistema no lo dejó».
     */
    private class AvisoDeMentirijillas(private val outcome: ProbeAlertOutcome) : ProbeNotifier {
        val intentos = mutableListOf<String>()

        override fun notifyProbe(
            probeId: String,
            bucket: DelayBucket,
        ): ProbeAlertOutcome {
            intentos += probeId
            return outcome
        }
    }

    /** Los ajustes en memoria: de ellos solo se lee si hay aviso que dar. */
    private class Ajustes(inicial: UserPreferences) : SettingsRepository {
        override val preferences: Flow<UserPreferences> = flowOf(inicial)

        override suspend fun update(transform: (UserPreferences) -> UserPreferences) {
            error("el trabajador no escribe ajustes")
        }
    }
}
