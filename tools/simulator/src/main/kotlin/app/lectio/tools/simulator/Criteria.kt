package app.lectio.tools.simulator

import app.lectio.engine.adaptive.ChangeDirection
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Los tres criterios de aceptación de docs/04 §6.5, operacionalizados. El documento da las cifras
 * —8 %, 25 sesiones, 10 %, +15 %, 6 sesiones— y no dice sobre qué serie ni con cuántas
 * realizaciones; lo que sigue es la lectura 🟦 de la fase 5, cada elección con su porqué:
 *
 * - **(a) converge**: por realización, dos cosas, y las dos tienen que darse. La **sesión de
 *   convergencia** —la primera desde la que el error relativo de la sostenible **estimada**
 *   respecto a la verdadera se queda ≤ [tolerance] durante [holdSessions] sesiones seguidas, la
 *   misma máquina de «entrar en la banda y mantenerse» que (c)— tiene que ser ≤ [convergeBy], que
 *   es el «en ≤ 25 sesiones» del documento. Y el error relativo medio en
 *   [convergeBy]..[convergenceUntil] no pasa de [tolerance]: se mira una ventana y no la sesión 25
 *   sola porque con seis ítems por sesión un solo punto es una moneda al aire, y la ventana
 *   comprueba que la convergencia no fue una racha. Se mira la estimada y no el objetivo porque
 *   el objetivo lleva encima el tope del 15 %, la fatiga y los sondeos, y lo que el criterio
 *   pregunta es si la curva ha encontrado la verdad.
 * - **(b) no oscila**: por realización, desde [jumpsFrom], ningún salto de la sostenible estimada
 *   entre dos sesiones consecutivas pasa de [maxJump]. Todas las realizaciones, sin cuota: una
 *   oscilación es un defecto del estimador, no ruido de una semilla. Antes de la 25 la subida
 *   desde la línea base va al tope del 15 % (docs/10 §88b), que es aproximación y no oscilación.
 *   El sujeto de (b) en el documento es la sostenible estimada, arrastrado de (a); el mismo salto
 *   sobre el **objetivo**, que es la serie que el lector ve, se mide y se informa al lado, sin
 *   ser criterio.
 * - **(c) sigue la deriva**: con el escalón del +15 % en la sostenible verdadera tras la
 *   convergencia ([Drift.Step], que explica por qué un escalón y no la rampa del documento), el
 *   retraso es el número de sesiones desde la primera leída con la curva nueva hasta la primera
 *   cuya estimación queda dentro de [tolerance] de la verdad nueva **y se mantiene** ahí
 *   [holdSessions] sesiones seguidas; «menos de 6» es un retraso de 5 como mucho. Sin el
 *   «se mantiene», una estimación que cruza la banda de paso y vuelve a salir contaría como
 *   seguimiento.
 * - **Cuotas**: (a) y (c) exigen que las cumpla al menos [convergenceQuota] y [trackingQuota] de
 *   las realizaciones **de cada lector**; con diez semillas, nueve. Una cuota global dejaría que
 *   dos lectores fáciles taparan a uno difícil.
 */
data class CriteriaConfig(
    val tolerance: Double = TOLERANCE,
    val convergeBy: Int = CONVERGE_BY,
    val convergenceUntil: Int = CONVERGENCE_UNTIL,
    val convergenceQuota: Double = QUOTA,
    val maxJump: Double = MAX_JUMP,
    val jumpsFrom: Int = CONVERGE_BY,
    val maxLag: Int = MAX_LAG,
    val holdSessions: Int = HOLD_SESSIONS,
    val trackingQuota: Double = QUOTA,
) {
    init {
        require(tolerance > 0.0 && maxJump > 0.0) { "las tolerancias son positivas" }
        require(convergeBy >= 1 && convergenceUntil >= convergeBy) {
            "la ventana de convergencia va de $convergeBy a $convergenceUntil"
        }
        require(jumpsFrom >= 1 && maxLag >= 1 && holdSessions >= 1) { "sesiones, una como poco" }
        require(convergenceQuota in 0.0..1.0 && trackingQuota in 0.0..1.0) { "las cuotas van de 0 a 1" }
    }

    companion object {
        /** docs/04 §6.5 (a) y (c): «a menos del 8 % del valor verdadero». */
        const val TOLERANCE = 0.08

        /** docs/04 §6.5 (a): «en ≤ 25 sesiones». */
        const val CONVERGE_BY = 25

        /** 🟦 La ventana sobre la que se promedia el error de (a): de la 25 a la 50. */
        const val CONVERGENCE_UNTIL = 50

        /** docs/04 §6.5 (b): «no oscila más del 10 % entre sesiones consecutivas». */
        const val MAX_JUMP = 0.10

        /** docs/04 §6.5 (c): «con menos de 6 sesiones de retraso». */
        const val MAX_LAG = 6

        /** 🟦 Cuántas sesiones seguidas dentro de la banda son «se mantiene», en (a) y en (c). */
        const val HOLD_SESSIONS = 5

        /** 🟦 La cuota de realizaciones por lector que tienen que cumplir (a) y (c). */
        const val QUOTA = 0.90
    }
}

