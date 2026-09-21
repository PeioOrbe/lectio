package app.lectio.engine.adaptive

import kotlin.math.sqrt

/** Hacia dónde se ha movido la comprensión reciente respecto a la curva ajustada. */
enum class ChangeDirection {
    /** Lo último sale mejor de lo que la curva predice: el techo ha subido. */
    UP,

    /** Lo último sale peor: el techo ha bajado. */
    DOWN,
}

/**
 * Un cambio visto en la ventana de observaciones.
 *
 * @property since índice, dentro de la ventana (0 es la más antigua), de la primera observación
 *   posterior al cambio: el punto de cambio estimado.
 * @property observationsAfter cuántas observaciones de la ventana son posteriores a él.
 * @property statistic el CUSUM que pasó del umbral, en desviaciones típicas acumuladas.
 */
data class ChangePoint(
    val direction: ChangeDirection,
    val since: Int,
    val observationsAfter: Int,
    val statistic: Double,
)

/** El ajuste que el controlador usa y el cambio que lo motivó, si lo hubo. */
internal class ChangeAwareFit(
    val fit: PsychometricFit,
    val change: ChangePoint?,
)

/**
 * 🟦 El detector de cambio en el ajuste ([AdaptiveConfig.changeDetection]), para el criterio (c)
 * de docs/04 §6.5: «olvidar con motivo». La curva se ajusta sobre las últimas *K* observaciones con
 * pesos iguales y tarda unas *K* sesiones en olvidar las de antes de un cambio de techo; aquí, si lo
 * reciente ya no casa con la curva, se deja de creer lo antiguo. **Sin estado**: todo sale de la
 * ventana en cada actualización, así que el esquema no cambia y un bucket se reconstruye igual.
 *
 * La regla, por pasos:
 * 1. La curva se ajusta con toda la ventana, como siempre ([PsychometricFit.fit]).
 * 2. Cada observación da un residuo estandarizado `zᵢ = (cᵢ − C(wᵢ)) / σᵢ`, con `cᵢ` su comprensión
 *    corregida y `C(wᵢ)` la predicha. El ruido `σᵢ` es el de sus ítems: cada uno se acierta con la
 *    probabilidad bruta `q = 1/k + (1 − 1/k) · C(wᵢ)` (docs/04 §6.1), así que la varianza de la
 *    comprensión corregida es `q (1 − q) / (1 − 1/k)²` por ítem, dividida por los ítems que puntuaron
 *    ([Observation.weight]). Por ítem, nunca por debajo de [AdaptiveConfig.unitNoiseVariance], el
 *    mismo suelo que la covarianza del ajuste: cerca de la asíntota la binomial daría un ruido tan
 *    pequeño que un 5/6 parecería un cambio.
 *    **Sesgo conocido**: la comprensión corregida se recorta a [0, 1] (docs/04 §7.1), y con 0 o 1
 *    aciertos de 6 la observación vale 0 y no el negativo que le tocaría, así que donde la curva
 *    predice poco `E[cᵢ − C(wᵢ)] > 0` y el residuo tira hacia [ChangeDirection.UP]; la varianza de
 *    arriba es la de sin recorte. No se corrige porque la observación no guarda los aciertos —0/6 y
 *    1/6 dan el mismo 0—, y el residuo en escala bruta no se puede sacar de ella. Donde lee el lazo
 *    es pequeño: con seis ítems y cuatro opciones, +0,0002 desviaciones típicas por observación con
 *    `C = 0,80`, +0,025 en un sondeo al 115 % del lector estrecho del simulador (`C = 0,44`, con 0 o
 *    1 aciertos un 4,9 % de las veces) y +0,07 con `C = 0,3`, frente al *κ* = 0,25 que cada una
 *    tiene que superar para sumar; con `C = 0,1` ya son +0,24.
 * 3. Dos CUSUM desde la observación más reciente hacia atrás: `Σ (zᵢ − κ)` hacia arriba y
 *    `Σ (−zᵢ − κ)` hacia abajo, con *κ* = [ChangeDetection.reference]. El máximo de cada suma sobre
 *    los puntos de partida es el CUSUM clásico evaluado hoy, y el punto donde se alcanza, el punto de
 *    cambio estimado. No se mira el que empieza en la observación más antigua: una ventana entera por
 *    encima de su propia curva no es un cambio dentro de ella, es el prior tirando del ajuste.
 * 4. Si alguno pasa de *h* = [ChangeDetection.threshold] —el mayor, si pasan los dos—, la curva se
 *    reajusta con las observaciones desde el punto de cambio, [ChangeDetection.minObservations] como
 *    poco, y desde el prior de [ChangeDetection.prior]; el recuento sigue siendo el de la ventana
 *    ([PsychometricFit.fitSegment]).
 *
 * Los residuos se miden contra la curva ajustada **con** las observaciones nuevas, que tiran de ella
 * y los achican, y no poco: sin ruido, el escalón del +15 % del lector estrecho del simulador, que
 * contra la curva de antes pasaría de *h* = 3 en la novena sesión, se detecta en la 15, y con *h* = 5
 * u 8 el ajuste lo absorbe antes de que el CUSUM llegue (`ChangeDetectorTest`). Medirlos contra la
 * curva de antes de cada punto de cambio candidato pediría un ajuste por candidato, cuarenta por
 * actualización, y tampoco bastaría: aun sin dilución, nueve sesiones sin ruido quedan lejos de las
 * cinco del criterio (c), y con ruido y las lecturas que hace el lazo lo que frena la detección es lo
 * poco que informan, no el estadístico (KDoc de [AdaptiveConfig.changeDetection], con el alcance de
 * esa cifra). Por eso está apagado.
 */
