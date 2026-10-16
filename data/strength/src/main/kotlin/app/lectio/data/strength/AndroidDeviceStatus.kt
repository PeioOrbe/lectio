package app.lectio.data.strength

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.StatFs
import app.lectio.domain.strength.DeviceStatus
import java.io.File

/**
 * La batería y el espacio de la tableta (fase 12, contrato de la capa B, §4.1), para los avisos de antes de grabar
 * (`StrengthPreflight`) y para parar una sesión antes de que la tableta se apague a mitad (`BatteryGuard`).
 *
 * - **La batería**, de `BatteryManager` (`BATTERY_PROPERTY_CAPACITY` e `isCharging`) y, si no la dice, del último
 *   `ACTION_BATTERY_CHANGED`, que el sistema guarda pegajoso: se lee sin registrar ningún receptor. «Cargando» es que
 *   la batería sube (o está llena), no que haya un cable: un cargador flojo con la cámara encendida la deja bajar, y
 *   entonces `BatteryGuard` tiene que poder parar igual.
 * - **El espacio**, el disponible para la app en el volumen de [recordings], que es donde van las grabaciones (G725).
 *
 * **Lo que no cubre**: no sabe cuánto ocupará la sesión ni cuánto le queda a la batería en minutos.
 */
class AndroidDeviceStatus(
    private val context: Context,
    /** Una carpeta del volumen de las grabaciones; en la app, `noBackupFilesDir`, que siempre existe. */
    private val recordings: File,
) : DeviceStatus {
    /**
     * `BATTERY_PROPERTY_CAPACITY` da `Integer.MIN_VALUE` cuando no lo sabe, y **0** antes de Android 9: un 0 de ahí no
     * se cree —con él, `BatteryGuard` pararía la sesión en el acto— y se pregunta al último aviso de batería, que si de
     * verdad está a 0 también lo dice.
     */
    override fun batteryPercent(): Int? {
        val capacity = batteryManager()?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return capacity?.takeIf { it in TRUSTED_CAPACITY } ?: stickyPercent()
    }

    override fun isCharging(): Boolean = batteryManager()?.isCharging ?: stickyCharging()

    /** 0 si el sistema no lo dice: mejor un aviso de más que una sesión que se queda sin sitio a mitad. */
    override fun freeBytesForRecordings(): Long = try {
        StatFs(recordings.path).availableBytes
    } catch (ignored: IllegalArgumentException) {
        // StatFs lanza esto con una ruta que no existe o no se puede consultar.
        0L
    }

    private fun batteryManager(): BatteryManager? = context.getSystemService(BatteryManager::class.java)

    /**
     * El último `ACTION_BATTERY_CHANGED`, sin registrar nada: con un receptor nulo, el sistema solo lo devuelve. Sin
     * marca de exportado, a propósito: con receptor nulo no se exige, y es un aviso protegido del sistema.
     */
    private fun batteryIntent(): Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))

    private fun stickyPercent(): Int? {
        val intent = batteryIntent()
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) (level * FULL_PERCENT / scale).coerceIn(PERCENT) else null
    }

    private fun stickyCharging(): Boolean {
        val status = batteryIntent()?.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    private companion object {
        const val FULL_PERCENT = 100
        val PERCENT = 0..FULL_PERCENT

        /** Lo que se cree de `BatteryManager`: un 0 puede ser «no lo sé» (ver [batteryPercent]). */
        val TRUSTED_CAPACITY = 1..FULL_PERCENT
    }
}
