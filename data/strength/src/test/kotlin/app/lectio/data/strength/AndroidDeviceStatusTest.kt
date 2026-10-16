package app.lectio.data.strength

import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.kotest.assertions.withClue
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBatteryManager
import org.robolectric.shadows.ShadowStatFs

/**
 * La batería y el espacio de la tableta (contrato de la capa B, §4.1), con las sombras de Robolectric: de dónde sale
 * cada dato y qué se hace cuando el sistema no lo sabe. Que la tableta los dé bien no se ve aquí.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class AndroidDeviceStatusTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val status = AndroidDeviceStatus(context, context.noBackupFilesDir)
    private val battery: ShadowBatteryManager
        get() = Shadow.extract(context.getSystemService(BatteryManager::class.java))

    @Test
    fun laBateriaYSiCargaSalenDeBatteryManager() {
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 37)
        battery.setIsCharging(true)

        status.batteryPercent() shouldBe 37
        status.isCharging() shouldBe true
    }

    /**
     * Antes de Android 9, `BATTERY_PROPERTY_CAPACITY` da 0 cuando no lo sabe, y con un 0 creído `BatteryGuard`
     * pararía la sesión en el acto: se pregunta al último aviso de batería.
     */
    @Suppress("DEPRECATION") // sendStickyBroadcast: es como el sistema deja el aviso de batería
    @Test
    fun unCeroOUnaCapacidadQueNoSeSabeSePreguntanAlUltimoAvisoDeBateria() {
        battery.setIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY, 0)
        withClue("sin aviso tampoco, no se sabe: null, y nadie para nada por eso") {
            status.batteryPercent().shouldBeNull()
        }

        context.sendStickyBroadcast(
            Intent(Intent.ACTION_BATTERY_CHANGED)
                .putExtra(BatteryManager.EXTRA_LEVEL, 150)
                .putExtra(BatteryManager.EXTRA_SCALE, 200),
        )

        status.batteryPercent() shouldBe 75
    }

    @Test
    fun elEspacioEsElDisponibleEnElVolumenDeLasGrabaciones() {
        ShadowStatFs.registerStats(context.noBackupFilesDir, 1_000, 600, 500)

        status.freeBytesForRecordings() shouldBe 500L * ShadowStatFs.BLOCK_SIZE
    }
}
