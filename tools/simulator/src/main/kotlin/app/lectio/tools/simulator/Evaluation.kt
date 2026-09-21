package app.lectio.tools.simulator

/**
 * Una evaluación entera: los tres escenarios sobre cada lector y cada semilla, y lo que se saca de
 * ellos. Los criterios (a) y (b) se miden sobre el escenario estable y (c) sobre el escalón; la
 * rampa y los niveles son informativos.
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

    /** Las medianas de sesiones por nivel, sobre las realizaciones estables de todos los lectores. */
    val levelMedians: List<LevelMedian> = LevelWalk.medians(
        steady.map { run ->
            LevelWalk.sessionsPerLevel(run.rows.map { it.comprehensionRaw })
        },
    )

    /** Y por lector, que el techo bajo no es el estrecho. */
    val levelMediansByProfile: Map<ReaderProfile, List<LevelMedian>> = profiles.associateWith { profile ->
        LevelWalk.medians(
            steady.filter {
                it.profile == profile
            }.map { run -> LevelWalk.sessionsPerLevel(run.rows.map { it.comprehensionRaw }) },
        )
    }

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
