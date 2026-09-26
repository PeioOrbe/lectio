package app.lectio.feature.settings

import app.lectio.core.model.DeferredRetentionLimits
import app.lectio.core.model.EyeDistanceLimits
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

    /**
     * «−» en la distancia a la pantalla: un centímetro menos, y en el mínimo de [EyeDistanceLimits] —o sin
     * introducir— la deja sin introducir, para que el campo visual la vuelva a pedir. No puede pedir un
     * valor por debajo del mínimo: `coherent()` lo subiría al mínimo, y la distancia no volvería nunca a
     * «sin introducir».
     */
    fun eyeDistanceDown(value: Int): Int = if (value <= EyeDistanceLimits.MIN_CM) {
        EyeDistanceLimits.NOT_ENTERED
    } else {
        value - 1
    }

    /** «+» en la distancia: sin introducir, el mínimo; si no, un centímetro más, hasta el máximo. */
    fun eyeDistanceUp(value: Int): Int = if (value == EyeDistanceLimits.NOT_ENTERED) {
        EyeDistanceLimits.MIN_CM
    } else {
        minOf(value + 1, EyeDistanceLimits.MAX_CM)
    }

    /**
     * «−» en la hora del aviso de retención: una hora menos, y en la primera del día —o ya sin aviso— la
     * deja **sin aviso**, que es el valor por defecto de docs/10 §94b. Es la misma forma que la distancia
     * a la pantalla: el estado «no hay» se alcanza bajando desde el borde, y no se puede pedir por un
     * número, porque todos los números de 0 a 23 son horas que alguien puede querer.
     */
    fun notificationHourDown(value: Int?): Int? =
        if (value == null || value <= DeferredRetentionLimits.MIN_HOUR) null else value - 1

    /** «+»: sin aviso, la primera hora del día; si no, una hora más, hasta la última. */
    fun notificationHourUp(value: Int?): Int = if (value == null) {
        DeferredRetentionLimits.MIN_HOUR
    } else {
        minOf(value + 1, DeferredRetentionLimits.MAX_HOUR)
    }

    private const val DECIMALS = 100.0
}
