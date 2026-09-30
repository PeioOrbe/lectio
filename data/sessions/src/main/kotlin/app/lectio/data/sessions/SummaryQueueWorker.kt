package app.lectio.data.sessions

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import app.lectio.domain.ProcessSummaryQueue
import app.lectio.domain.QueuePass
import app.lectio.domain.QueueStop
import app.lectio.domain.SummaryQueueRunner
import app.lectio.domain.SummaryQueueScheduler
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * El trabajo que vacía la cola del modelo del PC (fase 9, docs/10 §145–§148): **una pasada** de
 * `ProcessSummaryQueue` con su presupuesto ([ProcessSummaryQueue.PASS_BUDGET], por debajo de los 10 minutos
 * que WorkManager deja a un trabajo) y, según por qué paró, qué hace WorkManager después. Vive en
 * `:data:sessions`, como el de las sondas (docs/09 G294).
 *
 * **No decide nada de la cola.** Qué unidad va primero, qué se envía, qué gasta intentos y cuándo hay que
 * parar lo decide la pasada, en `:domain`; aquí solo se traduce su [QueueStop] al `Result` de WorkManager, y
 * la traducción depende de una sola pregunta: **si esperar y reintentar sirve de algo** (R1 de la revisión de
 * la fase 9).
 *
 *  - [QueueStop.UNREACHABLE], [QueueStop.SERVER_ERROR] y [QueueStop.MODEL_MISSING] → `retry()`. Sí sirve: el
 *    PC puede encenderse, dejar de fallar con esa unidad o descargar el modelo (`ollama pull`) sin que nadie
 *    toque Ajustes. Las filas esperan sin gastar intentos y el backoff exponencial de
 *    `WorkManagerSummaryScheduler` las vuelve a intentar sin llamar al PC cada medio minuto.
 *  - [QueueStop.BUDGET] → otra pasada encadenada detrás de esta y `success()`: queda cola y no queda tiempo.
 *  - [QueueStop.EMPTY], [QueueStop.NOT_ALLOWED], [QueueStop.PRESENTING] y [QueueStop.SERVER_INCOMPATIBLE] →
 *    `success()`. En ninguno reintentar cambia nada: no queda nada, los ajustes no dejan enviar, alguien está
 *    leyendo o lo que contesta en esa dirección no entiende la petición, y fallaría igual con todas las filas.
 *    Quien vuelve a arrancar la cola cuando eso cambia es `SummaryQueueGate` —un cambio de Ajustes, el
 *    arranque o la salida del lector—; un `retry()` aquí solo la haría dar vueltas con backoff mientras el
 *    lector lee, que es justo lo que la puerta existe para evitar.
 *
 * **Una excepción que no sea una cancelación es `failure()`**, no `retry()`: es un error de programación y no
 * un estado del mundo, y reintentarlo con backoff sería un bucle que no arregla nada. Se deja escrito en el
 * registro **local** (nunca sale del móvil, docs/10 §30a+b) con su tipo y su sitio, y **sin su mensaje**: el
 * de un analizador de JSON puede llevar un trozo de la respuesta, y la respuesta habla del texto del lector.
 * El `kick` siguiente —al terminar de leer o al abrir la app— lo vuelve a intentar.
 *
 * **Una cancelación sube tal cual**: es WorkManager parando el trabajo (la función se apagó, el sistema lo
 * interrumpió), no un fallo. La pasada deja sin tocar la fila de la llamada cortada, **salvo** si WorkManager
 * la paró por tiempo (`STOP_REASON_TIMEOUT`, R2): entonces la unidad en curso gasta un intento
 * ([SummaryQueueRunner.spendInterruptedUnit]) antes de que la cancelación siga su camino. Sin eso, una unidad
 * que no cabe en la ventana de WorkManager se pediría otra vez desde cero en cada pasada, para siempre.
 *
 * Se encola siempre por el nombre único de `WorkManagerSummaryScheduler`, así que nunca corren dos a la vez.
 */
