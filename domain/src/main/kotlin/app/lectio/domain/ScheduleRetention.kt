package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import java.time.Duration
import java.time.Instant

/**
 * Cuánto se espera para cada ventana (docs/06 §7).
 *
 * Está aquí y no en [DelayBucket] a propósito: el enum vive en `:core:model` y lo leen la base y las
 * pantallas, que no tienen por qué saber de plazos. Y `IMMEDIATE` y `MIN_10` no aparecen porque no
 * son citas que espere nadie: la inmediata la responde el lector al terminar el paso, y la de diez
 * minutos la sirve la propia sesión, con el reparto 3 + 3 de `StepQuestionSplit` que trajo la fase 6.
 * Lo que necesita cola del sistema, y por tanto fila en `retention_probe`, son las dos largas.
 */
private val PLAZO: Map<DelayBucket, Duration> = mapOf(
    DelayBucket.HOURS_24 to Duration.ofHours(24),
    DelayBucket.DAYS_7 to Duration.ofDays(7),
)

/**
 * Qué pasó al intentar programar las pruebas diferidas de una lectura que acaba de cerrarse.
 *
 * No es un `Boolean` porque los tres «no» se dicen distinto en el resumen, y decir el que no es
 * hace creer que la app hizo algo que no hizo (docs/00 P1).
 */
sealed interface RetentionPlan {
    /** Las citas que quedaron puestas, en orden de plazo. */
    data class Scheduled(val probes: List<RetentionProbeRecord>) : RetentionPlan

    /**
     * El texto es del corpus curado: la retención diferida **no se mide** y no se programa nada.
     *
     * A las ventanas largas les tocaría la variante C, y la C no está escrita (docs/06 §7 y §2.4).
     * Servir la A o la B mediría memoria de la prueba y quemaría una variante que una medida
     * comparable necesita virgen. Programar la cita igualmente sería peor que no programarla: el
     * lector recibiría un aviso para una prueba que al abrirse solo puede decir «sin medir».
     */
    data object CuratedWithoutVariant : RetentionPlan

    /** El lector las tiene apagadas, o se apagaron solas tras tres seguidas sin responder (§96d). */
    data object Disabled : RetentionPlan

    /** La lectura no dejó preguntas que diferir: sin conjunto no hay nada sobre lo que preguntar. */
    data object NothingToAsk : RetentionPlan
}

/**
 * Programa las pruebas diferidas de una lectura recién cerrada (docs/06 §7).
 *
 * **Cuándo se llama**: después de escribir la comprensión de la sesión, nunca antes. La sonda
 * depende de qué conjunto se gastó, y ese dato no existe hasta que el cuestionario ha corregido.
 *
 * **Qué programa**: las dos ventanas largas, 24 horas y 7 días. La inmediata la responde el lector
 * al terminar, y la de diez minutos la sirve la propia sesión desde el reparto 3 + 3 de la fase 6:
 * ninguna de las dos necesita cola del sistema ni sobrevive a la sesión, que es lo que distingue a
 * una sonda de una pregunta.
 *
 * **Sobre qué texto**: solo sobre texto propio. En un texto del corpus devuelve
 * [RetentionPlan.CuratedWithoutVariant] y no escribe nada, por lo que dice ese caso.
 *
 * **Idempotente, y por ventana**: si la sesión ya tiene sus sondas devuelve las que hay sin tocarlas,
 * y si solo tiene una —el cierre murió a medias— crea **la que falta** en vez de dar la sesión por
 * programada con la mitad de sus citas. Las citas ya respondidas no se reabren, y el índice único
 * de `retention_probe` es la última defensa si dos cierres corren a la vez (G230).
 */
