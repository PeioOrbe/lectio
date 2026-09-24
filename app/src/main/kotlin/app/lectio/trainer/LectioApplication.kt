package app.lectio.trainer

import android.app.Application
import android.util.Log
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
 * Raíz del grafo de Hilt (docs/10 §16a) y del mantenimiento que la app hace al arrancar, en
 * segundo plano: onCreate no espera a nada.
 *
 * Dos cosas:
 *
 *  - La poda de las muestras de timing (docs/10 §29b: se borran a los 6 meses y los agregados de
 *    cada bloque se quedan). Va al arrancar y no en una tarea programada: la app solo graba
 *    muestras mientras se usa, y una consulta de borrado por arranque no cuesta nada.
 *  - La carga del corpus curado empaquetado (docs/06 §2). Es idempotente y se reconoce por el
 *    hash, así que a partir del segundo arranque no hace nada; ponerla aquí y no en una pantalla
 *    es lo que hace que el corpus esté desde el primer uso, sin un botón que haya que acertar.
 *
 * El barrido de las sesiones que el adaptativo no leyó (`ApplyPendingOutcomes`) **no** va aquí,
 * aunque sea mantenimiento idempotente como estas dos: al arrancar tras una muerte del proceso, la
 * navegación restaura el cuestionario o la fatiga de una sesión ya cerrada, y el barrido la aplicaba
 * sin la comprensión o la fatiga que se guardaban un momento después, para siempre. Corre donde
 * ningún cierre puede estar en curso: al componerse el inicio y al empezar una lectura (KDoc de
 * `ApplyPendingOutcomes`).
 */
@HiltAndroidApp
class LectioApplication : Application() {
    /**
     * Perezoso: construir el caso de uso abre el grafo de la persistencia, y eso se hace ya en el
     * hilo de E/S, no en el principal.
     */
    @Inject
    lateinit var pruneTimingSamples: dagger.Lazy<PruneTimingSamples>

    @Inject
    lateinit var loadCorpus: dagger.Lazy<LoadCorpus>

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
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
