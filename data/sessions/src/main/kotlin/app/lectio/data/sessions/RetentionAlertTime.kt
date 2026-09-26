package app.lectio.data.sessions

import app.lectio.core.model.DeferredRetentionLimits
import java.time.Instant
import java.time.ZoneId

/**
 * **Cuándo avisa** una sonda, que no es cuándo vence (docs/10 §94b).
 *
 * Son dos instantes distintos y la app no los confunde nunca:
 *
 *  - La **cita** es `retention_probe.scheduledFor`: el fin de la lectura más el plazo nominal de su
 *    ventana. Es un instante absoluto, es la fuente de la verdad de la medida y de ella se deriva el
 *    retraso efectivo (`RetentionWindows.effectiveDelay`). **Nada de aquí la mueve.**
 *  - El **aviso** es la hora de reloj de pared que el lector eligió en Ajustes. Es una comodidad, no una
 *    medida: sirve para no recibir una notificación a las 4 de la mañana porque la lectura acabó a las 4
 *    de la tarde del día anterior.
 *
 * **La consecuencia, dicha en voz alta**: con una hora de aviso, el retraso efectivo de la respuesta
 * crece hasta 24 h por encima del nominal, y entonces la ventana de gracia del 25 % de
 * `RetentionWindows.graceLimit` puede quedar pasada —una cita a las 14:00 con aviso a las 9:00 llega con
 * 19 h de retraso sobre la cita— y la sonda se agrupa como `RetentionTiming.Late`. Eso es **correcto y
 * no un defecto**: docs/10 §95b manda aceptar la respuesta y agruparla aparte, y la alternativa —adelantar
 * la cita para que el aviso «caiga puntual»— falsearía el retraso, que es justo lo que el KDoc de
 * `RescheduleRetention` prohíbe («no se adelanta la hora para que parezca puntual»). Quien quiera avisos
 * dentro de la gracia elige una hora, no una cita.
 *
 * **Nunca avisa antes de la cita.** Si lo hiciera, el lector abriría una sonda que aún no toca:
 * `RetentionRepository.due` solo devuelve citas vencidas, así que la pantalla no tendría nada que servir,
 * y un `overshoot` negativo —hoy imposible, ver `RetentionTiming.WithinWindow`— dejaría de serlo.
 *
 * Es un objeto puro, sin Android ni WorkManager, para que la aritmética se pueda probar sin emulador;
 * quien la usa es `WorkManagerRetentionScheduler`.
 */
object RetentionAlertTime {

    /**
     * El instante del aviso de una sonda cuya cita es [scheduledFor], o **null si no hay aviso**.
     *
     * Null en dos casos, y los dos significan lo mismo para quien programa —no se encola nada y la sonda
     * espera a que el lector abra la app—:
     *  - [hour] es `null`, que es el valor de fábrica de
     *    `UserPreferences.deferredRetentionNotificationHour` (docs/10 §141b): «sin aviso».
     *  - [hour] cae fuera de [DeferredRetentionLimits.HOURS]. `UserPreferences.coherent` ya la deja en
     *    `null`, así que aquí no debería llegar; se comprueba igual porque la alternativa es que
     *    `ZonedDateTime` lance por una hora imposible y un aviso se convierta en un fallo del trabajo.
     *    No se recorta al borde del intervalo: avisar a las 23:00 porque alguien guardó un 30 sería
     *    avisar a una hora que nadie eligió.
     *
     * Con hora, el aviso es la **primera vez que el reloj local marca [hour]:00 en o después de la
     * cita**: el mismo día de la cita si esa hora aún no ha pasado, y el siguiente si ya pasó. El empate
     * cuenta como válido —una cita a las 9:00 en punto con aviso a las 9:00 avisa en ese mismo
     * instante—.
     *
     * [zone] es la del lector, no la del reloj de la app (`Clock.systemUTC()`): la hora elegida es de
     * reloj de pared, así que cambiar de zona mueve el aviso y no la cita.
     *
     * **Horario de verano**: si esa hora local no existe el día del salto, `atZone` la empuja al primer
     * instante que sí existe, y el aviso sale una hora más tarde. Se acepta: un aviso a una hora
     * cercana es lo que el lector pidió, y la cita no se toca.
     */
    fun alertAt(
        scheduledFor: Instant,
        hour: Int?,
        zone: ZoneId,
    ): Instant? {
        if (hour == null || hour !in DeferredRetentionLimits.HOURS) return null
        val elMismoDia = scheduledFor.atZone(zone).toLocalDate().atTime(hour, 0).atZone(zone)
        // `plusDays(1)` sobre el ZonedDateTime y no 24 h sobre el instante: lo que se repite es la hora
        // de pared, y en el día del cambio de hora un día no son 24 horas.
        val aviso = if (elMismoDia.toInstant().isBefore(scheduledFor)) elMismoDia.plusDays(1) else elMismoDia
        return aviso.toInstant()
    }
}
