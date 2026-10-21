package app.lectio.domain.strength

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * Lo que manda el PC, de cada conexión adoptada a la sesión en vivo (fase 12, contrato de la capa D, §4.1; G816): una
 * corrutina por conexión pasa sus `events` al actor marcados con el número de la conexión —1 la del principio, y una
 * más por reconexión— y, al acabarse el flujo, su fin. Solo se leen los del canal adoptado: uno que se cancela sin
 * adoptar no se lee nunca.
 *
 * **Una conexión detrás de otra**: la de la k + 1 no pasa nada hasta que la de la k ha acabado, así que todo lo de una
 * conexión llega al actor antes que lo de la siguiente, en el orden en que lo mandó el PC, aunque la k tarde en
 * vaciarse. Esperar no pierde nada, porque `LiveChannel.events` guarda lo que llega aunque nadie lo lea todavía.
 *
 * Vive en un trabajo propio: [LiveRecording.close] deja de mandar y de reconectar, pero lo que ya llegó del PC tiene
 * que seguir pasando hasta que la parada lo vacíe ([drain]); lo cancela [cancel] al final de la parada.
 */
internal class EventRelay(
    private val live: LiveSession,
    private val timer: StrengthTimer,
    scope: CoroutineScope,
) {
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val work = CoroutineScope(scope.coroutineContext + job)
    private val lock = Any()
    private var last: Relayed? = null
    private var connections = 0

    /** Empieza a pasar lo de [channel], la conexión que se acaba de adoptar, detrás de lo de la anterior. */
    fun forward(channel: LiveChannel) {
        val relayed = synchronized(lock) {
            Relayed(channel, ++connections, previous = last).also { last = it }
        }
        work.launch { relayed.run(live) }
    }

    /**
     * Espera a que el actor tenga todo lo que mandó [channel], la última conexión (contrato §4.3). Con [finalAck] —el
     * `stop` tuvo su `ack` final, que va en el flujo detrás de todo lo anterior—, hasta que ese `FinalAck` pasa al
     * actor; sin él, cancela la conexión y espera a que su flujo se acabe, que entrega lo que quedara dentro. Como
     * mucho [DRAIN_WAIT_MILLIS] en el [timer]: pasado eso, lo que llegue tarde llega a una sesión ya parada y no entra
     * en nada. Sin conexión, o si [channel] no es la última que se pasa al actor, no hay nada que esperar.
     */
    suspend fun drain(
        channel: LiveChannel?,
        finalAck: Boolean,
    ) {
        val relayed = synchronized(lock) { last }?.takeIf { channel != null && it.channel === channel } ?: return
        if (!finalAck) relayed.channel.cancel()
        val delivered = if (finalAck) relayed.finalAck else relayed.ended
        timer.within(DRAIN_WAIT_MILLIS) { delivered.await() }
    }

    /** Deja de pasar nada: el final de la parada, o un arranque que no llegó a empezar. */
    fun cancel() {
        job.cancel()
    }

    companion object {
        /**
         * Cuánto espera la parada a que el actor tenga lo último del PC 🟦 (contrato §4.3). El `FinalAck` ya está en el
         * flujo cuando `stop` vuelve, y pasar al actor lo que hay en memoria es inmediato: el plazo solo cuenta si algo
         * se ha roto, y no puede dejar «Parar» colgado más que el `ack` final.
         */
        const val DRAIN_WAIT_MILLIS = 10_000L
    }
}

/** Una conexión que se está pasando al actor, y las dos marcas que espera la parada. */
private class Relayed(
    val channel: LiveChannel,
    private val connection: Int,
    private var previous: Relayed?,
) {
    /** El `FinalAck` de esta conexión ya está en el actor, o su flujo se acabó sin él. */
    val finalAck = CompletableDeferred<Unit>()

    /** El flujo de esta conexión se acabó, con todo lo suyo en el actor. */
    val ended = CompletableDeferred<Unit>()

    suspend fun run(live: LiveSession) {
        try {
            previous?.ended?.await()
            // La anterior ya no hace falta: sin soltarla, cada reconexión guardaría todas las de antes.
            previous = null
            // Un flujo que falla se acaba como uno que se cierra: lo que pasó ya está en el actor, y lo demás no llega.
            attempt {
                channel.events.collect { event ->
                    live.send(LiveInput.Event(connection, event))
                    if (event is PcEvent.FinalAck) finalAck.complete(Unit)
                }
            }
        } finally {
            live.send(LiveInput.ConnectionEnded(connection))
            finalAck.complete(Unit)
            ended.complete(Unit)
        }
    }
}

/**
 * [wait] hasta [millis] en este temporizador: true si acabó a tiempo. Cancela lo que quede de las dos esperas al
 * volver, así que no deja ninguna colgando.
 */
internal suspend fun StrengthTimer.within(
    millis: Long,
    wait: suspend () -> Unit,
): Boolean = coroutineScope {
    val settled = CompletableDeferred<Boolean>()
    val waiting = launch {
        wait()
        settled.complete(true)
    }
    val expiring = launch {
        await(millis)
        settled.complete(false)
    }
    try {
        settled.await()
    } finally {
        waiting.cancel()
        expiring.cancel()
    }
}
