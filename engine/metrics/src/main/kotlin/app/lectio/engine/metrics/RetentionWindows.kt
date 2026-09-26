package app.lectio.engine.metrics

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import java.time.Duration
import java.time.Instant

/**
 * El plazo de las ventanas de retención (docs/06 §7): cuánto se espera, cuánto se puede tardar de más
 * sin que la respuesta deje de contar como esa ventana, y cuál fue el retraso de verdad.
 *
 * **Por qué el plazo no está en [DelayBucket]**: el enum vive en `:core:model` y lo leen la base y las
 * pantallas, que no tienen por qué saber de plazos. El enum es una **etiqueta de plan y no un retraso
 * medido** (docs/06 §7): dice qué ventana se pidió, y el retraso sale siempre de la diferencia entre
 * dos instantes. Y por qué en un motor y no en `:domain`: esto es aritmética de instantes, sin puertos
 * ni suspensión, y decide qué se agrupa como medida, así que le toca la cobertura de un `:engine:*`.
 *
 * **[DelayBucket.IMMEDIATE] y [DelayBucket.MIN_10] no tienen plazo aquí** y [nominalOf] devuelve null
 * para las dos a propósito: no son citas que espere nadie. La inmediata la responde el lector al
 * terminar el paso, y la de diez minutos la sirve la propia sesión con el reparto 3 + 3 de
 * `StepQuestionSplit` (fase 6), cuyo retraso es la diferencia entre `answer.answeredAt` y el
 * `completedAt` del paso de lectura, y no los diez minutos nominales (docs/06 §7). Lo que necesita cola
 * del sistema —y por tanto fila en `retention_probe`— son las dos largas.
 */
object RetentionWindows {

    /**
     * Por cuánto se divide el **nominal** para obtener la gracia: [graceLimit] es el nominal entre 4,
     * o sea **el 25 % del nominal**. Del nominal, no de [graceLimit]: este comentario decía «el 25 % de
     * [graceLimit]» y así la gracia quedaba definida por sí misma, que es el 25 % de nada.
     *
     * Es el único número 🟦 de la pieza (docs/01 §2.14) y este comentario es el que se lee antes de
     * decidir si se mueve el umbral. Qué lo sostiene y qué lo haría falso, en el KDoc de [graceLimit].
     */
    private const val GRACE_DIVISOR = 4L

    /**
     * Las ventanas que son una cita, con su plazo y **en orden de plazo**.
     *
     * El orden es parte del contrato y no una casualidad del mapa: quien programa las sondas de una
     * lectura las crea recorriendo esto (`ScheduleRetention`), y así quedan escritas de la cita más
     * cercana a la más lejana. Es un `linkedMapOf`, que conserva el orden de inserción.
     */
    val nominals: Map<DelayBucket, Duration> = linkedMapOf(
        DelayBucket.HOURS_24 to Duration.ofHours(24),
        DelayBucket.DAYS_7 to Duration.ofDays(7),
    )

    /** El plazo de una ventana, o null si esa ventana no es una cita (ver el KDoc de la clase). */
    fun nominalOf(bucket: DelayBucket): Duration? = nominals[bucket]

    /**
     * Lo que se puede tardar **de más** sobre la cita sin que la respuesta se agrupe aparte: el 25 %
     * del nominal. Son 6 h en la ventana de 24 h —un retraso efectivo de hasta 30 h— y 1 día y 18 h en
     * la de 7 días —hasta 8,75 días—. Null en las ventanas que no son una cita.
     *
     * 🟦 **Conjetura de esta app** (docs/01 §2.14, la tabla de la fase 7). docs/10 §95b decide que
     * una sonda fuera de plazo se acepta y se agrupa aparte, y deja el umbral abierto con estas
     * palabras: «no lo da ningún documento». Se elige proporcional para que un solo criterio valga para
     * las dos ventanas, en vez de dos números sueltos que habría que volver a elegir con cada ventana
     * nueva.
     *
     * **Qué la haría falsa**: que el olvido a las 30 h se parezca al de las 24 h tanto como el de las
     * 40, o que ya a las 29 h no se parezca. Nada de eso está medido en este lector, y el 25 % no
     * afirma nada sobre el olvido: solo elige dónde una respuesta deja de llamarse «24 h». Lo que lo
     * corregiría son los retrasos reales de este lector, y esos se guardan todos —[effectiveDelay] sale
     * de la fila y no del nominal—, así que mover el umbral **no pierde ningún dato**: reagrupa.
     *
     * Pasado el umbral la respuesta **se acepta igual** y se agrupa aparte; nunca se descarta (docs/10
     * §95b). Eso lo dice [RetentionTiming.Late], no esta función.
     */
    fun graceLimit(bucket: DelayBucket): Duration? = nominalOf(bucket)?.dividedBy(GRACE_DIVISOR)