@HiltWorker
class SummaryQueueWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: SummaryQueueRunner,
    private val scheduler: SummaryQueueScheduler,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val pass = runCatching { runner.run(ProcessSummaryQueue.PASS_BUDGET) }
            .onFailure { if (it is CancellationException) chargeIfTimedOut(it) }
            .getOrElse { failure ->
                // El tipo y el sitio, y no el mensaje ni la traza entera: ver el KDoc de la clase.
                val where = failure.stackTrace.firstOrNull()
                Log.w(TAG, "pasada de la cola interrumpida: ${failure.javaClass.name} en $where")
                return Result.failure()
            }
        Log.i(TAG, describe(pass))
        return when (pass.stop) {
            QueueStop.UNREACHABLE,
            QueueStop.SERVER_ERROR,
            QueueStop.MODEL_MISSING,
            -> Result.retry()
            QueueStop.BUDGET -> {
                scheduler.continueAfterCurrent()
                Result.success()
            }
            QueueStop.EMPTY,
            QueueStop.NOT_ALLOWED,
            QueueStop.PRESENTING,
            QueueStop.SERVER_INCOMPATIBLE,
            -> Result.success()
        }
    }

    /**
     * La pasada se canceló: si fue WorkManager parándola **por tiempo**, la unidad en curso gasta su intento
     * (R2), y la cancelación sigue su camino en cualquier caso. La escritura va en [NonCancellable]: la
     * corrutina ya está cancelada, y sin él no llegaría a la base.
     *
     * El motivo solo existe desde Android 12 (API 31, `getStopReason`); antes WorkManager no sabe por qué lo
     * paró el sistema, y la unidad no se cobra. Si apuntar el intento falla, se registra el tipo y la
     * cancelación sigue igual: lo que sube es siempre la cancelación, no un fallo del apunte.
     */
    private suspend fun chargeIfTimedOut(cancelled: CancellationException): Nothing {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && stopReason == WorkInfo.STOP_REASON_TIMEOUT) {
            val charged = withContext(NonCancellable) {
                runCatching { runner.spendInterruptedUnit() }
                    .onFailure { Log.w(TAG, "sin apuntar el intento de la unidad cortada: ${it.javaClass.name}") }
                    .getOrDefault(false)
            }
            if (charged) Log.i(TAG, "cola del modelo: la unidad cortada por tiempo gasta un intento")
        }
        throw cancelled
    }

    /**
     * Qué hizo la pasada, en una línea del registro local: cuántas unidades cerró o intentó y por qué paró.
     * Sin nada del texto ni del modelo. El `when` es exhaustivo a propósito: un motivo nuevo rompe la
     * compilación aquí y en [doWork] en vez de caer en uno de los que ya hay.
     */
    private fun describe(pass: QueuePass): String {
        val reason = when (pass.stop) {
            QueueStop.EMPTY -> "no queda nada pendiente"
            QueueStop.BUDGET -> "sin tiempo con cola por delante: sigue otra pasada"
            QueueStop.PRESENTING -> "alguien presenta: se sigue al soltar la puerta"
            QueueStop.NOT_ALLOWED -> "los ajustes no dejan enviar"
            QueueStop.UNREACHABLE -> "no se pudo conectar con el PC: se reintenta con backoff"
            QueueStop.SERVER_ERROR -> "el PC contestó con un error en algún texto: se reintenta con backoff"
            QueueStop.MODEL_MISSING -> "el servidor no tiene el modelo: se reintenta con backoff"
            QueueStop.SERVER_INCOMPATIBLE ->
                "lo que contesta en esa dirección no entiende la petición: se sigue al cambiar los ajustes"
        }
        return "cola del modelo: ${pass.processed} unidades, $reason"
    }

    private companion object {
        const val TAG = "LectioBookQuestions"
    }
}
