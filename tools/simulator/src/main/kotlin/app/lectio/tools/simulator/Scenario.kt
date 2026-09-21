package app.lectio.tools.simulator

import app.lectio.engine.adaptive.CurveParams

/**
 * Cómo se mueve el techo verdadero a lo largo de la simulación (docs/04 §6.5, «deriva lenta del
 * techo»). La deriva mueve `w50` —la velocidad a la que la comprensión cae a la mitad es lo que el
 * entrenamiento cambiaría si cambia algo, y mover `A` o `s` sería otra hipótesis—, pero su tamaño
 * se mide sobre la **velocidad sostenible**, que es la serie que los criterios comparan: el
 * «+15 %» de (c) es el 15 % de la sostenible verdadera, no de `w50`. Como la sostenible es
 * `w50 + s · ln(A / objetivo − 1)`, afín en `w50` con pendiente 1, desplazar `w50` en
 * `fraction · sostenible` la sube justo `fraction` en los tres lectores ([shifted]). Multiplicar
 * `w50` por 1,15, que es lo que se hacía, subía la sostenible un 17 % en el estrecho, un 23 % en
 * el ancho y un 24 % en el de techo bajo: un escalón distinto para cada lector, y en ninguno el
 * del documento.
 */
sealed interface Drift {
    val id: String

    /**
     * La curva con la que se lee [session] (desde 1), a partir de la del perfil. [targetCorrected]
     * es el objetivo con el que se mide la sostenible, y con ella el tamaño de la deriva.
     */
    fun curveAt(
        session: Int,
        base: CurveParams,
        targetCorrected: Double,
    ): CurveParams

    data object None : Drift {
        override val id = "estable"

        override fun curveAt(
            session: Int,
            base: CurveParams,
            targetCorrected: Double,
        ): CurveParams = base
    }

    /**
     * Un escalón: desde [atSession] incluida, la sostenible verdadera vale `(1 + fraction)` veces
     * la de partida. Es el escenario sobre el que se mide el criterio (c): un cambio limpio del
     * que se puede contar el retraso en sesiones. 🟦 Es **más duro** que la «deriva lenta» que el
     * documento describe, y se elige a propósito: con la rampa de [Gradual] —el +15 % en 40
     * sesiones, un 0,375 % por sesión— la banda del 8 % del criterio tapa 21 sesiones de retraso,
     * y el retraso en sesiones `(verdad − estimada) / subida por sesión` convierte cada 1 % de
     * sesgo de la estimación en 2,7 sesiones, así que mide el sesgo de (a) y no la demora. «Menos
     * de 6 sesiones de retraso» solo es una medida de seguimiento sobre un cambio que la banda no
     * tape; la rampa se mide y se informa al lado, para que se vean las dos cifras.
     */
    data class Step(
        val atSession: Int,
        val fraction: Double = DEFAULT_FRACTION,
    ) : Drift {
        init {
            require(atSession >= 1) { "el escalón cae en una sesión de la simulación: $atSession" }
        }

        override val id = "escalon"

        override fun curveAt(
            session: Int,
            base: CurveParams,
            targetCorrected: Double,
        ): CurveParams = if (session >= atSession) shifted(base, targetCorrected, fraction) else base
    }

    /**
     * Una rampa: el mismo `fraction` de la sostenible repartido a partes iguales en [sessions]
     * sesiones desde [fromSession]; la primera de ellas ya lleva un paso y la última, la subida
     * entera. Después se queda arriba. Es la «deriva lenta» del documento; se mide y se informa
     * junto al escalón, sin ser criterio (el porqué, en [Step]).
     */
    data class Gradual(
        val fromSession: Int,
        val sessions: Int,
        val fraction: Double = DEFAULT_FRACTION,
    ) : Drift {
        init {
            require(fromSession >= 1) { "la rampa empieza en una sesión de la simulación: $fromSession" }
            require(sessions >= 1) { "la rampa dura al menos una sesión: $sessions" }
        }

        override val id = "gradual"

        /** La sesión en la que la rampa ha llegado arriba. */
        val endSession: Int get() = fromSession + sessions - 1

        override fun curveAt(
            session: Int,
            base: CurveParams,
            targetCorrected: Double,
        ): CurveParams {
            val steps = (session - fromSession + 1).coerceIn(0, sessions)
            return shifted(base, targetCorrected, fraction * steps / sessions)
        }
    }

    companion object {
        /** El +15 % del criterio (c) de docs/04 §6.5, sobre la sostenible verdadera. */
        const val DEFAULT_FRACTION = 0.15

        /**
         * La curva [base] con `w50` desplazado `fraction · sostenible(base)`: como la sostenible es
         * afín en `w50` con pendiente 1, la nueva vale `(1 + fraction)` veces la de partida.
         */
        fun shifted(
            base: CurveParams,
            targetCorrected: Double,
            fraction: Double,
        ): CurveParams = base.copy(w50 = base.w50 + fraction * TrueCurve.sustainableWpm(base, targetCorrected))
    }
}

/** Un escenario: cuántas sesiones y qué deriva. Los lectores y las semillas los pone la evaluación. */
data class Scenario(
    val drift: Drift,
    val sessions: Int = Scenarios.SESSIONS,
) {
    init {
        require(sessions >= 1) { "un escenario tiene al menos una sesión: $sessions" }
    }

    val id: String get() = drift.id
}

/**
 * Los tres escenarios de la evaluación. 🟦 El escalón cae en la sesión 60: el criterio (a) exige
 * haber convergido en 25, y la meseta —que activa los sondeos— necesita ocho sostenibles más
 * (docs/04 §6.5), así que a la 60 el lazo está en régimen y con sondeos en marcha, que es lo que
 * el criterio (c) tiene que seguir. La rampa empieza ahí también y dura 40 sesiones, las mismas
 * que la ventana de observaciones por defecto: una deriva más lenta que la memoria del ajuste.
 */
object Scenarios {
    /** docs/04 §6.5: 200 sesiones simuladas. */
    const val SESSIONS = 200
    const val STEP_AT = 60
    const val GRADUAL_FROM = 60
    const val GRADUAL_SESSIONS = 40

    val STEADY = Scenario(Drift.None)
    val STEP = Scenario(Drift.Step(STEP_AT))
    val GRADUAL = Scenario(Drift.Gradual(GRADUAL_FROM, GRADUAL_SESSIONS))
}
