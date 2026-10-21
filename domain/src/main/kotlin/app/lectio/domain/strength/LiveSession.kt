package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * La sesión en vivo de una sesión de fuerza (fase 12, contrato de la capa D, §4; G759): **la única** que escribe sus
 * series, sus reps y sus dudas mientras exista, y lo que enseñan la pantalla de grabación y «Sesión terminada».
 *
 * **Un actor.** Una corrutina lee, en orden y de una en una, las entradas de un canal sin límite: lo que manda el PC
 * por cada conexión, marcado con su número, y el fin de cada conexión ([EventRelay]); el estado del enlace; «la
 * pantalla enseña esta duda»; las respuestas; «corregir esta serie»; «Están bien» de «Las cargas de hoy»; el final
 * de la grabación y el de las preguntas.
 * Así **una respuesta que llega a la vez que la primera rep de la serie siguiente tiene un ganador definido**: el orden
 * del canal. Si la respuesta va antes, lo que abra cae en el descanso de su serie; si va detrás, el descanso ya acabó y
 * va al final. Lo que hace con cada entrada es de [LiveMachine], y lo que escribe, de [LiveCore].
 *
 * La crea [LiveRecording] para **toda** sesión, con directo o sin él: sin PC se queda en [LivePhase.NoDetection] y
 * contesta igual a «corregir esta serie», que sin series no tiene qué corregir. Vive en un trabajo propio, hijo del
 * ámbito del proceso y no del de la grabación, porque **después de parar sigue viva** en
 * [StrengthRecorder.lastStopped] para contestar las dudas del final con las lecturas en memoria, hasta [endQuestions]
 * o hasta que empieza otra sesión (contrato §4.3).
 */
class LiveSession internal constructor(
    private val machine: LiveMachine,
    scope: CoroutineScope,
    /** Se llama una vez, cuando el actor acaba, por lo que sea: quien la guardaba deja de tenerla. */
    private val onEnded: (LiveSession) -> Unit,
) {
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val inputs = Channel<LiveInput>(Channel.UNLIMITED)

    val sessionId: String = machine.sessionId

    /** Lo que enseña la pantalla, al día tras cada entrada (contrato §4.2). */
    val view: StateFlow<LiveView> = machine.view

    /**
     * Los pitidos: uno por cada rep aceptada y otro al cerrar una serie por su pausa, con sus instantes del vídeo.
     * Caliente y sin réplica: quien los toca se suscribe al empezar la grabación.
     */
    val signals: Flow<LiveSignal> = machine.signals

    /** Si el actor ya acabó: después no contesta nada, y quien contesta va a la base ([AnswerStrengthDoubt]). */
    @Volatile
    internal var ended: Boolean = false
        private set

    init {
        CoroutineScope(scope.coroutineContext + job).launch { run() }
    }

    /**
     * La pantalla enseña la duda [doubtId]: se apunta cuándo (`askedAt`), la primera vez y solo si sigue pendiente. No
     * espera a que se escriba.
     */
    fun shown(doubtId: String) {
        send(LiveInput.Shown(doubtId))
    }

    /**
     * Se sale de «Sesión terminada» (contrato §4.1): las que siguen pendientes ya no se pueden contestar y pasan a
     * `UNANSWERED` —«sin confirmar» para siempre—, y esta sesión en vivo deja de contestar. Devuelve cuántas cerró.
     * **Solo después de parar**: grabando no hace nada y devuelve 0, porque las del descanso se siguen pudiendo
     * contestar. Si no se pueden cerrar, el fallo sube y sigue contestando.
     */
    suspend fun endQuestions(): Int = ask { reply: CompletableDeferred<Int?> -> LiveInput.EndQuestions(reply) } ?: 0

    /** Una entrada más, al final del canal; false si el actor ya acabó. No espera nada. */
    internal fun send(input: LiveInput): Boolean = inputs.trySend(input).isSuccess

    /** null si el actor ya acabó: entonces se contesta contra la base. Los fallos suben a quien llama. */
    internal suspend fun answer(
        doubtId: String,
        answer: String,
    ): DoubtAnswer? = ask { reply: CompletableDeferred<DoubtAnswer?> -> LiveInput.Answer(doubtId, answer, reply) }

    internal suspend fun correct(
        setId: String,
        kind: DoubtKind,
        answer: String,
    ): DoubtAnswer? = ask { reply: CompletableDeferred<DoubtAnswer?> -> LiveInput.Correct(setId, kind, answer, reply) }

    /** «Están bien» de «Las cargas de hoy» (`LiveCore.confirmLoads`), por el actor; null si el actor ya acabó. */
    internal suspend fun confirmLoads(setIds: List<String>): List<DoubtAnswer>? =
        ask { reply: CompletableDeferred<List<DoubtAnswer>?> -> LiveInput.ConfirmLoads(setIds, reply) }

    /** La grabación paró: detrás de todo lo que ya estaba en el canal. null si el actor ya había acabado. */
    internal suspend fun finish(): LiveOutcome? =
        ask { reply: CompletableDeferred<LiveOutcome?> -> LiveInput.Finish(reply) }

    /** Para el actor sin cerrar nada: lo que quede pendiente lo cierra quien cierra las interrumpidas. */
    internal fun cancel() {
        job.cancel()
    }

    private suspend fun <T : Any> ask(input: (CompletableDeferred<T?>) -> LiveInput): T? {
        val reply = CompletableDeferred<T?>()
        return if (send(input(reply))) reply.await() else null
    }

    /**
     * El actor. Acaba cuando ya no hay nada que preguntar o cuando lo cancelan, y entonces lo que quedaba en el canal
     * se entera de que no tendrá respuesta; también la entrada que tenía entre manos si la cancelación la cortó a
     * medias, para que nadie se quede esperándola.
     */
    private suspend fun run() {
        var current: LiveInput? = null
        try {
            for (input in inputs) {
                current = input
                if (!machine.handle(input)) inputs.close()
                current = null
            }
        } finally {
            ended = true
            inputs.close()
            (current as? LiveInput.Asking<*>)?.abandon()
            generateSequence { inputs.tryReceive().getOrNull() }
                .filterIsInstance<LiveInput.Asking<*>>()
                .forEach { it.abandon() }
            onEnded(this)
        }
    }
}

