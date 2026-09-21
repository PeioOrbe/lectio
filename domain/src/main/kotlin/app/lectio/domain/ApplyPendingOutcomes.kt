package app.lectio.domain

import java.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * El barrido de las sesiones cerradas que el adaptativo no ha leído (docs/04 §6, fase 5): pasa
 * por [ApplySessionOutcome], **en orden de `startedAt`**, cada sesión cerrada con familia de modo
 * (docs/10 §92b) que no tenga fila en `adaptive_update`. Una sin familia nunca la tendrá y se deja
 * fuera; una sin fatiga entra sin ella, que es lo que hay.
 *
 * Se llama en dos sitios, y por eso es un `@Singleton` con un cerrojo:
 * - **Al arrancar la app** (`LectioApplication`), como la poda de muestras: recoge lo que quedó sin
 *   ajuste porque el lector salió de la pantalla de fatiga sin guardar, porque el proceso murió
 *   antes del resumen, o porque la sesión es anterior al adaptativo. **Las sesiones de las fases
 *   1–4 que ya estaban en el móvil entran así, en orden, la primera vez que arranque la v6**: es a
 *   propósito. Su comprensión, cuando la tiene, es una observación como cualquier otra, y así el
 *   bucket parte de lo que ya se midió y no de cero. Lo que no tienen es informe de fatiga, así que
 *   no mueven la racha ni el tope de §6.4.
 * - **Antes del ajuste de una sesión recién cerrada** ([upTo]): las anteriores primero, y después
 *   ella, para que el orden del historial sea el de las sesiones y no el de quién llegó antes al
 *   resumen. El cerrojo hace que el arranque y el resumen no apliquen la misma sesión a la vez:
 *   `ApplySessionOutcome` es idempotente entre llamadas, no entre dos que se solapan, y el índice
 *   único de `adaptive_update` haría fallar a la segunda.
 *
 * Si una sesión falla, el barrido se detiene ahí y la excepción sube: las siguientes esperan al
 * próximo arranque, que vuelve a intentarlo, y aplicarlas saltándose la fallida rompería el orden.
 */
class ApplyPendingOutcomes(
    private val sessions: SessionRepository,
    private val apply: ApplySessionOutcome,
) {
    private val lock = Mutex()

    /**
     * Aplica las pendientes empezadas antes de [before] —todas, si es `null`— y devuelve sus
     * identificadores en el orden en que se aplicaron. Idempotente: una sesión aplicada deja su fila
     * y no vuelve a salir.
     */
    suspend operator fun invoke(before: Instant? = null): List<String> = lock.withLock { sweep(before) }

    /**
     * Las pendientes anteriores a [sessionId] y después ella, bajo el mismo cerrojo; devuelve lo que
     * dejó **esa** sesión. Es lo que el resumen pide (docs/07 §7.4). Falla como [ApplySessionOutcome]
     * si la sesión no existe o sigue abierta.
     */
    suspend fun upTo(sessionId: String): SessionOutcome = lock.withLock {
        val session = requireNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        sweep(before = session.startedAt)
        apply(sessionId)
    }

    private suspend fun sweep(before: Instant?): List<String> = sessions.closedWithoutOutcome()
        .filter { it.adaptiveBucket() != null && (before == null || it.startedAt.isBefore(before)) }
        .map { session ->
            apply(session.id)
            session.id
        }
}