/** Las medidas de los criterios sobre una realización. Cada una es un número; el veredicto lo da [ProfileVerdict]. */
object Criteria {

    /**
     * (a), el plazo: la sesión de convergencia, la primera desde la que el error relativo de la
     * sostenible estimada se queda ≤ tolerancia [CriteriaConfig.holdSessions] sesiones seguidas;
     * `null` si no llega a mantenerse nunca. Es [lag] contado desde la sesión 1, que da el
     * desplazamiento, más uno.
     */
    fun convergenceSession(
        run: Run,
        criteria: CriteriaConfig,
    ): Int? = lag(run, stepAt = 1, criteria)?.let { it + 1 }

    /** (a), el error: error relativo medio de la sostenible estimada en la ventana de convergencia. */
    fun convergenceError(
        run: Run,
        criteria: CriteriaConfig,
    ): Double {
        val window = run.rows.filter { it.session in criteria.convergeBy..criteria.convergenceUntil }
        require(window.isNotEmpty()) { "la realización no llega a la sesión ${criteria.convergeBy}" }
        return window.map { it.relativeError }.average()
    }

    /**
     * (b): el mayor salto relativo de la sostenible estimada entre dos sesiones consecutivas desde
     * [CriteriaConfig.jumpsFrom]. Un salto desde 0 —de «no se alcanza» a una velocidad— cuenta como
     * un 100 %: es la oscilación más grande que hay, y dividir por cero la escondería.
     */
    fun maxJump(
        run: Run,
        criteria: CriteriaConfig,
    ): Double = maxJumpOf(run, criteria) { it.estimate }

    /**
     * Informativo, junto a (b): el mismo salto máximo sobre el **objetivo** con el que sale cada
     * sesión, que es la serie que el lector percibe; el tope del 15 % del controlador
     * (docs/10 §88b) lo acota por construcción y este número dice cuánto de ese tope se usa.
     */
    fun maxTargetJump(
        run: Run,
        criteria: CriteriaConfig,
    ): Double = maxJumpOf(run, criteria) { it.targetAfter }

    private inline fun maxJumpOf(
        run: Run,
        criteria: CriteriaConfig,
        series: (SessionRow) -> Int,
    ): Double = run.rows
        .filter { it.session >= criteria.jumpsFrom }
        .zipWithNext { a, b -> jump(series(a), series(b)) }
        .maxOrNull() ?: 0.0

    fun jump(
        from: Int,
        to: Int,
    ): Double = when {
        from == to -> 0.0
        from == 0 -> 1.0
        else -> abs(to - from).toDouble() / from
    }

    /**
     * (c): sesiones de retraso tras un escalón en [stepAt]: 0 si la estimación de la primera sesión
     * leída con la curva nueva ya está dentro de la banda y se mantiene [CriteriaConfig.holdSessions]
     * sesiones; `null` si no llega a mantenerse nunca antes de que se acabe la realización.
     */
    fun lag(
        run: Run,
        stepAt: Int,
        criteria: CriteriaConfig,
    ): Int? {
        val after = run.rows.filter { it.session >= stepAt }
        val inBand = after.map { it.relativeError <= criteria.tolerance }
        val first = (0..inBand.size - criteria.holdSessions).firstOrNull { start ->
            (start until start + criteria.holdSessions).all { inBand[it] }
        }
        return first
    }

