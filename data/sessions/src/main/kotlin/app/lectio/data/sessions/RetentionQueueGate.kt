package app.lectio.data.sessions

import app.lectio.core.model.DeferredRetentionLimits
import app.lectio.core.model.UserPreferences
import app.lectio.domain.RescheduleRetention
import app.lectio.domain.RetentionRepository
import app.lectio.domain.RetentionScheduler
import app.lectio.domain.RetentionSwitch
import app.lectio.domain.SettingsRepository
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Si las sondas diferidas **avisan ahora mismo**, y cuando no, por qué. Es lo que hay que preguntar antes
 * de poner una cita en la cola o de publicar un aviso (docs/06 §7, docs/10 §94b y §141b).
 *
 * No es un `Boolean` por lo mismo que [RetentionSwitch] no lo es: los tres «no» son hechos distintos y
 * decir el que no es hace creer que la app hizo algo que no hizo (docs/00 P1). Y es un enum de cuatro
 * casos y no un sellado con la hora dentro porque no hay estado ilegal que construir: solo [of] los crea.
 *
 * **[WAITING_FOR_APP] no es un apagado.** Las sondas están puestas y la lectura gana sus citas; lo que no
 * hay es hora de aviso, que es el valor de fábrica, así que la sonda espera a que el lector abra la app y
 * la vea en la tarjeta de pendientes. Contarlo como apagado diría que no se mide nada, y se mide.
 */
enum class RetentionAlertState {
    /** Interruptor puesto y hora elegida: las sondas pendientes llevan su cita en la cola. */
    ALERTING,

    /** Puestas y **sin hora de aviso** (docs/10 §141b): nada en la cola, la sonda espera a la app. */
    WAITING_FOR_APP,

    /** El lector las apagó en Ajustes. */
    OFF_BY_READER,

    /** Se apagaron solas tras tres omisiones seguidas (docs/10 §96d). */
    OFF_AFTER_MISSES,
    ;

    /**
     * Si en este estado se publica un aviso. Un solo sitio lo decide, y de él dependen las dos mitades:
     * quien mantiene la cola ([RetentionQueueGate]) y quien despierta a avisar ([RetentionProbeWorker]).
     * Con la respuesta escrita dos veces, apagar el interruptor dejaría de cancelar o el trabajador
     * seguiría avisando, que es justo el defecto que esto arregla.
     */
    val postsAlerts: Boolean get() = this == ALERTING

    companion object {
        /**
         * El estado que dicen los ajustes de ahora. Lee las **tres** banderas en un sitio: el interruptor
         * y la fecha del apagado automático por medio de [RetentionSwitch.of] —que es quien distingue al
         * lector de la app— y la hora del aviso.
         *
         * La hora se comprueba contra [DeferredRetentionLimits.HOURS] y no solo contra `null`, como hace
         * `RetentionAlertTime.alertAt`: `SettingsStore` no pasa los ajustes por `UserPreferences.coherent`
         * al leerlos, así que una hora imposible guardada por una versión anterior llegaría aquí. Con ella,
         * el aviso no se puede calcular; eso es [WAITING_FOR_APP] y no un aviso a una hora inventada.
         */
        fun of(preferences: UserPreferences): RetentionAlertState {
            // A un local antes del `when`: es una propiedad pública de otro módulo y no admite smart cast.
            val hour = preferences.deferredRetentionNotificationHour
            val switch = RetentionSwitch.of(
                enabled = preferences.deferredRetentionEnabled,
                autoDisabledAt = preferences.deferredRetentionAutoDisabledAt,
            )
            return when (switch) {
                RetentionSwitch.OFF_BY_READER -> OFF_BY_READER
                RetentionSwitch.OFF_AFTER_MISSES -> OFF_AFTER_MISSES
                RetentionSwitch.ON -> if (hour != null && hour in DeferredRetentionLimits.HOURS) {
                    ALERTING
                } else {
                    WAITING_FOR_APP
                }
            }
        }
    }
}

/**
 * Qué quedó en la cola tras leer los ajustes.
 *
 * [pendingProbes] son las sondas sin responder que había, y [state] **qué se hizo con ellas**: encolar sus
 * citas, sacarlas de la cola o no ponerlas. El número solo no dice nada —«3» podría ser tres avisos puestos
 * o tres avisos retirados— y por eso no se devuelve suelto. Y [failure] dice si la pasada **no terminó**,
 * que no es lo mismo que no haber tenido nada que hacer.
 */
