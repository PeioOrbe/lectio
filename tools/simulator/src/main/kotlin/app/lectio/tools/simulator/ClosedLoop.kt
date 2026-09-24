package app.lectio.tools.simulator

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.UserPreferences
import app.lectio.engine.adaptive.AdaptiveConfig
import app.lectio.engine.adaptive.AdaptiveController
import app.lectio.engine.adaptive.AdaptiveOutcome
import app.lectio.engine.adaptive.AdaptiveState
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.BucketHistory
import app.lectio.engine.adaptive.ChangeDetector
import app.lectio.engine.adaptive.ChangeDirection
import app.lectio.engine.adaptive.CurveParams
import app.lectio.engine.adaptive.FatigueSample
import app.lectio.engine.adaptive.Observation
import app.lectio.engine.adaptive.SessionReport
import app.lectio.engine.metrics.corrected
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Lo que fija una simulación aparte del escenario: la configuración del motor, la sesión congelada,
 * las semillas y lo que el encargo deja abierto.
 *
 * @property snapshot la sesión por defecto: objetivo 0,85 bruto, subir con ≥ 0,90, bajar con < 0,80,
 *   +5 %, −7,5 %, tres sesiones, paso 25, tope 900, cuatro opciones (docs/03 §3).
 * @property baselineFraction 🟦 la línea base de cada lector, como fracción de su velocidad
 *   sostenible verdadera. La línea base mide la lectura cómoda con comprensión alta (docs/07 §2.4),
 *   que está por debajo de la sostenible; con 0,75 los tres perfiles arrancan a la misma distancia
 *   relativa de su verdad, y el tope del 15 % por sesión (docs/10 §88b) tarda dos sesiones en
 *   cubrirla. Un arranque fijo a 280 WPM habría puesto al lector de techo bajo un 48 % por encima
 *   de su sostenible y al ancho un 15 % por debajo: dos pruebas distintas con el mismo nombre.
 * @property fatigue 🟦 la fatiga de cada sesión, constante y baja: entra en el motor por las dos
 *   puertas para que la modulación de §6.4 corra, y no muerde.
 */
data class SimulationConfig(
    val adaptive: AdaptiveConfig = AdaptiveConfig(),
    val snapshot: SessionConfigSnapshot = DEFAULT_SNAPSHOT,
    val seeds: IntRange = DEFAULT_SEEDS,
    val baselineFraction: Double = DEFAULT_BASELINE_FRACTION,
    val fatigue: FatigueSample = FatigueSample(visualFatigue = LOW_FATIGUE, mentalFatigue = LOW_FATIGUE),
    val items: Int = SyntheticReader.ITEMS,
) {
    init {
        require(!seeds.isEmpty()) { "hacen falta semillas" }
        require(baselineFraction > 0.0 && baselineFraction <= 1.0) {
            "la línea base es una fracción de la sostenible verdadera, en (0, 1]: $baselineFraction"
        }
    }

    /** El objetivo en escala corregida, que es en la que se compara con la curva (docs/10 §175a). */
    val targetCorrected: Double get() = corrected(snapshot.comprehensionTarget, snapshot.optionCount)

    companion object {
        /** Diez semillas por lector: las de `SimulatorAcceptanceTest`, fijas. */
        val DEFAULT_SEEDS: IntRange = 1..10
        const val DEFAULT_BASELINE_FRACTION = 0.75
        private const val LOW_FATIGUE = 2

        val DEFAULT_SNAPSHOT: SessionConfigSnapshot = SessionConfigSnapshot.of(
            UserPreferences(),
            lexiconId = "NONE",
            orpAbSeed = null,
        )
    }
}

/**
 * Lo que deja cada sesión simulada, que es lo que el CSV escribe y los criterios leen.
 *
 * @property estimate la velocidad sostenible que estimó el motor tras esta sesión; 0 si dijo que el
 *   objetivo no se alcanza.
 * @property truth la sostenible verdadera con la curva de esta sesión, deriva incluida.
 */
data class SessionRow(
    val session: Int,
    val wpmRead: Int,
    val probe: Boolean,
    val targetBefore: Int,
    val targetAfter: Int,
    val estimate: Int,
    val estimateError: Int,
    val truth: Double,
    val comprehensionRaw: Double,
    val comprehensionCorrected: Double,
    val reason: AdjustmentReason,
    val curveActive: Boolean,
    val plateau: Boolean,
    /** La curva ajustada tras esta sesión, para ver de dónde sale la estimación. */
    val fittedAsymptote: Double,
    val fittedW50: Double,
    val fittedSlope: Double,
    /**
     * El cambio que el detector (`AdaptiveConfig.changeDetection`) veía en la ventana al cerrar esta
     * sesión, que es el que movió su ajuste; `null` sin detector o sin cambio. Como el detector no
     * guarda estado, una alarma dura mientras la ventana la sostiene: una sesión con cambio no es un
     * disparo nuevo ([ChangeAlarms.falseAlarmsPer100] cuenta los arranques).
     */
    val change: ChangeDirection? = null,
) {
    /** `|estimada − verdadera| / verdadera`; una estimada a 0 es un error del 100 %. */
    val relativeError: Double get() = kotlin.math.abs(estimate - truth) / truth
}

/** Una realización: un lector, una semilla, un escenario y sus sesiones en orden. */
data class Run(
    val profile: ReaderProfile,
    val seed: Int,
    val scenario: Scenario,
    val rows: List<SessionRow>,
)

