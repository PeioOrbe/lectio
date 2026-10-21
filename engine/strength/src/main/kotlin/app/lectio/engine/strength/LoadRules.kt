package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import java.util.EnumSet
import kotlin.math.roundToLong

/**
 * Lo que el detector leyó en los discos de la barra quieta en los soportes, antes de la primera rep de una serie
 * (encargo §3; `pc/fuerza/protocol.md` §3.4). La convierte en carga [LoadRules]; la elige entre todas las de la sesión
 * [LoadForSet]; y si dice que los discos no cambiaron desde una lectura anterior, la arrastra [LoadCarry].
 *
 * Hay dos lecturas, y las distingue [method]: **por el grosor** (capa C2a, [METHOD_THICKNESS_V1]) —el ancho del canto
 * de cada pila, con el diámetro común de los discos como regla— y, sin [method], **por el color** relativo a la tarjeta
 * de referencia, la de los guiones de antes. Las dos llegan en el mismo mensaje.
 *
 * El constructor rechaza lo que el protocolo dice malformado en sus valores (§3.1, las reglas 4 a 12, repartidas con
 * [LoadAlternative] y [PreviousReading]; las de los tipos, 1 a 3, las mira quien lee el mensaje), por lo mismo que
 * [RepObservation]: un disco que no pesa nada —cero, negativo o que no es un número— y una confianza fuera de 0..1, y
 * de lo nuevo, un [method] vacío, más de tres alternativas, alternativas que no van de más a menos probable, dos que
 * suman lo mismo por lado, una que repite la suma de lo leído cuando lo leído tiene una sola suma por lado, más
 * probabilidad de la que cabe y un [previous] que no es de antes. Un peso que **sí** es un peso pero no está en el
 * inventario no se rechaza aquí: es una duda ([LoadDoubt.NOT_IN_INVENTORY]), y se pregunta.
 *
 * @property atMicros el instante del vídeo del fotograma leído.
 * @property leftKg los discos del lado izquierdo de la imagen de pie y sin espejo, de dentro afuera, en kg. Vacía, ese
 *   lado no lleva discos —se **vio** la manga sin discos—; null, ese lado no se pudo leer.
 * @property rightKg lo mismo, del lado derecho.
 * @property confidence la confianza del detector en la lectura. En la de por el grosor, la probabilidad del **par de
 *   sumas por lado** —la carga—, no la de la composición de un lado: las listas son la composición más probable dentro
 *   de ese par.
 * @property referenceCardVisible si la tarjeta con los colores del usuario estaba en el encuadre: sin ella el color
 *   no se calibra con la luz de ese fotograma (encargo §2 y §3). Solo cuenta en la lectura por color: con [method],
 *   el PC lo manda siempre a false y no se mira.
 * @property method cómo se leyó: [METHOD_THICKNESS_V1], o null en la lectura por color de antes.
 * @property alternatives otras cargas **simétricas** que el PC ve posibles, de más a menos probable: las que se
 *   proponen al preguntar y la puerta del arrastre ([SetJudge]).
 * @property previous la confianza del PC en que los dos lados llevan los mismos discos que en su lectura anterior de
 *   la sesión, que nombra por su instante; null si no comparó (la primera de su tubería, tras un hueco o una
 *   reconexión). Es una observación del PC: arrastrar lo decide la tableta ([LoadCarry], G780).
 */
data class LoadReading(
    val atMicros: Long,
    val leftKg: List<Double>?,
    val rightKg: List<Double>?,
    val confidence: Double,
    val referenceCardVisible: Boolean,
    val method: String? = null,
    val alternatives: List<LoadAlternative> = emptyList(),
    val previous: PreviousReading? = null,
) {
    init {
        require(confidence in 0.0..1.0) { "la confianza de una lectura va de 0 a 1: $confidence" }
        val discs = leftKg.orEmpty() + rightKg.orEmpty()
        require(discs.all { it.isFinite() && it > 0.0 }) { "un disco pesa algo: $leftKg | $rightKg" }
        require(method == null || method.isNotEmpty()) { "un método se nombra: vacío no es ninguno" }
        require(alternatives.size <= MAX_ALTERNATIVES) { "como mucho $MAX_ALTERNATIVES alternativas: $alternatives" }
        require(alternatives.zipWithNext().all { (more, less) -> less.probability <= more.probability }) {
            "las alternativas van de más a menos probable: $alternatives"
        }
        require(alternatives.map { it.sideGrams }.distinct().size == alternatives.size) {
            "dos alternativas no suman lo mismo por lado: serían la misma carga: $alternatives"
        }
        // Con los dos lados leídos y de suma distinta —una asimetría— no se mira: (25, 30) leída con (25, 25) y
        // (30, 30) como alternativas es justo lo que el PC tiene que poder decir.
        val readSum = listOfNotNull(leftKg, rightKg).map { gramsOf(it) }.distinct().singleOrNull()
        require(readSum == null || alternatives.none { it.sideGrams == readSum }) {
            "una alternativa no repite la carga leída: $leftKg | $rightKg frente a $alternatives"
        }
        require(confidence + alternatives.sumOf { it.probability } <= 1.0 + PROBABILITY_SLACK) {
            "la lectura y sus alternativas son sucesos disjuntos: no suman más de 1"
        }
        require(previous == null || previous.atMicros < atMicros) {
            "la lectura anterior es de antes: ${previous?.atMicros} frente a $atMicros"
        }
    }

    companion object {
        /** La lectura por el grosor del canto de cada pila (capa C2a, `pc/fuerza/protocol.md` §3.4) 🟦. */
        const val METHOD_THICKNESS_V1 = "thickness_v1"

        /** Cuántas alternativas manda el PC como mucho (§3.1, regla 5). */
        const val MAX_ALTERNATIVES = 3

        /**
         * Lo que puede pasar de 1 la suma de las probabilidades (§3.1, regla 11): el PC las trunca a cuatro decimales
         * y la tableta las suma en coma flotante; una suma de sucesos disjuntos no puede pasar de 1 salvo por eso.
         */
        const val PROBABILITY_SLACK = 1e-3
    }
}

