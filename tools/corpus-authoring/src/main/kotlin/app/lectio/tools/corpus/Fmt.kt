package app.lectio.tools.corpus

import java.util.Locale

/**
 * Cómo se escriben los números del informe.
 *
 * No es cosmética: `"%.2f".format(x)` usa la configuración regional de la máquina, así que el mismo
 * validador escribiría `0,60` en Windows en español y `0.60` en el CI, y el test que fija lo que
 * encuentra sobre el piloto se pondría rojo al cambiar de máquina. Aquí se formatea siempre con
 * [Locale.ROOT] y se pone la coma a mano, que es la que toca en español.
 */
object Fmt {
    /** Un número con [digits] decimales y coma decimal. */
    fun n(
        value: Double,
        digits: Int = 2,
    ): String = String.format(Locale.ROOT, "%.${digits}f", value).replace('.', ',')

    /** Una proporción de 0 a 1, como porcentaje entero. */
    fun pct(value: Double): String = n(value * PERCENT, 0) + " %"

    /** Un porcentaje que ya viene de 0 a 100. */
    fun pctOf100(value: Double): String = n(value, 1) + " %"

    /** «1 párrafo» y «7 párrafos». El informe se lee, y «1 párrafos» chirría. */
    fun count(
        n: Int,
        singular: String,
        plural: String,
    ): String = "$n ${if (n == 1) singular else plural}"

    private const val PERCENT = 100.0
}
