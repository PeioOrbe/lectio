package app.lectio.engine.strength

import app.lectio.core.model.DiscSpec
import kotlin.math.abs

/**
 * Dos cargas que el ancho de la pila no separa con las medidas del usuario ([DiscWidths]): de cada pareja, la
 * composición de un lado de cada una cuyos anchos nominales quedan más cerca.
 *
 * @property lighterKg la carga menor, con la barra: `barra + 2 × Σ lado`.
 * @property heavierKg la mayor.
 * @property lighterSideMm lo que ocupa un lado de la menor en esa composición, en mm.
 * @property heavierSideMm lo que ocupa un lado de la mayor, en mm.
 */
data class ConfusableLoads(
    val lighterKg: Double,
    val heavierKg: Double,
    val lighterSideMm: Double,
    val heavierSideMm: Double,
)

/**
 * Lo que dicen las medidas de los discos del usuario de lo que el PC podrá leer ([DiscWidths.check]).
 *
 * @property diameterMissing algún peso con `count ≥ 2` no tiene diámetro: sin él el PC no lee ninguna carga.
 * @property diametersDiffer los diámetros de los pesos con `count ≥ 2` difieren más de
 *   [DiscWidths.DIAMETER_SPREAD_MM]: el diámetro común es la regla del PC, y sin él no lee ninguna carga.
 * @property thicknessMissingKg los pesos con `count ≥ 2` sin grosor, en el orden del inventario.
 * @property confusable las parejas de cargas que el ancho no separa, por [ConfusableLoads.lighterKg]; vacía si falta
 *   algo de lo anterior, porque entonces el PC no lee ninguna.
 */
data class DiscWidthCheck(
    val diameterMissing: Boolean,
    val diametersDiffer: Boolean,
    val thicknessMissingKg: List<Double>,
    val confusable: List<ConfusableLoads>,
)

/**
 * **Una cuenta con las medidas del usuario, no una garantía** (capa C2a): qué le falta al PC para leer la carga por
 * el grosor del canto de cada pila y qué parejas de cargas ocupan casi lo mismo en la barra. Es una ayuda en la
 * pantalla de los discos; lo que vale es lo que lea el PC.
 *
 * **La misma regla que el PC** (`pc/fuerza/protocol.md` §1.2): solo cuentan los pesos con `count ≥ 2` —uno suelto no
 * cabe en una carga simétrica—, cada uno como mucho `count / 2` veces por lado. El ancho nominal de un lado es la suma
 * de los grosores más [MEAN_GAP_MM] entre cada dos discos. [MEAN_GAP_MM] y [DIAMETER_SPREAD_MM] son **copias** de
 * `mean_gap_mm` y de la dispersión de diámetros del PC (`DiscReaderSettings`), a propósito: si la capa C2 cambia una,
 * cambia las dos.
 */
object DiscWidths {
    /** Dos anchos más cerca que esto no se separan 🟦: ~el poder separador que se espera con el PC calibrado. */
    const val TOLERANCE_MM = 10.0

    /** El hueco medio entre dos discos de una pila 🟦, el mismo que `mean_gap_mm` del PC. */
    const val MEAN_GAP_MM = 0.5

    /** Cuánto pueden diferir los diámetros, el mayor menos el menor, para seguir siendo una regla 🟦; como en el PC. */
    const val DIAMETER_SPREAD_MM = 5

    /**
     * Lo que falta en [discs] para que el PC lea la carga y, si no falta nada, las parejas de cargas con distinta suma
     * por lado cuyos anchos nominales difieren menos de [toleranceMm], con la barra de [barKg]. De cada pareja, la
     * diferencia mínima entre todas sus composiciones; sin repetir la pareja, y por la carga menor.
     */
    fun check(
        barKg: Double,
        discs: List<DiscSpec>,
        toleranceMm: Double = TOLERANCE_MM,
    ): DiscWidthCheck {
        val usable = discs.filter { it.count >= 2 }
        val diameters = usable.mapNotNull { it.diameterMm }
        val diameterMissing = diameters.size < usable.size
        val diametersDiffer = diameters.isNotEmpty() && diameters.max() - diameters.min() > DIAMETER_SPREAD_MM
        val thicknessMissing = usable.filter { it.thicknessMm == null }.map { it.weightKg }
        val complete = !diameterMissing && !diametersDiffer && thicknessMissing.isEmpty()
        return DiscWidthCheck(
            diameterMissing = diameterMissing,
            diametersDiffer = diametersDiffer,
            thicknessMissingKg = thicknessMissing,
            confusable = if (complete) confusable(barKg, usable, toleranceMm) else emptyList(),
        )
    }

