package app.lectio.domain

import app.lectio.core.model.RetentionProbeRecord
import app.lectio.engine.metrics.RetentionWindows
import java.time.Instant

/**
 * Si las pruebas diferidas están puestas y, **cuando no lo están, por qué**.
 *
 * No es un `Boolean` porque los dos «apagadas» de esta fase no son el mismo hecho: apagarlas es una
 * decisión del lector, y desactivarse tras tres omisiones seguidas es algo que hizo la app (docs/10
 * §96d). Con un booleano, el resumen de la sesión en la que se cruza el umbral diría que fue el
 * lector, y decir el «no» que no es hace creer que la app hizo algo que no hizo (docs/00 P1).
 *
 * Cuál de los tres es lo dicen los ajustes, y [of] lo lee. Lo que **no** se decide aquí es cuándo se
 * pasa a [OFF_AFTER_MISSES]: contar tres omisiones seguidas pide el historial de sondas, no la lectura
 * que se cierra, y quien las cuenta estampa la fecha con
 * `UserPreferences.withDeferredRetentionProbesDisabledByApp`.
 */
enum class RetentionSwitch {
    /** Puestas: la lectura gana sus citas si el texto y las preguntas lo permiten. */
    ON,

    /** El lector las apagó en Ajustes. */
    OFF_BY_READER,

    /**
     * Se apagaron solas tras tres omisiones seguidas (docs/10 §96d), que añade que la desactivación
     * «deja constancia en Ajustes, para que no desaparezca en silencio».
     */
    OFF_AFTER_MISSES,
    ;

    companion object {
        /**
         * El estado que dicen los ajustes, leído **una vez y en un sitio**: quien cierra una lectura no
         * tiene que volver a combinar las dos banderas, y leerlas al revés convertiría el apagado de la
         * app en una decisión del lector, que es justo lo que este enum existe para evitar.
         *
         * [enabled] es `deferredRetentionEnabled` y [autoDisabledAt], `deferredRetentionAutoDisabledAt`
         * de `UserPreferences`: la fecha en que la app las apagó sola, y `null` mientras no lo haya
         * hecho. Con las sondas apagadas es lo único que distingue los dos motivos. Encendidas la fecha
         * sobra —`UserPreferences.coherent` la borra— y por eso [enabled] se mira primero.
         *
         * Recibe los dos datos y no los ajustes enteros a propósito: un apagado tiene exactamente estas
         * dos partes, y así el motivo se puede reconstruir también de una copia exportada.
         */
        fun of(
            enabled: Boolean,
            autoDisabledAt: Instant?,
        ): RetentionSwitch = when {
            enabled -> ON
            autoDisabledAt != null -> OFF_AFTER_MISSES
            else -> OFF_BY_READER
        }
    }
}

/**
 * Qué pasó al intentar programar las pruebas diferidas de una lectura que acaba de cerrarse.
 *
 * No es un `Boolean` porque los cuatro «no» se dicen distinto en el resumen, y decir el que no es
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

    /**
     * El lector las tiene apagadas en Ajustes.
     *
     * **No es lo mismo que [DisabledAfterMisses]**, y por eso son dos casos desde la fase 7: hasta
     * entonces un solo `Disabled` empaquetaba los dos hechos, y el resumen de la sesión en la que se
     * cruza el umbral de tres omisiones habría dicho que fue el lector quien las apagó. Es
     * exactamente el error que este sellado existe para evitar (docs/00 P1).
     */
    data object DisabledByReader : RetentionPlan

    /**
     * Se apagaron solas tras tres omisiones seguidas (docs/10 §96d).
     *
     * El caso existe para que la pantalla pueda decirlo: §96d decide que la desactivación «deja
     * constancia en Ajustes, para que no desaparezca en silencio», y la sesión en la que se cruza el
     * umbral es el primer sitio donde se nota que ya no hay citas.
     *
     * **No es un castigo y no cuenta como fallo de nada** (docs/06 §7): ninguna sonda saltada se
     * guarda como cero, y apagarlas es la consecuencia de no responderlas, no su penalización.
     */
    data object DisabledAfterMisses : RetentionPlan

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
 * una sonda de una pregunta. **El plazo no se decide aquí**: lo pone [RetentionWindows], que es también
 * quien deriva el retraso efectivo de la respuesta, para que la cita y la lectura de la cita no puedan
 * discrepar (el KDoc de `RetentionProbeEntity.scheduledFor` explica de qué depende esa derivación).
 *
 * **Sobre qué texto**: solo sobre texto propio. En un texto del corpus devuelve
 * [RetentionPlan.CuratedWithoutVariant] y no escribe nada, por lo que dice ese caso.
 *
 * **Idempotente, y por ventana**: si la sesión ya tiene sus sondas devuelve las que hay sin tocarlas,
 * y si solo tiene una —el cierre murió a medias— crea **la que falta** en vez de dar la sesión por
 * programada con la mitad de sus citas. Las citas ya respondidas no se reabren, y el índice único
 * de `retention_probe` es la última defensa si dos cierres corren a la vez
 * (docs/03 §2.5, el índice de la entidad).
 */
class ScheduleRetention(
    private val probes: RetentionRepository,
    private val scheduler: RetentionScheduler,
    private val ids: IdSource,
) {
    suspend operator fun invoke(
        reading: ClosedReading,
        switch: RetentionSwitch,
    ): RetentionPlan = when (switch) {
        // Un `when` sobre el enum y no un `if (!enabled)`: una cuarta forma de estar apagadas rompería
        // la compilación aquí en vez de caer en el «no» que ya hubiera (docs/00 P1).
        RetentionSwitch.OFF_BY_READER -> RetentionPlan.DisabledByReader
        RetentionSwitch.OFF_AFTER_MISSES -> RetentionPlan.DisabledAfterMisses
        RetentionSwitch.ON -> when {
            reading.curatedText -> RetentionPlan.CuratedWithoutVariant
            reading.questionSetId == null -> RetentionPlan.NothingToAsk
            else -> scheduleFor(reading, reading.questionSetId)
        }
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
        // `RetentionWindows.nominals` ya viene en orden de plazo, y ese orden es parte de su contrato:
        // las citas se escriben de la más cercana a la más lejana sin volver a ordenarlas aquí.
        val faltan = RetentionWindows.nominals.filterKeys { it !in yaPuestas }
        if (faltan.isEmpty()) return RetentionPlan.Scheduled(already.sortedBy { it.scheduledFor })

        val puestas = faltan.map { (bucket, plazo) ->
            // El origen es el fin de la lectura y no el reloj de ahora: es el contrato del que
            // depende que el retraso efectivo de docs/06 §7 se pueda derivar sin guardarlo
            // (el contrato está en el KDoc de `RetentionProbeEntity.scheduledFor`).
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
    /**
     * El conjunto que gastó la prueba inmediata; null si la lectura no tuvo preguntas.
     *
     * Va a `retention_probe.questionSetId` como **procedencia**, y esa columna no es la tarea de la
     * sonda: servir este conjunto a las 24 h preguntaría lo que el lector acababa de responder, que es
     * memoria del cuestionario y lo que docs/10 §97b prohíbe. La sonda resuelve el suyo al abrirse, con
     * `PrepareQuestions(..., Purpose.RETENTION, bucket)`. Aquí solo sirve para dos cosas: decir que
     * **hubo** medida inmediata —sin conjunto no hay nada sobre lo que preguntar, y el plan es
     * [RetentionPlan.NothingToAsk]— y dejar escrito de qué medida viene la sonda.
     */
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
