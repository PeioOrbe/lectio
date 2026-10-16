package app.lectio.data.sessions

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.lectio.domain.DailyBackupOutcome
import app.lectio.domain.DailyExportDecision
import app.lectio.domain.DailyExportReport
import app.lectio.domain.RunDailyExport
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Clock
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Quien **dispara** la copia diaria de `Documents/Lectio/lectio-full-AAAA-MM-DD.json` (docs/03 §5.1 punto
 * 2, docs/10 §24c). El KDoc de `RunDailyExport` decía «lo que esto no hace: dispararse»; esto es lo que
 * faltaba.
 *
 * **No decide nada.** Si hoy toca lo dice `DecideDailyExport` por dentro de `RunDailyExport`, y por debajo
 * de la API 29 no hay copia y se dice (`DailyBackupOutcome.NotSupported`, docs/09 G307 y G312). Aquí solo
 * se llama una vez al día y se registra qué salió.
 *
 * **Periódico y no encadenado al cierre de una sesión**: «diaria» es por día del calendario, y un día con
 * actividad tiene que acabar copiado aunque ese día no se cierre ninguna sesión más —una sonda respondida
 * también es un dato nuevo—. El intervalo es de un día y WorkManager lo coloca donde puede dentro de cada
 * ventana; que caiga a una hora u otra no cambia nada, porque la decisión mira el día local y no la hora.
 *
 * **Nunca reintenta.** Si la escritura falla, `RunDailyExport` **no** anota la marca, así que la pasada de
 * mañana vuelve a ver que hoy toca: ese es el reintento, y está en el caso de uso. Devolver `retry()`
 * duplicaría la política en dos sitios que podrían discrepar.
 *
 * **Sin restricciones de red ni de batería**: escribe en el almacenamiento del propio móvil. Una
 * restricción de red haría esperar a una copia que no necesita red, y con `setRequiresBatteryNotLow` un
 * móvil que vive por debajo del umbral se quedaría sin copias sin decírselo a nadie.
 *
 * **Pero no escribe mientras alguien lee.** Ninguna restricción de WorkManager sabe si hay una pantalla
 * midiendo, así que el trabajo puede despertar en mitad de una lectura; lo que lo impide es la puerta de
 * la presentación, que `RunDailyExport` mira por dentro (`PresentationGate.awaitIdle`, docs/02 §2.3)
 * después de decidir que toca y antes de volcar las bases. Si WorkManager para el trabajo mientras
 * espera, no se escribe ni se anota nada, y la pasada siguiente vuelve a ver que toca.
 */
@HiltWorker
class DailyExportWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val export: RunDailyExport,
    private val clock: Clock,
) : CoroutineWorker(appContext, params) {

    /**
     * `Dispatchers.IO` a mano: `CoroutineWorker` corre en `Dispatchers.Default`, y ni `DataExporter` ni
     * `DailyBackupStore` cambian de hilo —está dicho en sus puertos: «escribe en el hilo de quien llama»—.
     * Son megabytes de entrada y salida, y el pool de Default tiene tantos hilos como núcleos.
     */
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val report = export(clock.instant())
        Log.i(TAG, describe(report))
        Result.success()
    }

    /**
     * Qué pasó, en una línea del registro local (nunca sale del móvil: docs/10 §30a+b).
     *
     * Dice el motivo exacto y no «nada que hacer»: «no había nada nuevo» y «hoy ya se copió» son
     * situaciones distintas, y un fallo de escritura tiene que poder leerse como un fallo y no como una
     * copia hecha (docs/00 P1). Los dos `when` son exhaustivos sobre sellados de `:domain`, así que un
     * caso nuevo rompe la compilación aquí en vez de caer en un `else` que mentiría.
     */
    private fun describe(report: DailyExportReport): String = when (report) {
        is DailyExportReport.NotNeeded -> "copia diaria: no tocaba (${describe(report.decision)})"
        is DailyExportReport.Attempted -> "copia diaria: ${describe(report.outcome)}"
    }

    private fun describe(decision: DailyExportDecision): String = when (decision) {
        DailyExportDecision.Export -> "tocaba"
        DailyExportDecision.NothingToExport -> "no hay nada que copiar"
        is DailyExportDecision.NoNewActivity -> "nada nuevo desde ${decision.lastExportAt}"
        is DailyExportDecision.AlreadyToday -> "hoy ya se copió a las ${decision.lastExportAt}"
    }

    private fun describe(outcome: DailyBackupOutcome): String = when (outcome) {
        is DailyBackupOutcome.Written -> "escrita ${outcome.displayName}, ${outcome.bytes} bytes"
        is DailyBackupOutcome.AlreadyThere -> "ya estaba ${outcome.displayName}, de ${outcome.completedAt}"
        is DailyBackupOutcome.NotSupported ->
            "sin copia: Android ${outcome.apiLevel}, hace falta la ${outcome.requiredApiLevel}"
        is DailyBackupOutcome.Failed -> "FALLÓ ${outcome.displayName}: ${outcome.reason}"
    }

    companion object {
        /** El nombre único del trabajo periódico. Uno en el proceso, para siempre. */
        const val UNIQUE_NAME = "daily-export"

        private const val TAG = "LectioExport"

        /**
         * Deja puesto el trabajo periódico. Se llama en cada arranque y es idempotente: con
         * [ExistingPeriodicWorkPolicy.KEEP] el que ya estaba **conserva su ventana**, de modo que abrir la
         * app veinte veces en un día no reinicia el periodo ni provoca veinte copias. Cambiar el intervalo
         * o las restricciones pedirá `UPDATE` ese día, y entonces habrá que decidirlo a mano.
         */
        fun enqueue(work: WorkManager) {
            work.enqueueUniquePeriodicWork(
                UNIQUE_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<DailyExportWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }
}
