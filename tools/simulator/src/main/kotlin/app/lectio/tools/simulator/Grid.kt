package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangeDetection
import app.lectio.engine.adaptive.ChangePrior

/**
 * Un punto de la rejilla: la ventana de observaciones y la vida media del peso (docs/04 §6.2), los
 * dos mecanismos de exploración por racha de `AdaptiveConfig` (`exploreOnHighStreak` y
 * `probeOnHighStreak`) y el detector de cambio (`AdaptiveConfig.changeDetection`).
 */
data class GridPoint(
    val window: Int,
    val halfLife: Int?,
    val explore: Boolean = false,
    val probeOnStreak: Boolean = false,
    val change: ChangeDetection? = null,
) {
    val label: String
        get() = "ventana $window · vida media ${halfLife?.toString() ?: "ninguna"} · " +
            "explora ${yesNo(explore)} · sondea racha ${yesNo(probeOnStreak)} · cambio ${Report.changeLabel(change)}"

    private fun yesNo(flag: Boolean): String = if (flag) "sí" else "no"
}

/**
 * Lo que un punto de la rejilla dio sobre los tres lectores, y su holgura. La holgura de cada
 * criterio es cuánto le sobra al peor lector, como fracción del umbral del documento:
 * - (a): la menor de `(8 % − error al 90 %) / 8 %` ([ProfileVerdict.convergenceAtQuota]) y
 *   `(25 − sesión de convergencia al 90 %) / 25` ([ProfileVerdict.convergenceSessionAtQuota]); una
 *   convergencia que no llega nunca cuenta como una sesión más de las que hay;
 * - (b): `(10 % − salto máximo) / 10 %`;
 * - (c): `(5 − retraso al 90 %) / 6`, porque «menos de 6» es 5 como mucho; un lector cuya cuota cae
 *   en una realización que no siguió nunca cuenta con un retraso de una sesión más de las que
 *   quedaban, que es lo peor que se pudo medir.
 *
 * Si un par lector × criterio se cumple lo dice su veredicto, no su holgura: en (b) y (c) coinciden,
 * y en (a) una holgura no negativa puede ir con un par que no cumple, cuando el plazo y el error
 * fallan en realizaciones distintas y juntas pasan de la cuota. [passes] cuenta los que se
 * cumplen —nueve con tres lectores— y [margin] es la menor holgura **de los que se cumplen**: «cumple
 * con la mayor holgura» habla de lo que se cumple, y medirla sobre los que fallan haría que un
 * lector imposible decidiera entre dos configuraciones por ruido. Si no se cumple ninguno, la menor
 * de todas, que es «la que menos incumple». El mejor compromiso es el punto que cumple más pares y,
 * a igualdad, el de mayor [margin].
 *
 * Al lado, sin ser criterio, lo que el lector percibe: el salto máximo del objetivo entre sesiones
 * ([worstTargetJump]) y las medianas de sesiones por nivel ([levelMedians], [levelMediansByProfile]),
 * porque una configuración que sigue mejor el techo a base de sacudir el objetivo o de alargar el
 * programa tiene un precio que la tabla tiene que enseñar.
 */