    /**
     * El retraso efectivo de una sonda respondida, que es el retraso **desde el fin de la lectura** y
     * no desde la cita (docs/06 §7: «el retraso efectivo se guarda siempre, no el nominal»).
     *
     * Es la fórmula del contrato de `RetentionProbeEntity.scheduledFor`, al pie de la letra:
     *
     * ```
     * retrasoEfectivo = (completedAt − scheduledFor) + nominal(delayBucket)
     * ```
     *
     * Suma el nominal porque `scheduledFor` es ya el fin de la lectura más el nominal: la resta sola
     * daría lo que se tardó de más sobre la cita, no lo que se tardó desde que se leyó. Una sonda de
     * 24 h respondida a las 40 h da 40 h, que es lo que docs/06 §7 manda registrar.
     *
     * **La exactitud no es de esta función, es de la fila**: vale lo que valga el contrato de
     * `scheduledFor`, que exige que la cita se pusiera sobre el fin de la lectura y que la fila no se
     * reescriba. Si se incumple, esto devuelve un número igual de plausible y **mal en silencio**.
     *
     * No se recorta por abajo. Un retraso negativo solo puede salir de una fila que rompe ese contrato,
     * y un cero recortado se leería como una medida (docs/00 P1) en vez de como el fallo que es.
     *
     * @throws IllegalArgumentException si [bucket] no es una cita: no hay `scheduledFor` de la que
     * derivar nada, y devolver la diferencia pelada sería llamar retraso efectivo a otra cosa.
     */
    fun effectiveDelay(
        scheduledFor: Instant,
        completedAt: Instant,
        bucket: DelayBucket,
    ): Duration = Duration.between(scheduledFor, completedAt) + nominalOrFail(bucket)

    /**
     * Clasifica una respuesta diferida —dentro de la ventana o fuera— **con el retraso efectivo en los
     * dos casos** (el de [effectiveDelay], no el sobrante de la cita: ver el KDoc de
     * [RetentionTiming.overshoot], que distingue las dos cosas que los documentos llaman «real»).
     *
     * Devuelve un tipo y no un booleano porque lo que se enseña de una sonda es su ventana, y la
     * ventana sola miente: «24 h» de una respuesta que llegó a las 40 h la presenta como una medida de
     * 24 h, y docs/06 §7 dice que esa se agrupa aparte. Desde [RetentionTiming] la ventana solo se
     * alcanza por [RetentionGroup], que la lleva pegada al dentro/fuera.
     *
     * El empate cuenta como dentro: exactamente 30 h en la ventana de 24 h está dentro. El umbral es
     * una conjetura y elegir el lado del empate no lo hace más cierto, pero hay que elegir uno y queda
     * dicho aquí.
     */
    fun classify(
        scheduledFor: Instant,
        completedAt: Instant,
        bucket: DelayBucket,
    ): RetentionTiming {
        val nominal = nominalOrFail(bucket)
        val overshoot = Duration.between(scheduledFor, completedAt)
        val effective = overshoot + nominal
        val grace = nominal.dividedBy(GRACE_DIVISOR)
        return if (overshoot > grace) {
            RetentionTiming.Late(
                bucket = bucket,
                effectiveDelay = effective,
                overshoot = overshoot,
                graceLimit = grace,
            )
        } else {
            RetentionTiming.WithinWindow(
                bucket = bucket,
                effectiveDelay = effective,
                overshoot = overshoot,
            )
        }
    }

    /**
     * Lo mismo sobre la fila. **Null es «sin responder»**, que no es un cero ni un retraso enorme: una
     * sonda saltada no cuenta como fallo (docs/06 §7) y no tiene retraso que clasificar.
     *
     * No mira `score`: una sonda respondida **sin** puntuación —«sin medir», docs/00 P1— tiene su
     * retraso igual, y quien pinte la curva de olvido necesita las dos cosas por separado.
     */
    fun classify(probe: RetentionProbeRecord): RetentionTiming? =
        probe.completedAt?.let { classify(probe.scheduledFor, it, probe.delayBucket) }

