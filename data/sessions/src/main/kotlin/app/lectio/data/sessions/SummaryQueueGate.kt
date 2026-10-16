package app.lectio.data.sessions

import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.BookSummaryEnqueuer
import app.lectio.domain.PresentationGate
import app.lectio.domain.RemoteModelAccess
import app.lectio.domain.SettingsRepository
import app.lectio.domain.SummaryQueueScheduler
import app.lectio.qgen.api.RemoteModelTarget
import java.time.Instant
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Qué hizo la puerta de la cola en una pasada, para el registro **local** de `LectioApplication` (nunca sale
 * del móvil, docs/10 §30a+b).
 *
 * [access] es el estado de los ajustes que la movió, y dice **por qué** no se hizo nada cuando no se hizo:
 * «0 filas» no distingue una función apagada de un aviso sin confirmar, y las dos se arreglan en sitios
 * distintos (P1).
 */
data class SummaryQueueOutcome(
    val access: RemoteModelAccess,
    /**
     * Si la cola se quedó sin despertar **porque alguien presentaba**. Solo puede ser `true` con [access] en
     * [RemoteModelAccess.READY]: en los demás estados la puerta de la presentación no cambia nada.
     */
    val presenting: Boolean,
    /**
     * Filas nuevas en `text_summary`: lo leído desde que se confirmó el aviso y los capítulos y libros que ya
     * se podían encolar.
     */
    val enqueued: Int,
    /** Si se despertó la cola (`SummaryQueueScheduler.kick`). */
    val kicked: Boolean,
    /**
     * El tipo de la excepción que interrumpió esta pasada de la puerta (`java.io.IOException`…), o null si
     * terminó bien. **Solo el tipo**, nunca el mensaje, como en `SummaryQueueWorker`: el mensaje de una
     * excepción de la base puede llevar datos de una fila. Con él, [enqueued] es 0 y [kicked] `false` aunque
     * la pasada llegara a encolar algo antes de fallar: la puerta no cuenta a medias lo que no terminó.
     */
    val failure: String? = null,
)

