package app.lectio.engine.adaptive

import app.lectio.engine.metrics.corrected
import kotlin.math.roundToInt

/**
 * El estado de un bucket (modo × género) que sobrevive entre sesiones: docs/03 §2.7, campo a
 * campo, en Kotlin puro. `:core:database` lo guarda y `:domain` lo pasa a [AdaptiveController].
 *
 * Respecto a la entidad del documento, tres cosas que el orquestador recoge en docs/03:
 * - [lastComprehension] es la **bruta**, no la corregida que dice el documento: las reglas de §6.3
 *   comparan con umbrales en escala bruta (docs/10 §175a), así que lo que se guarda es lo que se
 *   compara. Solo la curva trabaja en corregida, y esa recibe las observaciones, no este campo.
 * - [sessionsSinceProbe] es un contador y sustituye a `lastProbeAt`: el sondeo es una de cada
 *   cinco sesiones (docs/10 §89b), determinista, y un instante no cuenta sesiones.
 * - [sustainableWpmError], [fatigueStreak] y [prior] son nuevos. El prior va en el estado porque la
 *   curva **se reajusta desde él** en cada actualización, sobre las últimas *K* observaciones, y
 *   sin él una actualización no sería reproducible: el de un bucket con línea base no es el de la
 *   configuración (docs/04 §6.2).
 */
