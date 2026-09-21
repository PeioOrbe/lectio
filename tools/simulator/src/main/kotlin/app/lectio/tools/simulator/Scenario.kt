package app.lectio.tools.simulator

import app.lectio.engine.adaptive.CurveParams

/**
 * Cómo se mueve el techo verdadero a lo largo de la simulación (docs/04 §6.5, «deriva lenta del
 * techo»). La deriva es siempre sobre `w50`: la velocidad a la que la comprensión cae a la mitad
 * es lo que el entrenamiento cambiaría si cambia algo, y mover `A` o `s` sería otra hipótesis.
 */
sealed interface Drift {
    val id: String

    /** La curva con la que se lee [session] (desde 1), a partir de la del perfil. */
    fun curveAt(
        session: Int,
        base: CurveParams,
    ): CurveParams

    data object None : Drift {
        override val id = "estable"

        override fun curveAt(
            session: Int,
            base: CurveParams,
        ): CurveParams = base
    }

    /**
     * Un escalón: desde [atSession] incluida, `w50` vale `(1 + fraction)` veces el de partida. Es
     * el escenario del criterio (c): un cambio limpio del que se puede contar el retraso.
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
        ): CurveParams = if (session >= atSession) base.copy(w50 = base.w50 * (1 + fraction)) else base
    }

    /**
     * Una rampa: el mismo `fraction` repartido a partes iguales en [sessions] sesiones desde
     * [fromSession]; la primera de ellas ya lleva un paso y la última, la subida entera. Después
     * se queda arriba. Es la «deriva lenta» del documento; se mide y se informa, sin ser criterio.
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
        ): CurveParams {
            val steps = (session - fromSession + 1).coerceIn(0, sessions)
            return base.copy(w50 = base.w50 * (1 + fraction * steps / sessions))
        }
    }

    companion object {
        /** El +15 % del criterio (c) de docs/04 §6.5. */
        const val DEFAULT_FRACTION = 0.15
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
