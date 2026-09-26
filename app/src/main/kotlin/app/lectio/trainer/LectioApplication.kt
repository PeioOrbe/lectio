package app.lectio.trainer

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import app.lectio.data.sessions.DailyExportWorker
import app.lectio.data.sessions.RetentionAlertState
import app.lectio.data.sessions.RetentionQueueGate
import app.lectio.data.sessions.RetentionQueueOutcome
import app.lectio.domain.LoadCorpus
import app.lectio.domain.PruneTimingSamples
import app.lectio.domain.summary
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Raíz del grafo de Hilt (docs/10 §16a), **fábrica de los trabajos de WorkManager** y sitio del
 * mantenimiento que la app hace al arrancar, en segundo plano: onCreate no espera a nada.
 *
 * Cuatro cosas:
 *
 *  - La poda de las muestras de timing (docs/10 §29b: se borran a los 6 meses y los agregados de
 *    cada bloque se quedan). Va al arrancar y no en una tarea programada: la app solo graba
 *    muestras mientras se usa, y una consulta de borrado por arranque no cuesta nada.
 *  - La carga del corpus curado empaquetado (docs/06 §2). Es idempotente y se reconoce por el
 *    hash, así que a partir del segundo arranque no hace nada; ponerla aquí y no en una pantalla
 *    es lo que hace que el corpus esté desde el primer uso, sin un botón que haya que acertar.
 *  - **Dejar que la cola de las sondas de retención obedezca al interruptor** (`RetentionQueueGate`,
 *    docs/03 §5.1). Dos cosas en una: repone las citas que la cola no tiene y las filas sí —la base de
 *    WorkManager **no se respalda**, así que tras un cambio de móvil, una restauración o una limpieza del
 *    sistema llegan las filas de `retention_probe` sin ninguna cita puesta— y las **saca** de la cola
 *    cuando las pruebas diferidas están apagadas. Antes esto era una llamada suelta a `RescheduleRetention`
 *    que no miraba el interruptor, y entonces cada arranque reponía lo que el lector acababa de apagar.
 *    Reponer es idempotente por el contrato de `RetentionScheduler` —un trabajo único por sonda, con su
 *    instante recalculado de la fila—, y **sí puede ir aquí**, al contrario que el barrido del adaptativo:
 *    no lee ni escribe nada de una sesión que pueda estar cerrándose, solo copia citas de la base a la
 *    cola. No termina: se queda mirando los ajustes mientras el proceso viva, que es lo que hace que
 *    apagar el interruptor cancele lo ya encolado.
 *  - **Dejar puesto el trabajo periódico de la copia diaria** (`DailyExportWorker`, docs/03 §5.1 punto 2).
 *    Con `KEEP`, así que arrancar la app muchas veces en un día no reinicia su ventana ni provoca copias.
 *
 * El barrido de las sesiones que el adaptativo no leyó (`ApplyPendingOutcomes`) **no** va aquí,
 * aunque sea mantenimiento idempotente como las cuatro: al arrancar tras una muerte del proceso, la
 * navegación restaura el cuestionario o la fatiga de una sesión ya cerrada, y el barrido la aplicaba
 * sin la comprensión o la fatiga que se guardaban un momento después, para siempre. Corre donde
 * ningún cierre puede estar en curso: al componerse el inicio y al empezar una lectura (KDoc de
 * `ApplyPendingOutcomes`).
 */
@HiltAndroidApp
class LectioApplication :
    Application(),
    Configuration.Provider {
    /**
     * Perezoso: construir el caso de uso abre el grafo de la persistencia, y eso se hace ya en el
     * hilo de E/S, no en el principal.
     */
    @Inject
    lateinit var pruneTimingSamples: dagger.Lazy<PruneTimingSamples>

    @Inject
    lateinit var loadCorpus: dagger.Lazy<LoadCorpus>

    @Inject
    lateinit var retentionQueue: dagger.Lazy<RetentionQueueGate>

    /**
     * La fábrica que sabe construir un `@HiltWorker` con sus dependencias inyectadas.
     *
     * **No es perezosa**: la pide WorkManager al inicializarse, que puede ser antes de que corra cualquier
     * cosa de `onCreate`, y en un proceso que el sistema arrancó solo para ejecutar un trabajo. Que la
     * fábrica se use de verdad depende además de **quitar el inicializador por omisión de WorkManager del
     * manifiesto**: con él dentro, WorkManager se inicializa solo, sin esta configuración, y construye los
     * trabajos con la fábrica de serie, que no sabe inyectar nada y falla al instanciarlos.
     */
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    /**
     * El trabajo de la app que no es de ninguna pantalla. [SupervisorJob]: un fallo no cancela lo
     * demás; y un fallo no tumba la app, se registra y ya: la poda vuelve a intentarse en el
     * siguiente arranque.
     */
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e -> Log.w(TAG, "maintenance failed", e) },
    )

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            val pruned = pruneTimingSamples.get().invoke()
            if (pruned > 0) Log.i(TAG, "pruned $pruned timing samples")
        }
        appScope.launch {
            // El resumen dice cuántos conjuntos son de calidad A y por qué los demás no lo son.
            // Va al registro local y a ninguna otra parte (docs/10 §30a+b).
            Log.i(TAG, loadCorpus.get().invoke().summary())
        }
        appScope.launch {
            // El trabajo de la copia diaria, que WorkManager conserva entre arranques.
            DailyExportWorker.enqueue(WorkManager.getInstance(this@LectioApplication))
        }
        appScope.launch {
            // En su propia corrutina y la última: **esta no termina**. Se queda mirando los ajustes, de
            // modo que apagar las pruebas diferidas cancele lo que ya estaba encolado y encenderlas o
            // cambiar la hora del aviso lo vuelva a poner. La primera pasada es la reposición del arranque.
            retentionQueue.get().keepInSync { Log.i(TAG, describe(it)) }
        }
    }

    /**
     * Qué hizo la cola de las sondas, en una línea del registro **local** (nunca sale del móvil, docs/10
     * §30a+b). El `when` es exhaustivo a propósito: un estado nuevo rompe la compilación aquí en vez de
     * contarse como uno de los que ya hay.
     */
    private fun describe(outcome: RetentionQueueOutcome): String {
        val probes = outcome.pendingProbes
        return when (outcome.state) {
            RetentionAlertState.ALERTING -> "sondas de retención: $probes citas puestas en la cola"
            RetentionAlertState.WAITING_FOR_APP ->
                "sondas de retención sin hora de aviso: $probes esperan a que se abra la app"
            RetentionAlertState.OFF_BY_READER ->
                "sondas de retención apagadas en Ajustes: $probes citas fuera de la cola"
            RetentionAlertState.OFF_AFTER_MISSES ->
                "sondas de retención apagadas por la app: $probes citas fuera de la cola"
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
