package app.lectio.engine.strength

import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthRegistryState
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord

/**
 * El tonelaje de una sesión, o de un ejercicio en ella: la suma de carga × reps de sus series.
 *
 * **Sin tonelaje parcial, a propósito**: un tonelaje con una carga sin medir dentro, o con una serie sin confirmar
 * que podría haber contado, dice «incompleto» y no un número menor (encargo §3, docs/00 P1). Un número menor se
 * leería como un día más flojo, y no lo fue: es un día con algo que no se sabe. Por eso [Incomplete] dice cuántas
 * series faltan y no cuánto suman las demás.
 */
sealed interface Tonnage {
    /** Una sesión definitiva en la que todo lo que podía contar cuenta y tiene su carga: la suma, en kg. */
    data class Complete(val kg: Double) : Tonnage

    /**
     * Falta algo: [missingSets] series que podían contar no dan carga o están sin confirmar. Con la sesión provisional
     * puede ser 0: no falta ninguna serie, falta que el registro sea definitivo, y hasta entonces puede cambiar.
     */
    data class Incomplete(val missingSets: Int) : Tonnage

    /** La sesión no es definitiva y todavía no tiene series: no se ha analizado, que no es lo mismo que «nada». */
    data object NotAnalyzed : Tonnage

    /** La sesión es definitiva y no tiene ninguna serie que pudiera contar: no hay tonelaje, que no es uno de 0. */
    data object NoSets : Tonnage
}

/**
 * Los totales del panel de la fuerza (encargo §3): el tonelaje, la mejor serie, el descanso medio y cuántas reps
 * fueron completas. **Ninguno se guarda**: se derivan de las series y las reps cada vez (G713, G309).
 *
 * Solo entra lo que cuenta ([counts]): lo dudoso que nadie contestó es «sin confirmar», no entra en ningún total ni
 * gráfico, y **deja incompleto** lo que lo habría contado: nunca un número menor (docs/00 P1). Una carga sin medir no
 * saca la serie de los totales —sus reps cuentan igual—, pero deja el tonelaje incompleto y la serie fuera de la
 * mejor; igual una arrastrada sin carga ([LoadOrigin.CARRIED] con la raíz por confirmar o sin medir), y una arrastrada
 * con número cuenta como sabida. Una serie que el usuario dijo que no lo era ([isNotASet]) no está en ningún sitio.
 *
 * Lo que **no** hace: no junta sesiones en un tonelaje, y [bestSet] no separa por ejercicio —quien llama le pasa las
 * series que quiere comparar—; no busca el peso corporal vigente ([BodyWeights]) y no estima el 1RM ([OneRepMax]).
 * Lo que junta las sesiones de un periodo es [StrengthPanel].
 */
object StrengthTotals {
    /**
     * Si una serie entra en los totales: con ejercicio, y sin que ni el ejercicio ni el número de reps estén «sin
     * confirmar». Una serie sin ejercicio es una sin clasificar o una que el usuario dijo que no lo era. La carga no
     * entra aquí: una serie con la carga sin medir cuenta sus reps igual (encargo §3).
     */
    fun counts(set: StrengthSetRecord): Boolean = set.exercise != null &&
        set.exerciseOrigin != FieldOrigin.UNCONFIRMED &&
        set.repCountOrigin != FieldOrigin.UNCONFIRMED

    /**
     * Si es una serie que el usuario dijo que no lo era: sin ejercicio **porque lo corrigió** (`CORRECTED` con
     * `exercise` null). No es una serie sin confirmar: no cuenta en nada, no deja nada incompleto y no corta ningún
     * descanso. Una sin clasificar (null sin corregir) sí es una serie, y de ejercicio desconocido.
     */
    fun isNotASet(set: StrengthSetRecord): Boolean = set.exercise == null && set.exerciseOrigin == FieldOrigin.CORRECTED

