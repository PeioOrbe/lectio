package app.lectio.trainer

import android.app.Application
import android.util.Log
import app.lectio.domain.ApplyPendingOutcomes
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
 * Tres cosas:
 *
 *  - La poda de las muestras de timing (docs/10 §29b: se borran a los 6 meses y los agregados de
 *    cada bloque se quedan). Va al arrancar y no en una tarea programada: la app solo graba
 *    muestras mientras se usa, y una consulta de borrado por arranque no cuesta nada.
 *  - La carga del corpus curado empaquetado (docs/06 §2). Es idempotente y se reconoce por el
 *    hash, así que a partir del segundo arranque no hace nada; ponerla aquí y no en una pantalla
 *    es lo que hace que el corpus esté desde el primer uso, sin un botón que haya que acertar.
 *  - El barrido de las sesiones cerradas que el adaptativo no leyó (docs/04 §6, fase 5): las que
 *    salieron de la fatiga sin guardar, las que el proceso cortó antes del resumen y, la primera
 *    vez que arranque la v6, las de las fases 1–4 que ya estaban en el móvil, en orden. Es
 *    idempotente como la carga del corpus: lo aplicado deja su fila y no vuelve a salir.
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

    @Inject
    lateinit var applyPendingOutcomes: dagger.Lazy<ApplyPendingOutcomes>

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
            // Comparte cerrojo con el resumen de la sesión: nunca aplican la misma sesión a la vez.
            val applied = applyPendingOutcomes.get().invoke()
            if (applied.isNotEmpty()) Log.i(TAG, "applied ${applied.size} pending session outcomes")
        }
    }

    private companion object {
        const val TAG = "Lectio"
    }
}