/** Lo que entra en el actor de una sesión en vivo, en el orden en que llega (contrato §4.1). */
internal sealed interface LiveInput {
    /** Lo que mandó el PC por la conexión [connection]: 1 la primera, y una más por reconexión adoptada. */
    data class Event(
        val connection: Int,
        val event: PcEvent,
    ) : LiveInput

    /** El flujo de la conexión [connection] se acabó, con todo lo suyo ya entregado. */
    data class ConnectionEnded(val connection: Int) : LiveInput

    /** El enlace está cortado ([down]) o manda. */
    data class Link(val down: Boolean) : LiveInput

    data class Shown(val doubtId: String) : LiveInput

    /** Las que esperan respuesta, que les llega por [reply]: null si el actor acabó sin llegar a ellas. */
    sealed class Asking<T : Any>(val reply: CompletableDeferred<T?>) : LiveInput {
        /** Sin respuesta: el actor acabó. No hace nada si ya la tenía. */
        fun abandon() {
            reply.complete(null)
        }

        /** Lo que no se pudo aplicar: quien espera recibe el fallo. */
        open fun fail(failure: Throwable) {
            reply.completeExceptionally(failure)
        }
    }

    class Answer(
        val doubtId: String,
        val answer: String,
        reply: CompletableDeferred<DoubtAnswer?>,
    ) : Asking<DoubtAnswer>(reply)

    class Correct(
        val setId: String,
        val kind: DoubtKind,
        val answer: String,
        reply: CompletableDeferred<DoubtAnswer?>,
    ) : Asking<DoubtAnswer>(reply)

    /** «Están bien» sobre las series [setIds] (capa C2a). */
    class ConfirmLoads(
        val setIds: List<String>,
        reply: CompletableDeferred<List<DoubtAnswer>?>,
    ) : Asking<List<DoubtAnswer>>(reply)

    class Finish(reply: CompletableDeferred<LiveOutcome?>) : Asking<LiveOutcome>(reply) {
        /** Parar tiene que acabar: un fallo aquí es «nada en vivo», no una parada que se queda esperando. */
        override fun fail(failure: Throwable) {
            reply.complete(null)
        }
    }

    class EndQuestions(reply: CompletableDeferred<Int?>) : Asking<Int>(reply)
}

/**
 * Cómo acabó lo que se contó en vivo, al parar (contrato §4.3): lo que enseña «Sesión terminada» y lo que hace falta
 * para decidir si el registro queda definitivo.
 *
 * @property malformed los mensajes que no se entendieron y los eventos de detección de una conexión sin analizador.
 * @property violations las reps que rompieron la promesa del `progress` (`LiveSegmenter.violations`) y las lecturas que
 *   la rompieron: las que llegaron con un instante anterior al último `progress`.
 * @property analyzerConflict llegó otro analizador: desde ahí no se usó nada.
 * @property failures lo que no se pudo aplicar o escribir.
 * @property analyzedUpToMicros el mayor `progress` que se usó; null si ninguno.
 */
internal data class LiveOutcome(
    val sets: List<LiveSet>,
    val pending: List<LiveDoubt>,
    val unreliable: Boolean,
    val analyzer: PcEvent.Analyzer?,
    val malformed: Int,
    val violations: Int,
    val analyzerConflict: Boolean,
    val failures: Int,
    val analyzedUpToMicros: Long?,
) {
    companion object {
        /**
         * Lo de una sesión en vivo que ya no contestaba al parar: nada en vivo, y un fallo, que impide lo definitivo.
         */
        val NOTHING = LiveOutcome(
            sets = emptyList(),
            pending = emptyList(),
            unreliable = false,
            analyzer = null,
            malformed = 0,
            violations = 0,
            analyzerConflict = false,
            failures = 1,
            analyzedUpToMicros = null,
        )
    }
}
