package app.lectio.data.sessions

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.lectio.core.model.DelayBucket
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Qué salió de intentar avisar de una sonda. **No es `Boolean` a propósito**, y no por gusto: de los
 * tres casos, solo uno autoriza a escribir `notifiedAt`, y los otros dos significan cosas distintas para
 * quien lea el censo del dashboard (docs/09 G316).
 */
enum class ProbeAlertOutcome {
    /** Salió. Es el **único** caso que autoriza `markNotified`. */
    POSTED,

    /**
     * El sistema no la deja salir: sin `POST_NOTIFICATIONS` (API 33+), con los avisos de la app
     * apagados o con el canal bloqueado a mano.
     *
     * `notifiedAt` se queda nulo, y eso no es un hueco: es el dato con el que el censo distingue «avisó y
     * no contestó» de «nunca avisó» (docs/09 G316), y lo que hace honesta la tasa de respuesta. Marcar
     * igualmente sería afirmar que la app pidió algo que nunca pidió (docs/00 P1).
     */
    BLOCKED_BY_SYSTEM,

    /**
     * La ventana de esa fila no es de las que se avisan. Solo [DelayBucket.HOURS_24] y
     * [DelayBucket.DAYS_7] tienen cita y notificación; la inmediata y la de 10 minutos ocurren dentro de
     * la sesión (`RetentionWindows`, docs/06 §7), así que **ninguna fila de `retention_probe` debería
     * llevarlas**.
     *
     * Existe porque la alternativa era un `error(...)` que tumbara el trabajo, y un dato raro de la base
     * no es motivo para matar un proceso en segundo plano. Tampoco se inventa un texto sin ventana: la
     * sonda se queda sin avisar y sin marcar, y el registro lo dice.
     */
    NO_ALERT_FOR_WINDOW,
}

/**
 * Quien sabe avisar de una sonda de retención vencida.
 *
 * Es una interfaz y no una clase porque el trabajador se prueba **de verdad** (`androidx.work:work-testing`,
 * con sus `WorkerParameters` reales) y lo que hay que poder mover en esa prueba es el permiso del
 * sistema, que no se concede ni se retira desde un test. La implementación de Android tiene su propia
 * prueba contra el `NotificationManager` de Robolectric.
 */
interface ProbeNotifier {
    fun notifyProbe(
        probeId: String,
        bucket: DelayBucket,
    ): ProbeAlertOutcome
}

/**
 * El aviso de una sonda sobre el `NotificationManager` del sistema: **la primera notificación del
 * proyecto**, así que aquí nace también su canal.
 *
 * Qué hace y qué no:
 *
 *  - **Crea el canal** con su nombre y su descripción traducidos, en cada aviso. Crear un canal que ya
 *    existe no lo reescribe ni resucita lo que el lector haya cambiado (importancia, sonido): el sistema
 *    lo ignora salvo el nombre y la descripción, que es exactamente lo que interesa mantener al día si se
 *    traduce mejor. Por eso no hay «crear una sola vez al arrancar»: no haría falta y añadiría un sitio
 *    donde olvidarse.
 *  - **Comprueba si el aviso puede salir antes de intentarlo**, y no solo el permiso: los avisos de la
 *    app apagados y el canal bloqueado a mano tienen el mismo efecto —nadie se enteró— y `notify` no
 *    avisa de ninguno de los dos, se los traga. Con un solo `notify` a ciegas la app creería haber
 *    avisado.
 *  - **No decide nada más.** No mira si la sonda está pendiente, no escribe en la base y no cancela nada
 *    de la cola: eso es de [RetentionProbeWorker].
 *
 * El toque lleva a la pantalla de responder la sonda por un enlace profundo, con el mismo patrón que
 * `CALIBRATION_DEEP_LINK` de `LectioNavHost`: una ruta tipada con un argumento obligatorio se alcanza en
 * `lectio://retention-probe/<id>`, porque el argumento va en el camino y por posición. El destino lo
 * registra `:app`, que es donde vive la navegación.
 */
@Singleton
class AndroidProbeNotifier @Inject constructor(@ApplicationContext private val context: Context) : ProbeNotifier {

    private val manager: NotificationManager
        get() = context.getSystemService(NotificationManager::class.java)

