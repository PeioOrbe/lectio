package app.lectio.engine.adaptive

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Levenberg-Marquardt amortiguado para la curva de docs/04 §6.2, con el prior como penalización
 * cuadrática: minimiza `Σ wᵢ (yᵢ − f(xᵢ; θ))² + priorWeight · Σⱼ ((θⱼ − θ0ⱼ) / escalaⱼ)²`.
 *
 * Es una pieza interna de [PsychometricFit]: tres parámetros y como mucho cuarenta puntos, así que
 * el sistema normal es de 3 × 3 y se resuelve a mano. Determinista —mismo prior y mismas
 * observaciones, misma solución—, sin más de [MAX_ITERATIONS] pasos, y con los parámetros recortados
 * a [BOUNDS] en cada paso para que ni un `exp()` desborde ni una asíntota pase de 1.
 */
internal object CurveSolver {

    /** Lo que deja el ajuste: la solución, la matriz normal en ella (para la covarianza) y el residuo. */
    class Solution(
        val params: CurveParams,
        /** `JᵀWJ + P` en la solución, 3 × 3 por filas en el orden (A, w50, s). */
        val normalMatrix: DoubleArray,
        /** `Σ wᵢ rᵢ²` en la solución: la parte de los datos, sin el prior. */
        val weightedResidualSum: Double,
    )

    /** Recortes de docs/04 §6.2 leídos como rango: A ∈ [0,3, 1], w50 ∈ [50, 2000], s ∈ [5, 500]. */
    val BOUNDS: List<ClosedFloatingPointRange<Double>> = listOf(0.3..1.0, 50.0..2000.0, 5.0..500.0)

    private const val MAX_ITERATIONS = 200
    private const val INITIAL_DAMPING = 1e-3
    private const val DAMPING_UP = 4.0
    private const val DAMPING_DOWN = 3.0
    private const val MAX_DAMPING = 1e15
    private const val MIN_DAMPING = 1e-12
    private const val STEP_TOLERANCE = 1e-9
    private const val COST_TOLERANCE = 1e-12
    private const val DIAGONAL_FLOOR = 1e-12

    /** Más allá de esto la exponencial ya es 0 o ∞ a todos los efectos, y `exp(500)` sigue siendo finito. */
    private const val EXP_LIMIT = 500.0

    /** `1 / (1 + exp(u))`, sin desbordar. */
    fun logistic(u: Double): Double = 1.0 / (1.0 + exp(u.coerceIn(-EXP_LIMIT, EXP_LIMIT)))

    fun predict(
        params: CurveParams,
        wpm: Double,
    ): Double = params.asymptote * logistic((wpm - params.w50) / params.slope)

    fun clamp(params: CurveParams): CurveParams = CurveParams(
        asymptote = params.asymptote.coerceIn(BOUNDS[0]),
        w50 = params.w50.coerceIn(BOUNDS[1]),
        slope = params.slope.coerceIn(BOUNDS[2]),
    )

    fun solve(
        observations: List<Observation>,
        prior: CurveParams,
        config: AdaptiveConfig,
    ): Solution {
        val problem = Problem(observations, clamp(prior), config)
        var theta = problem.prior
        var cost = problem.cost(theta)
        var damping = INITIAL_DAMPING
        var iteration = 0
        while (iteration < MAX_ITERATIONS && damping <= MAX_DAMPING) {
            iteration++
            val (matrix, gradient) = problem.normalEquations(theta)
            val step = Linear3.solve(dampened(matrix, damping), gradient)
            val candidate = step?.let { theta.plusClamped(it) }
            val candidateCost = candidate?.let(problem::cost) ?: Double.POSITIVE_INFINITY
            if (candidateCost < cost) {
                val converged = smallStep(theta, candidate!!) || cost - candidateCost <= COST_TOLERANCE * (1.0 + cost)
                theta = candidate
                cost = candidateCost
                damping = max(damping / DAMPING_DOWN, MIN_DAMPING)
                if (converged) break
            } else {
                damping *= DAMPING_UP
            }
        }
        return Solution(theta, problem.normalEquations(theta).first, problem.weightedResidualSum(theta))
    }

