package app.lectio.engine.strength

import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthSetRecord

/**
 * Las series de barra de una sesión vistas como **tramos** (capa C2a): una serie cuya carga se leyó, se confirmó o se
 * corrigió, y detrás las que la arrastran ([LoadOrigin.CARRIED]) porque el PC dijo que llevaban los mismos discos. Lo
 * usan quien juzga una serie ([SetJudge], que arrastra de la anterior), quien aplica una respuesta ([AnswerRules], que
 * pasa la de la carga al tramo), el registro ([SessionLog]) y la pantalla.
 *
 * Las series que no son de barra —unas dominadas, que llevan el peso corporal, o lo que «no era una serie»— no cortan
 * un tramo ni lo empiezan: se saltan, como no cortan un descanso las que no eran una serie. Todas las funciones reciben
 * las series de **una** sesión, en cualquier orden: lo que manda es su `orderIndex`.
 */
object LoadRuns {
    /** Una serie con barra: no es «no era una serie» ([StrengthTotals.isNotASet]) y su carga no es el peso corporal. */
    fun isBarSet(set: StrengthSetRecord): Boolean =
        !StrengthTotals.isNotASet(set) && set.loadOrigin != LoadOrigin.BODY_WEIGHT

    /** La última serie de barra con `orderIndex` menor que [orderIndex], de [sets]; null si no hay ninguna. */
    fun previousBarSet(
        orderIndex: Int,
        sets: List<StrengthSetRecord>,
    ): StrengthSetRecord? = sets.filter { it.orderIndex < orderIndex && isBarSet(it) }.maxByOrNull { it.orderIndex }

    /** La primera serie de barra de [sets] después de [set], de su misma sesión; null si no hay ninguna. */
    fun nextBarSet(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
    ): StrengthSetRecord? = sets
        .filter { it.sessionId == set.sessionId && it.orderIndex > set.orderIndex && isBarSet(it) }
        .minByOrNull { it.orderIndex }

    /**
     * El tramo arrastrado tras [set]: las series de barra que la siguen, en su orden, **mientras sean
     * [LoadOrigin.CARRIED]**. La primera de barra que no lo es lo corta: lleva su propia carga. Vacío si no hay
     * ninguna.
     */
    fun followers(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
    ): List<StrengthSetRecord> = sets
        .filter { it.sessionId == set.sessionId && it.orderIndex > set.orderIndex && isBarSet(it) }
        .sortedBy { it.orderIndex }
        .takeWhile { it.loadOrigin == LoadOrigin.CARRIED }

    /**
     * De una [LoadOrigin.CARRIED], la **raíz** de su tramo: la primera serie de barra hacia atrás que no lo es, la que
     * lleva la carga que arrastran todas. null si [set] no es una arrastrada o si no hay ninguna así.
     */
    fun rootOf(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
    ): StrengthSetRecord? = if (set.loadOrigin != LoadOrigin.CARRIED) {
        null
    } else {
        sets
            .filter { it.sessionId == set.sessionId && it.orderIndex < set.orderIndex && isBarSet(it) }
            .sortedByDescending { it.orderIndex }
            .firstOrNull { it.loadOrigin != LoadOrigin.CARRIED }
    }

    /**
     * La carga que se sabe de [set]: su `loadKg` si la leyó el detector, la confirmó o la corrigió el usuario, o la
     * arrastra; null sin medir y en las dominadas, que llevan el peso corporal y no se arrastra nada de ellas.
     */
    fun knownLoadKg(set: StrengthSetRecord): Double? = when (set.loadOrigin) {
        LoadOrigin.DETECTED, LoadOrigin.CONFIRMED, LoadOrigin.CORRECTED, LoadOrigin.CARRIED -> set.loadKg
        LoadOrigin.UNMEASURED, LoadOrigin.BODY_WEIGHT -> null
    }
}