data class RetentionQueueOutcome(
    val state: RetentionAlertState,
    val pendingProbes: Int,
    /**
     * El tipo de la excepción que interrumpió esta pasada de la puerta (`java.io.IOException`…), o null si
     * terminó bien. **Solo el tipo**, nunca el mensaje, como en [SummaryQueueOutcome]: el mensaje de una
     * excepción de la base puede llevar datos de una fila y este informe acaba en el registro. Con él,
     * [pendingProbes] es 0 aunque la pasada llegara a mover alguna cita antes de fallar: la puerta no cuenta
     * a medias lo que no terminó.
     */
    val failure: String? = null,
)

/**
 * **La cola obedece al interruptor**, en el arranque y mientras el proceso viva.
 *
 * Es el arreglo de un defecto de esta fase que tenía dos mitades, y las dos se sienten como una traición:
 *
 *  - Apagar «Pruebas de retención diferidas» en Ajustes **no cancelaba nada**: el trabajo ya estaba en la
 *    cola, así que el aviso de mañana a las 9:00 llegaba igual. Y la sonda que se responde porque sonó un
 *    aviso que nadie quería se responde fuera de contexto, así que además ensucia la medida.
 *  - `LectioApplication` reponía las citas al arrancar **sin mirar el interruptor**, de modo que aunque se
 *    cancelaran, el siguiente arranque las volvía a poner.
 *
 * **Por qué vive aquí y no en Ajustes**: el interruptor de la pantalla solo escribe el ajuste, y con la
 * cancelación colgada de él quedaría sin hacer cada vez que el ajuste cambie por otro camino —una
 * restauración de copia (docs/03 §5), el apagado automático de docs/10 §96d, o simplemente un arranque en
 * el que ya estaba apagado—. Observando los ajustes, el estado de la cola es una **consecuencia** del
 * ajuste y no de quién lo tocó, y Ajustes no tiene que acordarse de llamar a nadie.
 *
 * **Un fallo no la mata**: una excepción que no sea una cancelación en una pasada —la base al leer las
 * sondas pendientes, WorkManager al poner o al quitar una cita— se da a [keepInSync] con su tipo
 * ([RetentionQueueOutcome.failure]) y la puerta sigue mirando; la emisión siguiente lo vuelve a intentar.
 * Sin eso, la cola de sondas se quedaba **sin vigilar** el resto del proceso: apagar las pruebas diferidas
 * no cancelaba lo encolado, y encenderlas o cambiar la hora del aviso no lo volvía a poner, sin que nada lo
 * dijera hasta el siguiente arranque. Es el mismo arreglo que R5 de la fase 9 hizo en [SummaryQueueGate],
 * que dejó esta puerta sin tocar (docs/09 §16, G471). Lo que no cubre es un fallo del propio `Flow` de los
 * ajustes, que no es de ninguna pasada.
 *
 * **Qué no hace**: no escribe ajustes, no crea ni borra sondas y no responde ninguna. La tabla
 * `retention_probe` es la fuente de la verdad y la cola una copia de trabajo (KDoc de
 * [RetentionScheduler]); aquí solo se pone al día esa copia. Apagar el interruptor **no convierte en fallo
 * ninguna sonda pendiente**: sigue con `completedAt` nulo, que es «sin responder» y no un cero (docs/00 P1),
 * y al volver a encenderlo sus citas se reponen.
 */
