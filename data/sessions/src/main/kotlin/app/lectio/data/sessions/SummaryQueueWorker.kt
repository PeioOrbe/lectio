package app.lectio.data.sessions

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.lectio.domain.ProcessSummaryQueue
import app.lectio.domain.QueuePass
import app.lectio.domain.QueueStop
import app.lectio.domain.SummaryQueueRunner
import app.lectio.domain.SummaryQueueScheduler
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlin.coroutines.cancellation.CancellationException

/**
 * El trabajo que vacía la cola del modelo del PC (fase 9, docs/10 §145–§148): **una pasada** de
 * `ProcessSummaryQueue` con su presupuesto ([ProcessSummaryQueue.PASS_BUDGET], por debajo de los 10 minutos
 * que WorkManager deja a un trabajo) y, según por qué paró, qué hace WorkManager después. Vive en
 * `:data:sessions`, como el de las sondas (docs/09 G294).
 *
 * **No decide nada de la cola.** Qué unidad va primero, qué se envía, qué gasta intentos y cuándo hay que
 * parar lo decide la pasada, en `:domain`; aquí solo se traduce su [QueueStop] al `Result` de WorkManager, y
 * la traducción depende de una sola pregunta: **si esperar y reintentar sirve de algo**.
 *
 *  - [QueueStop.UNREACHABLE] → `retry()`. Es el único caso en que sí: el PC está apagado o fuera de la red,
 *    las filas esperan sin gastar intentos y el backoff exponencial de `WorkManagerSummaryScheduler` las
 *    vuelve a intentar sin llamar al PC cada medio minuto.
 *  - [QueueStop.BUDGET] → otra pasada encadenada detrás de esta y `success()`: queda cola y no queda tiempo.
 *  - [QueueStop.EMPTY], [QueueStop.NOT_ALLOWED], [QueueStop.PRESENTING] y [QueueStop.MODEL_MISSING] →
 *    `success()`. En ninguno reintentar cambia nada: no queda nada, los ajustes no dejan enviar, alguien está
 *    leyendo o el servidor no tiene el modelo. Quien vuelve a arrancar la cola cuando eso cambia es
 *    `SummaryQueueGate`, que mira los ajustes y la puerta de la presentación; un `retry()` aquí solo la haría
 *    dar vueltas con backoff mientras el lector lee, que es justo lo que la puerta existe para evitar.
 *
 * **Una excepción que no sea una cancelación es `failure()`**, no `retry()`: es un error de programación y no
 * un estado del mundo, y reintentarlo con backoff sería un bucle que no arregla nada. Se deja escrito en el
 * registro **local** (nunca sale del móvil, docs/10 §30a+b) con su tipo y su sitio, y **sin su mensaje**: el
 * de un analizador de JSON puede llevar un trozo de la respuesta, y la respuesta habla del texto del lector.
 * El `kick` siguiente —al terminar de leer o al abrir la app— lo vuelve a intentar.
 *
 * **Una cancelación sube tal cual**: es WorkManager parando el trabajo (la función se apagó, el sistema lo
 * interrumpió), no un fallo, y la pasada ya dejó la fila de la llamada cortada sin tocar ni gastar intento.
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
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse { failure ->
                // El tipo y el sitio, y no el mensaje ni la traza entera: ver el KDoc de la clase.
                val where = failure.stackTrace.firstOrNull()
                Log.w(TAG, "pasada de la cola interrumpida: ${failure.javaClass.name} en $where")
                return Result.failure()
            }
        Log.i(TAG, describe(pass))
        return when (pass.stop) {
            QueueStop.UNREACHABLE -> Result.retry()
            QueueStop.BUDGET -> {
                scheduler.continueAfterCurrent()
                Result.success()
            }
            QueueStop.EMPTY,
            QueueStop.NOT_ALLOWED,
            QueueStop.PRESENTING,
            QueueStop.MODEL_MISSING,
            -> Result.success()
        }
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
            QueueStop.UNREACHABLE -> "el PC no contesta: se reintenta con backoff"
            QueueStop.MODEL_MISSING -> "el servidor no tiene el modelo: se sigue al cambiar los ajustes"
        }
        return "cola del modelo: ${pass.processed} unidades, $reason"
    }

    private companion object {
        const val TAG = "LectioBookQuestions"
    }
}
