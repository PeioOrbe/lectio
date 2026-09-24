package app.lectio.engine.adaptive

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Capa MESO: la curva psicométrica de un bucket (docs/04 §6.2), `C(w) = A / (1 + exp((w − w50) / s))`,
 * ajustada por mínimos cuadrados amortiguados sobre las últimas *K* observaciones con el prior como
 * penalización cuadrática ([CurveSolver]).
 *
 * Es **inmutable y se reajusta desde el prior** en cada actualización: así el estado de un bucket
 * se reconstruye rehaciendo el historial, sin guardar las observaciones. Con cero observaciones
 * devuelve el prior tal cual; con todas al mismo WPM, los datos solo hablan de `A` y el prior
 * sostiene `w50` y `s`. Con [AdaptiveConfig.recencyHalfLife] las observaciones antiguas de la
 * ventana pesan menos que las recientes, para que la curva siga un techo que se mueve (§6.5 c).
 *
 * Trabaja en comprensión **corregida por azar**: el modelo tiende a 0 y la bruta tiende al nivel
 * de azar, así que quien pregunta por la velocidad sostenible convierte antes el objetivo con
 * `corrected(objetivo, k)` (docs/10 §175a): 0,85 bruto son 0,80 corregidos con cuatro opciones.
 */
class PsychometricFit private constructor(
    val params: CurveParams,
    /**
     * Observaciones que entraron en el ajuste: las de la ventana, no las del bucket entero. Es el
     * recuento **bruto** a propósito, también con vida media: docs/10 §87b fija «8 observaciones»
     * como recuento, y con él decide `AdaptiveController` que la curva gobierna. El número
     * efectivo —la suma de los factores de [recencyFactors]: 5,5 con vida media 6 y ocho
     * observaciones— entra solo en los grados de libertad de la covarianza; mover el umbral de la
     * curva al efectivo se apartaría del documento sin decisión.
     */
    val observationCount: Int,
    /**
     * 🟦 Confianza en 0..1 que sube con las observaciones: `n / (n + minObservationsForCurve)`, con
     * *n* el recuento bruto de [observationCount], por la misma razón. Vale 0,5 justo cuando la
     * curva empieza a gobernar (docs/10 §87b), que es lo que significa «a medias»: no es una
     * probabilidad, es una escala para el dashboard. Con vida media ese 0,5 representa menos
     * información de la que el recuento dice —5,5 observaciones efectivas de 8 con vida media 6—;
     * la banda de error, que sí cuenta las efectivas, es la que lo enseña.
     */
    val fitConfidence: Double,
    /** `(JᵀWJ + P)⁻¹ · σ²`, 3 × 3 por filas en el orden (A, w50, s). */
    private val covariance: DoubleArray,
) {
    /**
     * Si este ajuste trae covarianza, que es lo único con lo que se puede calcular una banda. Es
     * `false` en dos casos:
     * - una curva reconstruida desde el estado guardado ([curveOnly]), porque `adaptive_state`
     *   congela la terna y no la matriz;
     * - un ajuste cuya matriz normal es singular —sin prior y con todas las observaciones al mismo
     *   WPM—, donde los datos no determinan la curva en alguna dirección.
     *
     * En los dos, [predictError] devuelve siempre [MAX_PREDICT_ERROR], que en esta clase significa
     * «no se sabe». [sustainableWpmError] devuelve [MAX_ERROR] **solo cuando hay una velocidad
     * sostenible de la que dar el error**: con un objetivo que la curva no alcanza sigue
     * devolviendo 0, aquí igual que en cualquier otro ajuste, y ese 0 no es una banda estrecha sino
     * la ausencia de velocidad que cuenta [sustainableWpm]. Un `false` aquí no autoriza a leer un 0
     * de allí como «medido con precisión».
     *
     * Quien dibuje la banda de docs/07 §8.1 lo mira antes de dibujarla: pintar ese tope como banda
     * sería enseñar una incertidumbre inventada donde no hay ninguna calculada.
     */
    val hasErrorBand: Boolean = covariance.all { it.isFinite() }

    val asymptote: Double get() = params.asymptote
    val w50: Double get() = params.w50
    val slope: Double get() = params.slope

    /** Comprensión corregida que la curva predice a [wpm]. */
    fun predict(wpm: Double): Double = CurveSolver.predict(params, wpm)

    /**
     * Error típico —**una** sigma— de la comprensión que [predict] da en [wpm]. Es con lo que se
     * pinta la banda de docs/07 §8.1, que docs/10 §125b manda mostrar siempre, pero **no es** su
     * semiancho ya calculado: el nivel lo elige quien dibuja, multiplicando (≈1,96 para el 95 %).
     * Una leyenda que etiquete `±predictError` como «95 %» estaría afirmando de más.
     *
     * Es el método delta sobre la **misma** covarianza que usa [sustainableWpmError], solo que en
     * vertical: aquel da el ± de una velocidad y este el ± de una comprensión, que es lo que hace
     * falta para pintar una banda a lo largo del eje.
     *
     * **De qué ajuste sale, y por qué no del guardado.** La covarianza no se guarda:
     * `adaptive_state` congela la terna (`asymptote`, `w50`, `slope`) y no la matriz. La curva que
     * gobierna el entrenamiento sí se reconstruye entera desde ahí ([curveOnly],
     * [AdaptiveState.fittedCurve]), pero su banda **no**: sobre esa curva [hasErrorBand] vale
     * `false` y esto devuelve [MAX_PREDICT_ERROR], que es «no se sabe» y no se pinta como banda.
     *
     * Con banda solo hay un camino, el que describe docs/03 §6 —«los agregados pesados (curva
     * psicométrica ajustada) se calculan fuera de SQL: son ajustes iterativos»—: quien pinta llama
     * a [fit] con las observaciones que ya está enseñando y pregunta a esa curva. La consecuencia
     * hay que saberla: esa curva **no es exactamente** la que gobierna el entrenamiento, porque el
     * controlador ajusta sobre su propia ventana de observaciones y con su prior. Dibujada sobre
     * los puntos que se ven es la coherente con el gráfico; comparada con la velocidad sostenible
     * que enseña el perfil, puede no dar el mismo número, y eso hay que decirlo donde se enseñen
     * los dos.
     *
     * `var(C(w)) = ∇ᵀ · Cov · ∇`, con ∇ el gradiente de `C(w) = A / (1 + exp((w − w50) / s))`
     * respecto a (A, w50, s), que es el orden en el que está guardada la covarianza del ajuste. Con
     * `u = (w − w50) / s`, `g = 1 / (1 + exp(u))` y `dg/du = −g(1 − g)`, término a término:
     * - `∂C/∂A = g`
     * - `∂C/∂w50 = A · dg/du · ∂u/∂w50 = A · (−g(1 − g)) · (−1/s) = A · g(1 − g) / s`
     * - `∂C/∂s = A · dg/du · ∂u/∂s = A · (−g(1 − g)) · (−u/s) = A · g(1 − g) · u / s`
     *
     * Es el mismo vector que la fila del jacobiano de `CurveSolver.normalEquations`, de donde sale
     * la covarianza: si estuviera mal derivado, el ajuste no convergería al golden de docs/04 §6.2.
     * De ahí sale también la coherencia con [sustainableWpmError]: en la velocidad sostenible de un
     * objetivo *t* los dos gradientes son proporcionales, con factor `|C'(w)| = A · g(1 − g) / s`, y
     * la banda vertical es la horizontal multiplicada por la pendiente de la curva
     * (`PsychometricFitTest` lo comprueba).
     *
     * **Es una aproximación de primer orden**, y conviene decirlo entero: linealiza la curva
     * alrededor de la terna ajustada y trata su incertidumbre como gaussiana, cosa que con cinco o
     * diez bloques de seis ítems no es cierta. 🟦 Con pocas observaciones la banda sale **ancha y
     * poco informativa** —en el ejemplo de docs/04 §6.2 son ±0,09 de comprensión dentro de la nube
     * de puntos y la escala entera unos 30 WPM por encima de ella— y esa anchura no se lee como
     * precisión: una banda estrecha dice que el ajuste es estable en esa dirección, no que la
     * comprensión predicha esté medida. Medida solo está la de las sesiones que tienen preguntas.
     *
     * Hay además una zona en la que la banda engaña por estrecha: muy por encima de `w50` el modelo
     * fuerza `C → 0` sea cual sea la terna, así que el gradiente se anula y la banda se cierra sola.
     * Eso no es evidencia —ahí no ha leído nadie— sino la rigidez de la forma funcional, y por eso
     * el gráfico hace bien en no dibujar la curva mucho más allá del rango con observaciones.
     *
     * Nunca pasa de [MAX_PREDICT_ERROR]: la comprensión vive en 0..1, así que una banda más ancha
     * que la escala entera no dice más que «no se sabe». Eso es también lo que sale cuando no hay
     * covarianza que usar —[hasErrorBand] en `false`—, nunca «±0».
     */
    fun predictError(wpm: Double): Double {
        require(wpm.isFinite()) { "el WPM tiene que ser un número: $wpm" }
        val variance = predictVariance(wpm)
        // Misma lectura que en [sustainableWpmError]: una varianza negativa o no finita es «no se
        // sabe», no «±0».
        if (!variance.isFinite() || variance < 0.0) return MAX_PREDICT_ERROR
        return sqrt(variance).coerceAtMost(MAX_PREDICT_ERROR)
    }

    /** `∇ᵀ · Cov · ∇` con el gradiente de la comprensión predicha; la derivación, en [predictError]. */
    private fun predictVariance(wpm: Double): Double {
        val u = (wpm - w50) / slope
        val g = CurveSolver.logistic(u)
        val gg = g * (1.0 - g)
        return varianceOf(doubleArrayOf(g, asymptote * gg / slope, asymptote * gg * u / slope))
    }

    /**
     * Máximo WPM con comprensión predicha ≥ [targetCorrected]: `w50 + s · ln(A / objetivo − 1)`.
     * **0 si el objetivo no baja de la asíntota**: ninguna velocidad lo alcanza, y ese cero no es
     * una velocidad sino la ausencia de una; la interfaz lo tiene que decir así. Y 0 también
     * cuando la fórmula sale negativa —A apenas por encima del objetivo y una transición ancha:
     * con A = 0,81, w50 = 300 y s = 100, `300 + 100 · ln(0,0125)` son −138 WPM—, con la misma
     * lectura: una velocidad negativa tampoco es una velocidad, y guardada y enseñada como
     * «sostenible −138» sería un absurdo.
     */
    fun sustainableWpm(targetCorrected: Double): Double {
        require(targetCorrected.isFinite()) { "el objetivo tiene que ser un número: $targetCorrected" }
        if (targetCorrected >= asymptote) return 0.0
        // Un objetivo en el nivel de azar o por debajo se sostiene a cualquier velocidad; el suelo
        // deja un número finito, que el controlador recorta después a `maxWpm`.
        return (w50 + slope * ln(asymptote / targetCorrected.coerceAtLeast(MIN_TARGET) - 1.0)).coerceAtLeast(0.0)
    }

    /**
     * Error típico —**una** sigma, como [predictError]— de [sustainableWpm], por el método delta
     * sobre la covarianza del ajuste: el «±38» de docs/07 §7.4 y docs/10 §125b. Es 0 cuando el
     * objetivo no se alcanza —no hay velocidad de la que dar el error— y nunca pasa de [MAX_ERROR]:
     * una banda más ancha que la escala entera no dice más que «no se sabe», que es justo lo que
     * devuelve cuando no hay covarianza que usar ([hasErrorBand] en `false`).
     */
    fun sustainableWpmError(targetCorrected: Double): Double {
        require(targetCorrected.isFinite()) { "el objetivo tiene que ser un número: $targetCorrected" }
        if (sustainableWpm(targetCorrected) <= 0.0) return 0.0
        val variance = sustainableWpmVariance(targetCorrected.coerceAtLeast(MIN_TARGET))
        // Una varianza negativa o no finita es una covarianza que no lo es —una matriz casi
        // singular—, y eso es «no se sabe», no «±0».
        return if (variance.isFinite() && variance >= 0.0) sqrt(variance).coerceAtMost(MAX_ERROR) else MAX_ERROR
    }

    /**
     * `∇ᵀ · Cov · ∇`, con el gradiente de la velocidad sostenible respecto a (A, w50, s):
     * `s / (A − t)`, `1` y `ln(A / t − 1)`.
     */
    private fun sustainableWpmVariance(t: Double): Double =
        varianceOf(doubleArrayOf(slope / (asymptote - t), 1.0, ln(asymptote / t - 1.0)))

    /**
     * La forma cuadrática `∇ᵀ · Cov · ∇` sobre la covarianza del ajuste, que es lo único que las dos
     * bandas —la de la velocidad sostenible y la de la curva— tienen en común: cambia el gradiente,
     * no la matriz.
     */
    private fun varianceOf(gradient: DoubleArray): Double {
        var variance = 0.0
        for (i in 0 until Linear3.DIM) {
            for (j in 0 until Linear3.DIM) {
                variance += gradient[i] * covariance[i * Linear3.DIM + j] * gradient[j]
            }
        }
        return variance
    }

    companion object {
        /** Tope de la banda de error, en WPM: el ancho de la escala de velocidades del lector. */
        const val MAX_ERROR = 2000.0

        /**
         * Tope de la banda de la curva ([predictError]): la comprensión va de 0 a 1, así que una
         * banda más ancha que la escala entera no añade nada a «no se sabe».
         */
        const val MAX_PREDICT_ERROR = 1.0

        private const val MIN_TARGET = 1e-6

        /**
         * La curva que `adaptive_state` congela, **sin banda**: un [PsychometricFit] hecho con la
         * terna guardada (docs/03 §2.7), para que quien pinte el dashboard dibuje la curva que de
         * verdad gobierna el entrenamiento —y no otra parecida— sin reimplementar la logística
         * fuera del motor. [AdaptiveState.fittedCurve] es el atajo desde el estado entero.
         *
         * **No trae covarianza, porque no se guarda.** `adaptive_state` tiene `asymptote`, `w50` y
         * `slope` y no la matriz 3 × 3 del ajuste, así que desde el estado persistido la banda de
         * docs/07 §8.1 **no se puede reconstruir**: [hasErrorBand] vale `false`, y [predictError] y
         * [sustainableWpmError] devuelven su tope, que significa «no se sabe». Eso no es una banda
         * y no se dibuja como tal. Para tener banda solo hay un camino, [fit] sobre observaciones,
         * con la salvedad que cuenta [predictError]; guardar la covarianza —seis números, porque es
         * simétrica— dejaría reconstruir las dos cosas, y es un cambio de esquema que nadie ha
         * decidido.
         *
         * **El «±» de la velocidad sostenible sí está guardado**, pero como número y no como
         * matriz: es [AdaptiveState.sustainableWpmError], el que calculó el ajuste de verdad
         * (docs/07 §7.4). Quien lo quiera lo lee de ahí. Pedírselo a esta curva devolvería
         * [MAX_ERROR] y cambiaría un «±38» medido por un «no se sabe» que sí se sabe.
         *
         * @param params la terna guardada.
         * @param observationCount el recuento que guarda el estado, que es el **acumulado del
         *   bucket** y no el de la ventana del ajuste (docs/03 §2.7).
         * @param fitConfidence la confianza que guarda el estado, que sí es la del ajuste. Los dos
         *   se pasan tal cual y ninguno se deduce del otro: en `adaptive_state` no cuentan lo mismo.
         */
        fun curveOnly(
            params: CurveParams,
            observationCount: Int,
            fitConfidence: Double,
        ): PsychometricFit {
            require(observationCount >= 0) { "el recuento de observaciones no es negativo: $observationCount" }
            require(fitConfidence in 0.0..1.0) { "la confianza del ajuste está en 0..1: $fitConfidence" }
            return PsychometricFit(
                params = params,
                observationCount = observationCount,
                fitConfidence = fitConfidence,
                // La misma covarianza que deja una matriz singular: no hay información en ninguna
                // dirección, y las dos bandas salen a su tope.
                covariance = DoubleArray(Linear3.DIM * Linear3.DIM) { Double.POSITIVE_INFINITY },
            )
        }

        /**
         * Ajusta la curva a [observations] desde [prior]. Con `priorWeight = 0` y `recencyHalfLife = null`
         * reproduce el ajuste por mínimos cuadrados del ejemplo de docs/04 §6.2 (`PsychometricFitTest`);
         * con más de `config.window` observaciones se queda con las últimas, y con vida media cada una
         * entra con su peso multiplicado por [recencyFactors].
         */
        fun fit(
            observations: List<Observation>,
            prior: CurveParams,
            config: AdaptiveConfig,
        ): PsychometricFit {
            val window = observations.takeLast(config.window)
            return fitSegment(window, prior, config, countedAs = window.size)
        }

        /**
         * El ajuste sobre [segment] tal cual —sin recortarlo a la ventana—, con el recuento y la
         * confianza de [countedAs] observaciones. [fit] lo llama con la ventana entera y su tamaño;
         * [ChangeDetector], con las observaciones posteriores a un cambio y el tamaño de la ventana
         * de la que salen: el bucket sigue teniendo esas observaciones y la curva sigue gobernando
         * (docs/10 §87b cuenta observaciones, no las que el ajuste decide creer). La covarianza sí
         * cuenta solo las del segmento: olvidar es tener menos información, y la banda lo enseña.
         */
        internal fun fitSegment(
            segment: List<Observation>,
            prior: CurveParams,
            config: AdaptiveConfig,
            countedAs: Int,
        ): PsychometricFit {
            val factors = recencyFactors(segment.size, config.recencyHalfLife)
            val weighted = segment.mapIndexed { i, o -> o.copy(weight = o.weight * factors[i]) }
            val solution = CurveSolver.solve(weighted, prior, config)
            return PsychometricFit(
                params = solution.params,
                observationCount = countedAs,
                fitConfidence = countedAs.toDouble() / (countedAs + config.minObservationsForCurve),
                covariance = covarianceOf(solution, factors.sum(), config),
            )
        }

        /**
         * El factor de cada observación de una ventana de [n] por su edad: `0,5^(edad / halfLife)`,
         * con la edad contada desde la última (0) hacia atrás. Con [halfLife] nulo, todos 1. La suma
         * de los factores es el **número efectivo** de observaciones: cuántas de peso entero
         * equivalen a las que hay, que es lo que los grados de libertad de la covarianza cuentan.
         */
        internal fun recencyFactors(
            n: Int,
            halfLife: Int?,
        ): DoubleArray = DoubleArray(n) { i ->
            if (halfLife == null) 1.0 else HALF.pow((n - 1 - i).toDouble() / halfLife)
        }

        private const val HALF = 0.5

        /**
         * `(JᵀWJ + P)⁻¹ · σ²`, con σ² la varianza por unidad de peso: la de los residuos cuando hay
         * grados de libertad (`n − 3 ≥ 1`, con *n* el número efectivo de observaciones) y nunca por
         * debajo de `config.unitNoiseVariance`, que es lo que un ítem que se acierta o se falla puede
         * dar de sí. Si la matriz es singular —sin prior y con datos degenerados— la covarianza es
         * infinita en esa dirección, y el error sale al tope. Con vida media, `JᵀWJ` lleva los pesos
         * ya reducidos: olvidar lo antiguo es tener menos información, y la banda se ensancha sola.
         */
        private fun covarianceOf(
            solution: CurveSolver.Solution,
            effectiveN: Double,
            config: AdaptiveConfig,
        ): DoubleArray {
            val dof = effectiveN - Linear3.DIM
            val residualVariance = if (dof >= 1.0) solution.weightedResidualSum / dof else 0.0
            val sigma2 = maxOf(residualVariance, config.unitNoiseVariance)
            val inverse = Linear3.invert(solution.normalMatrix)
                ?: return DoubleArray(Linear3.DIM * Linear3.DIM) { Double.POSITIVE_INFINITY }
            return DoubleArray(inverse.size) { inverse[it] * sigma2 }
        }
    }
}
