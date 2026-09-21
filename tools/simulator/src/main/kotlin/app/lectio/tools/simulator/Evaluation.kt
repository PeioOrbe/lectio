package app.lectio.tools.simulator

/**
 * Una evaluación entera: los tres escenarios sobre cada lector y cada semilla, y lo que se saca de
 * ellos. Los criterios (a) y (b) se miden sobre el escenario estable y (c) sobre el escalón, que
 * es más duro que la rampa del documento a propósito ([Drift.Step]); la rampa, el salto del
 * objetivo y los niveles son informativos.
 */
class Evaluation private constructor(
    val sim: SimulationConfig,
    val criteria: CriteriaConfig,
    val profiles: List<ReaderProfile>,
    val steady: List<Run>,
    val step: List<Run>,
    val gradual: List<Run>,
) {
    val verdicts: List<ProfileVerdict> = profiles.map { profile ->
        ProfileVerdict.of(
            profile = profile,
            criteria = criteria,
            steady = steady.filter { it.profile == profile },
            step = step.filter { it.profile == profile },
            gradual = gradual.filter { it.profile == profile },
        )
    }

    val allPass: Boolean get() = verdicts.all { it.allPass }

    /**
     * Las medianas de sesiones por nivel, sobre las realizaciones estables de todos los lectores,
     * desde la sesión 1: como un usuario, que empieza en su línea base y sube. Los primeros
     * niveles se gastan en esa subida, donde se lee por debajo de la sostenible y el 6/6 sale
     * más a menudo que en régimen; [levelMediansInRegime] enseña la otra cara.
     */
    val levelMedians: List<LevelMedian> = LevelWalk.medians(steady.map { walk(it, from = 1) })

    /** Y por lector, que el techo bajo no es el estrecho. */
    val levelMediansByProfile: Map<ReaderProfile, List<LevelMedian>> = profiles.associateWith { profile ->
        LevelWalk.medians(steady.filter { it.profile == profile }.map { walk(it, from = 1) })
    }

    /**
     * Las mismas medianas recorriendo solo desde [CriteriaConfig.convergeBy], con el lector ya en
     * régimen a la velocidad que fija el adaptativo: lo que tarda cada nivel cuando la línea base
     * de partida ya no cuenta.
     */
    val levelMediansInRegime: List<LevelMedian> =
        LevelWalk.medians(steady.map { walk(it, from = criteria.convergeBy) })

    private fun walk(
        run: Run,
        from: Int,
    ): List<Int?> = LevelWalk.sessionsPerLevel(run.rows.filter { it.session >= from }.map { it.comprehensionRaw })

    /**
     * Fracción de sesiones estables, desde la de convergencia, con comprensión bruta ≥ [threshold]:
     * lo que de verdad se observa a la velocidad que fija el adaptativo, frente al `0,85⁶` teórico.
     */
    fun shareAtLeast(threshold: Double): Double {
        val rows = steady.flatMap { run -> run.rows.filter { it.session >= criteria.convergeBy } }
        return rows.count { it.comprehensionRaw >= threshold }.toDouble() / rows.size
    }

    companion object {
        fun run(
            sim: SimulationConfig,
            criteria: CriteriaConfig = CriteriaConfig(),
            profiles: List<ReaderProfile> = ReaderProfiles.STANDARD,
            sessions: Int = Scenarios.SESSIONS,
            withGradual: Boolean = true,
        ): Evaluation {
            require(sessions >= minimumSessions(criteria)) {
                "con estos criterios hacen falta al menos ${minimumSessions(criteria)} sesiones: $sessions"
            }
            val loop = ClosedLoop(sim)
            fun all(scenario: Scenario): List<Run> =
                profiles.flatMap { profile -> sim.seeds.map { seed -> loop.run(profile, seed, scenario) } }
            return Evaluation(
                sim = sim,
                criteria = criteria,
                profiles = profiles,
                steady = all(Scenarios.STEADY.copy(sessions = sessions)),
                step = all(Scenarios.STEP.copy(sessions = sessions)),
                gradual = if (withGradual) all(Scenarios.GRADUAL.copy(sessions = sessions)) else emptyList(),
            )
        }

        /** Las sesiones que hacen falta para que quepan la ventana de (a), el escalón con su racha y la rampa. */
        fun minimumSessions(criteria: CriteriaConfig): Int = maxOf(
            criteria.convergenceUntil,
            Scenarios.STEP_AT + criteria.holdSessions,
            Scenarios.GRADUAL_FROM + Scenarios.GRADUAL_SESSIONS + criteria.holdSessions,
        )
    }
}
