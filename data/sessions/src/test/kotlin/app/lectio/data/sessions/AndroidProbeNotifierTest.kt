package app.lectio.data.sessions

import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.model.DelayBucket
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * El aviso de una sonda contra el `NotificationManager` del sistema: **la primera notificación del
 * proyecto**, y por tanto el primer canal.
 *
 * Lo que se vigila, y qué rompería si el código estuviera mal:
 *
 *  - **El canal existe con su nombre y su descripción.** Sin canal, en API 26+ `notify` no hace nada y se
 *    lo traga: la app creería haber avisado y `notifiedAt` quedaría escrito por un aviso que nadie vio.
 *  - **Las dos ventanas que no son una cita no producen aviso.** `IMMEDIATE` y `MIN_10` ocurren dentro de
 *    la sesión (docs/06 §7) y no tienen texto; devolver un aviso «genérico» sería nombrar una ventana que
 *    no es la de la fila.
 *
 * Lo que aquí **no** se puede comprobar: que el sistema deniegue el permiso, porque un test no lo retira.
 * Ese camino se prueba en `RetentionProbeWorkerTest`, que es donde importa —`notifiedAt` se queda nulo—.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidProbeNotifierTest {
    private lateinit var context: Context
    private lateinit var notifier: AndroidProbeNotifier

    @Before
    fun open() {
        context = ApplicationProvider.getApplicationContext()
        notifier = AndroidProbeNotifier(context)
    }

    @Test
    fun avisarDeUnaVentanaLargaCreaElCanalYSacaLaNotificacion() {
        val resultado = notifier.notifyProbe("p1", DelayBucket.HOURS_24)

        resultado shouldBe ProbeAlertOutcome.POSTED
        val manager = context.getSystemService(NotificationManager::class.java)
        val canal = manager.getNotificationChannel(AndroidProbeNotifier.CHANNEL_ID)
        withClue("sin canal, notify no hace nada y la app creería haber avisado") {
            canal shouldNotBe null
        }
        canal.name.toString() shouldBe context.getString(R.string.retention_channel_name)
        canal.description shouldBe context.getString(R.string.retention_channel_description)
    }

    @Test
    fun lasDosVentanasDeDentroDeLaSesionNoSeAvisan() {
        // Ninguna fila de `retention_probe` debería llevarlas; si una la lleva, no se inventa un texto y no
        // se marca como avisada.
        notifier.notifyProbe("p1", DelayBucket.IMMEDIATE) shouldBe ProbeAlertOutcome.NO_ALERT_FOR_WINDOW
        notifier.notifyProbe("p1", DelayBucket.MIN_10) shouldBe ProbeAlertOutcome.NO_ALERT_FOR_WINDOW
    }

    @Test
    fun dosSondasDistintasNoSeTapanLaUnaALaOtra() {
        // Se distinguen por la etiqueta —el identificador de la sonda— y no por un entero derivado de su
        // hash: con el hash, dos sondas que colisionaran dejarían una sola notificación y la segunda
        // parecería no haberse avisado nunca.
        notifier.notifyProbe("p1", DelayBucket.HOURS_24) shouldBe ProbeAlertOutcome.POSTED
        notifier.notifyProbe("p2", DelayBucket.DAYS_7) shouldBe ProbeAlertOutcome.POSTED

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.size shouldBe 2
    }
}
