package app.lectio.tools.simulator

/** Lo que sale de una pasada: el informe, el CSV si se pidió y el código de salida. */
data class SimulationResult(
    val output: String,
    val exitCode: Int,
    val csv: String? = null,
) {
    companion object {
        const val OK = 0
        const val CRITERIA_NOT_MET = 1
        const val BAD_USAGE = 2
    }
}

/** Una pasada de la herramienta a partir de sus opciones: la evaluación por defecto o la rejilla. */
object Simulate {

    fun run(options: Options): SimulationResult {
        val sim = simulationConfig(options)
        val criteria = CriteriaConfig()
        return if (options.grid) grid(sim, criteria, options) else evaluate(sim, criteria, options)
    }

    fun simulationConfig(options: Options): SimulationConfig {
        val base = SimulationConfig()
        val adaptive = base.adaptive.copy(
            window = options.window ?: base.adaptive.window,
            recencyHalfLife = when (val h = options.halfLife) {
                HalfLifeOption.Default -> base.adaptive.recencyHalfLife
                HalfLifeOption.Equal -> null
                is HalfLifeOption.Of -> h.sessions
            },
            priorWeight = options.priorWeight ?: base.adaptive.priorWeight,
            priorScale = base.adaptive.priorScale.copy(
                slope = options.priorSlopeScale ?: base.adaptive.priorScale.slope,
            ),
        )
        return base.copy(adaptive = adaptive, seeds = 1..options.seeds)
    }

    private fun evaluate(
        sim: SimulationConfig,
        criteria: CriteriaConfig,
        options: Options,
    ): SimulationResult {
        val evaluation = Evaluation.run(sim, criteria, options.profiles, options.sessions)
        val csv = options.csv?.let { Csv.render(evaluation.steady + evaluation.step + evaluation.gradual) }
        return SimulationResult(
            output = Report.render(evaluation),
            exitCode = if (evaluation.allPass) SimulationResult.OK else SimulationResult.CRITERIA_NOT_MET,
            csv = csv,
        )
    }

    private fun grid(
        sim: SimulationConfig,
        criteria: CriteriaConfig,
        options: Options,
    ): SimulationResult {
        val rows = GridSearch.run(sim, criteria, options.profiles, options.sessions)
        val best = GridSearch.best(rows)
        return SimulationResult(
            output = Report.renderGrid(rows, best, sim),
            exitCode = if (best.allPass) SimulationResult.OK else SimulationResult.CRITERIA_NOT_MET,
        )
    }
}