/**
 * Otra carga que el PC ve posible además de la que lee (`pc/fuerza/protocol.md` §3.4, `alternatives`): **simétrica**
 * —los dos lados suman lo mismo, en gramos— y con su probabilidad, la del par de sumas, con la composición más probable
 * de ese par. El constructor rechaza un disco que no pesa nada, una probabilidad fuera de 0..1 y dos lados que no suman
 * lo mismo (§3.1, reglas 6 y 8).
 */
data class LoadAlternative(
    val leftKg: List<Double>,
    val rightKg: List<Double>,
    val probability: Double,
) {
    init {
        require((leftKg + rightKg).all { it.isFinite() && it > 0.0 }) { "un disco pesa algo: $leftKg | $rightKg" }
        require(probability in 0.0..1.0) { "la probabilidad de una alternativa va de 0 a 1: $probability" }
        require(gramsOf(leftKg) == gramsOf(rightKg)) {
            "una alternativa es simétrica: sus dos lados suman lo mismo: $leftKg | $rightKg"
        }
    }

    /** Lo que suma cada lado, en gramos: con la barra, es la carga. */
    val sideGrams: Long
        get() = gramsOf(leftKg)

    /** La carga de esta alternativa con la barra de [barKg]: `barra + 2 × la suma de un lado`. */
    fun loadKg(barKg: Double): Double = barKg + 2 * leftKg.sum()
}

/**
 * Lo que dice el PC de la lectura anterior de su tubería (`previous`): su instante, y la confianza en que **los dos
 * lados llevan los mismos discos** que en ella. El constructor rechaza una confianza fuera de 0..1 (§3.1, la mitad de
 * la regla 12; que sea de antes lo mira [LoadReading]).
 */
data class PreviousReading(
    val atMicros: Long,
    val sameConfidence: Double,
) {
    init {
        require(sameConfidence in 0.0..1.0) { "la confianza de «los mismos discos» va de 0 a 1: $sameConfidence" }
    }
}

/** Los gramos de una carga, `round(kg · 1000)`: dos cargas son la misma si dan los mismos (`protocol.md` §3.1). */
internal fun gramsOf(kg: Double): Long = (kg * GRAMS_PER_KG).roundToLong()

/** Lo que suma un lado, en gramos. */
internal fun gramsOf(side: List<Double>): Long = gramsOf(side.sum())

/** Si dos cargas son la misma, comparadas en gramos y no en `Double`. */
internal fun sameLoad(
    a: Double,
    b: Double,
): Boolean = gramsOf(a) == gramsOf(b)

private const val GRAMS_PER_KG = 1000.0

/**
 * Por qué una carga es dudosa (encargo §3). Una lectura puede tener varias a la vez, y [LoadRules] las da todas: la
 * pregunta del descanso y el registro de la duda dicen por qué, no solo que lo es.
 */
enum class LoadDoubt {
    /** No hubo ninguna lectura con la barra quieta entre la serie anterior y esta ([LoadForSet]). */
    NO_READING,

    /** Un lado, o los dos, no se pudo leer. */
    SIDE_UNREADABLE,

    /**
     * Los dos lados se leyeron y **no suman lo mismo**: la carga es siempre simétrica (encargo §2). Por las sumas y no
     * por las listas: {15, 10} y {20, 5} son la misma carga, y la lectura por el grosor no distingue una de otra.
     */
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

    /**
     * La tarjeta de referencia no estaba en el encuadre: el color no se pudo calibrar con la luz del momento. Solo en
     * la lectura por color (sin `method`): puede llegar de un guion de antes.
     */
    CARD_NOT_VISIBLE,