data class AdaptiveState(
    /** Desde dónde se ajusta la curva cada vez: el de la configuración o el de la línea base. */
    val prior: CurveParams,
    // --- curva psicométrica ajustada: comprensión ≈ f(wpm) (docs/04 §6.2) ---
    val w50: Double,
    val slope: Double,
    val asymptote: Double,
    /** 0..1, sube con el número de observaciones que vio el ajuste. */
    val fitConfidence: Double,
    /** Observaciones medidas del bucket, sondeos incluidos: acumulado, no ventana. */
    val observationCount: Int,
    /** El WPM al que se lee la próxima sesión del bucket. */
    val currentTargetWpm: Int,
    /** Máximo WPM con comprensión predicha ≥ objetivo; 0 si la curva dice que el objetivo no se alcanza. */
    val sustainableWpm: Int,
    /** Error típico de [sustainableWpm]: el «±38» de docs/07 §7.4. */
    val sustainableWpmError: Int,
    val plateauDetected: Boolean,
    /** La velocidad sostenible media de la meseta, solo si se detectó. */
    val plateauWpm: Int?,
    /** Comprensión **bruta** de la última sesión medida que no fue sondeo; la leen las reglas de §6.3. */
    val lastComprehension: Double?,
    val consecutiveHighComprehension: Int,
    val consecutiveLowComprehension: Int,
    /** Sesiones medidas desde el último sondeo; un sondeo lo pone a 0. */
    val sessionsSinceProbe: Int,
    /** Tope que impuso la fatiga en la última actualización, si impuso alguno (docs/04 §6.4). */
    val fatigueCap: Int?,
    /** Sesiones seguidas con fatiga visual por encima de `fatigueStreakAbove` (docs/10 §137). */
    val fatigueStreak: Int,
) {
    /**
     * Si la próxima sesión del bucket es de sondeo (docs/04 §6.5): con meseta detectada, una de
     * cada [AdaptiveConfig.probeEvery], por contador y nunca por sorteo.
     */
    fun probeDue(config: AdaptiveConfig): Boolean = plateauDetected && sessionsSinceProbe >= config.probeEvery - 1

    /**
     * La curva ajustada que este estado congela, leída como [PsychometricFit] para dibujarla
     * (docs/07 §8.1, docs/10 §125b): es la que gobierna el entrenamiento, no una reajustada aparte.
     *
     * **Sin banda**, porque la covarianza no se guarda con la terna: [PsychometricFit.hasErrorBand]
     * vale `false` y [PsychometricFit.predictError] sale a su tope, que es «no se sabe». Entero, en
     * [PsychometricFit.curveOnly].
     *
     * El «±» de la velocidad sostenible no se le pide a esta curva: está aquí al lado, en
     * [sustainableWpmError], tal y como lo calculó el ajuste de verdad (docs/07 §7.4).
     * [PsychometricFit.sustainableWpmError] sobre la reconstruida daría [PsychometricFit.MAX_ERROR]
     * y taparía un número que sí se midió.
     */
    fun fittedCurve(): PsychometricFit = PsychometricFit.curveOnly(
        params = CurveParams(asymptote = asymptote, w50 = w50, slope = slope),
        observationCount = observationCount,
        fitConfidence = fitConfidence,
    )

    companion object {
        /**
         * Un bucket que empieza sin línea base: la curva es el prior de la configuración y el
         * objetivo, [startTargetWpm], lo pone quien llama (el WPM por defecto de los ajustes).
         * [comprehensionTarget] es el objetivo **bruto** con el que se estima la velocidad
         * sostenible, convertido con la *k* de [AdaptiveConfig.optionCount]: aquí todavía no hay
         * sesión de la que leerla; desde la primera, el controlador usa la del snapshot.
         */
        fun initial(
            startTargetWpm: Int,
            comprehensionTarget: Double,
            config: AdaptiveConfig = AdaptiveConfig(),
        ): AdaptiveState = from(config.prior, startTargetWpm, comprehensionTarget, config)

        /**
         * Un bucket con línea base (docs/10 §83b): el objetivo de partida es la velocidad medida y
         * 🟦 el codo del prior se sitúa en `baselineWpm + 2·s`, unos dos anchos de transición por
         * encima de la velocidad a la que se lee con comprensión alta, que es lo que la línea base
         * mide. Es una conjetura: la línea base da un punto de la curva, no su codo.
         */
        fun fromBaseline(
            baselineWpm: Int,
            comprehensionTarget: Double,
            config: AdaptiveConfig = AdaptiveConfig(),
        ): AdaptiveState {
            require(baselineWpm > 0) { "la línea base tiene que ser una velocidad: $baselineWpm" }
            val prior = config.prior.copy(w50 = baselineWpm + 2 * config.prior.slope)
            return from(prior, baselineWpm, comprehensionTarget, config)
        }

        /**
         * Un bucket desde un [prior] y un objetivo de partida ya decididos: es lo que construyen
         * [initial] y [fromBaseline], y lo que el dominio rehace al reconstruir un bucket desde el
         * prior guardado en su estado y el `targetBefore` de su primer ajuste, en vez de volver a
         * elegirlos con el perfil de hoy. Falla con un objetivo por debajo de `minTargetWpm`.
         */
        fun from(
            prior: CurveParams,
            startTargetWpm: Int,
            comprehensionTarget: Double,
            config: AdaptiveConfig = AdaptiveConfig(),
        ): AdaptiveState {
            require(startTargetWpm >= config.minTargetWpm) {
                "el objetivo de partida ($startTargetWpm) no baja de ${config.minTargetWpm}"
            }
            val fit = PsychometricFit.fit(emptyList(), prior, config)
            val target = corrected(comprehensionTarget, config.optionCount)
            return AdaptiveState(
                prior = prior,
                w50 = fit.w50,
                slope = fit.slope,
                asymptote = fit.asymptote,
                fitConfidence = fit.fitConfidence,
                observationCount = 0,
                currentTargetWpm = startTargetWpm,
                sustainableWpm = fit.sustainableWpm(target).roundToInt(),
                sustainableWpmError = fit.sustainableWpmError(target).roundToInt(),
                plateauDetected = false,
                plateauWpm = null,
                lastComprehension = null,
                consecutiveHighComprehension = 0,
                consecutiveLowComprehension = 0,
                sessionsSinceProbe = 0,
                fatigueCap = null,
                fatigueStreak = 0,
            )
        }
    }
}
