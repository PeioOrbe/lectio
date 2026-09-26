package app.lectio.feature.comprehension

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.engine.metrics.RetentionTiming
import app.lectio.engine.metrics.RetentionWindows
import java.time.Duration
import java.time.Instant

/*
 * El retraso de una sonda de retención diferida (docs/06 §7, docs/07 §8.2): **qué es** ([ProbeDelay]), de
 * dónde se deriva ([probeTimingOf], [probeTimingSoFar]) y **cómo se dice** ([DelayAmount]). Vive fuera de la
 * pantalla, como `AdjustmentTexts.kt`, para que se pueda probar en la JVM: es la única parte de esta pantalla
 * con decisiones dentro, y equivocarlas es el error concreto que docs/07 §8.2 manda evitar.
 *
 * Antes se llamaba `RetentionProbeTexts.kt` y solo traía la última. Las otras dos llegaron al arreglar dos
 * defectos de P1 del grupo 3 de la fase 7, y el fichero se renombró porque ya no es solo cómo se dice:
 * - la cabecera recibía un `Duration` y un booleano `answering`, y el estado «sin medir» —que **no** está
 *   respondido— pasaba `false`, así que pintaba «Comprensión no medida» y «Respondida hace 7 días» a la vez;
 * - el retraso se derivaba con `RetentionWindows.classify` sin la guarda del nominal, que **lanza** con una
 *   ventana que no es una cita.
 */

/**
 * Cuánto ha pasado desde que se leyó **y qué es ese número**, que son las dos únicas cosas que puede ser.
 *
 * Los dos casos llevan el mismo retraso efectivo (`RetentionWindows.effectiveDelay`) y se dicen con frases
 * distintas, porque son hechos distintos: uno es una cuenta que **sigue corriendo** y el otro está fechado
 * por `completedAt`. Un booleano al lado del `Duration` no servía: el estado «sin medir» pasaba el que no era
 * y la cabecera se contradecía con su propio título (docs/00 P1). Que sea un sellado es lo que lo impide:
 * quien pinta la frase escribe un `when`, y quien construye el contexto tiene que decir cuál de los dos es.
 *
 * **Null es «no se puede saber»**, y también se dice: una sonda guardada con una ventana que no es una cita
 * no tiene `scheduledFor` del que deshacer el plazo ([probeTimingOf]), y un cero la pondría en el origen de
 * la curva de olvido, que es el error que docs/07 §8.2 manda evitar.
 */
sealed interface ProbeDelay {
    val elapsed: Duration

    /**
     * Sin responder: lo que ha pasado **hasta ahora**, y la cuenta sigue mientras se responde. Es lo que se
     * dice mientras se contesta y lo que se dice en «sin medir», que tampoco está respondida.
     */
    data class SoFar(override val elapsed: Duration) : ProbeDelay

    /** Respondida: el retraso fechado por su `completedAt`, que ya no cambia. */
    data class WhenAnswered(override val elapsed: Duration) : ProbeDelay
}

/**
 * El retraso listo para pintar: un plural con su cantidad, o una cadena suelta.
 *
 * **No es un `String`** porque la cantidad de un plural la resuelve `pluralStringResource` con el idioma
 * del sistema, así que la decisión —qué unidad y con qué número— tiene que quedar antes y aparte de la
 * cadena. Y no es un `UiLine` porque un plural necesita su cantidad además de sus argumentos.
 */
internal sealed interface DelayAmount {
    /** «13 minutos», «40 horas», «7 días»: [quantity] es a la vez la cantidad del plural y su argumento. */
    data class Plural(
        @PluralsRes val res: Int,
        val quantity: Int,
    ) : DelayAmount

    /** «menos de un minuto»: no lleva número. */
    data class Fixed(@StringRes val res: Int) : DelayAmount
}