    /** La confianza del detector en la lectura, por debajo del umbral congelado de la sesión. */
    LOW_CONFIDENCE,

    /**
     * El PC dijo, con una confianza en el umbral, que los discos no habían cambiado desde la serie de barra anterior, y
     * lo que lee no es la carga de esa serie —o, si la lectura es dudosa, ni lo leído ni sus alternativas lo son—. Las
     * dos afirmaciones no pueden ser ciertas a la vez, y se pregunta. No la pone [LoadRules], que no sabe de la serie
     * anterior, sino [SetJudge]. Va al final (G433).
     */
    CONTRADICTS_PREVIOUS,
}

/** Lo que [LoadRules] dice de una lectura: una carga, o una duda con sus razones. */
sealed interface LoadVerdict {
    /**
     * Una carga leída sin ninguna duda: `barra + 2 × suma de un lado`, con los dos lados de la misma suma —siempre
     * simétrica— y alcanzable con el inventario. La barra sola es la barra (encargo §2: la barra vacía cuenta).
     */
    data class Read(
        val kg: Double,
        val confidence: Double,
    ) : LoadVerdict

    /**
     * Una carga que se pregunta en el descanso siguiente, con **todas** sus razones. [bestGuessKg] es lo que se leyó
     * cuando se puede decir algo —los dos lados de la misma suma, o el único legible—, para proponerlo en la pregunta;
     * null si no hay nada que proponer: sin lectura, sin ningún lado legible o con dos sumas distintas. Si nadie la
     * confirma, la carga de la serie es «sin medir» (encargo §3).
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
 * los dos lados de la misma suma. La calcula la tableta y no el PC, que solo lee los discos (G780). Una lectura se da
 * por buena solo si no falla **ninguna** regla: la tarjeta a la vista en la lectura por color, la confianza en el
 * umbral, los dos lados leídos y de la misma suma, y en cada lado cada peso del inventario, no más de `count / 2` de
 * cada uno —la carga es simétrica—, no más discos de los que da todo el inventario por lado, y cargados de mayor a
 * menor.
 *
 * **Las sumas, no las listas** (capa C2a): {15, 10} a un lado y {20, 5} al otro son 70 kg con la barra de 20, y la
 * lectura por el grosor no los distingue; lo que decide la carga es el par de sumas. Cada lado se mira igual contra el
 * inventario.
 *
 * **Ningún tope fijo de discos**: el «cuatro por lado» del encargo sale del inventario del usuario —cuatro pesos, dos
 * de cada—, y con otro inventario es otro número. Escrito aparte, sería una segunda copia del inventario que nadie
 * congela (G309).
 *
 * Lo que **no** hace: no lee los discos —eso es del detector del PC— ni elige la lectura de la serie ([LoadForSet]),
 * no arrastra la carga de la serie anterior ([LoadCarry], [SetJudge]) y no sabe de dominadas, cuya carga es el peso
 * corporal vigente y no se lee (G773): qué camino lleva la carga de una serie lo decide [SetJudge].
 */
object LoadRules {
    /**
     * El veredicto de [reading] con el inventario, la barra y el umbral de la carga congelados en la sesión
     * (`StrengthConfigSnapshot.discs`, `barWeightKg` y `loadDoubtThreshold`, G777). Sin lectura, dudosa por
     * [LoadDoubt.NO_READING] y sin nada que proponer. [LoadDoubt.CONTRADICTS_PREVIOUS] no sale de aquí: es de
     * [SetJudge], que sabe cuál es la serie anterior.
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
            val side = checkNotNull(reading.leftKg) { "sin ninguna duda, los dos lados se leyeron y suman lo mismo" }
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
        // La tarjeta solo calibra el color: la lectura por el grosor no la necesita, y la manda siempre a false.
        if (reading.method == null && !reading.referenceCardVisible) reasons.add(LoadDoubt.CARD_NOT_VISIBLE)
        if (reading.confidence < threshold) reasons.add(LoadDoubt.LOW_CONFIDENCE)
        val left = reading.leftKg
        val right = reading.rightKg
        if (left == null || right == null) {
            reasons.add(LoadDoubt.SIDE_UNREADABLE)
        } else if (gramsOf(left) != gramsOf(right)) {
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

    /**
     * Los dos lados de la misma suma —el izquierdo—, o el único legible; con dos sumas distintas o ninguno legible,
     * nada que proponer.
     */
    private fun bestGuess(
        reading: LoadReading,
        barKg: Double,
    ): Double? {
        val left = reading.leftKg
        val right = reading.rightKg
        val side = when {
            left == null -> right
            right == null || gramsOf(left) == gramsOf(right) -> left
            else -> null
        }
        return side?.let { loadOf(barKg, it) }
    }

    private fun loadOf(
        barKg: Double,
        side: List<Double>,
    ): Double = barKg + 2 * side.sum()
}