    override fun notifyProbe(
        probeId: String,
        bucket: DelayBucket,
    ): ProbeAlertOutcome {
        val text = textOf(bucket)
        val notifications = manager
        // El canal, antes de preguntar si el aviso puede salir: un canal que no existe no se puede
        // consultar, y su ausencia no significaría que esté bloqueado. Crearlo de nuevo no lo reescribe.
        ensureChannel(notifications)
        return when {
            text == null -> ProbeAlertOutcome.NO_ALERT_FOR_WINDOW
            !canPost(notifications) -> ProbeAlertOutcome.BLOCKED_BY_SYSTEM
            else -> {
                // Con etiqueta y no con un identificador derivado del hash del id: dos sondas distintas
                // con el mismo hash se taparían la una a la otra, y la segunda parecería no haberse
                // avisado nunca.
                notifications.notify(probeId, NOTIFICATION_ID, build(probeId, context.getString(text)))
                ProbeAlertOutcome.POSTED
            }
        }
    }

    private fun build(
        probeId: String,
        body: String,
    ): Notification = Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification_retention)
        .setContentTitle(context.getString(R.string.retention_notification_title))
        .setContentText(body)
        // El texto entero, que en una línea se corta justo donde dice de qué ventana habla.
        .setStyle(Notification.BigTextStyle().bigText(body))
        .setContentIntent(intentFor(probeId))
        .setAutoCancel(true)
        .build()

    /**
     * El texto del aviso por ventana. Solo las dos que son una cita; null en las dos que ocurren dentro
     * de la sesión, que no tienen fila y por tanto no tienen aviso (ver [ProbeAlertOutcome.NO_ALERT_FOR_WINDOW]).
     *
     * Nombra la ventana **planificada** y no un retraso: cuánto ha pasado de verdad solo se sabe al
     * responder, y decirlo aquí sería afirmar una medida que no se ha hecho (docs/00 P1).
     */
    private fun textOf(bucket: DelayBucket): Int? = when (bucket) {
        DelayBucket.HOURS_24 -> R.string.retention_notification_text_hours_24
        DelayBucket.DAYS_7 -> R.string.retention_notification_text_days_7
        DelayBucket.IMMEDIATE, DelayBucket.MIN_10 -> null
    }

    private fun ensureChannel(notifications: NotificationManager) {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.retention_channel_name),
            // Es una cita que el lector pidió poniendo una hora en Ajustes, así que suena; no es
            // urgente, así que no se pone delante de lo que esté haciendo.
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        channel.description = context.getString(R.string.retention_channel_description)
        notifications.createNotificationChannel(channel)
    }

    /**
     * Si el aviso llegaría a alguien. Las dos condiciones, porque cualquiera de ellas lo silencia y
     * `notify` no lo cuenta: los avisos de la app —que en API 33+ es también el permiso
     * `POST_NOTIFICATIONS`, denegado o nunca concedido— y el canal, que el lector puede bloquear aparte.
     */
    private fun canPost(notifications: NotificationManager): Boolean {
        if (!notifications.areNotificationsEnabled()) return false
        val channel = notifications.getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * El `PendingIntent` del toque: un enlace profundo a la sonda, **restringido a esta app** con
     * `setPackage`, para que el intento no se pueda resolver en otra.
     *
     * `FLAG_IMMUTABLE`: nadie que reciba este `PendingIntent` puede cambiarle los extras ni el destino.
     * `FLAG_UPDATE_CURRENT` con código 0 para todas las sondas basta porque la igualdad de un
     * `PendingIntent` sí distingue la URI: dos sondas tienen dos enlaces distintos y no se pisan.
     */
    private fun intentFor(probeId: String): PendingIntent {
        val uri = Uri.parse(PROBE_DEEP_LINK).buildUpon().appendPath(probeId).build()
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(context.packageName)
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        /** El canal de las sondas. No se renombra nunca: cambiarlo crearía otro y perdería los ajustes del lector. */
        const val CHANNEL_ID = "retention_probes"

        /**
         * La base del enlace profundo de la pantalla de una sonda. El destino `RetentionProbe` lo
         * registra `LectioNavHost` con `navDeepLink(basePath = …)` sobre esta misma cadena, y el
         * argumento del identificador va detrás, en el camino.
         */
        const val PROBE_DEEP_LINK = "lectio://retention-probe"

        /**
         * El mismo para todas: lo que separa una notificación de otra es la **etiqueta**, que es el
         * identificador de la sonda.
         */
        private const val NOTIFICATION_ID = 1
    }
}
