package app.lectio.domain.strength

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthLimits

/**
 * Cambiar un disco del inventario (fase 12, capa E, G767): el nombre de su color, el color de su foto, su diámetro y su
 * grosor, en los ajustes de la fuerza ([StrengthSettingsRepository], que guarda pasando por `coherent()`).
 *
 * **No toca ninguna sesión**: cada una lleva su inventario congelado (`StrengthConfigSnapshot.discs`, la regla 6 por
 * analogía), así que cambiar un color hoy no cambia lo que se leyó ayer. Lo cambiado vale para las que empiecen desde
 * ahora.
 *
 * El disco se nombra **por su peso**, como lo nombra todo lo demás («se confunde con el de 20»): hay uno por peso, como
 * los deja `coherent()`. Una medida fuera de lo que un disco puede medir ([StrengthLimits.DISC_DIAMETER_MM],
 * [StrengthLimits.DISC_THICKNESS_MM]) **se rechaza sin escribir nada**: `coherent()` la dejaría en null sin decirlo, y
 * con ella se perdería la que había, que sí era una medida. Los cambios de una llamada van juntos o no va ninguno.
 */
class UpdateDiscs(private val settings: StrengthSettingsRepository) {
    /** [changes], al menos uno, en el disco de [weightKg]; se aplican en su orden. */
    suspend operator fun invoke(
        weightKg: Double,
        vararg changes: DiscChange,
    ): DiscUpdate {
        require(changes.isNotEmpty()) { "cambiar el disco de $weightKg kg sin decir qué" }
        val rejected = changes.firstNotNullOfOrNull(::outOfRange)
        if (rejected != null) return rejected
        var outcome: DiscUpdate = DiscUpdate.NoSuchDisc
        settings.update { preferences ->
            val index = preferences.discs.indexOfFirst { it.weightKg == weightKg }
            if (index < 0) {
                outcome = DiscUpdate.NoSuchDisc
                preferences
            } else {
                val discs = preferences.discs.toMutableList()
                discs[index] = changes.fold(discs[index]) { disc, change -> disc.with(change) }
                val changed = preferences.copy(discs = discs)
                // Lo que de verdad queda guardado, que es lo que se enseña: el repositorio lo pasa por coherent().
                outcome = changed.coherent().discs.firstOrNull { it.weightKg == weightKg }
                    ?.let(DiscUpdate::Updated)
                    ?: DiscUpdate.NoSuchDisc
                changed
            }
        }
        return outcome
    }

    /** El rechazo de [change] si es una medida que ningún disco puede tener; null si se puede guardar. */
    private fun outOfRange(change: DiscChange): DiscUpdate.OutOfRange? {
        val (mm, allowed) = when (change) {
            is DiscChange.Diameter -> change.mm to StrengthLimits.DISC_DIAMETER_MM
            is DiscChange.Thickness -> change.mm to StrengthLimits.DISC_THICKNESS_MM
            is DiscChange.ColorName, is DiscChange.Color -> return null
        }
        return if (mm == null || mm in allowed) null else DiscUpdate.OutOfRange(change, allowed)
    }

    private fun DiscSpec.with(change: DiscChange): DiscSpec = when (change) {
        is DiscChange.ColorName -> copy(colorName = change.name)
        is DiscChange.Color -> copy(colorArgb = change.argb)
        is DiscChange.Diameter -> copy(diameterMm = change.mm)
        is DiscChange.Thickness -> copy(thicknessMm = change.mm)
    }
}

/** Un cambio de un disco ([UpdateDiscs]). Lo que no se ha medido es null, nunca un número de relleno (`DiscSpec`). */
sealed interface DiscChange {
    /** El nombre que le da el usuario a su color; `""`, sin nombrar. Se guarda sin espacios a los lados. */
    data class ColorName(val name: String) : DiscChange

    /** El color de su foto, el que leyó «Leer el color» (`ColorSampler`); null, sin fotografiar. */
    data class Color(val argb: Int?) : DiscChange

    /** El diámetro, en milímetros; null, sin medir. */
    data class Diameter(val mm: Int?) : DiscChange

    /** El grosor, en milímetros; null, sin medir. */
    data class Thickness(val mm: Int?) : DiscChange
}

/** Lo que pasó al cambiar un disco ([UpdateDiscs]). */
sealed interface DiscUpdate {
    /** Guardado; [disc] es como quedó en los ajustes. */
    data class Updated(val disc: DiscSpec) : DiscUpdate

    /** No hay ningún disco de ese peso en el inventario: no se cambió nada. */
    data object NoSuchDisc : DiscUpdate

    /** [change] se sale de [allowedMm]: no se escribió nada, tampoco los demás cambios de la llamada. */
    data class OutOfRange(
        val change: DiscChange,
        val allowedMm: IntRange,
    ) : DiscUpdate
}