object ChangeDetector {

    /**
     * El cambio que [AdaptiveConfig.changeDetection] ve en las últimas `config.window` de
     * [observations], con la curva ajustada desde [prior] y la *k* de la corrección por azar
     * [optionCount]; `null` sin detector, con menos observaciones de las que activan la curva
     * (docs/10 §87b) o sin cambio. Es lo que [AdaptiveController.update] usa por dentro, con las
     * mismas entradas: el prior del estado y la *k* de la sesión.
     */
    fun detect(
        observations: List<Observation>,
        prior: CurveParams,
        optionCount: Int,
        config: AdaptiveConfig,
    ): ChangePoint? = config.changeDetection?.let {
        val window = observations.takeLast(config.window)
        changeIn(window, PsychometricFit.fit(window, prior, config), optionCount, config)
    }

    /**
     * El ajuste que usa el controlador: [PsychometricFit.fit] tal cual sin detector o sin cambio, y
     * el reajuste del paso 4 con él.
     */
    internal fun refit(
        observations: List<Observation>,
        prior: CurveParams,
        optionCount: Int,
        config: AdaptiveConfig,
    ): ChangeAwareFit {
        val all = PsychometricFit.fit(observations, prior, config)
        val window = observations.takeLast(config.window)
        val change = changeIn(window, all, optionCount, config)
        val detection = config.changeDetection
        if (change == null || detection == null) return ChangeAwareFit(all, null)
        val start = minOf(change.since, window.size - detection.minObservations).coerceAtLeast(0)
        val segmentPrior = when (detection.prior) {
            ChangePrior.PRE_CHANGE_FIT -> PsychometricFit.fit(window.take(start), prior, config).params
            ChangePrior.BUCKET_PRIOR -> prior
        }
        val segmentConfig = detection.priorWeight?.let { config.copy(priorWeight = it) } ?: config
        val fit = PsychometricFit.fitSegment(window.drop(start), segmentPrior, segmentConfig, countedAs = window.size)
        return ChangeAwareFit(fit, change)
    }

    /** Los pasos 2 y 3 con el detector de [config], si hay tantas observaciones como las que activan la curva. */
    private fun changeIn(
        window: List<Observation>,
        all: PsychometricFit,
        optionCount: Int,
        config: AdaptiveConfig,
    ): ChangePoint? = config.changeDetection
        ?.takeIf { window.size >= config.minObservationsForCurve }
        ?.let { scan(window, all.params, optionCount, it, config.unitNoiseVariance) }

    /** Los pasos 2 y 3 sobre [window] y la curva [params]: el cambio, si algún CUSUM pasa del umbral. */
    internal fun scan(
        window: List<Observation>,
        params: CurveParams,
        optionCount: Int,
        detection: ChangeDetection,
        unitNoiseFloor: Double,
    ): ChangePoint? {
        var up = 0.0
        var down = 0.0
        var bestUp = 0.0
        var bestDown = 0.0
        var upSince = -1
        var downSince = -1
        // Desde la más reciente hacia atrás, sin llegar a la más antigua (paso 3).
        for (j in window.size - 1 downTo 1) {
            val z = standardizedResidual(window[j], params, optionCount, unitNoiseFloor)
            up += z - detection.reference
            down += -z - detection.reference
            if (up > bestUp) {
                bestUp = up
                upSince = j
            }
            if (down > bestDown) {
                bestDown = down
                downSince = j
            }
        }
        val upFires = bestUp > detection.threshold
        val downFires = bestDown > detection.threshold
        return when {
            upFires && (!downFires || bestUp >= bestDown) ->
                ChangePoint(ChangeDirection.UP, upSince, window.size - upSince, bestUp)
            downFires -> ChangePoint(ChangeDirection.DOWN, downSince, window.size - downSince, bestDown)
            else -> null
        }
    }

    /** El paso 2: el residuo de [o] respecto a la curva [params], en desviaciones típicas del ruido de sus ítems. */
    internal fun standardizedResidual(
        o: Observation,
        params: CurveParams,
        optionCount: Int,
        unitNoiseFloor: Double,
    ): Double {
        val chance = 1.0 / optionCount
        val predicted = CurveSolver.predict(params, o.wpm)
        val hit = chance + (1.0 - chance) * predicted
        val perItem = maxOf(hit * (1.0 - hit) / ((1.0 - chance) * (1.0 - chance)), unitNoiseFloor)
        return (o.comprehensionCorrected - predicted) / sqrt(perItem / o.weight)
    }
}
