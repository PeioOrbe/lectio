package app.lectio.data.sessions

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.lectio.domain.ProcessSummaryQueue
import app.lectio.domain.QueuePass
import app.lectio.domain.QueueStop
import app.lectio.domain.SummaryQueueRunner
import app.lectio.domain.SummaryQueueScheduler
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El trabajador de la cola del modelo del PC (fase 9), **de verdad**: con sus `WorkerParameters` reales
 * (`androidx.work:work-testing`) y su `Result` real. Lo sustituido es la pasada —que tiene sus propios tests
 * en `:domain`, con el modelo, la puerta y las filas— y el planificador, porque lo que se prueba aquí es solo
 * **la traducción de por qué paró la pasada al `Result` de WorkManager**.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **Solo se reintenta lo que esperar puede arreglar** (R1): el PC que no contesta, el que contesta con un
 *    error y el que no tiene el modelo. Con los demás motivos, un `retry()` haría dar vueltas a la cola con
 *    backoff mientras el lector lee, con los ajustes sin permitir el envío o con un servidor que no entiende
 *    la petición, y quien la vuelve a arrancar es la puerta de la cola, no el backoff.
 *  - **Parada por tiempo, la unidad en curso gasta un intento** (R2), y solo entonces.
 *  - **Sin tiempo y con cola por delante, otra pasada detrás, una sola vez.** Sin ella, lo que no cupo en
 *    seis minutos esperaría al siguiente arranque; con dos, habría dos pasadas encadenadas pidiendo lo mismo.
 *  - **Un error de programación no es un reintento**: con `retry()` sería un bucle con backoff que no arregla
 *    nada. Y **una cancelación no es un error**: es WorkManager parando el trabajo.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class SummaryQueueWorkerTest {
    private lateinit var context: Context

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun sinNadaPendienteTerminaBienYNoEncadenaNada() = runTest {
        val cola = Cola()

        trabajador(Pasada(QueueStop.EMPTY), cola).doWork() shouldBe ListenableWorker.Result.success()

        cola.continuaciones shouldBe 0
    }

    @Test
    fun conElPcSinContestarSeReintentaConBackoff() = runTest {
        // Las filas esperan sin gastar intentos (ProcessSummaryQueue) y el backoff exponencial de
        // WorkManagerSummaryScheduler es lo que evita llamar al PC apagado cada medio minuto.
        val cola = Cola()

        trabajador(Pasada(QueueStop.UNREACHABLE), cola).doWork() shouldBe ListenableWorker.Result.retry()

        withClue("un reintento no es una pasada encadenada: sería llamar dos veces al PC apagado") {
            cola.continuaciones shouldBe 0
        }
    }

    @Test
    fun conUnErrorDelPcOSinElModeloTambienSeReintentaConBackoff() = runTest {
        // R1: esperar sí sirve. El PC puede dejar de fallar con esa unidad, y un `ollama pull` hecho después
        // en el PC se nota solo, sin tocar Ajustes; con success() esas filas esperarían al siguiente arranque.
        for (stop in listOf(QueueStop.SERVER_ERROR, QueueStop.MODEL_MISSING)) {
            val cola = Cola()

            withClue(stop) {
                trabajador(Pasada(stop), cola).doWork() shouldBe ListenableWorker.Result.retry()
                cola.continuaciones shouldBe 0
            }
        }
    }

    @Test
    fun sinTiempoYConColaPorDelanteEncadenaOtraPasadaUnaSolaVez() = runTest {
        val cola = Cola()

        trabajador(Pasada(QueueStop.BUDGET), cola).doWork() shouldBe ListenableWorker.Result.success()

        cola.continuaciones shouldBe 1
    }

    @Test
    fun siAlguienPresentaTerminaBienSinEncadenarNiReintentar() = runTest {
        // Regla 4: la pasada cortó la llamada porque alguien empezó a leer. Ni retry —daría vueltas con
        // backoff durante la lectura— ni otra pasada: la cola la vuelve a despertar la liberación de la
        // puerta (SummaryQueueGate).
        val cola = Cola()

        trabajador(Pasada(QueueStop.PRESENTING), cola).doWork() shouldBe ListenableWorker.Result.success()

        cola.continuaciones shouldBe 0
    }

    @Test
    fun conLosAjustesSinPermitirElEnvioOConUnServidorQueNoEntiendeLaPeticionTerminaBienSinReintentar() = runTest {
        // Reintentar no cambia los ajustes ni lo que contesta en esa dirección, que falla igual con todas las
        // filas (R1): la cola vuelve a arrancar con un cambio de Ajustes, el arranque o la salida del lector.
        for (stop in listOf(QueueStop.NOT_ALLOWED, QueueStop.SERVER_INCOMPATIBLE)) {
            val cola = Cola()

            withClue(stop) {
                trabajador(Pasada(stop), cola).doWork() shouldBe ListenableWorker.Result.success()
                cola.continuaciones shouldBe 0
            }
        }
    }

    @Test
    fun unaExcepcionEsUnFalloYNoUnReintento() = runTest {
        val cola = Cola()
        val rota = Pasada { error("un error de programación en la pasada") }

        trabajador(rota, cola).doWork() shouldBe ListenableWorker.Result.failure()

        cola.continuaciones shouldBe 0
    }

    @Test
    fun unaCancelacionSubeTalCualYNoSeConvierteEnFallo() = runTest {
        // WorkManager parando el trabajo —la función se apagó, el sistema lo interrumpió— no es un error de
        // programación, y convertirlo en failure() lo dejaría escrito como tal en el registro.
        val cancelada = Pasada { throw CancellationException("WorkManager paró el trabajo") }

        shouldThrow<CancellationException> { trabajador(cancelada, Cola()).doWork() }
        withClue("sin parada por tiempo no se cobra nada: la fila de la llamada cortada queda como estaba") {
            cancelada.cobros shouldBe 0
        }
    }

    @Test
    fun siWorkManagerLaParaPorTiempoLaUnidadEnCursoGastaUnIntentoYLaCancelacionSigue() = runTest {
        // R2: una unidad que no cabe en la ventana de WorkManager se pediría otra vez desde cero en cada
        // pasada, para siempre. Parada por tiempo, gasta un intento, y a los tres queda FAILED.
        val pasada = Pasada.colgada()
        val trabajador = trabajador(pasada, Cola())
        val trabajo = async { trabajador.doWork() }
        runCurrent()

        trabajador.stop(WorkInfo.STOP_REASON_TIMEOUT)
        trabajo.cancel()
        runCurrent()

        pasada.cobros shouldBe 1
        withClue("lo que sube sigue siendo la cancelación, no un fallo") {
            shouldThrow<CancellationException> { trabajo.await() }
        }
    }

    @Test
    fun siWorkManagerLaParaPorOtroMotivoNoSeCobraNada() = runTest {
        // Apagar la función o perder la red no es culpa de la unidad: su fila queda como estaba.
        for (motivo in listOf(WorkInfo.STOP_REASON_CANCELLED_BY_APP, WorkInfo.STOP_REASON_CONSTRAINT_CONNECTIVITY)) {
            val pasada = Pasada.colgada()
            val trabajador = trabajador(pasada, Cola())
            val trabajo = async { trabajador.doWork() }
            runCurrent()

            trabajador.stop(motivo)
            trabajo.cancel()
            runCurrent()

            withClue(motivo) { pasada.cobros shouldBe 0 }
        }
    }

    @Test
    fun unaPasadaQueTerminaNoCobraNada() = runTest {
        val pasada = Pasada(QueueStop.EMPTY)

        trabajador(pasada, Cola()).doWork()

        pasada.cobros shouldBe 0
    }

    @Test
    fun laPasadaCorreConElPresupuestoDeProcessSummaryQueue() = runTest {
        // Seis minutos, por debajo de los diez que WorkManager deja a un trabajo. Con otro presupuesto una
        // llamada de tres minutos podría quedarse a medias cuando el sistema corta el trabajo.
        val pasada = Pasada(QueueStop.EMPTY)

        trabajador(pasada, Cola()).doWork()

        pasada.presupuestos shouldContainExactly listOf(ProcessSummaryQueue.PASS_BUDGET)
    }

    /**
     * El trabajador real, construido por una `WorkerFactory` de test porque `@HiltWorker` no entrega el grafo
     * en un test unitario. Lo que se prueba es su código, con sus `WorkerParameters` de verdad.
     */
    private fun trabajador(
        pasada: SummaryQueueRunner,
        cola: SummaryQueueScheduler,
    ): SummaryQueueWorker {
        val fabrica = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = SummaryQueueWorker(appContext, workerParameters, pasada, cola)
        }
        return TestListenableWorkerBuilder<SummaryQueueWorker>(context).setWorkerFactory(fabrica).build()
    }

    /**
     * Una pasada que responde lo que se le diga y apunta con qué presupuesto se la llamó, y cuántas veces se
     * le pidió cobrar la unidad cortada ([SummaryQueueRunner.spendInterruptedUnit]).
     */
    private class Pasada(private val respuesta: suspend () -> QueuePass) : SummaryQueueRunner {
        constructor(stop: QueueStop) : this({ QueuePass(processed = 2, stop = stop) })

        val presupuestos = mutableListOf<Duration>()

        var cobros = 0
            private set

        override suspend fun run(budget: Duration): QueuePass {
            presupuestos += budget
            return respuesta()
        }

        override suspend fun spendInterruptedUnit(): Boolean {
            cobros++
            return true
        }

        companion object {
            /** Una pasada con una unidad esperando al PC, hasta que la cancelen. */
            fun colgada() = Pasada { awaitCancellation() }
        }
    }

    /**
     * El planificador, sustituido: apunta las pasadas encadenadas y **falla en lo demás**. El trabajador no
     * despierta ni cancela la cola —eso es de la puerta—, y un doble que contestara a todo dejaría pasar un
     * trabajador que se despierta a sí mismo en bucle.
     */
    private class Cola : SummaryQueueScheduler {
        var continuaciones = 0

        override suspend fun kick() {
            error(NO_TOCA)
        }

        override suspend fun continueAfterCurrent() {
            continuaciones++
        }

        override suspend fun cancel() {
            error(NO_TOCA)
        }

        private companion object {
            const val NO_TOCA = "el trabajador solo encadena otra pasada; despertar y cancelar la cola es de la puerta"
        }
    }
}