    /**
     * Con la rampa, informativo: cuántas sesiones va la estimación por detrás de la verdad mientras
     * la verdad sube —`(verdad − estimada) / subida por sesión`, promediado sobre la segunda mitad
     * de la rampa, cuando el retraso ya es estacionario— y el retraso de [lag] contado desde que
     * la rampa llega arriba. Ninguna de las dos es criterio; [Drift.Step] dice por qué.
     */
    fun gradualLag(
        run: Run,
        drift: Drift.Gradual,
        criteria: CriteriaConfig,
    ): GradualLag {
        require(drift.fromSession >= 2) { "la rampa necesita una sesión antes de empezar, para medir su subida" }
        val rows = run.rows
        // La subida por sesión: de la última sesión antes de la rampa a la que llega arriba.
        val before = rows[drift.fromSession - 2]
        val end = rows[drift.endSession - 1]
        val ratePerSession = (end.truth - before.truth) / drift.sessions
        val secondHalf = rows.filter { it.session in (drift.fromSession + drift.sessions / 2)..drift.endSession }
        val during = secondHalf.map { (it.truth - it.estimate) / ratePerSession }.average()
        return GradualLag(duringRamp = during, afterRamp = lag(run, drift.endSession, criteria))
    }

    /** `sorted[⌈cuota · n⌉ − 1]`: el valor que la cuota de realizaciones no supera. Con 10 y 0,9, el noveno. */
    fun <T : Comparable<T>> atQuota(
        values: List<T>,
        quota: Double,
    ): T {
        require(values.isNotEmpty()) { "sin realizaciones no hay cuota" }
        val index = (ceil(quota * values.size).toInt() - 1).coerceIn(0, values.size - 1)
        return values.sorted()[index]
    }

    /** La mediana; con un número par de valores, la media de los dos centrales. */
    fun median(values: List<Double>): Double {
        require(values.isNotEmpty()) { "sin valores no hay mediana" }
        val sorted = values.sorted()
        return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
    }
}

/**
 * Lo que el detector de cambio (`AdaptiveConfig.changeDetection`) hizo en una realización, al lado
 * de los criterios y sin serlo: cuántas veces disparó sin deriva, cuánto duraron sus alarmas y cuándo
 * vio el escalón. Sin detector, ceros y nulos.
 */
object ChangeAlarms {

    /**
     * Informativo, junto a (b): arranques de alarma del detector de cambio (`AdaptiveConfig.changeDetection`)
     * por cada 100 sesiones desde [CriteriaConfig.jumpsFrom]. Sobre una realización **sin** deriva
     * toda alarma es falsa, y cada una reajusta la curva sobre pocas observaciones, que es lo que
     * puede romper (b). Arranque es una sesión con cambio cuya anterior no lo tenía, o lo tenía en la
     * otra dirección: el detector no guarda estado y una alarma dura lo que la ventana la sostenga,
     * así que contar sesiones con cambio mediría su duración y no cuántas veces dispara. Sin
     * detector, 0.
     */
    fun falseAlarmsPer100(
        run: Run,
        criteria: CriteriaConfig,
    ): Double {
        val rows = run.rows
        val counted = rows.indices.filter { rows[it].session >= criteria.jumpsFrom }
        if (counted.isEmpty()) return 0.0
        val onsets = counted.count { i -> rows[i].change != null && rows.getOrNull(i - 1)?.change != rows[i].change }
        return onsets * PER_100 / counted.size
    }

    /** Informativo, junto a (b): fracción de sesiones desde [CriteriaConfig.jumpsFrom] con alarma, la que sea. */
    fun alarmShare(
        run: Run,
        criteria: CriteriaConfig,
    ): Double {
        val counted = run.rows.filter { it.session >= criteria.jumpsFrom }
        return if (counted.isEmpty()) 0.0 else counted.count { it.change != null }.toDouble() / counted.size
    }

    /**
     * Informativo, junto a (c): sesiones desde la primera leída con la curva nueva ([stepAt]) hasta la
     * primera que cierra con una alarma hacia arriba; `null` si no llega. Es el retraso del
     * detector, no el de la estimación: tras detectar, la curva todavía tiene que llegar a la banda.
     *
     * **Cuenta la primera alarma hacia arriba, verdadera o falsa**: no hay forma de distinguirlas
     * mirando solo la realización con escalón. Con *h* = 3 salen unos 8 arranques por 100 sesiones
     * estables, y entonces un retraso largo mide sobre todo la tasa de falsas alarmas y no lo que el
     * detector ve del escalón: en el techo bajo sale una «detección» al 90 % en 93–94 sesiones,
     * cuando la aproximación de información con una falsa alarma cada 12,5 sesiones da unas 217
     * (KDoc de `AdaptiveConfig.changeDetection`), y sin escalón salta una en ese mismo plazo en las
     * diez realizaciones. Por eso se lee junto a la misma medida sobre la realización estable de la
     * misma semilla y desde la misma sesión ([ProfileVerdict.steadyUpAlarmDelays]), que es lo que da
     * el detector cuando no hay nada que detectar.
     */
    fun detectionDelay(
        run: Run,
        stepAt: Int,
    ): Int? = run.rows
        .firstOrNull { it.session >= stepAt && it.change == ChangeDirection.UP }
        ?.let { it.session - stepAt }

