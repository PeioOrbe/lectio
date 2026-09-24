package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import java.time.Instant

/**
 * Las filas de `retention_probe` (docs/03 §2.5), vistas desde el dominio.
 *
 * La tabla es la **fuente de la verdad** de una prueba diferida, y la cola del sistema
 * ([RetentionScheduler]) solo una copia de trabajo: la cola no se respalda —la de otro móvil no
 * significa nada en este— y se vuelve a poner desde estas filas, que sí viajan.
 */
interface RetentionRepository {
    /** Guarda la cita. Falla si ya hay una de esa sesión y esa ventana: el índice es único (G230). */
    suspend fun save(probe: RetentionProbeRecord)

    suspend fun get(id: String): RetentionProbeRecord?

    suspend fun probesOf(sessionId: String): List<RetentionProbeRecord>

    /** Las que tocaban antes de [now] y nadie ha respondido. */
    suspend fun due(now: Instant): List<RetentionProbeRecord>

    /** Todas las que siguen sin responder, hayan vencido o no: con esto se repone la cola. */
    suspend fun pending(): List<RetentionProbeRecord>

    suspend fun markNotified(
        id: String,
        at: Instant,
    )

    suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    )
}

/**
 * Poner y quitar la cita de una sonda en la cola del sistema. Lo implementa `:data:sessions` con
 * WorkManager; el puerto está aquí para que `:domain` no nombre a `androidx.work` (regla 1).
 *
 * **Idempotente por contrato**: programar dos veces la misma sonda deja una sola cita. Quien lo
 * implemente tiene que usar el identificador de la sonda como nombre único del trabajo, porque el
 * cierre de una sesión se puede repetir —la app muere entre escribir la fila y volver— y dos citas
 * darían dos avisos por una sola lectura.
 */
interface RetentionScheduler {
    suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    )

    suspend fun cancel(probeId: String)
}
