package app.lectio.feature.strength

import app.lectio.core.model.StrengthExercise
import app.lectio.engine.strength.ExercisePanel
import app.lectio.engine.strength.StrengthPanel
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/*
 * El panel de la fuerza (fase 12, capa E, G825; contrato de la capa E §5; maqueta «Panel A»): por ejercicio, la mejor
 * serie de cada día, el tonelaje de cada sesión, el descanso y la duración medios y el 1RM estimado. **Lo calcula el
 * motor** (`StrengthPanel`), que decide qué entra —solo las definitivas en la mejor serie, el 1RM, el descanso y la
 * duración; las provisionales solo en el tonelaje, como «incompleto»; nunca las del modo de prueba—; aquí se elige la
 * pestaña y se calculan los ejes de los dos gráficos, que es lo único que la pantalla decide.
 */

/** Lo que se sabe del panel. */
sealed interface PanelContent {
    data object Loading : PanelContent

    /** No se pudo leer: se dice, y no se pinta un panel vacío, que diría «no entrenaste». */
    data object Failed : PanelContent

    /**
     * El panel, con el primer y el último día de su periodo ya pasados a la zona del sistema por el ViewModel, como
     * las horas de las demás pantallas: las capturas no dependen de la zona de la máquina que las graba.
     */
    data class Ready(
        val panel: StrengthPanel,
        val fromDate: LocalDate,
        val untilDate: LocalDate,
    ) : PanelContent
}

/**
 * @property chosen la pestaña que tocó el usuario; null, la de fábrica ([StrengthPanelMapping.firstWithData]).
 * @property weeks las semanas del panel: las de fábrica del motor, sin selector todavía.
 */
data class StrengthPanelUiState(
    val content: PanelContent = PanelContent.Loading,
    val chosen: StrengthExercise? = null,
    val weeks: Int = StrengthPanel.DEFAULT_WEEKS,
) {
    /** La pestaña que se enseña: la elegida, o la primera con algo que enseñar. */
    val exercise: StrengthExercise
        get() = chosen ?: (content as? PanelContent.Ready)?.panel?.let(StrengthPanelMapping::firstWithData)
            ?: StrengthExercise.entries.first()
}

sealed interface PanelIntent {
    data object Back : PanelIntent

    data class Select(val exercise: StrengthExercise) : PanelIntent
}

/** Un eje con sus marcas, de [min] a [max]: los dos extremos son marcas. */
internal data class ChartAxis(
    val min: Double,
    val max: Double,
    val ticks: List<Double>,
) {
    /** Dónde cae [value], de 0 (abajo) a 1 (arriba). */
    fun fractionOf(value: Double): Float = if (max > min) ((value - min) / (max - min)).toFloat() else 0f
}

internal object StrengthPanelMapping {
    /** La primera pestaña, en el orden de la maqueta, con alguna sesión en el periodo; sin ninguna, la primera. */
    fun firstWithData(panel: StrengthPanel): StrengthExercise =
        panel.exercises.firstOrNull { it.hasData }?.exercise ?: StrengthExercise.entries.first()

    /**
     * Un eje de «números redondos» para [values]: de 0 si [fromZero] —el tonelaje, que son barras, y una barra que no
     * empieza en 0 miente sobre su alto—, y si no, del más bajo, como la mejor serie de la maqueta (de 70 a 100 kg).
     * Abarca [minSpan] como poco, centrado en los valores y sin bajar de 0: sin eso, de 72,5 a 73 kg ocuparía el
     * gráfico entero, y medio kilo se leería como un salto. Con un solo valor, se abre un poco alrededor. null sin
     * valores: un gráfico sin números no tiene eje.
     */
    fun axis(
        values: List<Double>,
        fromZero: Boolean,
        minSpan: Double = 0.0,
    ): ChartAxis? {
        if (values.isEmpty()) return null
        var low = if (fromZero) 0.0 else values.min()
        var high = values.max()
        if (high - low < minSpan) {
            val middle = (values.min() + values.max()) / 2
            low = if (fromZero) 0.0 else (middle - minSpan / 2).coerceAtLeast(0.0)
            high = low + minSpan
        }
        if (high <= low) {
            val pad = max(MIN_PAD, high * SINGLE_VALUE_PAD)
            low = if (fromZero) 0.0 else low - pad
            high += pad
        }
        val step = niceStep((high - low) / TARGET_TICKS)
        val min = floor(low / step) * step
        val max = ceil(high / step) * step
        val ticks = generateSequence(min) { it + step }.takeWhile { it <= max + step / 2 }.toList()
        return ChartAxis(min, max, ticks)
    }

    /** El paso redondo —1, 2, 2,5 o 5 por una potencia de 10— que no queda por debajo de [rough]. */
    private fun niceStep(rough: Double): Double {
        val magnitude = 10.0.pow(floor(log10(rough)))
        return NICE_STEPS.map { it * magnitude }.first { it >= rough * (1 - EPSILON) }
    }

    private val ExercisePanel.hasData: Boolean
        get() = bestByDay.isNotEmpty() || tonnageBySession.isNotEmpty()

    /** Las marcas que se buscan en un eje: cuatro tramos, como la maqueta. */
    private const val TARGET_TICKS = 4.0

    private val NICE_STEPS = listOf(1.0, 2.0, 2.5, 5.0, 10.0)

    /** Con un solo valor, el eje se abre un 10 % arriba y abajo, y como poco 1 kg. */
    private const val SINGLE_VALUE_PAD = 0.1
    private const val MIN_PAD = 1.0

    private const val EPSILON = 1e-9
}