    /**
     * El tonelaje de [session], de todos sus ejercicios ([exercise] null) o de uno: `Σ carga × reps` de sus series,
     * solo las de [session] y sin las que no eran una serie. La carga de las dominadas ([LoadOrigin.BODY_WEIGHT]) es
     * [bodyWeightKg], el peso corporal vigente.
     *
     * Con un ejercicio, entran también las series cuyo ejercicio no se sabe —sin clasificar o sin confirmar—, porque
     * podrían ser de ese. Cualquier serie de las que entran que no cuente ([counts]) o no tenga carga —sin medir, sin
     * peso corporal vigente, sin la carga apuntada— da [Tonnage.Incomplete] con cuántas son. Una sesión provisional
     * con series da [Tonnage.Incomplete] aunque todas cuenten, porque su registro todavía puede cambiar, y sin series,
     * [Tonnage.NotAnalyzed]. Solo una definitiva da [Tonnage.Complete], o [Tonnage.NoSets] si no entra ninguna.
     */
    fun tonnage(
        session: StrengthSessionRecord,
        sets: List<StrengthSetRecord>,
        exercise: StrengthExercise?,
        bodyWeightKg: Double?,
    ): Tonnage {
        val real = sets.filter { it.sessionId == session.id && !isNotASet(it) }
        val provisional = session.registryState == StrengthRegistryState.PROVISIONAL
        if (provisional && real.isEmpty()) return Tonnage.NotAnalyzed
        val candidates = real.filter { exercise == null || mightBe(it, exercise) }
        val known = candidates
            .filter { counts(it) }
            .mapNotNull { set -> loadOf(set, bodyWeightKg)?.let { it * set.repCount } }
        val missing = candidates.size - known.size
        return when {
            missing > 0 || provisional -> Tonnage.Incomplete(missingSets = missing)
            candidates.isEmpty() -> Tonnage.NoSets
            else -> Tonnage.Complete(kg = known.sum())
        }
    }

    /**
     * La mejor serie de [sets]: la de más carga entre las que cuentan, tienen la carga conocida y **alguna rep**; con
     * la misma carga, la de más reps; con las mismas, la primera de su sesión (`orderIndex`), y si aun así empatan, la
     * primera de la lista. null si ninguna cumple: una serie con la carga sin medir no puede ser la mejor, porque no
     * se sabe.
     *
     * **Una serie de 0 reps tampoco**, aunque cuente: no se levantó nada. Es la que queda al contestar «0» a sus reps
     * —se sacó la barra y no subió—, y su carga es justo la que **no** se levantó: como mejor serie diría «120 × 0» y
     * dejaría el 1RM sin estimar aunque hubiera un 100 × 5 que sí estima ([OneRepMax] no busca otra serie). Su tonelaje
     * no cambia, porque 0 × carga suma 0.
     *
     * La carga de las dominadas es el peso corporal vigente **de la sesión de cada serie**, que da [bodyWeightKg] —null
     * si esa sesión no tiene ninguno—: las series de un periodo son de sesiones con pesos distintos (G766). Solo se le
     * pregunta por las que llevan el peso corporal.
     */
    fun bestSet(
        sets: List<StrengthSetRecord>,
        bodyWeightKg: (StrengthSetRecord) -> Double?,
    ): StrengthSetRecord? = sets
        .filter { counts(it) && it.repCount > 0 }
        .mapNotNull { set -> knownLoad(set, bodyWeightKg)?.let { load -> Candidate(set, load) } }
        .minWithOrNull(BEST_FIRST)
        ?.set

    /**
     * El descanso medio, en micros del vídeo y redondeado hacia abajo: la media de los descansos entre series
     * **adyacentes** de una misma sesión (por `orderIndex`) que cuentan las dos y son del mismo ejercicio —de
     * [exercise] si se pide uno, y de cualquiera con null—; el que va de la banca a la sentadilla no es el descanso de
     * ninguna de las dos. null si no hay ninguno.
     *
     * Antes de emparejar solo se quitan las que no eran una serie ([isNotASet]): una sin confirmar en medio **corta**
     * la pareja, porque podría ser otra serie del mismo ejercicio, y la 1 con la 3 sería un descanso con una serie
     * dentro. Por lo mismo hay que pasarle todas las series de cada sesión, también con un ejercicio: no solo las de
     * ese. Las de sesiones distintas no se emparejan nunca.
     */
    fun meanRestMicros(
        sets: List<StrengthSetRecord>,
        exercise: StrengthExercise?,
    ): Long? {
        val rests = sets.filterNot { isNotASet(it) }.groupBy { it.sessionId }.values.flatMap { restsOf(it, exercise) }
        return if (rests.isEmpty()) null else Math.floorDiv(rests.sum(), rests.size.toLong())
    }