    private const val PER_100 = 100.0
}

/** El seguimiento de la rampa, informativo. [afterRamp] es `null` si no llega a mantenerse. */
data class GradualLag(
    val duringRamp: Double,
    val afterRamp: Int?,
)

/**
 * El veredicto de un lector sobre sus realizaciones: las medidas por semilla, en el orden de las
 * semillas, y si cada criterio se cumple con su cuota.
 *
 * @property convergenceSessions la sesión de convergencia de (a) por realización; `null` si nunca
 *   se mantiene en la banda.
 * @property lags `null` en una realización que nunca llega a mantenerse en la banda; para la cuota
 *   cuenta como un retraso infinito.
 */
data class ProfileVerdict(
    val profile: ReaderProfile,
    val criteria: CriteriaConfig,
    val convergenceSessions: List<Int?>,
    val convergenceErrors: List<Double>,
    val maxJumps: List<Double>,
    val lags: List<Int?>,
    /** El mayor retraso que la realización podía medir: las sesiones que quedaban tras el escalón. */
    val maxMeasurableLag: Int,
    /** Las sesiones de una realización estable: una convergencia que no llega cuenta como una más. */
    val steadySessions: Int,
    /** El salto máximo del objetivo por realización, informativo junto a (b); vacío si no se midió. */
    val maxTargetJumps: List<Double> = emptyList(),
    /** El seguimiento de la rampa, informativo; vacío si el escenario no se corrió. */
    val gradualLags: List<GradualLag> = emptyList(),
    /** Arranques de alarma del detector por 100 sesiones estables, por realización ([ChangeAlarms]). */
    val falseAlarmRates: List<Double> = emptyList(),
    /** Fracción de sesiones estables con alarma, por realización ([ChangeAlarms.alarmShare]). */
    val alarmShares: List<Double> = emptyList(),
    /** Sesiones del escalón a la primera alarma hacia arriba, por realización ([ChangeAlarms.detectionDelay]). */
    val detectionDelays: List<Int?> = emptyList(),
    /**
     * La misma medida sobre la realización **estable** de cada semilla, desde la sesión del escalón:
     * la primera alarma hacia arriba cuando no hay nada que detectar. Es la referencia sin la que
     * [detectionDelays] no se lee, porque también cuenta las falsas ([ChangeAlarms.detectionDelay]).
     */
    val steadyUpAlarmDelays: List<Int?> = emptyList(),
) {
    init {
        require(convergenceSessions.size == convergenceErrors.size) { "una sesión de convergencia por realización" }
    }

    /** Si la realización [i] convergió a tiempo: sesión de convergencia ≤ `convergeBy`. */
    fun convergedInTime(i: Int): Boolean = convergenceSessions[i].let { it != null && it <= criteria.convergeBy }

    /** Si la realización [i] cumple (a) entera: a tiempo y con el error de la ventana dentro de la tolerancia. */
    fun convergencePassAt(i: Int): Boolean = convergedInTime(i) && convergenceErrors[i] <= criteria.tolerance

    /** Fracción de realizaciones que cumplen (a): a tiempo y con el error de la ventana dentro de la tolerancia. */
    val convergenceShare: Double
        get() = convergenceErrors.indices.count { convergencePassAt(it) }.toDouble() / convergenceErrors.size
    val convergencePass: Boolean get() = convergenceShare >= criteria.convergenceQuota

    val worstJump: Double get() = maxJumps.max()
    val oscillationPass: Boolean get() = worstJump <= criteria.maxJump

    /** El salto máximo del objetivo entre todas las realizaciones; `null` si no se midió. */
    val worstTargetJump: Double? get() = maxTargetJumps.maxOrNull()

    /** Fracción de realizaciones que siguen el escalón con menos de `maxLag` sesiones de retraso. */
    val trackingShare: Double get() = lags.count { it != null && it < criteria.maxLag }.toDouble() / lags.size
    val trackingPass: Boolean get() = trackingShare >= criteria.trackingQuota

    val allPass: Boolean get() = convergencePass && oscillationPass && trackingPass

    /** El error de (a) que la cuota no supera: con el plazo, lo que decide; es lo que la rejilla compara. */
    val convergenceAtQuota: Double get() = Criteria.atQuota(convergenceErrors, criteria.convergenceQuota)

    /**
     * La sesión de convergencia que la cuota no supera; `null` si la cuota cae en una realización
     * que nunca se mantuvo en la banda.
     */
    val convergenceSessionAtQuota: Int?
        get() = Criteria.atQuota(convergenceSessions.map { it ?: Int.MAX_VALUE }, criteria.convergenceQuota)
            .takeIf { it != Int.MAX_VALUE }

    /** El retraso de (c) que la cuota no supera; `null` si la cuota cae en una realización que no siguió. */
    val lagAtQuota: Int?
        get() = Criteria.atQuota(
            lags.map {
                it ?: Int.MAX_VALUE
            },
            criteria.trackingQuota,
        ).takeIf { it != Int.MAX_VALUE }

    /** El mayor número de arranques de falsa alarma por 100 sesiones; `null` si no se midió. */
    val worstFalseAlarmRate: Double? get() = falseAlarmRates.maxOrNull()

    /** La mayor fracción de sesiones estables con alarma; `null` si no se midió. */
    val worstAlarmShare: Double? get() = alarmShares.maxOrNull()

    /** El retraso de detección que la cuota de (c) no supera; `null` sin medir o si cae en una que no detectó. */
    val detectionDelayAtQuota: Int?
        get() = detectionDelays.takeIf { it.isNotEmpty() }
            ?.let { d -> Criteria.atQuota(d.map { it ?: Int.MAX_VALUE }, criteria.trackingQuota) }
            ?.takeIf { it != Int.MAX_VALUE }

    /**
     * Fracción de las realizaciones **sin escalón** en las que salta una alarma hacia arriba en el
     * plazo de [detectionDelayAtQuota] —las mismas sesiones desde la del escalón, ambas incluidas—;
     * `null` sin medir o sin detección al 90 %. Cerca de 1, esa «detección» es la tasa de falsas
     * alarmas y no el escalón.
     */
    val steadyUpAlarmShareAtQuota: Double?
        get() {
            val delay = detectionDelayAtQuota ?: return null
            if (steadyUpAlarmDelays.isEmpty()) return null
            return steadyUpAlarmDelays.count { it != null && it <= delay }.toDouble() / steadyUpAlarmDelays.size
        }

    /** La mediana del retraso durante la rampa, en sesiones; `null` sin rampa. */
    val gradualLagMedian: Double?
        get() = gradualLags.takeIf { it.isNotEmpty() }?.let { g -> Criteria.median(g.map { it.duringRamp }) }

    companion object {
        /**
         * Mide (a) y (b) sobre [steady], (c) sobre [step] —cuyo escenario lleva el escalón— y la
         * rampa sobre [gradual], que puede ir vacía.
         */
        fun of(
            profile: ReaderProfile,
            criteria: CriteriaConfig,
            steady: List<Run>,
            step: List<Run>,
            gradual: List<Run> = emptyList(),
        ): ProfileVerdict {
            require(steady.isNotEmpty() && step.isNotEmpty()) { "hacen falta realizaciones de los dos escenarios" }
            val drift = step.first().scenario.drift
            val stepAt = requireNotNull(drift as? Drift.Step) { "el escenario de (c) es un escalón: $drift" }.atSession
            return ProfileVerdict(
                profile = profile,
                criteria = criteria,
                convergenceSessions = steady.map { Criteria.convergenceSession(it, criteria) },
                convergenceErrors = steady.map { Criteria.convergenceError(it, criteria) },
                maxJumps = steady.map { Criteria.maxJump(it, criteria) },
                lags = step.map { Criteria.lag(it, stepAt, criteria) },
                maxMeasurableLag = step.first().rows.size - stepAt,
                steadySessions = steady.first().rows.size,
                maxTargetJumps = steady.map { Criteria.maxTargetJump(it, criteria) },
                gradualLags = gradual.map { run ->
                    val drift = requireNotNull(run.scenario.drift as? Drift.Gradual) { "la rampa lleva su deriva" }
                    Criteria.gradualLag(run, drift, criteria)
                },
                falseAlarmRates = steady.map { ChangeAlarms.falseAlarmsPer100(it, criteria) },
                alarmShares = steady.map { ChangeAlarms.alarmShare(it, criteria) },
                detectionDelays = step.map { ChangeAlarms.detectionDelay(it, stepAt) },
                steadyUpAlarmDelays = steady.map { ChangeAlarms.detectionDelay(it, stepAt) },
            )
        }
    }
}
