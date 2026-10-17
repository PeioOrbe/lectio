package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import java.util.EnumSet

/**
 * Lo que el detector leyó en los discos de la barra quieta en los soportes, antes de la primera rep de una serie
 * (encargo §3): el canto de cada disco por su color, relativo a la tarjeta de referencia, y su grosor como segunda
 * señal. La convierte en carga [LoadRules]; la elige entre todas las de la sesión [LoadForSet].
 *
 * El constructor rechaza un disco que no pesa nada —cero, negativo o que no es un número— y una confianza fuera de
 * 0..1, por lo mismo que [RepObservation]. Un peso que **sí** es un peso pero no está en el inventario no se rechaza
 * aquí: es una duda ([LoadDoubt.NOT_IN_INVENTORY]), y se pregunta.
 *
 * @property atMicros el instante del vídeo del fotograma leído.
 * @property leftKg los discos del lado izquierdo, de dentro afuera, en kg. Vacía, ese lado no lleva discos; null, ese
 *   lado no se pudo leer.
 * @property rightKg lo mismo, del lado derecho.
 * @property confidence la confianza del detector en la lectura entera, de 0 a 1.
 * @property referenceCardVisible si la tarjeta con los colores del usuario estaba en el encuadre: sin ella el color
 *   no se calibra con la luz de ese fotograma, que cambia a lo largo del día (encargo §2 y §3).
 */
data class LoadReading(
    val atMicros: Long,
    val leftKg: List<Double>?,
    val rightKg: List<Double>?,
    val confidence: Double,
    val referenceCardVisible: Boolean,
) {
    init {
        require(confidence in 0.0..1.0) { "la confianza de una lectura va de 0 a 1: $confidence" }
        val discs = leftKg.orEmpty() + rightKg.orEmpty()
        require(discs.all { it.isFinite() && it > 0.0 }) { "un disco pesa algo: $leftKg | $rightKg" }
    }
}

/**
 * Por qué una carga es dudosa (encargo §3). Una lectura puede tener varias a la vez, y [LoadRules] las da todas: la
 * pregunta del descanso y el registro de la duda dicen por qué, no solo que lo es.
 */
enum class LoadDoubt {
    /** No hubo ninguna lectura con la barra quieta entre la serie anterior y esta ([LoadForSet]). */
    NO_READING,

    /** Un lado, o los dos, no se pudo leer. */
    SIDE_UNREADABLE,

    /** Los dos lados se leyeron y no llevan los mismos discos: la carga es siempre simétrica (encargo §2). */
    ASYMMETRIC,

    /** Un peso que no está en el inventario, o más discos de un peso en un lado de los que caben (`count / 2`). */
    NOT_IN_INVENTORY,

    /** Un disco más pesado fuera de uno más ligero: los discos se cargan de mayor a menor (encargo §2). */
    OUTER_HEAVIER,

    /**
     * Más discos en un lado de los que da todo el inventario por lado (`Σ count / 2`): con el del usuario, cuatro
     * (encargo §2). Llega siempre con [NOT_IN_INVENTORY], porque un lado con más discos de los que hay por lado pasa
     * por fuerza de los de algún peso; va aparte porque dice otra cosa al preguntar.
     */
    TOO_MANY_DISCS,

    /** La tarjeta de referencia no estaba en el encuadre: el color no se pudo calibrar con la luz del momento. */
    CARD_NOT_VISIBLE,

    /** La confianza del detector en la lectura, por debajo del umbral congelado de la sesión. */
    LOW_CONFIDENCE,
}

/** Lo que [LoadRules] dice de una lectura: una carga, o una duda con sus razones. */
sealed interface LoadVerdict {
    /**
     * Una carga leída sin ninguna duda: `barra + 2 × suma de un lado`, con los dos lados iguales —siempre simétrica—
     * y alcanzable con el inventario. La barra sola es la barra (encargo §2: la barra vacía cuenta).
     */
    data class Read(
        val kg: Double,
        val confidence: Double,
    ) : LoadVerdict

    /**
     * Una carga que se pregunta en el descanso siguiente, con **todas** sus razones. [bestGuessKg] es lo que se leyó
     * cuando se puede decir algo —los dos lados iguales, o el único legible—, para proponerlo en la pregunta; null si
     * no hay nada que proponer: sin lectura, sin ningún lado legible o con los dos distintos. Si nadie la confirma, la
     * carga de la serie es «sin medir» (encargo §3).
     */
    data class Doubtful(
        val bestGuessKg: Double?,
        val reasons: Set<LoadDoubt>,
    ) : LoadVerdict {
        init {
            require(reasons.isNotEmpty()) { "una carga dudosa dice por qué" }
        }
    }
}

