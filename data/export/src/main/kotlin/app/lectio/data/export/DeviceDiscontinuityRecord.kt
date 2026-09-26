@file:UseSerializers(InstantSerializer::class)

package app.lectio.data.export

import app.lectio.core.model.InstantSerializer
import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/**
 * Una **discontinuidad por cambio de dispositivo** (docs/10 §25d) tal como viaja en la exportación:
 * espejo en Kotlin puro de `DeviceDiscontinuityEntity`, la tabla que estrena la v9.
 *
 * **Es un hecho fechado, no una medida.** No lleva ningún número que se pueda confundir con un
 * resultado —ni WPM, ni comprensión, ni cuántas filas entraron—: solo cuándo entró una copia con
 * sesiones de otro móvil, de qué modelos y a cuál. Por eso no le hace falta la regla 2 de CLAUDE.md.
 *
 * **Por qué viaja.** Sin ella, restaurar en un tercer móvil escribe la marca del salto nuevo y
 * **pierde las anteriores**: el gráfico de docs/07 §8.2 dibujaría un corte menos de los que hubo, y
 * «un salto de 40 WPM parecería progreso», que es exactamente lo que §25d existe para evitar. La
 * marca de hace un año sigue siendo verdad después de cambiar de móvil otra vez: es del historial y
 * no del dispositivo.
 *
 * **Y por qué está aquí y no en `:core:model`, que es donde están los demás registros.** Solo la usan
 * la exportación y quien restaura, y las dos pasan por este módulo; `:core:model` no la necesita para
 * nada. Si algún día otro módulo la pide, mover este fichero es cambiar el paquete y los imports: la
 * forma serializada —los tres nombres de campo— es la misma, así que un volcado escrito antes de
 * moverla se sigue leyendo después.
 *
 * Los nombres de los campos son **el formato del fichero**: renombrar uno hace que una copia vieja
 * deje de restaurar. Ruidoso, no silencioso —la lectura falla diciendo qué campo falta—, pero
 * conviene saberlo (ver [FullJson]).
 */
@Serializable
data class DeviceDiscontinuityRecord(
    /**
     * Cuándo entró la copia, que es **dónde va la línea vertical**: las sesiones del otro móvil son
     * anteriores a este instante y las de aquí, posteriores.
     *
     * Es la clave primaria de la tabla, y eso es la idempotencia de la restauración: dos marcas con
     * el mismo instante son el mismo hecho, así que volver a restaurar el mismo fichero no añade una
     * segunda línea al gráfico (`DiscontinuityDao.restoreMarks`, con `IGNORE`).
     */
    val detectedAt: Instant,
    /**
     * Los modelos que traían las sesiones de aquel volcado, ordenados. Son varios a propósito y uno
     * puede ser el móvil de ahora: un volcado del móvil B ya contiene lo que B restauró del A.
     */
    val fromDeviceModels: List<String>,
    /** El modelo del móvil en el que se restauró: el otro lado del corte. */
    val toDeviceModel: String,
)