/**
 * El lazo cerrado de docs/04 §6.5 con el motor real: cada sesión lee al objetivo que dejó la
 * anterior —o al WPM de sondeo cuando toca—, deja una observación de seis ítems, y
 * [AdaptiveController.update] encadena el estado. Es el mismo bucle que `:domain` hará con
 * sesiones de verdad, con la misma disciplina: las observaciones nuevas al final del historial,
 * la fatiga por las dos puertas y las sostenibles anteriores en orden.
 *
 * Por eso las lecturas se concentran alrededor de la velocidad sostenible: es el diseño que el
 * controlador produce, no un reparto uniforme de velocidades que identificaría mejor `w50` y `s`.
 */
class ClosedLoop(private val sim: SimulationConfig) {

    private val controller = AdaptiveController(sim.adaptive)

    fun run(
        profile: ReaderProfile,
        seed: Int,
        scenario: Scenario,
    ): Run {
        val reader = SyntheticReader(profile, Random(seed), sim.items, sim.snapshot.optionCount)
        var state = AdaptiveState.fromBaseline(baselineFor(reader), sim.snapshot.comprehensionTarget, sim.adaptive)
        val observations = ArrayDeque<Observation>()
        val fatigue = ArrayDeque<FatigueSample>()
        val sustainables = ArrayList<Int>(scenario.sessions)
        var probeNext = false
        var probeWpm: Int? = null
        val rows = ArrayList<SessionRow>(scenario.sessions)
        for (session in 1..scenario.sessions) {
            reader.driftTo(scenario.drift.curveAt(session, profile.curve, sim.targetCorrected))
            val wpm = if (probeNext) {
                checkNotNull(probeWpm) {
                    "un sondeo pendiente lleva su WPM"
                }
            } else {
                state.currentTargetWpm
            }
            val reading = reader.read(wpm, probe = probeNext)
            observations.addLast(reading.observation)
            while (observations.size > sim.adaptive.window) observations.removeFirst()
            fatigue.addLast(sim.fatigue)
            while (fatigue.size > FATIGUE_KEPT) fatigue.removeFirst()

            val outcome = controller.update(
                state,
                SessionReport(sim.snapshot, listOf(reading.observation), reading.comprehensionRaw, sim.fatigue),
                BucketHistory(observations.toList(), sustainables.toList(), fatigue.toList()),
            )
            state = outcome.state
            sustainables += state.sustainableWpm
            probeNext = outcome.adjustment.probeNext
            probeWpm = outcome.adjustment.probeWpm
            // Lo mismo que el controlador acaba de usar: la ventana con la observación nueva, el prior
            // del estado —que una actualización no cambia— y la k de la sesión.
            val window = observations.toList()
            val change = ChangeDetector.detect(window, state.prior, sim.snapshot.optionCount, sim.adaptive)
            val row = row(session, wpm, reading, outcome, reader.trueSustainable(sim.targetCorrected))
            rows += if (change == null) row else row.copy(change = change.direction)
        }
        return Run(profile, seed, scenario, rows)
    }

    /**
     * La fila de una sesión: lo leído, lo que el controlador decidió y el estado en que dejó el
     * bucket. El cambio que vio el detector lo pone quien llama.
     */
    private fun row(
        session: Int,
        wpm: Int,
        reading: Reading,
        outcome: AdaptiveOutcome,
        truth: Double,
    ): SessionRow {
        val state = outcome.state
        return SessionRow(
            session = session,
            wpmRead = wpm,
            probe = reading.observation.probe,
            targetBefore = outcome.adjustment.targetBefore,
            targetAfter = outcome.adjustment.targetAfter,
            estimate = state.sustainableWpm,
            estimateError = state.sustainableWpmError,
            truth = truth,
            comprehensionRaw = reading.comprehensionRaw,
            comprehensionCorrected = reading.observation.comprehensionCorrected,
            reason = outcome.adjustment.reason,
            curveActive = outcome.adjustment.curveActive,
            plateau = state.plateauDetected,
            fittedAsymptote = state.asymptote,
            fittedW50 = state.w50,
            fittedSlope = state.slope,
        )
    }

    /** La línea base del lector: una fracción de su sostenible verdadera, nunca por debajo del suelo del motor. */
    fun baselineFor(reader: SyntheticReader): Int = baselineFor(reader.profile)

    fun baselineFor(profile: ReaderProfile): Int =
        (TrueCurve.sustainableWpm(profile.curve, sim.targetCorrected) * sim.baselineFraction)
            .roundToInt()
            .coerceAtLeast(sim.adaptive.minTargetWpm)

    /**
     * El prior con el que arranca de verdad cada lector: el de la configuración con el codo en
     * `línea base + 2·s` ([AdaptiveState.fromBaseline]). No es el `prior` de [AdaptiveConfig], y
     * el informe tiene que enseñar este: la distancia del codo de partida a la verdad es distinta
     * en cada lector y es parte de lo que el criterio (a) mide.
     */
    fun effectivePrior(profile: ReaderProfile): CurveParams =
        AdaptiveState.fromBaseline(baselineFor(profile), sim.snapshot.comprehensionTarget, sim.adaptive).prior

    companion object {
        /** Las seis muestras de fatiga que el motor mira: tres modulan y seis dicen si sube (docs/04 §6.4 y §6.5). */
        const val FATIGUE_KEPT = 6
    }
}
