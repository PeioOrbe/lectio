package app.lectio.trainer

import android.app.Application
import android.util.Log
import app.lectio.domain.PruneTimingSamples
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
 * Hoy, la poda de las muestras de timing (docs/10 §29b: se borran a los 6 meses y los agregados
 * de cada bloque se quedan). Va al arrancar y no en una tarea programada: la app solo graba
 * muestras mientras se usa, y una consulta de borrado por arranque no cuesta nada.
 */
@HiltAndroidApp
class LectioApplication : Application() {
    /**
     * Perezoso: construir el caso de uso abre el grafo de la persistencia, y eso se hace ya en el
     * hilo de E/S, no en el principal.
     */
    @Inject
    lateinit var pruneTimingSamples: dagger.Lazy<PruneTimingSamples>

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
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