data class GridRow(
    val point: GridPoint,
    val verdicts: List<ProfileVerdict>,
    /** Las medianas de sesiones por nivel sobre todos los lectores, desde la sesión 1 ([Evaluation.levelMedians]). */
    val levelMedians: List<LevelMedian> = emptyList(),
    val levelMediansByProfile: Map<ReaderProfile, List<LevelMedian>> = emptyMap(),
) {
    val criteria: CriteriaConfig get() = verdicts.first().criteria

    /** Holgura de (a) por lector: la menor de la del error y la del plazo; «nunca» es una sesión más de las que hay. */
    fun convergenceSlack(v: ProfileVerdict): Double {
        val errorSlack = (criteria.tolerance - v.convergenceAtQuota) / criteria.tolerance
        val session = v.convergenceSessionAtQuota ?: (v.steadySessions + 1)
        val deadlineSlack = (criteria.convergeBy - session).toDouble() / criteria.convergeBy
        return minOf(errorSlack, deadlineSlack)
    }

    /** Holgura de (b) por lector: `(10 % − salto máximo) / 10 %`. */
    fun oscillationSlack(v: ProfileVerdict): Double = (criteria.maxJump - v.worstJump) / criteria.maxJump

    /** Holgura de (c) por lector: `(5 − retraso al 90 %) / 6`, con «nunca» como una sesión más de las medibles. */
    fun trackingSlack(v: ProfileVerdict): Double {
        val lag = v.lagAtQuota ?: (v.maxMeasurableLag + 1)
        return (criteria.maxLag - 1 - lag).toDouble() / criteria.maxLag
    }

    val convergenceSlack: Double get() = verdicts.minOf { convergenceSlack(it) }
    val oscillationSlack: Double get() = verdicts.minOf { oscillationSlack(it) }
    val trackingSlack: Double get() = verdicts.minOf { trackingSlack(it) }

    val convergencePass: Boolean get() = verdicts.all { it.convergencePass }
    val oscillationPass: Boolean get() = verdicts.all { it.oscillationPass }
    val trackingPass: Boolean get() = verdicts.all { it.trackingPass }

    /** El salto máximo del objetivo entre todas las realizaciones y lectores; `null` si no se midió. */
    val worstTargetJump: Double? get() = verdicts.mapNotNull { it.worstTargetJump }.maxOrNull()

    /** Los arranques de falsa alarma del detector por 100 sesiones estables, en la peor realización de todas. */
    val worstFalseAlarmRate: Double? get() = verdicts.mapNotNull { it.worstFalseAlarmRate }.maxOrNull()

    /**
     * La suma de las medianas de sesiones por nivel, desde la sesión 1; `null` si algún nivel no
     * se alcanza en la mitad de las realizaciones o si no se midieron.
     */
    val levelMedianSum: Int? get() = sumOfMedians(levelMedians)

    /** Las holguras de los nueve pares, con si cada uno se cumple. */
    private val pairs: List<Pair<Double, Boolean>>
        get() = verdicts.flatMap { v ->
            listOf(
                convergenceSlack(v) to v.convergencePass,
                oscillationSlack(v) to v.oscillationPass,
                trackingSlack(v) to v.trackingPass,
            )
        }

    /** Pares lector × criterio que se cumplen, de 0 a `3 · lectores`. */
    val passes: Int get() = pairs.count { it.second }
    val allPass: Boolean get() = passes == CRITERIA * verdicts.size

    val margin: Double
        get() = pairs.filter { it.second }.ifEmpty { pairs }.minOf { it.first }

    companion object {
        private const val CRITERIA = 3

        /** La suma de medianas de una tabla de niveles; `null` si está vacía o algún nivel no llega. */
        fun sumOfMedians(medians: List<LevelMedian>): Int? =
            medians.takeIf { it.isNotEmpty() && it.all { m -> m.medianSessions != null } }
                ?.sumOf { it.medianSessions ?: 0 }
    }
}

