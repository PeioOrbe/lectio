package app.lectio.data.sessions

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.lectio.core.model.DelayBucket
import app.lectio.domain.RetentionScheduler
import app.lectio.domain.SettingsRepository
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * [RetentionScheduler] sobre WorkManager: la mitad de Android de las pruebas diferidas, que en `:domain`
 * es solo un puerto (regla 1).
 *
 * **Un trabajo único por sonda, con el identificador de la sonda en el nombre.** Es lo que el contrato del
 * puerto exige y el motivo está en su KDoc: el cierre de una sesión se repite —la app puede morir entre
 * escribir la fila y volver— y dos citas darían dos avisos por una sola lectura.
 *
 * **La cola es una copia de trabajo, no la verdad.** La base de WorkManager no se respalda, así que tras
 * un cambio de móvil no hay ninguna cita puesta y las filas de `retention_probe` son lo único que queda;
 * `RescheduleRetention` las vuelve a encolar desde ellas. Por eso perder la cola nunca pierde una sonda, y
 * por eso aquí no se guarda nada.
 *
 * **Cuándo avisa** lo decide [RetentionAlertTime] a partir de la hora de Ajustes (docs/10 §94b), no esta
 * clase; lo que se hace aquí es convertir ese instante absoluto en el retraso que WorkManager entiende. Sin
 * hora de aviso —el valor de fábrica— **no se encola nada** y además se cancela lo que hubiera: quien
 * apaga el aviso en Ajustes no quiere recibir el que ya estaba puesto.
 *
 * **Esto no es temporización de presentación** y la regla 4 de `CLAUDE.md` no habla de esto: ahí se prohíbe
 * `delay()` para decidir cuándo se pinta un fotograma, con tolerancias de milisegundos. Aquí se le pide al
 * sistema que despierte un proceso dentro de horas o de días, y el sistema lo coloca donde puede; el
 * retraso que importa no se supone, se mide de la fila (`RetentionWindows.effectiveDelay`).
 *
 * **`REPLACE` y no `KEEP`**, decidido y no heredado: el instante del aviso se recalcula de la fila y de los
 * ajustes de ahora, así que reemplazar **nunca mueve la cita** —el objetivo absoluto es el mismo— y es lo
 * único que hace que una hora de aviso cambiada llegue a las sondas ya puestas. **Quien vuelve a llamar al
 * cambiar la hora es [RetentionQueueGate]**, que mira los ajustes: hasta que lo hizo, este `REPLACE` no
 * servía de nada, porque nadie reprogramaba lo encolado y el aviso seguía llegando a la hora vieja.
 *
 * Lo que cuesta: si el reemplazo cae justo mientras el trabajador corre, lo cancela; la sonda se vuelve a
 * encolar con su instante ya pasado, salta en cuanto puede y, si el aviso había salido, el trabajador lo ve
 * por `notifiedAt` y no insiste.
 */
class WorkManagerRetentionScheduler(
    private val context: Context,
    private val settings: SettingsRepository,
    private val clock: Clock,
    /**
     * La zona del lector, leída **en cada llamada** y no una vez al construir: la hora del aviso es de
     * reloj de pared, y `ZoneId.systemDefault()` cambia cuando el lector viaja. Un valor guardado dejaría
     * los avisos en la zona de cuando arrancó el proceso. Y no sale de [clock], que en este proyecto es
     * `Clock.systemUTC()`: su zona es UTC, no la del lector.
     */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) : RetentionScheduler {

    /**
     * [bucket] no se usa, y eso es correcto: la cita ya llega resuelta en [at] —el fin de la lectura más el
     * plazo de su ventana— y volver a mirar la ventana aquí sería una segunda forma de calcular lo mismo,
     * que es como las dos dejan de coincidir. La ventana sí le hace falta al aviso, y de ahí la saca el
     * trabajador leyendo su fila.
     */
    override suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    ) {
        val hour = settings.preferences.first().deferredRetentionNotificationHour
        val alertAt = RetentionAlertTime.alertAt(scheduledFor = at, hour = hour, zone = zone())
        val work = WorkManager.getInstance(context)
        if (alertAt == null) {
            // Sin hora de aviso no hay aviso (docs/10 §141b): la sonda espera a que el lector abra la app
            // y la vea en la tarjeta de pendientes. Se cancela lo que hubiera porque la hora puede
            // haberse quitado después de poner la cita.
            work.cancelUniqueWork(workNameOf(probeId))
            return
        }
        // Un retraso negativo es una cita vencida: se dispara en cuanto se pueda, con su hora original. No
        // se adelanta ni se retrasa nada para que «parezca» puntual (KDoc de `RescheduleRetention`).
        val delayMillis = (alertAt.toEpochMilli() - clock.millis()).coerceAtLeast(0L)
        work.enqueueUniqueWork(
            workNameOf(probeId),
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RetentionProbeWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(RetentionProbeWorker.KEY_PROBE_ID to probeId))
                .addTag(TAG)
                .build(),
        )
    }

    override suspend fun cancel(probeId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workNameOf(probeId))
    }

    companion object {
        /** La etiqueta común, para poder mirar o cancelar todas las sondas de una vez desde una prueba. */
        const val TAG = "retention-probe"

        /**
         * El nombre único del trabajo de una sonda. Lleva el identificador **de la sonda** y no el de la
         * sesión: una lectura deja dos citas, la de 24 h y la de 7 días, y con el nombre de la sesión la
         * segunda borraría a la primera.
         */
        fun workNameOf(probeId: String): String = "$TAG:$probeId"
    }
}