    private fun nominalOrFail(bucket: DelayBucket): Duration = requireNotNull(nominalOf(bucket)) {
        "$bucket no es una ventana con cita: su retraso no se deriva de scheduledFor (docs/06 §7)"
    }
}

/**
 * La ventana que se pidió y si la respuesta llegó dentro de ella, **en un solo valor**.
 *
 * Existe para que no se pueda pedir una sin la otra. Es la clave con la que se agrupan los puntos
 * diferidos de la curva de olvido (docs/07 §8.2), y la razón de que sea una clave y no dos es docs/06
 * §7: una sonda de 24 h respondida a las 40 h «se agrupa aparte», así que la etiqueta de la ventana no
 * describe el grupo por sí sola.
 */
data class RetentionGroup(
    val bucket: DelayBucket,
    /**
     * Si el retraso pasó la gracia de [RetentionWindows.graceLimit]. **No descarta la respuesta**
     * (docs/10 §95b): la separa.
     */
    val late: Boolean,
)

/**
 * Cuándo llegó la respuesta a una sonda diferida, de las dos únicas maneras en que puede llegar.
 *
 * Los dos casos llevan [effectiveDelay], y eso es lo que el tipo garantiza: **ninguna clasificación
 * puede perder el retraso efectivo**, que es el dato que docs/06 §7 manda guardar siempre. Y la ventana no
 * está en la interfaz, solo dentro de [group], para que no se pueda enseñar «24 h» sin el dentro/fuera
 * al lado.
 *
 * No hay un tercer caso para «sin responder»: una sonda saltada no tiene retraso ni cuenta como fallo
 * (docs/06 §7), y `RetentionWindows.classify(probe)` devuelve null por ella.
 */
sealed interface RetentionTiming {
    /** La ventana y el dentro/fuera juntos: la única forma de llegar a la ventana desde aquí. */
    val group: RetentionGroup

    /** El retraso desde el fin de la lectura (`RetentionWindows.effectiveDelay`). */
    val effectiveDelay: Duration

    /**
     * Lo que se tardó de más sobre la cita: `completedAt − scheduledFor`, o [effectiveDelay] menos el
     * nominal de la ventana.
     *
     * **Es lo que docs/10 §95b llama «retraso real»**, que no es lo que docs/06 §7 llama «retraso
     * efectivo» ([effectiveDelay]): a esto le falta el nominal. Queda dicho aquí porque los dos
     * documentos usan la palabra «real» para dos magnitudes distintas, y quien pinte la curva de olvido
     * con esta pondría una sonda de 7 días respondida puntual en el 0 del eje (docs/07 §8.2). Lo que va
     * en el eje es [effectiveDelay]; esto solo decide el dentro/fuera de la gracia.
     */
    val overshoot: Duration

    /**
     * Llegó dentro del plazo más su gracia, así que cuenta como una medida de esa ventana.
     *
     * [overshoot] puede salir negativo, y entonces [effectiveDelay] es algo menor que el nominal. Hoy
     * no pasa —`RetentionRepository.due` solo devuelve sondas cuya cita ya venció, así que nadie puede
     * responder antes—, pero la aritmética no lo prohíbe y **no se redondea al nominal**: eso sería
     * enseñar el plazo en lugar de la medida.
     */
    data class WithinWindow(
        val bucket: DelayBucket,
        override val effectiveDelay: Duration,
        override val overshoot: Duration,
    ) : RetentionTiming {
        override val group: RetentionGroup = RetentionGroup(bucket, late = false)
    }

    /**
     * Llegó pasada la gracia. **Se acepta igual y se agrupa aparte; no se descarta nunca** (docs/10
     * §95b), y el retraso que se guarda y se enseña es el efectivo, no el nominal de la ventana.
     */
    data class Late(
        val bucket: DelayBucket,
        override val effectiveDelay: Duration,
        override val overshoot: Duration,
        /** El umbral que se pasó, para que quien lo cuente pueda decir de cuánto habla. */
        val graceLimit: Duration,
    ) : RetentionTiming {
        override val group: RetentionGroup = RetentionGroup(bucket, late = true)
    }
}
