package app.lectio.trainer

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.WorkManager
import app.lectio.data.sessions.DailyExportWorker
import app.lectio.data.sessions.FailureLog
import app.lectio.data.sessions.RetentionAlertState
import app.lectio.data.sessions.RetentionQueueGate
import app.lectio.data.sessions.RetentionQueueOutcome
import app.lectio.data.sessions.SummaryQueueGate
import app.lectio.data.sessions.SummaryQueueOutcome
import app.lectio.data.sessions.chainedUncaughtHandler
import app.lectio.domain.LoadCorpus
import app.lectio.domain.PruneTimingSamples
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.summary
import app.lectio.trainer.navigation.StrengthShortcut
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
 * Cinco cosas, y debajo de todas el registro de fallos:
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
 *    apagar el interruptor cancele lo ya encolado. Y **el fallo de una pasada tampoco la termina**: se
 *    registra su tipo y sigue mirando, como la de la cola del modelo (`RetentionQueueGate.keepInSync`).
 *  - **Dejar puesto el trabajo periódico de la copia diaria** (`DailyExportWorker`, docs/03 §5.1 punto 2).
 *    Con `KEEP`, así que arrancar la app muchas veces en un día no reinicia su ventana ni provoca copias.
 *  - **Dejar que la cola del modelo del PC obedezca a los ajustes y a la presentación**
 *    (`SummaryQueueGate`, docs/10 §145–§148). Se dispara al abrir la app, al cambiar sus ajustes y cada
 *    vez que la puerta de la presentación (`PresentationGate`) se libera, que es cuando el lector, el
 *    modo 1, un ejercicio o el calentamiento dejan de presentar. Con la función lista para enviar, encola
 *    lo leído desde que se confirmó el aviso de §147b y arranca la cola; apagada, la saca de WorkManager;
 *    y sin la dirección, o sin el aviso confirmado para ella, **no envía nada** y las filas esperan.
 *    Mientras algo presenta no hace nada (regla 4). Como la de las sondas, **sí puede ir aquí**: encolar es
 *    idempotente —una fila por unidad, insertada con `IGNORE`— y no toca ninguna sesión que pueda estar
 *    cerrándose. Y tampoco termina.
 *
 * **El registro local de fallos** (`FailureLog`, docs/10 §30b) se monta aquí: el manejador global de
 * excepciones escribe en él antes de dejar que el proceso muera como siempre, y también lo hacen el
 * mantenimiento que falla y las dos puertas cuando una pasada no termina. Solo tipos, marcos e instantes,
 * nunca un mensaje. Lo demás —los resúmenes de cada pasada y los `Log.w` de las pantallas— se queda en logcat.
 *
 * El barrido de las sesiones que el adaptativo no leyó (`ApplyPendingOutcomes`) **no** va aquí,
 * aunque sea mantenimiento idempotente como las cinco: al arrancar tras una muerte del proceso, la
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

    @Inject
    lateinit var summaryQueue: dagger.Lazy<SummaryQueueGate>

    /**
     * **No es perezoso**: construirlo no toca el disco (el fichero se resuelve al escribir), y el manejador
     * global tiene que poder escribir sin abrir nada del grafo en mitad de un fallo.
     */
    @Inject
    lateinit var failureLog: FailureLog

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
     * demás; y un fallo no tumba la app, se registra y ya —en logcat y en el fichero de fallos, este
     * sin el mensaje—: la poda vuelve a intentarse en el siguiente arranque.
     */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + maintenanceFailed())

    private fun maintenanceFailed() = CoroutineExceptionHandler { _, e ->
        Log.w(TAG, "maintenance failed", e)
        runCatching { failureLog.record("maintenance", e) }
    }

    override fun onCreate() {
        super.onCreate()
        installFailureLog()
        appScope.launch {
            val pruned = pruneTimingSamples.get().invoke()
            if (pruned > 0) Log.i(TAG, "pruned $pruned timing samples")
        }
        appScope.launch {
            // El resumen dice cuántos conjuntos son de calidad A y por qué los demás no lo son.
            // Va a logcat y a ninguna otra parte (docs/10 §30a); no es un fallo, así que no va al fichero.
            Log.i(TAG, loadCorpus.get().invoke().summary())
        }
        appScope.launch {
            // El trabajo de la copia diaria, que WorkManager conserva entre arranques.
            DailyExportWorker.enqueue(WorkManager.getInstance(this@LectioApplication))
        }
        // Provisional y fuera de las cinco del KDoc: el acceso directo «Fuerza» de Lectio dev hasta la capa G (G761).
        appScope.launch { StrengthShortcut.sync(this@LectioApplication) }
        appScope.launch {
            // En su propia corrutina: **esta no termina**. Se queda mirando los ajustes, de modo que apagar
            // las pruebas diferidas cancele lo que ya estaba encolado y encenderlas o cambiar la hora del
            // aviso lo vuelva a poner. La primera pasada es la reposición del arranque.
            retentionQueue.get().keepInSync { outcome ->
                val failure = outcome.failure
                if (failure != null) {
                    Log.w(TAG, "sondas de retención: la puerta de la cola falló ($failure) y sigue mirando")
                    failureLog.record("retention-queue", "la puerta de la cola falló: $failure")
                } else {
                    Log.i(TAG, describe(outcome))
                }
            }
        }
        appScope.launch {
            // Tampoco termina: mira los ajustes del modelo del PC y la puerta de la presentación. La
            // primera pasada es la del arranque, y las siguientes, cada cambio de ajustes y cada vez que
            // la puerta se libera.
            summaryQueue.get().keepInSync { outcome ->
                val failure = outcome.failure
                if (failure != null) {
                    Log.w(TAG, "preguntas del libro: la puerta de la cola falló ($failure) y sigue mirando")
                    failureLog.record("summary-queue", "la puerta de la cola falló: $failure")
                } else {
                    Log.i(TAG, describe(outcome))
                }
            }
        }
    }

    /**
     * El fallo que nadie captura, al fichero de fallos (docs/10 §30b) **antes** de que el proceso muera.
     *
     * Encadenado siempre al manejador que había: es el de Android, el que mata el proceso y enseña el
     * diálogo, y sin él un fallo en un hilo secundario dejaría la app viva y rota. El encadenado y el
     * `runCatching` del apunte son de `chainedUncaughtHandler`, que tiene su test en `:data:sessions`.
     * Se escribe el tipo, el de cada causa y los marcos, y ningún mensaje (`FailureLogFile`).
     */
    private fun installFailureLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler(
            chainedUncaughtHandler(log = { failureLog.record("uncaught", it) }, previous = previous),
        )
    }

    /**
     * Qué hizo la cola de las sondas, en una línea de logcat (nunca sale del móvil, docs/10 §30a). El `when`
     * es exhaustivo a propósito: un estado nuevo rompe la compilación aquí en vez de contarse como uno de los
     * que ya hay.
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

    /**
     * Qué hizo la cola del modelo del PC, en una línea de logcat y sin nada del texto de ningún libro: ni un
     * trozo, ni un resumen, ni una pregunta (docs/10 §30a). Exhaustivo sobre
     * [RemoteModelAccess] por lo mismo que el de las sondas: un acceso nuevo rompe la compilación aquí en vez
     * de contarse como uno de los que ya hay. Los tres «no se envía nada» se dicen por separado porque se
     * arreglan en sitios distintos de Ajustes.
     */
    private fun describe(outcome: SummaryQueueOutcome): String = when (outcome.access) {
        RemoteModelAccess.OFF -> "preguntas del libro apagadas en Ajustes: sin trabajo en la cola de WorkManager"
        RemoteModelAccess.NO_SERVER -> "preguntas del libro sin dirección del PC: no se envía nada"
        RemoteModelAccess.CLEARTEXT_REFUSED ->
            "preguntas del libro con una dirección http fuera de la red local: no se envía nada"
        RemoteModelAccess.NOT_CONFIRMED ->
            "preguntas del libro sin el aviso confirmado para esa dirección: no se envía nada"
        RemoteModelAccess.READY -> if (outcome.presenting) {
            "preguntas del libro: la cola espera a que termine la presentación"
        } else {
            val kicked = if (outcome.kicked) "; pasada pedida a WorkManager" else ""
            "preguntas del libro: ${outcome.enqueued} filas nuevas en la cola$kicked"
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
