package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec

/**
 * Si los colores fotografiados de los discos se distinguen entre sí (encargo §3, G823): **una ayuda para elegirlos, no
 * una garantía**. Lo que vale es lo que lea el detector del PC, que compara cada disco con la tarjeta de referencia en
 * cada fotograma (docs/04 §9.2).
 *
 * Cada pareja de colores se compara con ΔE2000 en CIELAB ([Cielab]), desde el sRGB de su foto y con el blanco D65, dos
 * veces:
 * - **con la luz de la foto**: se confunden por debajo de [DISTINCT_DELTA_E] 🟦;
 * - **con poca luz**: los dos con la luminancia atenuada a [LOW_LIGHT_FACTOR] 🟦 de la de la foto —la misma
 *   cromaticidad con menos luz, como el papel al caer la tarde—, por debajo de [LOW_LIGHT_DELTA_E] 🟦. Con menos luz la
 *   diferencia de dos colores cualesquiera encoge, y la de los oscuros más, que caen al tramo lineal de CIELAB.
 *
 * Es simétrico por construcción: cada pareja se compara una sola vez, y lo que sale vale para los dos.
 *
 * Lo que **no** hace: no corrige la luz de cada foto —cada una lleva la suya, y es la que se compara— ni sabe del
 * grosor, la segunda señal del detector; y no mira cuántos hay de cada peso: dos colores que se confunden se confunden
 * aunque esos discos no se carguen juntos.
 */
object DiscColors {
    /**
     * Lo que se puede decir del color de cada uno de [discs], en su orden. Un disco por peso, como los deja
     * `StrengthPreferences.coherent()`, porque es por su peso como se nombra al otro: «se confunde con el de 20».
     */
    fun check(discs: List<DiscSpec>): List<DiscColorCheck> {
        val weights = discs.map { it.weightKg }
        require(weights.toSet().size == weights.size) { "un disco por peso: $weights" }
        val photographed = discs.indices.filter { discs[it].colorArgb != null }
        val inPhotoLight = photographed.associateWith { Cielab.fromArgb(checkNotNull(discs[it].colorArgb)) }
        val inLowLight = photographed.associateWith {
            Cielab.fromArgb(checkNotNull(discs[it].colorArgb), light = LOW_LIGHT_FACTOR)
        }
        val confused = discs.indices.associateWith { sortedSetOf<Int>() }
        val confusedInLowLight = discs.indices.associateWith { sortedSetOf<Int>() }
        for ((position, one) in photographed.withIndex()) {
            for (other in photographed.drop(position + 1)) {
                val photo = Cielab.deltaE2000(inPhotoLight.getValue(one), inPhotoLight.getValue(other))
                val low = Cielab.deltaE2000(inLowLight.getValue(one), inLowLight.getValue(other))
                val target = when {
                    photo < DISTINCT_DELTA_E -> confused
                    low < LOW_LIGHT_DELTA_E -> confusedInLowLight
                    else -> null
                }
                target?.getValue(one)?.add(other)
                target?.getValue(other)?.add(one)
            }
        }
        fun weightsOf(indices: Collection<Int>): List<Double> = indices.map { weights[it] }
        return discs.mapIndexed { index, disc ->
            if (disc.colorArgb == null) {
                DiscColorCheck.NotPhotographed(weightKg = disc.weightKg)
            } else {
                DiscColorCheck.Photographed(
                    weightKg = disc.weightKg,
                    comparedWithKg = weightsOf(photographed - index),
                    confusedWithKg = weightsOf(confused.getValue(index)),
                    confusedInLowLightWithKg = weightsOf(confusedInLowLight.getValue(index)),
                )
            }
        }
    }

    /**
     * Por debajo de esta diferencia, dos colores se confunden con la luz de la foto 🟦. Mucho más que lo que se nota a
     * simple vista (en torno a 1): el detector los ve a tres o cuatro metros, en una tira de papel de pocos píxeles y
     * en un vídeo comprimido, que guarda el color con la mitad de resolución que la luz.
     */
    internal const val DISTINCT_DELTA_E = 15.0

    /** La luz que queda al caer la tarde, respecto a la de la foto 🟦: una cuarta parte, dos pasos de diafragma. */
    internal const val LOW_LIGHT_FACTOR = 0.25

    /**
     * Por debajo de esta diferencia, con poca luz, se confunden 🟦. El mismo número que con la de la foto: el detector
     * necesita la misma distancia con cualquier luz, y es la distancia la que encoge. Van separados para poder
     * calibrarlos por separado con las sesiones reales (como los tres umbrales de las dudas, G777).
     */
    internal const val LOW_LIGHT_DELTA_E = 15.0
}

/** Lo que [DiscColors.check] dice del color de un disco. */
sealed interface DiscColorCheck {
    /** El peso del disco, que es como se nombra. */
    val weightKg: Double

    /** Sin foto: no hay color que comparar, y no está en lo que se dice de los demás. */
    data class NotPhotographed(override val weightKg: Double) : DiscColorCheck

    /**
     * Fotografiado, y comparado con los demás que lo están.
     *
     * @property comparedWithKg los otros discos fotografiados, por su peso: con los que se ha comparado. Vacía, no se
     *   ha comparado con ninguno, que no es lo mismo que distinguirse de todos.
     * @property confusedWithKg los que no se distinguen de este con la luz de la foto.
     * @property confusedInLowLightWithKg los que sí se distinguen con la luz de la foto y no con poca luz.
     */
    data class Photographed(
        override val weightKg: Double,
        val comparedWithKg: List<Double>,
        val confusedWithKg: List<Double>,
        val confusedInLowLightWithKg: List<Double>,
    ) : DiscColorCheck
}