/**
 * **La cola del modelo del PC obedece a los ajustes y a la puerta de la presentación**, en el arranque y
 * mientras el proceso viva (fase 9, docs/10 §145–§148). Sigue el patrón de [RetentionQueueGate]: el estado de
 * la cola es una **consecuencia** de los ajustes, no de quién los tocó, y así ni Ajustes ni el lector tienen
 * que acordarse de llamar a nadie.
 *
 * **Es quien encola lo leído.** El lector de entrenamiento no sabe que existe una cola (no depende del área 2)
 * y no encola nada al cerrar un trozo; lo encuentra esta puerta **al soltarse la presentación**: con la función lista,
 * primero [BookSummaryEnqueuer.enqueueTouchedSince] con el instante en que se confirmó el aviso de docs/10
 * §147b —es lo único que ve el primer trozo de un libro nuevo, que todavía no tiene filas—, después
 * [BookSummaryEnqueuer.enqueueAllInPipeline] —los capítulos y el libro que se quedaron sin encolar, sin
 * rellenar trozos (R3 de la revisión de la fase 9)— y después [SummaryQueueScheduler.kick]. Cubre así también
 * los pasos de las sesiones con plan, que no pasan por el lector libre, y un proceso que murió antes de
 * encolar: la siguiente liberación o el siguiente arranque los encuentran.
 *
 * **Hoy es la única que encola.** La lectura en páginas (fase 11, G606) será la excepción: el lector cómodo
 * **no toma la puerta** —no presenta nada al ritmo de ningún reloj, y tomarla pararía la cola mientras se lee
 * a gusto—, así que esta puerta no se suelta al terminar sus trozos y no los encontraría hasta la siguiente
 * lectura de entrenamiento o el siguiente arranque. Por eso G606 decide que ahí encole el propio lector, con
 * [BookSummaryEnqueuer.enqueueRead] al cerrar un trozo leído, que despierta la cola si se puede enviar. **Eso
 * todavía no existe**: el lector cómodo está previsto para la capa D de la fase 11, y hasta entonces
 * `enqueueRead` no tiene ningún llamador. Esta puerta no cambia por ello.
 *
 * **Un fallo no la mata** (R5 de la revisión de la fase 9): una excepción que no sea una cancelación en una
 * pasada —la base llena al encolar, WorkManager al despertar la cola o al quitar el trabajo— se da a
 * [keepInSync] con su tipo ([SummaryQueueOutcome.failure]) y la puerta sigue mirando; la emisión siguiente lo
 * vuelve a intentar. Sin eso, el resto del proceso ni se encolaría lo leído ni se despertaría la cola, y
 * apagar la función no quitaría el trabajo, sin que nada lo dijera hasta el siguiente arranque. Lo que no
 * cubre es un fallo del propio `Flow` de los ajustes, que no es de ninguna pasada.
 *
 * **Sin instante de confirmación no se envía nada hacia atrás.** Un ajuste listo sin
 * `remoteLlmAcceptedAt` —guardado por una versión que no lo tenía— no llama a `enqueueTouchedSince`, y nunca
 * con `Instant.EPOCH`: eso mandaría al PC de golpe todo lo leído en meses, que es justo lo que el instante
 * existe para impedir. Lo que ya estaba en la cola sigue su curso.
 *
 * **Qué hace con cada estado** ([RemoteModelAccess]):
 *  - [RemoteModelAccess.OFF] → saca el trabajo de la cola. Apagar la función no puede dejar una pasada
 *    enviando texto. Las filas se quedan como están, y al volver a encenderla **solo salen si vuelves a leer
 *    ese libro tras confirmar el aviso** (`SummaryConsent`, docs/10 §147 y G467): la pasada no pide una fila
 *    encolada antes del instante de la confirmación de un libro no leído desde entonces. Lo que esta puerta
 *    encola al volver a [RemoteModelAccess.READY] —los capítulos y el libro de `enqueueAllInPipeline`, con
 *    su instante de ahora y solo con resúmenes (R3)— sí sale.
 *  - [RemoteModelAccess.READY] con alguien presentando → nada: la despertará su liberación (regla 4).
 *  - [RemoteModelAccess.READY] con la puerta libre → encola y despierta la cola, en ese orden.
 *  - [RemoteModelAccess.NO_SERVER], [RemoteModelAccess.CLEARTEXT_REFUSED] y [RemoteModelAccess.NOT_CONFIRMED]
 *    → nada. No se envía nada sin el aviso confirmado para ese servidor, y tampoco se encola. Si la función
 *    ya estaba en marcha y solo cambió la dirección, lo leído mientras tanto lo encuentra
 *    `enqueueTouchedSince` al confirmar el servidor nuevo, porque confirmarlo no mueve el instante.
 *
 * **Qué la mueve**: el estado de los ajustes, el servidor y el modelo a los que se envía y el instante de la
 * confirmación —nada más: subir la letra no despierta ninguna cola—, y la puerta, **solo con la función
 * lista**. Con la función apagada, que es como viene de fábrica, entrar y salir del lector no toca
 * WorkManager: sin eso cada lectura cancelaría dos veces un trabajo que no existe. El servidor y el modelo
 * entran porque una pasada que paró porque lo que contesta no entiende la petición
 * (`QueueStop.SERVER_INCOMPATIBLE`) no reintenta sola —la del modelo ausente sí, con backoff, pero sin prisa—:
 * la cola vuelve a arrancar cuando cambian los ajustes, y cambiar de modelo o de servidor sin pasar por otro
 * estado sería invisible con solo el estado.
 *
 * **Lo que no ve**, y por qué es inocuo: la puerta es un `StateFlow` y se lee conflada, así que un
 * `enter`/`exit` entero mientras esta puerta encola no se ve. La pasada vuelve a mirar la puerta antes de cada
 * llamada (`ProcessSummaryQueue`), y la siguiente liberación o el siguiente arranque vuelven a despertarla.
 *
 * **Qué no hace**: no envía nada ni llama al PC —eso es la pasada, con [RemoteModelAccess] mirado otra vez
 * antes de cada unidad—, no escribe ajustes y no toca filas más allá de encolar. Recibe la puerta por
 * constructor y nunca lee `PresentationGate.process` (fase 9, arreglo 2).
 */
