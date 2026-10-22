package app.lectio.engine.strength

import app.lectio.core.model.StrengthDefinitions

/**
 * El 1RM **estimado** de una serie: lo que la fórmula dice que se levantaría una vez con la carga y las reps de esa
 * serie (encargo §3). Es una estimación 🟦 y nunca una medida: el panel lo enseña siempre con «estimado» y con su
 * fórmula, que la sesión congela (`StrengthConfigSnapshot.oneRmFormulaId`) como se congela la de la velocidad
 * efectiva. Cambiar de fórmula es estrenar otro identificador, nunca reescribir uno.
 *
 * Lo que **no** hace: no elige la serie —eso es [StrengthTotals.bestSet], o quien llama— ni dice nada de una serie
 * con la carga sin medir, que no tiene 1RM que estimar.
 */
object OneRepMax {
    /**
     * El 1RM de [loadKg] levantado [reps] veces con la fórmula [formulaId], o null si no se puede estimar.
     *
     * [StrengthDefinitions.EPLEY_V1] (G774): con 1 rep, la propia carga —la serie ya es un 1RM—; de 2 a 12,
     * `carga · (1 + reps / 30)`; fuera de 1..12, null, porque no se extrapola. Un identificador que el motor no conoce,
     * o una carga negativa o que no es un número, también null: un número inventado se leería como una estimación.
     */
    fun estimate(
        formulaId: String,
        loadKg: Double,
        reps: Int,
    ): Double? = when {
        formulaId != StrengthDefinitions.EPLEY_V1 -> null
        !loadKg.isFinite() || loadKg < 0.0 -> null
        reps !in EPLEY_REPS -> null
        reps == 1 -> loadKg
        else -> loadKg * (1 + reps / EPLEY_DIVISOR)
    }

    /** Las reps en las que Epley estima; fuera, no se extrapola (G774) 🟦. */
    private val EPLEY_REPS = 1..12

    /** El 30 de Epley: cada rep suma un trigésimo de la carga. */
    private const val EPLEY_DIVISOR = 30.0
}