/**
 * El retraso en la unidad mayor que lo describe, **truncando siempre** y sin redondear nunca hacia arriba:
 * 13 min 40 s son «13 minutos» y 1 día y 20 horas son «44 horas». Es la misma regla que el retraso de un
 * paso de retención (`StepQuestionnaire.wholeMinutes`).
 *
 * Tres decisiones, cada una con su motivo:
 * - **Por debajo de dos días se dan las horas**, no los días. Una sonda de 24 h respondida a las 40 h es
 *   justo el caso que docs/06 §7 manda agrupar aparte, y «1 día» lo escondería: sus dieciséis horas de más
 *   son el dato. A partir de dos días la hora exacta no dice nada que los días no digan.
 * - **Por debajo de un minuto se dice eso**, no «0 minutos»: un cero se leería como una medida, y aquí lo
 *   que hay es un retraso demasiado corto para contarlo (docs/00 P1).
 * - **Un retraso negativo cae en el mismo caso.** Hoy no puede llegar —`RetentionRepository.due` solo
 *   devuelve citas vencidas—, pero la aritmética de `RetentionWindows` no lo prohíbe, y antes de enseñar
 *   «-1 horas» se dice que hace menos de un minuto.
 *
 * Lo que **no** hace: recibir el nominal de la ventana ni el `overshoot` sobre la cita. Lo que se pinta es
 * el retraso efectivo, y confundirlo con el `overshoot` pondría una sonda de siete días respondida puntual
 * en el 0 del eje (docs/07 §8.2).
 */
internal fun delayAmountOf(delay: Duration): DelayAmount = when {
    delay.toMinutes() < 1 -> DelayAmount.Fixed(R.string.retention_probe_delay_under_a_minute)
    delay.toHours() < 1 -> DelayAmount.Plural(R.plurals.retention_probe_minutes, delay.toMinutes().toInt())
    delay.toDays() < DAYS_INSTEAD_OF_HOURS -> DelayAmount.Plural(
        R.plurals.retention_probe_hours,
        delay.toHours().toInt(),
    )

    else -> DelayAmount.Plural(R.plurals.retention_probe_days, delay.toDays().toInt())
}

/** Desde dos días el retraso se cuenta en días; por debajo, en horas. */
internal const val DAYS_INSTEAD_OF_HOURS = 2L

/**
 * `RetentionWindows.classify(probe)` **con la guarda del nominal delante**; null si no hay nada que
 * clasificar, por cualquiera de las dos razones: la sonda no está respondida, o su ventana no es una cita.
 *
 * Existe porque `classify(probe)` devuelve null solo por lo primero y **lanza** por lo segundo:
 * `RetentionWindows.nominalOf` no da plazo para `IMMEDIATE` ni para `MIN_10`, y sin plazo el retraso efectivo
 * no se puede deshacer de `scheduledFor`. `OpenRetentionProbe` rechaza esas ventanas, pero **después** de
 * mirar si está respondida, así que una fila con `delayBucket = MIN_10` y `completedAt` puesto —restaurada de
 * un volcado, o escrita por un esquema viejo— llegaba a la pantalla y la excepción se enseñaba como «no se
 * pudieron preparar las preguntas», que es falso: la sonda está ahí y se respondió. Con la guarda, lo que no
 * se puede saber se dice (docs/00 P1).
 */
internal fun probeTimingOf(probe: RetentionProbeRecord): RetentionTiming? {
    if (RetentionWindows.nominalOf(probe.delayBucket) == null) return null
    return RetentionWindows.classify(probe)
}

/**
 * El retraso que tendría la sonda si se respondiera en [now]: lo que se dice de una que **no** está
 * respondida. Null cuando su ventana no es una cita, por lo mismo que [probeTimingOf].
 */
internal fun probeTimingSoFar(
    probe: RetentionProbeRecord,
    now: Instant,
): RetentionTiming? {
    if (RetentionWindows.nominalOf(probe.delayBucket) == null) return null
    return RetentionWindows.classify(probe.scheduledFor, now, probe.delayBucket)
}
