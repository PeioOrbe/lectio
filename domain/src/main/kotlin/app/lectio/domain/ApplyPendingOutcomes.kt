package app.lectio.domain

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * El barrido de las sesiones cerradas que el adaptativo no ha leído (docs/04 §6, fase 5): pasa
 * por [ApplySessionOutcome], **en orden de `startedAt`**, cada sesión cerrada con familia de modo
 * (docs/10 §92b) que no tenga fila en `adaptive_update`. Una sin familia nunca la tendrá y se deja
 * fuera; una sin fatiga entra sin ella, que es lo que hay.
 *
 * Recoge lo que quedó sin ajuste porque el lector salió de la pantalla de fatiga sin guardar,
 * porque dejó el cuestionario a medias o porque la sesión es anterior al adaptativo. **Las sesiones
 * de las fases 1–4 que ya estaban en el móvil entran así, en orden, la primera vez que corre en la
 * v6**: es a propósito. Su comprensión, cuando la tiene, es una observación como cualquier otra, y
 * así el bucket parte de lo que ya se midió y no de cero. Lo que no tienen es informe de fatiga, así
 * que no mueven la racha ni el tope de §6.4.
 *
 * **Solo puede correr donde ningún cierre esté en curso**, y por eso no va al arrancar la app. El
 * lector cierra la sesión (`endedAt`) antes del cuestionario; la comprensión se escribe al corregir
 * y la fatiga al guardar, y el cuestionario y la fatiga son destinos que la navegación restaura
 * tras una muerte del proceso. Un barrido en `Application.onCreate` encontraba justo esa sesión
 * —cerrada y sin ajuste— y la aplicaba sin comprensión (`NOT_MEASURED`) o sin fatiga; el `upTo`
 * del resumen, un momento después, devolvía la fila guardada (el cortocircuito idempotente de
 * [ApplySessionOutcome]), y como el historial del bucket solo lee las sesiones que dejaron ajuste
 * observado, la comprensión que se midió después no entraba nunca en la curva. Se llama desde
 * estos sitios, y en ninguno puede haber un cierre a medias:
 * - **Cada vez que el inicio pasa a primer plano** (`HomeViewModel.onResumed`, en `ON_RESUME`): el
 *   cuestionario, la fatiga y el resumen se apilan encima del inicio, y restaurados tras una muerte
 *   del proceso el inicio no llega a primer plano hasta que se sale de ellos; tampoco con la vista
 *   previa del atrás predictivo, que solo lo lleva a `STARTED`.
 * - **Desde `SuggestedStart`**, que barre antes de sugerir, con tres llamadores:
 *   - **el lector y el marcapasos del modo 1, al empezar una lectura nueva**: antes de otra
 *     lectura, el cierre de la anterior ya terminó o se abandonó;
 *   - **«Entrenar», al pasar a primer plano** (`ON_RESUME`, como el inicio, y nunca en la vista
 *     previa del atrás predictivo): pide la sugerencia para pintar el plan, no para leer, y la
 *     condición la cumple por el momento en que la pide, no por empezar nada.
 *
 *   Cualquier llamador nuevo de `SuggestedStart` barre con él, y tiene que cumplir la misma
 *   condición.
 * - **Antes del ajuste de una sesión recién cerrada** ([upTo]): las anteriores primero, y después
 *   ella, para que el orden del historial sea el de las sesiones y no el de quién llegó antes al
 *   resumen. Es el único que aplica una sesión con su cierre recién terminado, porque lo pide el
 *   resumen cuando la fatiga ya está guardada.
 *
 * Es un `@Singleton` con un cerrojo: `ApplySessionOutcome` es idempotente entre llamadas, no entre
 * dos que se solapan, y el índice único de `adaptive_update` haría fallar a la segunda.
 *
 * **Cada sesión se aplica entera aunque cancelen a quien barre** ([NonCancellable]): dentro de
 * [ApplySessionOutcome], el ajuste y el perfil son dos escrituras, y lo que cae entre las dos —la
 * racha de fatiga de esa sesión— no se recupera, porque la repetición devuelve la fila guardada sin
 * recalcularla. La cancelación sí se mira **entre** sesiones: la siguiente espera a otro barrido,
 * con el orden intacto.
 *
 * Si una sesión falla, el barrido se detiene ahí y sube una [PendingOutcomeException] con su
 * identificador, para que quien la registre diga cuál fue: las siguientes esperan al próximo
 * barrido, que vuelve a intentarlo, y aplicarlas saltándose la fallida rompería el orden. Un fallo
 * determinista bloquea así todos los barridos siguientes; saltarla tras varios intentos es una
 * decisión que no se toma aquí.
 *
 * **Asimetría conocida** con las sesiones sin familia: [upTo] aplica la suya —[ApplySessionOutcome]
 * la acepta, y actualiza con ella los máximos del perfil y el nivel—, pero el barrido las deja
 * fuera, porque `adaptive_update` exige un bucket y no habría fila que las diera por aplicadas:
 * `closedWithoutOutcome` las devolvería siempre. Hoy ningún modo sin familia cierra sesiones (el
 * ejercicio de campo visual, la prueba de comprensión, la exploración y la sesión compuesta llegan
 * en la fase 6); cuando lo hagan, o la consulta las excluye o llevan una marca propia, y mientras
 * tanto una de ellas solo cuenta para el perfil si pasa por el resumen.
 */
class ApplyPendingOutcomes(
    private val sessions: SessionRepository,
    private val apply: ApplySessionOutcome,
) {
    private val lock = Mutex()

    /**
     * Aplica las pendientes empezadas antes de [before] —todas, si es `null`— y devuelve sus
     * identificadores en el orden en que se aplicaron. Idempotente: una sesión aplicada deja su fila
     * y no vuelve a salir. Falla con [PendingOutcomeException] en la primera que no se pueda aplicar.
     */
    suspend operator fun invoke(before: Instant? = null): List<String> = lock.withLock { sweep(before) }

    /**
     * Las pendientes anteriores a [sessionId] y después ella, bajo el mismo cerrojo; devuelve lo que
     * dejó **esa** sesión. Es lo que el resumen pide (docs/07 §7.4). Si una anterior falla, sube su
     * [PendingOutcomeException] y esta no se aplica; si falla esta, falla como [ApplySessionOutcome]
     * —la sesión no existe o sigue abierta—, con las anteriores ya aplicadas.
     */
    suspend fun upTo(sessionId: String): SessionOutcome = lock.withLock {
        val session = requireNotNull(sessions.get(sessionId)) { "no hay sesión $sessionId" }
        sweep(before = session.startedAt)
        applyWhole(sessionId)
    }

    private suspend fun sweep(before: Instant?): List<String> = sessions.closedWithoutOutcome()
        .filter { it.adaptiveBucket() != null && (before == null || it.startedAt.isBefore(before)) }
        .map { session ->
            currentCoroutineContext().ensureActive()
            runCatching { applyWhole(session.id) }.getOrElse {
                if (it is CancellationException) throw it
                throw PendingOutcomeException(session.id, it)
            }
            session.id
        }

    private suspend fun applyWhole(sessionId: String): SessionOutcome = withContext(NonCancellable) {
        apply(sessionId)
    }
}

/**
 * El barrido se detuvo en [sessionId]: [cause] dice por qué. Lleva el identificador porque quien
 * barre no sabe qué sesión estaba aplicando, y un registro sin él no deja arreglar nada.
 */
class PendingOutcomeException(
    val sessionId: String,
    cause: Throwable,
) : IllegalStateException("no se pudo aplicar la sesión $sessionId en el adaptativo", cause)