/**
 * La carga de una serie desde los discos leídos (docs/04 §9, encargo §2 y §3): `barra + 2 × suma de un lado`, con
 * los dos lados iguales. La calcula la tableta y no el PC, que solo lee los discos (G723). Una lectura se da por buena
 * solo si no falla **ninguna** regla: la tarjeta a la vista, la confianza en el umbral, los dos lados leídos e
 * iguales, y en cada lado cada peso del inventario, no más de `count / 2` de cada uno —la carga es simétrica—, no más
 * discos de los que da todo el inventario por lado, y cargados de mayor a menor.
 *
 * **Ningún tope fijo de discos**: el «cuatro por lado» del encargo sale del inventario del usuario —cuatro pesos, dos
 * de cada—, y con otro inventario es otro número. Escrito aparte, sería una segunda copia del inventario que nadie
 * congela (G309).
 *
 * Lo que **no** hace: no lee colores —eso es del detector del PC— ni elige la lectura de la serie ([LoadForSet]), y
 * no sabe de dominadas, cuya carga es el peso corporal vigente y no se lee (G716): qué camino lleva la carga de una
 * serie lo decide [SetJudge].
 */
object LoadRules {
    /**
     * El veredicto de [reading] con el inventario, la barra y el umbral de la carga congelados en la sesión
     * (`StrengthConfigSnapshot.discs`, `barWeightKg` y `loadDoubtThreshold`, G720). Sin lectura, dudosa por
     * [LoadDoubt.NO_READING] y sin nada que proponer.
     *
     * El inventario es el que deja `StrengthPreferences.coherent()`: pesos positivos y cuentas no negativas. Si trae
     * dos entradas del mismo peso —`coherent()` ya no las deja pasar—, sus discos se suman.
     */
    fun verdict(
        reading: LoadReading?,
        inventory: List<DiscSpec>,
        barKg: Double,
        threshold: Double,
    ): LoadVerdict {
        require(barKg.isFinite() && barKg >= 0.0) { "la barra pesa algo: $barKg" }
        require(threshold in 0.0..1.0) { "el umbral de las dudas va de 0 a 1: $threshold" }
        require(inventory.all { it.weightKg.isFinite() && it.weightKg > 0.0 && it.count >= 0 }) {
            "un inventario con pesos positivos y cuentas no negativas: $inventory"
        }
        if (reading == null) return LoadVerdict.Doubtful(bestGuessKg = null, reasons = setOf(LoadDoubt.NO_READING))
        val reasons = reasonsOf(reading, allowancePerSide(inventory), threshold)
        return if (reasons.isEmpty()) {
            val side = checkNotNull(reading.leftKg) { "sin ninguna duda, los dos lados se leyeron" }
            LoadVerdict.Read(kg = loadOf(barKg, side), confidence = reading.confidence)
        } else {
            LoadVerdict.Doubtful(bestGuessKg = bestGuess(reading, barKg), reasons = reasons)
        }
    }

    /** Cuántos discos de cada peso caben en un lado: la mitad de los que hay, porque la carga es simétrica. */
    private fun allowancePerSide(inventory: List<DiscSpec>): Map<Double, Int> = inventory
        .groupBy { it.weightKg }
        .mapValues { (_, discs) -> discs.sumOf { it.count / 2 } }

    private fun reasonsOf(
        reading: LoadReading,
        allowance: Map<Double, Int>,
        threshold: Double,
    ): Set<LoadDoubt> {
        val reasons = EnumSet.noneOf(LoadDoubt::class.java)
        if (!reading.referenceCardVisible) reasons.add(LoadDoubt.CARD_NOT_VISIBLE)
        if (reading.confidence < threshold) reasons.add(LoadDoubt.LOW_CONFIDENCE)
        val left = reading.leftKg
        val right = reading.rightKg
        if (left == null || right == null) {
            reasons.add(LoadDoubt.SIDE_UNREADABLE)
        } else if (left != right) {
            reasons.add(LoadDoubt.ASYMMETRIC)
        }
        for (side in listOfNotNull(left, right)) reasons.addAll(sideReasons(side, allowance))
        return reasons
    }

    /** Las razones de un lado solo, de dentro afuera. */
    private fun sideReasons(
        side: List<Double>,
        allowance: Map<Double, Int>,
    ): Set<LoadDoubt> {
        val reasons = EnumSet.noneOf(LoadDoubt::class.java)
        if (side.size > allowance.values.sum()) reasons.add(LoadDoubt.TOO_MANY_DISCS)
        if (side.groupingBy { it }.eachCount().any { (kg, discs) -> discs > (allowance[kg] ?: 0) }) {
            reasons.add(LoadDoubt.NOT_IN_INVENTORY)
        }
        if (side.zipWithNext().any { (inner, outer) -> outer > inner }) reasons.add(LoadDoubt.OUTER_HEAVIER)
        return reasons
    }

    /** Los dos lados iguales, o el único legible; con los dos distintos o ninguno legible, nada que proponer. */
    private fun bestGuess(
        reading: LoadReading,
        barKg: Double,
    ): Double? {
        val left = reading.leftKg
        val right = reading.rightKg
        val side = when {
            left == null -> right
            right == null || left == right -> left
            else -> null
        }
        return side?.let { loadOf(barKg, it) }
    }

    private fun loadOf(
        barKg: Double,
        side: List<Double>,
    ): Double = barKg + 2 * side.sum()
}
