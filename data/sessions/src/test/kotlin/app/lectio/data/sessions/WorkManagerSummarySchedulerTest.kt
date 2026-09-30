package app.lectio.data.sessions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import app.lectio.domain.QueuePass
import app.lectio.domain.QueueStop
import app.lectio.domain.SummaryQueueRunner
import app.lectio.domain.SummaryQueueScheduler
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La cola del modelo del PC sobre WorkManager, con la cola **de verdad** (`WorkManagerTestInitHelper`): lo que
 * se mira es lo que WorkManager tiene encolado, no lo que le hemos pedido.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Un solo trabajo vivo para toda la cola, se despierte una vez o cinco.** Un PC con una GPU atiende en
 *    serie, y el nombre único es además la exclusión mutua de `text_summary`, que no tiene estado «en curso»:
 *    dos pasadas a la vez pedirían la misma fila.
 *  - **Solo con red**: sin ella un intento se contaría como un PC apagado.
 *  - **Despertar la cola no interrumpe una pasada que ya corre.** `REPLACE` sobre un trabajo en curso lo
 *    cancela, y con él la llamada que el PC lleva minutos atendiendo; la puerta de la cola despierta la cola en
 *    cada liberación de la presentación, así que sin esto cada lectura terminada tiraría el trabajo de la GPU.
 *  - **Despertarla sí adelanta la que espera**: una pasada esperando su backoff tras una noche con el PC
 *    apagado puede tardar horas en volver, y abrir la app no tiene que esperarla.
 *  - **Apagar la función quita el trabajo**, también el que corre.
 *  - **La pasada que se queda sin tiempo encadena la siguiente detrás**, no a la vez.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class WorkManagerSummarySchedulerTest {
    private lateinit var context: Context
    private lateinit var work: WorkManager
    private lateinit var scheduler: WorkManagerSummaryScheduler

    /**
     * Lo que hace la pasada si WorkManager llega a ejecutar el trabajo. Solo un test lo deja correr —el que
     * necesita una pasada en curso—; en los demás el trabajo espera a la red, que en la cola de pruebas no
     * llega hasta que se dice, y si llegara esto lo diría.
     */
    private var pasada: suspend () -> QueuePass = { error("este test no ejecuta ninguna pasada") }

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        // La configuración de `initializeTestWorkManager(context)` más una fábrica que sabe construir el
        // trabajador: `@HiltWorker` no entrega el grafo en un test unitario.
        val fabrica = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = SummaryQueueWorker(appContext, workerParameters, Pasada { pasada() }, SinCola)
        }
        val configuracion = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setTaskExecutor(SynchronousExecutor())
            .setWorkerFactory(fabrica)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuracion)
        work = WorkManager.getInstance(context)
        scheduler = WorkManagerSummaryScheduler(context)
    }

    @Test
    fun despertarLaColaDejaUnSoloTrabajoQueEsperaALaRed() = runTest {
        scheduler.kick()

        val trabajo = vivos().single()
        trabajo.state shouldBe WorkInfo.State.ENQUEUED
        withClue("sin red no se intenta: un intento sin red se contaría como el PC apagado") {
            trabajo.constraints.requiredNetworkType shouldBe NetworkType.CONNECTED
        }
        trabajo.tags shouldContain WorkManagerSummaryScheduler.TAG
    }

    @Test
    fun despertarlaDosVecesDejaUnSoloTrabajoYElSegundoAdelantaAlPrimero() = runTest {
        scheduler.kick()
        val primero = vivos().single().id

        scheduler.kick()

        val segundo = vivos().single().id
        withClue("REPLACE y no KEEP: el que esperaba su backoff se sustituye por uno que sale en cuanto haya red") {
            segundo shouldNotBe primero
        }
    }

    @Test
    fun despertarLaColaNoInterrumpeUnaPasadaQueYaCorre() = runTest {
        // La pasada se queda a medias, como una llamada que el PC está atendiendo.
        val enCurso = CompletableDeferred<QueuePass>()
        val empezada = CompletableDeferred<Unit>()
        pasada = {
            empezada.complete(Unit)
            enCurso.await()
        }
        scheduler.kick()
        val corriendo = vivos().single().id
        // En la cola de pruebas la red no llega hasta que se dice: esto la da, y el trabajo arranca.
        checkNotNull(WorkManagerTestInitHelper.getTestDriver(context)).setAllConstraintsMet(corriendo)
        empezada.await()
        withClue("la pasada tiene que estar en curso antes de volver a despertar la cola") {
            vivos().single().state shouldBe WorkInfo.State.RUNNING
        }

        scheduler.kick()

        val despues = vivos()
        withClue("REPLACE habría cancelado la pasada en curso, y con ella la llamada al PC") {
            despues.map { it.id } shouldContainExactly listOf(corriendo)
            despues.single().state shouldBe WorkInfo.State.RUNNING
        }

        // Y apagar la función sí la quita, aunque corra.
        scheduler.cancel()
        vivos().shouldBeEmpty()
        enCurso.complete(QueuePass(processed = 0, stop = QueueStop.EMPTY))
    }

    @Test
    fun apagarLaFuncionQuitaElTrabajo() = runTest {
        scheduler.kick()

        scheduler.cancel()

        vivos().shouldBeEmpty()
    }

    @Test
    fun laPasadaQueSeQuedaSinTiempoEncadenaLaSiguienteDetras() = runTest {
        // Detrás y no a la vez: la segunda espera, bloqueada, a que termine la primera.
        scheduler.kick()
        val primera = vivos().single().id

        scheduler.continueAfterCurrent()

        val cadena = vivos()
        cadena.map { it.id } shouldContain primera
        cadena.map { it.state } shouldContainExactlyInAnyOrder listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)
    }

    @Test
    fun encadenarSinNadaEnLaColaEmpiezaUnaPasadaNueva() = runTest {
        scheduler.continueAfterCurrent()

        vivos().single().state shouldBe WorkInfo.State.ENQUEUED
    }

    /**
     * Los trabajos **vivos** de la cola. Se cuentan por estado y no por número de filas: un reemplazo o una
     * cancelación dejan el anterior como `CANCELLED` hasta que WorkManager lo poda, y lo que importa es cuáles
     * pueden llegar a ejecutarse.
     */
    private fun vivos(): List<WorkInfo> =
        work.getWorkInfosForUniqueWork(WorkManagerSummaryScheduler.WORK_NAME).get().filterNot { it.state.isFinished }

    /** Una pasada hecha de una función, para que cada test decida qué hace sin otra fábrica. */
    private class Pasada(private val respuesta: suspend () -> QueuePass) : SummaryQueueRunner {
        override suspend fun run(budget: Duration): QueuePass = respuesta()
    }

    /** El trabajador del único test que lo ejecuta termina en `EMPTY`: no encadena, ni despierta, ni cancela. */
    private object SinCola : SummaryQueueScheduler {
        override suspend fun kick() {
            error(NO_TOCA)
        }

        override suspend fun continueAfterCurrent() {
            error(NO_TOCA)
        }

        override suspend fun cancel() {
            error(NO_TOCA)
        }

        private const val NO_TOCA = "el trabajador de este test no toca la cola"
    }
}
