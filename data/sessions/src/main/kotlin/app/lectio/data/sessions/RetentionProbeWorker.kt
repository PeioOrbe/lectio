package app.lectio.data.sessions

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.domain.ProbeWriteOutcome
import app.lectio.domain.RetentionRepository
import app.lectio.domain.SettingsRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.time.Clock
import kotlinx.coroutines.flow.first

/**
 * El trabajo que despierta cuando toca avisar de una sonda de retención diferida (docs/06 §7, docs/09
 * G294: vive en `:data:sessions`, sin módulo nuevo).
 *
 * **Lo único que hace es avisar.** No decide qué sondas existen ni cuándo —eso es `ScheduleRetention`, en
 * `:domain`—, no resuelve las preguntas —eso es `OpenRetentionProbe`, al abrir la pantalla— y no cierra
 * nada: `completedAt` lo escribe quien responde. Aquí se mira si la sonda sigue pendiente, se avisa y se
 * deja constancia.
 *
 * **El orden importa y es este: avisar y después marcar.** Al revés, un aviso que el sistema se tragara
 * dejaría un `notifiedAt` escrito, y el censo del dashboard contaría como omisión del lector una prueba
 * que nadie le pidió (docs/09 G316). El precio de este orden es el contrario, y es el bueno: si el
 * proceso muere entre el aviso y la marca, la siguiente pasada vuelve a avisar de algo ya avisado. Se
 * prefiere insistir una vez de más a mentir sobre quién no acudió.
 *
 * **Nunca falla, y por eso no reintenta.** Todos los caminos devuelven `success`, incluido el de la sonda
 * que no existe y el del permiso denegado: `Result.retry()` volvería a pedir lo mismo en las mismas
 * condiciones —el permiso no se concede desde aquí— y la cita se repondrá igual desde la fila
 * (`RescheduleRetention`), que es la fuente de la verdad. Lo único que devuelve `failure` es un trabajo
 * sin identificador de sonda, que es un error de programación y no un estado del mundo.
 *
 * **Y mira el interruptor antes de avisar**, que es el último cerrojo de [RetentionQueueGate]: quien apaga
 * las pruebas diferidas en Ajustes no quiere recibir el aviso que ya estaba puesto. La cancelación la hace
 * el portero en cuanto el ajuste cambia, y esto cubre lo que ninguna cancelación puede cubrir —un trabajo
 * que el sistema ya había empezado a ejecutar, o una cola que se cancela mientras este proceso arranca—.
 * Sin aviso, `notifiedAt` se queda **nulo**, que es lo que el censo lee como «la cita venció y nadie
 * avisó» (docs/09 G316): la sonda sigue pendiente, se puede responder desde la app y no se cuenta como una
 * omisión del lector.
 *
 * Se encola por su nombre único (`WorkManagerRetentionScheduler`), así que dos cierres de la misma lectura
 * no dan dos avisos.
 */
@HiltWorker
class RetentionProbeWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val probes: RetentionRepository,
    private val notifier: ProbeNotifier,
    private val settings: SettingsRepository,
    private val clock: Clock,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val probeId = inputData.getString(KEY_PROBE_ID)
        if (probeId.isNullOrBlank()) {
            Log.w(TAG, "trabajo de sonda sin $KEY_PROBE_ID: no hay nada de lo que avisar")
            return Result.failure()
        }
        alertIfAllowed(probeId)
        // `success` también cuando no se ha avisado: ninguna de las razones para no avisar se arregla
        // reintentando, y la cita se repone desde la fila, que es la fuente de la verdad.
        return Result.success()
    }

    /**
     * Avisa de la sonda [probeId] si los avisos están puestos y la cita sigue esperando.
     *
     * Va aparte de [doWork] para que allí quede un solo camino de salida —`failure` sin identificador,
     * `success` en todo lo demás— y no haya un `return Result.success()` intermedio que se pueda leer como
     * «se avisó».
     */
    private suspend fun alertIfAllowed(probeId: String) {
        val state = RetentionAlertState.of(settings.preferences.first())
        if (!state.postsAlerts) {
            // Ni un `markNotified` de consolación: nadie ha avisado, y escribirlo convertiría el aviso que
            // el lector apagó en una omisión suya (docs/09 G316).
            Log.i(TAG, "sonda $probeId sin avisar ($state): los avisos no están puestos")
            return
        }
        // Una fila que no está —una restauración que no la trajo, un borrado— no es nada que avisar.
        probes.get(probeId)?.takeIf { stillWaiting(it) }?.let { alert(it) }
    }

    /**
     * Si la sonda sigue esperando **respuesta y aviso**, que son los dos motivos por los que un trabajo
     * que despierta puede no tener nada que hacer:
     *
     *  - `completedAt != null`: ya se respondió. La cola es una copia de trabajo y puede ir por detrás de
     *    la base —una reposición encola citas ya vencidas—, así que esto pasa de verdad.
     *  - `notifiedAt != null`: ya se avisó, y la app pide una prueba **una vez y no insiste** (docs/06 §7).
     */
    private fun stillWaiting(probe: RetentionProbeRecord): Boolean =
        probe.completedAt == null && probe.notifiedAt == null

    private suspend fun alert(probe: RetentionProbeRecord) {
        when (val outcome = notifier.notifyProbe(probe.id, probe.delayBucket)) {
            ProbeAlertOutcome.POSTED -> markNotified(probe.id)
            // Sin permiso o con el canal bloqueado: `notifiedAt` se queda **nulo** a propósito, que es lo
            // que el censo lee como «la cita venció y nadie avisó» (docs/09 G316). La sonda sigue
            // pendiente y se puede responder desde la app, que es lo que pasa de fábrica: sin hora de
            // aviso no hay ni trabajo (docs/10 §141b).
            ProbeAlertOutcome.BLOCKED_BY_SYSTEM,
            ProbeAlertOutcome.NO_ALERT_FOR_WINDOW,
            -> Log.i(TAG, "sonda ${probe.id} sin avisar ($outcome): notifiedAt se queda nulo")
        }
    }

    private suspend fun markNotified(probeId: String) {
        val written = probes.markNotified(probeId, clock.instant())
        if (written == ProbeWriteOutcome.ALREADY_DONE) {
            // Otro camino la marcó entre la lectura de arriba y esto. El aviso ya salió y no se repite.
            Log.i(TAG, "sonda $probeId ya estaba marcada como avisada")
        }
    }

    companion object {
        /** La clave del identificador de la sonda en los datos de entrada del trabajo. */
        const val KEY_PROBE_ID = "probeId"

        private const val TAG = "LectioRetention"
    }
}