class SummaryQueueGate @Inject constructor(
    private val settings: SettingsRepository,
    private val gate: PresentationGate,
    private val enqueuer: BookSummaryEnqueuer,
    private val scheduler: SummaryQueueScheduler,
) {
    /**
     * Sigue los ajustes y la puerta y deja la cola como digan, **empezando por los de ahora**: la primera
     * pasada es la del arranque.
     *
     * **No termina nunca**: se queda mirando los dos flujos. Quien la llama la lanza en el ámbito de la
     * aplicación y no espera su resultado. Tampoco la termina el fallo de una pasada: ver el KDoc de la clase.
     *
     * [report] recibe qué se hizo en cada pasada, para el registro local de `LectioApplication`, también la
     * que falló ([SummaryQueueOutcome.failure]). Se pasa como función en vez de escribir aquí en el registro
     * para que esta pieza no dependa de `android.util.Log` y se pueda probar sin mirar una traza, como
     * [RetentionQueueGate.keepInSync].
     */
    suspend fun keepInSync(report: (SummaryQueueOutcome) -> Unit) {
        combine(
            settings.preferences.map { QueueSettings.of(it) }.distinctUntilChanged(),
            gate.presenting,
        ) { queue, presenting -> Wake(queue, presenting = presenting && queue.access.sends) }
            .distinctUntilChanged()
            .collect { report(guarded(it)) }
    }

    /**
     * [reconcile], con una excepción que no sea una cancelación convertida en un informe con su tipo: la
     * siguiente emisión vuelve a intentarlo. La cancelación sigue su camino, que es como se para la puerta.
     */
    private suspend fun guarded(wake: Wake): SummaryQueueOutcome = runCatching { reconcile(wake) }
        .onFailure { if (it !is Exception || it is CancellationException) throw it }
        .getOrElse { failure ->
            SummaryQueueOutcome(
                access = wake.queue.access,
                presenting = false,
                enqueued = 0,
                kicked = false,
                failure = failure.javaClass.name,
            )
        }

    /**
     * Un `when` exhaustivo sobre el acceso: un sexto estado rompe la compilación aquí en vez de caer en la
     * rama de otro, que es como una forma nueva de no poder enviar acabaría enviando.
     */
    private suspend fun reconcile(wake: Wake): SummaryQueueOutcome {
        val access = wake.queue.access
        return when (access) {
            RemoteModelAccess.OFF -> {
                scheduler.cancel()
                SummaryQueueOutcome(access, presenting = false, enqueued = 0, kicked = false)
            }
            RemoteModelAccess.READY -> if (wake.presenting) {
                SummaryQueueOutcome(access, presenting = true, enqueued = 0, kicked = false)
            } else {
                val enqueued = enqueue(wake.queue.acceptedAt)
                scheduler.kick()
                SummaryQueueOutcome(access, presenting = false, enqueued = enqueued, kicked = true)
            }
            RemoteModelAccess.NO_SERVER,
            RemoteModelAccess.CLEARTEXT_REFUSED,
            RemoteModelAccess.NOT_CONFIRMED,
            -> SummaryQueueOutcome(access, presenting = false, enqueued = 0, kicked = false)
        }
    }

    /**
     * Lo leído desde [acceptedAt] y lo que ya estaba en curso, en este orden, y cuántas filas nuevas. Sin
     * [acceptedAt] solo lo que ya estaba en curso: ver el KDoc de la clase.
     */
    private suspend fun enqueue(acceptedAt: Instant?): Int {
        val touched = acceptedAt?.let { enqueuer.enqueueTouchedSince(it) } ?: 0
        return touched + enqueuer.enqueueAllInPipeline()
    }

    /**
     * Lo que de los ajustes mueve la cola. Sale de los ajustes **pasados por `coherent()`**, porque
     * `SettingsRepository` no los normaliza al leerlos: una dirección con espacios o un modelo en blanco
     * guardados por otra versión solo se corrigen ahí, y sin eso un mismo servidor escrito de dos formas
     * contaría como un cambio.
     *
     * [target] y [acceptedAt] solo existen con el acceso [RemoteModelAccess.READY]: en los demás estados no se
     * envía nada, y cambiar el borrador de una dirección sin confirmar no tiene que mover la cola.
     */
    private data class QueueSettings(
        val access: RemoteModelAccess,
        val target: RemoteModelTarget?,
        val acceptedAt: Instant?,
    ) {
        companion object {
            fun of(preferences: UserPreferences): QueueSettings {
                val coherent = preferences.coherent()
                val access = RemoteModelAccess.of(coherent)
                return QueueSettings(
                    access = access,
                    target = RemoteModelAccess.targetOf(coherent),
                    acceptedAt = coherent.remoteLlmAcceptedAt.takeIf { access.sends },
                )
            }
        }
    }

    /** Una razón para mirar la cola: los ajustes y si la puerta está ocupada, esto último solo si importa. */
    private data class Wake(
        val queue: QueueSettings,
        val presenting: Boolean,
    )
}
