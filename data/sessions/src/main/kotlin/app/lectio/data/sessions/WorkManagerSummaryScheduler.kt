package app.lectio.data.sessions

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.lectio.domain.SummaryQueueScheduler
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * [SummaryQueueScheduler] sobre WorkManager: la mitad de Android de la cola del modelo del PC (fase 9,
 * docs/10 §145–§148), que en `:domain` es solo un puerto (regla 1). El trabajador vive aquí, como el de las
 * sondas, sin módulo nuevo (docs/09 G294).
 *
 * **Un solo trabajo global, [WORK_NAME], y no uno por texto.** Un PC con una GPU atiende las peticiones en
 * serie: dos pasadas a la vez no irían el doble de rápido, competirían por la misma GPU y harían saltar los
 * tiempos de espera de las dos, que se anotan como «el PC no contestó». Y el nombre único es además la
 * exclusión mutua de la cola: `text_summary` no tiene estado «en curso» (un proceso que muere no deja filas
 * colgadas), así que lo único que impide que dos pasadas pidan la misma fila es que no puede haber dos.
 *
 * **La única restricción es la red** ([NetworkType.CONNECTED]). Ni batería ni carga: el trabajo pesado lo
 * hace el PC y aquí solo se espera su respuesta. Sin red no tiene sentido ni intentarlo, y un intento sin red
 * se contaría como un PC apagado.
 *
 * **El backoff es exponencial desde [BACKOFF_SECONDS] segundos**: es lo que usa `Result.retry()` cuando el PC
 * no contesta (`QueueStop.UNREACHABLE`), contesta con un error (`SERVER_ERROR`) o no tiene el modelo
 * (`MODEL_MISSING`), y lo que hace que con el PC apagado toda la noche la cola no lo
 * llame cada medio minuto. Lo acota WorkManager, no esta clase.
 *
 * **Esto no es temporización de presentación** y la regla 4 de `CLAUDE.md` no habla de esto, como en
 * `WorkManagerRetentionScheduler`: ahí se prohíbe `delay()` para decidir cuándo se pinta un fotograma, con
 * tolerancias de milisegundos. Aquí se le pide al sistema que despierte un proceso cuando haya red o dentro de
 * unos minutos, y lo que protege la presentación no es ningún plazo sino la puerta (`PresentationGate`), que
 * la pasada mira antes de cada llamada.
 *
 * Ninguna de las tres operaciones espera a que WorkManager confirme la suya, como en las sondas: la cola de
 * WorkManager es una copia de trabajo y la verdad son las filas de `text_summary`. Una operación que falle
 * dentro de WorkManager deja las filas PENDING, y la siguiente liberación de la puerta o el siguiente arranque
 * vuelven a llamar a [kick].
 */
class WorkManagerSummaryScheduler(private val context: Context) : SummaryQueueScheduler {

    /**
     * Una pasada en cuanto haya red, **salvo que ya haya una corriendo**, que no se toca.
     *
     * Con una corriendo no se hace nada, y es lo que importa de esta función: `REPLACE` sobre un trabajo en
     * curso lo **cancela**, y con él la llamada que el PC está atendiendo, que puede llevar minutos de GPU. La
     * pasada que corre ya mira los ajustes y la cola antes de cada unidad, así que lo que ha cambiado lo verá
     * sola. Lo que cuesta: si esa pasada ya había mirado la cola por última vez y está terminando, lo encolado
     * justo antes espera a la siguiente liberación de la puerta o al siguiente arranque.
     *
     * Sin ninguna corriendo, `REPLACE` y no `KEEP`: lo que haya en la cola es una pasada **esperando su
     * backoff**, que tras varias horas con el PC apagado puede tardar horas en volver. Reemplazarla es lo que
     * hace que abrir la app o terminar de leer despierte la cola ahora y no cuando le toque al reintento.
     */
    override suspend fun kick() {
        val work = WorkManager.getInstance(context)
        val running = work.getWorkInfosForUniqueWorkFlow(WORK_NAME).first().any { it.state == WorkInfo.State.RUNNING }
        if (running) return
        work.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request())
    }

    /**
     * Otra pasada detrás de la actual, que se quedó sin tiempo con cola por delante. La llama el propio
     * trabajador antes de devolver `success`, así que `APPEND_OR_REPLACE` la encadena como hija de la que
     * corre: no empieza hasta que esa termine, y nunca hay dos a la vez. Si la cadena ya había terminado mal,
     * empieza una nueva en su lugar.
     */
    override suspend fun continueAfterCurrent() {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request())
    }

    /**
     * Quita el trabajo, el que espera y el que corre: la función se ha apagado. Al que corre se le cancela la
     * llamada en curso, y su fila no se toca ni gasta intento (`ProcessSummaryQueue`). Las filas se quedan
     * como están: al volver a encender la función se retoman donde estaban.
     */
    override suspend fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    private fun request(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<SummaryQueueWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
        .addTag(TAG)
        .build()

    companion object {
        /** El nombre único del trabajo: uno para toda la cola, para siempre. */
        const val WORK_NAME = "lectio-book-questions"

        /** La etiqueta común, para mirar el trabajo desde una prueba o desde el inspector de WorkManager. */
        const val TAG = "book-questions"

        /**
         * El primer retraso del backoff exponencial, en segundos. Una cifra 🟦: con el PC apagado por la noche
         * los reintentos se espacian solos, y por la mañana la cola no espera a su backoff porque abrir la app
         * la despierta ([kick]).
         */
        const val BACKOFF_SECONDS = 30L
    }
}
