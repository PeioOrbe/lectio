package app.lectio.core.model

/**
 * Cómo se nombra un móvil en todo lo que se guarda (docs/03 §2.3): **fabricante, un espacio y modelo**,
 * por ejemplo «Google Pixel 7». Es el formato que ya tienen `session.deviceModel` y
 * `experiment_run.deviceModel`, así que no hay filas que migrar.
 *
 * **Existe para que haya una sola forma de escribirlo.** Hasta ahora había dos: la sesión guardaba
 * fabricante y modelo y el importador recibía solo `Build.MODEL`, y la restauración compara las dos
 * cadenas para avisar de un cambio de móvil (docs/10 §25d). Restaurar en el mismo móvil daba así siempre
 * «otro dispositivo» y dejaba una marca de discontinuidad falsa para siempre. Con una sola función, los
 * dos lados describen la misma máquina de la misma manera, y `DeviceModelOriginTest` (`:app`) falla si
 * alguien vuelve a leer `Build.MODEL` fuera de ella.
 *
 * Recibe cadenas y no lee `android.os.Build`, para que `:core:model` siga sin Android (regla 1): quien
 * está en Android la llama con `DeviceModel.of(Build.MANUFACTURER, Build.MODEL)`.
 */
object DeviceModel {
    /** El nombre del móvil tal como se guarda: «fabricante modelo». No recorta ni cambia mayúsculas. */
    fun of(
        manufacturer: String,
        model: String,
    ): String = "$manufacturer $model"
}