    /**
     * Cuántas reps de [set] fueron completas: las dos marcas, abajo y arriba, en `true`. null si alguna rep tiene una
     * marca sin medir —de cinco reps con una sin medir no se puede decir «4 completas»— o si las reps no son tantas
     * como dice la serie: una corregida de 5 a 6 no puede decir «4 completas» de 6 con las marcas de 5 (docs/00 P1).
     * [reps] son las de [set]; las de otra serie se rechazan.
     */
    fun fullRangeCount(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>,
    ): Int? {
        require(reps.all { it.setId == set.id }) { "las reps de otra serie no dicen nada de ${set.id}" }
        val measured = reps.size == set.repCount && reps.all { it.bottomReached != null && it.topReached != null }
        return if (measured) reps.count { it.bottomReached == true && it.topReached == true } else null
    }

    /** Si una serie puede ser de [exercise]: lo es, o su ejercicio no se sabe —sin clasificar o sin confirmar—. */
    private fun mightBe(
        set: StrengthSetRecord,
        exercise: StrengthExercise,
    ): Boolean = set.exercise == exercise || set.exercise == null || set.exerciseOrigin == FieldOrigin.UNCONFIRMED

    /**
     * La carga de una serie, o null si no se sabe: sin medir, sin la carga apuntada aunque su origen diga que la hay
     * —una arrastrada cuya raíz no tiene carga—, o dominadas sin peso corporal vigente ([bodyWeightKg] null). Una carga
     * que no es un número, o es negativa, tampoco se sabe. La comparten el panel y el registro, para que una carga se
     * sepa o no en los dos a la vez.
     */
    internal fun loadOf(
        set: StrengthSetRecord,
        bodyWeightKg: Double?,
    ): Double? = knownLoad(set) { bodyWeightKg }

    /** [loadOf] con el peso corporal de la serie, que solo se pide si lo lleva. */
    private fun knownLoad(
        set: StrengthSetRecord,
        bodyWeightKg: (StrengthSetRecord) -> Double?,
    ): Double? {
        val load = when (set.loadOrigin) {
            LoadOrigin.BODY_WEIGHT -> bodyWeightKg(set)
            LoadOrigin.UNMEASURED -> null
            // La arrastrada lleva la carga de su raíz, o ninguna mientras esa está por confirmar o quedó sin medir.
            LoadOrigin.DETECTED, LoadOrigin.CONFIRMED, LoadOrigin.CORRECTED, LoadOrigin.CARRIED -> set.loadKg
        }
        return load?.takeIf { it.isFinite() && it >= 0.0 }
    }

    /**
     * Los descansos de una sesión entre series adyacentes que cuentan las dos y son del mismo ejercicio: el pedido, o
     * cualquiera con null.
     */
    private fun restsOf(
        session: List<StrengthSetRecord>,
        exercise: StrengthExercise?,
    ): List<Long> = session
        .sortedBy { it.orderIndex }
        .zipWithNext()
        .filter { (previous, next) -> counts(previous) && counts(next) && previous.exercise == next.exercise }
        .filter { (previous, _) -> exercise == null || previous.exercise == exercise }
        .map { (previous, next) -> next.startMicros - previous.endMicros }

    private class Candidate(
        val set: StrengthSetRecord,
        val load: Double,
    )

    private val BEST_FIRST: Comparator<Candidate> = compareByDescending<Candidate> { it.load }
        .thenByDescending { it.set.repCount }
        .thenBy { it.set.orderIndex }
}
