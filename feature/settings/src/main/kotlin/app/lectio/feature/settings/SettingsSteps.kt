package app.lectio.feature.settings

import kotlin.math.round
import kotlin.math.roundToInt

/**
 * Los ajustes decimales avanzan por número de pasos y se cuantizan a dos decimales, que es lo
 * que la pantalla enseña: sumar 0,05 diez veces en coma flotante da 0,4999…, y ese valor iría al
 * snapshot, que se compara sesión a sesión.
 */
internal object SettingsSteps {
    fun stepped(
        value: Double,
        step: Double,
        direction: Int,
        range: ClosedFloatingPointRange<Double>,
    ): Double {
        val steps = (value / step).roundToInt() + direction
        return (round(steps * step * DECIMALS) / DECIMALS).coerceIn(range)
    }

    fun stepped(
        value: Float,
        step: Float,
        direction: Int,
        range: ClosedFloatingPointRange<Float>,
    ): Float = stepped(
        value.toDouble(),
        step.toDouble(),
        direction,
        range.start.toDouble()..range.endInclusive.toDouble(),
    ).toFloat()

    private const val DECIMALS = 100.0
}
