package app.lectio.tools.simulator

import java.util.Locale

/**
 * Cómo se escriben los números del informe. Como en el validador del corpus: `"%.2f".format(x)`
 * usa la configuración regional de la máquina, y el mismo informe escribiría `0,08` en Windows en
 * español y `0.08` en el CI. Aquí se formatea siempre con [Locale.ROOT]; el informe pone la coma a
 * mano, que es la que toca en español, y el CSV deja el punto, que es el que leen las hojas de
 * cálculo y `pandas` sin configurar nada.
 */
object Fmt {
    /** Un número con [digits] decimales y coma decimal. */
    fun n(
        value: Double,
        digits: Int = 2,
    ): String = String.format(Locale.ROOT, "%.${digits}f", value).replace('.', ',')

    /** El mismo número con punto decimal, para el CSV. */
    fun csv(
        value: Double,
        digits: Int = 4,
    ): String = String.format(Locale.ROOT, "%.${digits}f", value)

    /** Una proporción de 0 a 1, como porcentaje con un decimal. */
    fun pct(
        value: Double,
        digits: Int = 1,
    ): String = n(value * PERCENT, digits) + " %"

    /** Un texto a un ancho fijo, rellenando por la derecha. */
    fun pad(
        text: String,
        width: Int,
    ): String = text.padEnd(width)

    private const val PERCENT = 100.0
}