    private fun smallStep(
        from: CurveParams,
        to: CurveParams,
    ): Boolean = abs(to.asymptote - from.asymptote) <= STEP_TOLERANCE * (1.0 + abs(from.asymptote)) &&
        abs(to.w50 - from.w50) <= STEP_TOLERANCE * (1.0 + abs(from.w50)) &&
        abs(to.slope - from.slope) <= STEP_TOLERANCE * (1.0 + abs(from.slope))

    /** El paso ya recortado: un `s` negativo no es una curva, así que ni se construye. */
    private fun CurveParams.plusClamped(delta: DoubleArray) = CurveParams(
        asymptote = (asymptote + delta[0]).coerceIn(BOUNDS[0]),
        w50 = (w50 + delta[1]).coerceIn(BOUNDS[1]),
        slope = (slope + delta[2]).coerceIn(BOUNDS[2]),
    )

    /** `H + μ · diag(H)`: el amortiguamiento de Marquardt, que respeta la escala tan distinta de A, w50 y s. */
    private fun dampened(
        matrix: DoubleArray,
        damping: Double,
    ): DoubleArray {
        val out = matrix.copyOf()
        for (j in 0 until Linear3.DIM) {
            val idx = j * Linear3.DIM + j
            out[idx] = matrix[idx] + damping * max(matrix[idx], DIAGONAL_FLOOR)
        }
        return out
    }

    private class Problem(
        val observations: List<Observation>,
        val prior: CurveParams,
        config: AdaptiveConfig,
    ) {
        /** La diagonal de P: `priorWeight / escalaⱼ²`. */
        private val penalty = doubleArrayOf(
            config.priorWeight / (config.priorScale.asymptote * config.priorScale.asymptote),
            config.priorWeight / (config.priorScale.w50 * config.priorScale.w50),
            config.priorWeight / (config.priorScale.slope * config.priorScale.slope),
        )

        fun cost(theta: CurveParams): Double = weightedResidualSum(theta) + priorPenalty(theta)

        fun weightedResidualSum(theta: CurveParams): Double {
            var sum = 0.0
            for (o in observations) {
                val r = o.comprehensionCorrected - predict(theta, o.wpm)
                sum += o.weight * r * r
            }
            return sum
        }

        private fun priorPenalty(theta: CurveParams): Double {
            val dA = theta.asymptote - prior.asymptote
            val dW = theta.w50 - prior.w50
            val dS = theta.slope - prior.slope
            return penalty[0] * dA * dA + penalty[1] * dW * dW + penalty[2] * dS * dS
        }

        /**
         * `H = JᵀWJ + P` y `b = JᵀW r − P (θ − θ0)`: el sistema de Gauss-Newton del problema
         * penalizado. El 2 de las derivadas se cancela en los dos lados.
         */
        fun normalEquations(theta: CurveParams): Pair<DoubleArray, DoubleArray> {
            val h = DoubleArray(Linear3.DIM * Linear3.DIM)
            val b = DoubleArray(Linear3.DIM)
            val row = DoubleArray(Linear3.DIM)
            for (o in observations) {
                val u = (o.wpm - theta.w50) / theta.slope
                val g = logistic(u)
                val gg = g * (1.0 - g)
                row[0] = g
                row[1] = theta.asymptote * gg / theta.slope
                row[2] = theta.asymptote * gg * u / theta.slope
                val r = o.comprehensionCorrected - theta.asymptote * g
                for (i in 0 until Linear3.DIM) {
                    b[i] += o.weight * row[i] * r
                    for (j in 0 until Linear3.DIM) h[i * Linear3.DIM + j] += o.weight * row[i] * row[j]
                }
            }
            h[0] += penalty[0]
            h[Linear3.DIM + 1] += penalty[1]
            h[2 * Linear3.DIM + 2] += penalty[2]
            b[0] -= penalty[0] * (theta.asymptote - prior.asymptote)
            b[1] -= penalty[1] * (theta.w50 - prior.w50)
            b[2] -= penalty[2] * (theta.slope - prior.slope)
            return h to b
        }
    }
}
