package app.lectio.domain.strength

import app.lectio.core.model.StrengthEndReason

/**
 * La batería durante una grabación (fase 12, contrato de la capa B, §4.1 y §8.2): con [CRITICAL_PERCENT] o menos y sin
 * cargar, **para la sesión** como `INTERRUPTED_BATTERY`, en orden, antes de que el sistema apague la tableta a mitad de
 * un registro. Una parada en orden deja el fichero cerrado y, si el directo iba limpio, el PC con su copia exacta;
 * apagarse a medias deja una sesión que solo se cierra al volver, como interrumpida por el proceso.
 *
 * Mira cada [checkEveryMillis] mientras la grabación siga, en el [timer] (tiempo virtual en los tests). Sin dato de
 * batería no para nada: no se corta una sesión por lo que no se sabe.
 */
class BatteryGuard(
    private val device: DeviceStatus,
    private val stop: StopStrengthSession,
    private val timer: StrengthTimer,
    private val checkEveryMillis: Long = CHECK_EVERY_MILLIS,
) {
    /** ≤ [CRITICAL_PERCENT] y sin cargar. */
    fun isCritical(): Boolean {
        val percent = device.batteryPercent() ?: return false
        return percent <= CRITICAL_PERCENT && !device.isCharging()
    }

    /**
     * Vigila [recording] hasta que acabe: si la batería llega al límite, la para y devuelve cómo quedó; null si se paró
     * antes por otra cosa.
     */
    suspend fun watch(recording: LiveRecording): StoppedStrengthSession? {
        while (recording.isRecording) {
            if (isCritical()) return stop(recording, StrengthEndReason.INTERRUPTED_BATTERY)
            timer.await(checkEveryMillis)
        }
        return null
    }

    companion object {
        /** El límite 🟦 (§4.1): el 2 %, cuando a una tableta grabando vídeo le quedan unos minutos. */
        const val CRITICAL_PERCENT = 2

        /**
         * Cada cuánto se mira 🟦 (G751): a unos minutos por punto de batería, medio minuto no deja pasar el 2 % y no
         * despierta a nadie de más.
         */
        const val CHECK_EVERY_MILLIS = 30_000L
    }
}

/**
 * Los avisos de antes de grabar (§4.1), que **no impiden nada**: poco espacio para la grabación —menos de
 * [MIN_FREE_BYTES]—, y poca batería —por debajo de [LOW_BATTERY_PERCENT]—, con si está cargando para que la pantalla lo
 * diga. Una hora de vídeo a 8 Mb/s son unos 3,6 GB, y una sesión no se puede cortar a mitad para liberar espacio.
 */
class StrengthPreflight(private val device: DeviceStatus) {
    operator fun invoke(): PreflightWarnings {
        val percent = device.batteryPercent()
        return PreflightWarnings(
            lowStorage = device.freeBytesForRecordings() < MIN_FREE_BYTES,
            lowBattery = percent != null && percent < LOW_BATTERY_PERCENT,
            charging = device.isCharging(),
        )
    }

    companion object {
        /** 4 GB 🟦 (§4.1). */
        const val MIN_FREE_BYTES = 4_000_000_000L

        /** El 40 % 🟦 (§4.1). */
        const val LOW_BATTERY_PERCENT = 40
    }
}

/** Lo que avisa la pantalla de Fuerza antes de «Grabar». */
data class PreflightWarnings(
    val lowStorage: Boolean,
    val lowBattery: Boolean,
    val charging: Boolean,
)
