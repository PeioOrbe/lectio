package app.lectio.tools.simulator

/** Un punto de la rejilla: la ventana de observaciones y la vida media del peso (docs/04 §6.2, `AdaptiveConfig`). */
data class GridPoint(
    val window: Int,
    val halfLife: Int?,
) {
    val label: String get() = "ventana $window · vida media ${halfLife?.toString() ?: "ninguna"}"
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
 */
data class GridRow(
    val point: GridPoint,
    val verdicts: List<ProfileVerdict>,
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
    }
}

/**
 * La rejilla del encargo: ventana ∈ {20, 40} × vida media ∈ {ninguna, 6, 8, 12, 16, 24}, sobre los
 * tres lectores y las semillas de la configuración. Elige el punto que cumple los tres criterios
 * con más holgura; si ninguno los cumple todos, el que cumple más y, a igualdad, el de mayor
 * holgura mínima. La tabla entera es lo que se documenta, no solo el ganador.
 */
object GridSearch {
    val WINDOWS: List<Int> = listOf(20, 40)
    val HALF_LIVES: List<Int?> = listOf(null, 6, 8, 12, 16, 24)

    fun points(): List<GridPoint> = WINDOWS.flatMap { w -> HALF_LIVES.map { h -> GridPoint(w, h) } }

    fun run(
        base: SimulationConfig,
        criteria: CriteriaConfig = CriteriaConfig(),
        profiles: List<ReaderProfile> = ReaderProfiles.STANDARD,
        sessions: Int = Scenarios.SESSIONS,
        points: List<GridPoint> = points(),
    ): List<GridRow> = points.map { point ->
        val sim = base.copy(adaptive = base.adaptive.copy(window = point.window, recencyHalfLife = point.halfLife))
        val evaluation = Evaluation.run(sim, criteria, profiles, sessions)
        GridRow(point, evaluation.verdicts)
    }

    fun best(rows: List<GridRow>): GridRow {
        require(rows.isNotEmpty()) { "una rejilla vacía no elige nada" }
        return rows.maxWith(compareBy<GridRow> { it.passes }.thenBy { it.margin })
    }
}