class ScheduleRetention(
    private val probes: RetentionRepository,
    private val scheduler: RetentionScheduler,
    private val ids: IdSource,
) {
    suspend operator fun invoke(
        reading: ClosedReading,
        enabled: Boolean,
    ): RetentionPlan = when {
        !enabled -> RetentionPlan.Disabled
        reading.curatedText -> RetentionPlan.CuratedWithoutVariant
        reading.questionSetId == null -> RetentionPlan.NothingToAsk
        else -> scheduleFor(reading, reading.questionSetId)
    }

    private suspend fun scheduleFor(
        reading: ClosedReading,
        questionSetId: String,
    ): RetentionPlan {
        // Por ventana y no todo-o-nada: si un cierre anterior escribió una sonda y murió antes de la
        // otra, mirar solo «¿hay alguna?» daría la sesión por programada con la mitad de sus citas, y
        // la de 7 días no se crearía nunca. Se completa lo que falte.
        val already = probes.probesOf(reading.sessionId)
        val yaPuestas = already.map { it.delayBucket }.toSet()
        val faltan = PLAZO.entries.sortedBy { it.value }.filterNot { it.key in yaPuestas }
        if (faltan.isEmpty()) return RetentionPlan.Scheduled(already.sortedBy { it.scheduledFor })

        val puestas = faltan.map { (bucket, plazo) ->
            // El origen es el fin de la lectura y no el reloj de ahora: es el contrato del que
            // depende que el retraso efectivo de docs/06 §7 se pueda derivar sin guardarlo (G229).
            val probe = RetentionProbeRecord(
                id = ids.newId(),
                originSessionId = reading.sessionId,
                originBlockId = reading.blockId,
                scheduledFor = reading.readEndedAt.plus(plazo),
                completedAt = null,
                delayBucket = bucket,
                score = null,
                questionSetId = questionSetId,
                notifiedAt = null,
            )
            probes.save(probe)
            scheduler.schedule(probe.id, bucket, probe.scheduledFor)
            probe
        }
        return RetentionPlan.Scheduled((already + puestas).sortedBy { it.scheduledFor })
    }
}

/**
 * La lectura que se acaba de cerrar, que es sobre lo que se decide si hay prueba diferida.
 *
 * Van juntos porque son hechos de **una misma lectura** y ninguno se entiende suelto: preguntar por
 * el `questionSetId` sin saber si el texto era del corpus lleva justo al error que
 * [RetentionPlan.CuratedWithoutVariant] existe para evitar.
 */
data class ClosedReading(
    val sessionId: String,
    val blockId: String?,
    /** El conjunto que gastó la prueba inmediata; null si la lectura no tuvo preguntas. */
    val questionSetId: String?,
    /** Si el texto es del corpus curado: entonces la ventana larga necesitaría la variante C. */
    val curatedText: Boolean,
    /** El fin de la lectura, del que cuelgan los dos plazos. Nunca el reloj de quien programa. */
    val readEndedAt: Instant,
)

/**
 * Vuelve a poner en la cola las sondas que siguen sin responder (docs/03 §5.1).
 *
 * Hace falta porque la base de WorkManager **no se respalda**: la cola de otro móvil no significa
 * nada en este, así que al restaurar o al cambiar de dispositivo llegan las filas de
 * `retention_probe` sin ninguna cita puesta. También cubre el caso mundano de que el sistema tire la
 * cola.
 *
 * Es idempotente por el contrato de [RetentionScheduler]: reprogramar una sonda deja una sola cita.
 * Una cuya hora ya pasó se programa igualmente, con su instante original: la cola la disparará en
 * cuanto pueda, y el retraso real queda registrado, que es lo que pide la ventana de gracia de
 * docs/06 §7. No se adelanta la hora para que «parezca» puntual.
 */
class RescheduleRetention(
    private val probes: RetentionRepository,
    private val scheduler: RetentionScheduler,
) {
    suspend operator fun invoke(): Int {
        val pendientes = probes.pending()
        pendientes.forEach { scheduler.schedule(it.id, it.delayBucket, it.scheduledFor) }
        return pendientes.size
    }
}