    /** Las parejas que no se separan, con todos los pesos de [usable] medidos. */
    private fun confusable(
        barKg: Double,
        usable: List<DiscSpec>,
        toleranceMm: Double,
    ): List<ConfusableLoads> {
        val sides = sidesOf(usable).sortedWith(compareBy<Side>({ it.widthMm }, { it.sumKg }))
        val closest = LinkedHashMap<Pair<Long, Long>, Pair<Side, Side>>()
        for (i in sides.indices) {
            sides.subList(i + 1, sides.size)
                .asSequence()
                .takeWhile { it.widthMm - sides[i].widthMm < toleranceMm }
                .filterNot { sameLoad(it.sumKg, sides[i].sumKg) }
                .forEach { other -> keepCloser(closest, sides[i], other) }
        }
        return closest.values
            .map { (lighter, heavier) ->
                ConfusableLoads(
                    lighterKg = barKg + 2 * lighter.sumKg,
                    heavierKg = barKg + 2 * heavier.sumKg,
                    lighterSideMm = lighter.widthMm,
                    heavierSideMm = heavier.widthMm,
                )
            }
            .sortedWith(compareBy({ it.lighterKg }, { it.heavierKg }))
    }

    /**
     * Las composiciones de un lado que caben con [usable] —cada peso de 0 a `count / 2` veces—, sin repetir las que
     * suman lo mismo y ocupan lo mismo: lo que importa de un lado es eso, y así no crecen sin medida.
     */
    private fun sidesOf(usable: List<DiscSpec>): Set<Side> {
        var sides = setOf(Side(sumKg = 0.0, widthMm = 0.0, discs = 0))
        for (disc in usable) {
            val thickness = checkNotNull(disc.thicknessMm) { "sin grosor no se cuenta ningún ancho" }.toDouble()
            sides = sides.flatMapTo(HashSet()) { side ->
                (0..disc.count / 2).map { extra -> side.plus(disc.weightKg, thickness, extra) }
            }
        }
        return sides
    }

    /** La pareja de [a] y [b] en [closest], si no hay ninguna de esas dos cargas o si la que hay está más lejos. */
    private fun keepCloser(
        closest: MutableMap<Pair<Long, Long>, Pair<Side, Side>>,
        a: Side,
        b: Side,
    ) {
        val (lighter, heavier) = if (a.sumKg < b.sumKg) a to b else b to a
        val key = gramsOf(lighter.sumKg) to gramsOf(heavier.sumKg)
        val known = closest[key]
        if (known == null || distance(lighter, heavier) < distance(known.first, known.second)) {
            closest[key] = lighter to heavier
        }
    }

    private fun distance(
        a: Side,
        b: Side,
    ): Double = abs(a.widthMm - b.widthMm)

    /** Un lado: lo que suma, lo que ocupa y cuántos discos lleva. */
    private data class Side(
        val sumKg: Double,
        val widthMm: Double,
        val discs: Int,
    ) {
        /** Este lado con [count] discos más de [weightKg] y [thicknessMm]. */
        fun plus(
            weightKg: Double,
            thicknessMm: Double,
            count: Int,
        ): Side = if (count == 0) {
            this
        } else {
            val gaps = if (discs == 0) count - 1 else count
            Side(
                sumKg = sumKg + count * weightKg,
                widthMm = widthMm + count * thicknessMm + gaps * MEAN_GAP_MM,
                discs = discs + count,
            )
        }
    }
}