class RetentionQueueGate @Inject constructor(
    private val settings: SettingsRepository,
    private val probes: RetentionRepository,
    private val scheduler: RetentionScheduler,
    private val reschedule: RescheduleRetention,
) {
    /**
     * Sigue los ajustes y deja la cola como digan, **empezando por los de ahora**: la primera pasada es la
     * reposición del arranque (docs/03 §5.1), que ya no se hace a ciegas.
     *
     * **No termina nunca**: se queda mirando el `Flow` de los ajustes. Quien la llama la lanza en el ámbito
     * de la aplicación y no espera su resultado.
     *
     * **Tampoco la termina el fallo de una pasada**: ver el KDoc de la clase.
     *
     * [report] recibe qué se hizo en cada pasada, para el registro **local** de `LectioApplication` (nunca
     * sale del móvil, docs/10 §30a+b), también la que falló ([RetentionQueueOutcome.failure]). Se pasa como
     * función en vez de escribir aquí en el registro para que esta pieza no dependa de `android.util.Log` y
     * se pueda probar sin mirar una traza.
     */
    suspend fun keepInSync(report: (RetentionQueueOutcome) -> Unit) {
        settings.preferences
            .map { trigger(it) }
            .distinctUntilChanged()
            .collect { report(guarded(it.state)) }
    }

    /**
     * [reconcile], con una excepción que no sea una cancelación convertida en un informe con su tipo: la
     * siguiente emisión vuelve a intentarlo. La cancelación sigue su camino, que es como se para la puerta.
     */
    private suspend fun guarded(state: RetentionAlertState): RetentionQueueOutcome = runCatching { reconcile(state) }
        .onFailure { if (it !is Exception || it is CancellationException) throw it }
        .getOrElse { RetentionQueueOutcome(state, pendingProbes = 0, failure = it.javaClass.name) }

    /**
     * Lo que hace mover la cola. Es una pareja y no solo el estado porque **cambiar la hora del aviso tiene
     * que reprogramar lo encolado**: con la hora a las 20:00 una lectura deja su cita para mañana a las
     * 20:00, y si el lector la pasa a las 9:00 el estado sigue siendo `ALERTING`, así que un
     * `distinctUntilChanged` sobre el estado solo se tragaría el cambio y el aviso llegaría a las 20:00
     * hasta que se reprogramara por otra cosa. Reprogramar **no mueve ninguna cita**: el instante del aviso
     * se recalcula de la fila y de la hora de ahora, y el `REPLACE` de `WorkManagerRetentionScheduler`
     * sustituye el trabajo con el mismo objetivo absoluto.
     */
    private data class Trigger(
        val state: RetentionAlertState,
        val hour: Int?,
    )

    private fun trigger(preferences: UserPreferences): Trigger {
        val state = RetentionAlertState.of(preferences)
        // La hora entra en la clave **solo** cuando se avisa: cambiarla con las sondas apagadas no mueve
        // ninguna cita, y barrer la cola por eso serían consultas por un ajuste que no hace nada todavía.
        return Trigger(state, preferences.deferredRetentionNotificationHour.takeIf { state.postsAlerts })
    }

    /**
     * Un `when` exhaustivo sobre el estado: un quinto caso rompería la compilación aquí en vez de caer en
     * la rama que ya hubiera, que es como una forma nueva de tener las sondas apagadas acabaría avisando.
     *
     * [RetentionAlertState.WAITING_FOR_APP] limpia la cola por la misma puerta que los dos apagados, y es
     * a propósito: sin hora no hay aviso que dar (docs/10 §141b), así que lo encolado con la hora anterior
     * tiene que salir. Lo dicho en el resultado sí es distinto —las sondas siguen puestas y se responden
     * desde la app—, porque decir «apagadas» sería negar algo que sí pasa (docs/00 P1).
     */
    private suspend fun reconcile(state: RetentionAlertState): RetentionQueueOutcome = when (state) {
        RetentionAlertState.ALERTING -> RetentionQueueOutcome(state, reschedule())
        RetentionAlertState.WAITING_FOR_APP,
        RetentionAlertState.OFF_BY_READER,
        RetentionAlertState.OFF_AFTER_MISSES,
        -> RetentionQueueOutcome(state, clear())
    }

    /**
     * Saca de la cola las citas de las sondas que siguen sin responder, y dice cuántas eran.
     *
     * Se recorren **las filas** y no una etiqueta de WorkManager porque las filas son la fuente de la
     * verdad y `RetentionScheduler` es un puerto de `:domain`: cancelar por etiqueta obligaría a añadirle
     * un «cancélalo todo» que solo esto usaría, y dejaría fuera lo que el puerto promete: un trabajo único
     * por sonda, que es el que se cancela por su identificador.
     */
    private suspend fun clear(): Int {
        val pending = probes.pending()
        pending.forEach { scheduler.cancel(it.id) }
        return pending.size
    }
}