/**
 * Dos rejillas en una, sobre los tres lectores y las semillas de la configuración:
 * - la del encargo 2b (21-09-2026): ventana 40 × vida media ∈ {ninguna, 16} × exploración por
 *   racha ∈ {no, sí} × sondeo por racha ∈ {no, sí}, ocho puntos sin detector ([streakPoints]). La
 *   anterior —ventana ∈ {20, 40} × vida media ∈ {ninguna, 6, 8, 12, 16, 24}, sin exploración— se
 *   corrió el mismo día y está resumida en el KDoc de `AdaptiveConfig.recencyHalfLife`; la vida
 *   media 16 se conserva como su mejor representante;
 * - la del encargo 2c (21-09-2026), el detector de cambio sobre el motor por defecto (ventana 40,
 *   pesos iguales, sin exploración ni sondeo por racha): *h* ∈ {3, 5, 8} × *m* ∈ {5, 10} × prior
 *   del reajuste ∈ {el ajuste de antes del cambio, el del bucket} × peso de ese prior ∈ {el de la
 *   configuración, 30}, veinticuatro puntos ([changePoints]). El peso 30 no estaba en el encargo:
 *   la primera pasada enseñó que con el de la configuración cada alarma, verdadera o falsa, mueve
 *   la estimación de golpe —con *h* = 5, un 28,9 % en el lector estrecho y un 55,8 % en el ancho de
 *   una sesión a otra—, y es lo que rompe (b). Lo que salió, en el KDoc de
 *   `AdaptiveConfig.changeDetection`.
 *
 * Elige el punto que cumple los tres criterios con más holgura; si ninguno los cumple todos, el
 * que cumple más y, a igualdad, el de mayor holgura mínima. La tabla entera es lo que se
 * documenta, no solo el ganador. Los puntos se evalúan en paralelo: cada uno es independiente y
 * determinista con sus semillas, así que el orden de la tabla y sus cifras no dependen de ello.
 */
object GridSearch {
    val WINDOWS: List<Int> = listOf(40)
    val HALF_LIVES: List<Int?> = listOf(null, 16)
    val EXPLORE: List<Boolean> = listOf(false, true)
    val PROBE_ON_STREAK: List<Boolean> = listOf(false, true)

    val CHANGE_THRESHOLDS: List<Double> = listOf(3.0, 5.0, 8.0)
    val CHANGE_MINIMUMS: List<Int> = listOf(5, 10)
    val CHANGE_PRIORS: List<ChangePrior> = ChangePrior.entries
    val CHANGE_PRIOR_WEIGHTS: List<Double?> = listOf(null, 30.0)

    fun points(): List<GridPoint> = streakPoints() + changePoints()

    /** La rejilla 2b, sin detector. */
    fun streakPoints(): List<GridPoint> = WINDOWS.flatMap { w ->
        HALF_LIVES.flatMap { h ->
            EXPLORE.flatMap { e -> PROBE_ON_STREAK.map { p -> GridPoint(w, h, e, p) } }
        }
    }

    /** La rejilla 2c: el detector sobre el motor por defecto. */
    fun changePoints(): List<GridPoint> = CHANGE_PRIORS.flatMap { prior ->
        CHANGE_PRIOR_WEIGHTS.flatMap { weight ->
            CHANGE_THRESHOLDS.flatMap { h ->
                CHANGE_MINIMUMS.map { m ->
                    val change = ChangeDetection(h, minObservations = m, prior = prior, priorWeight = weight)
                    GridPoint(window = WINDOWS.first(), halfLife = null, change = change)
                }
            }
        }
    }

    fun run(
        base: SimulationConfig,
        criteria: CriteriaConfig = CriteriaConfig(),
        profiles: List<ReaderProfile> = ReaderProfiles.STANDARD,
        sessions: Int = Scenarios.SESSIONS,
        points: List<GridPoint> = points(),
    ): List<GridRow> = points.parallelStream().map { point ->
        val adaptive = base.adaptive.copy(
            window = point.window,
            recencyHalfLife = point.halfLife,
            exploreOnHighStreak = point.explore,
            probeOnHighStreak = point.probeOnStreak,
            changeDetection = point.change,
        )
        val evaluation = Evaluation.run(base.copy(adaptive = adaptive), criteria, profiles, sessions)
        GridRow(point, evaluation.verdicts, evaluation.levelMedians, evaluation.levelMediansByProfile)
    }.toList()

    /**
     * El que cumple más pares y, a igualdad, el de mayor holgura mínima; a igualdad de las dos, el
     * primero de [rows], que en [points] es el motor de siempre: un mecanismo nuevo que no mejora
     * nada no desplaza al que ya estaba.
     */
    fun best(rows: List<GridRow>): GridRow {
        require(rows.isNotEmpty()) { "una rejilla vacía no elige nada" }
        return rows.maxWith(compareBy<GridRow> { it.passes }.thenBy { it.margin })
    }
}
