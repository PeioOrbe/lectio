package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangeDetection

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
            exploreOnHighStreak = options.explore ?: base.adaptive.exploreOnHighStreak,
            probeOnHighStreak = options.probeOnStreak ?: base.adaptive.probeOnHighStreak,
            changeDetection = changeDetection(options, base.adaptive.changeDetection),
        )
        // Los dos ajustes del usuario que gobiernan el disparador de la racha (docs/03 §3) van en la
        // sesión congelada, que es de donde el motor los lee (docs/04 §6.3), no en AdaptiveConfig.
        val snapshot = base.snapshot.copy(
            sessionsBeforeIncrease = options.streakSessions ?: base.snapshot.sessionsBeforeIncrease,
            comprehensionIncreaseThreshold = options.increaseThreshold ?: base.snapshot.comprehensionIncreaseThreshold,
        )
        // Ni el snapshot ni UserPreferences relacionan los dos umbrales, y Ajustes no los expone:
        // ningún usuario puede tener uno de subida por debajo del de bajada. Con él, una sesión entre
        // los dos cuenta como alta y como baja a la vez (`withMeasurement` del controlador), las dos
        // rachas suben juntas y la rejilla mediría una configuración imposible sin decirlo. Iguales
        // sí valen: alta es ≥ el de subida y baja es < el de bajada, dos bandas que no se tocan.
        require(snapshot.comprehensionIncreaseThreshold >= snapshot.comprehensionDecreaseThreshold) {
            "--umbral-subida (${snapshot.comprehensionIncreaseThreshold}) no puede quedar por debajo del umbral " +
                "de bajada (${snapshot.comprehensionDecreaseThreshold}): la misma sesión contaría como alta y como baja"
        }
        return base.copy(adaptive = adaptive, snapshot = snapshot, seeds = 1..options.seeds)
    }

    /**
     * El detector que piden las opciones: el de la configuración ([ChangeOption.Default]), ninguno
     * ([ChangeOption.Off]) o el de la configuración —o uno nuevo con los valores por defecto de
     * [ChangeDetection]— con el umbral pedido; encima, *m*, *κ* y el prior si se dieron. Pedirlos sin
     * detector es uso incorrecto: no hay nada a lo que aplicarlos, y callarlo mediría el motor sin
     * detector bajo el nombre de uno.
     */
    private fun changeDetection(
        options: Options,
        configured: ChangeDetection?,
    ): ChangeDetection? {
        val base = when (val c = options.change) {
            ChangeOption.Default -> configured
            ChangeOption.Off -> null
            is ChangeOption.Threshold -> configured?.copy(threshold = c.h) ?: ChangeDetection(threshold = c.h)
        }
        val tuned = options.changeMin != null ||
            options.changeReference != null ||
            options.changePrior != null ||
            options.changePriorWeight != null
        require(!tuned || base != null) {
            "--cambio-minimo, --cambio-referencia, --cambio-prior y --cambio-peso piden un detector: --cambio H"
        }
        return base?.copy(
            minObservations = options.changeMin ?: base.minObservations,
            reference = options.changeReference ?: base.reference,
            prior = options.changePrior ?: base.prior,
            priorWeight = options.changePriorWeight ?: base.priorWeight,
        )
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
