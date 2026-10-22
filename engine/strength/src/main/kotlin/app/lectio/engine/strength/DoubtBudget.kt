package app.lectio.engine.strength

/**
 * Dónde se pregunta cada duda de una sesión.
 *
 * @property inRest las que se preguntan en los descansos, en el orden en que salen, hasta el tope congelado.
 * @property atEnd las que pasan del tope y se preguntan al terminar.
 * @property unreliable más dudas que el tope: la sesión es «poco fiable», y la app lo dice (encargo §3).
 */
data class Placement(
    val inRest: Int,
    val atEnd: Int,
    val unreliable: Boolean,
)

/**
 * El tope de preguntas por sesión (encargo §3): las dudas se preguntan en el descanso siguiente hasta
 * `maxRestDoubts` (3 🟦 de fábrica); a partir de ahí la sesión se marca «poco fiable» y el resto se pregunta al
 * terminar. Preguntar sin tope convertiría cada descanso en un formulario, que es justo lo que no se puede hacer
 * entre dos series.
 *
 * Lo que **no** hace: no decide qué es una duda ([SetJudge], con [ExerciseVerdicts], [RepCountVerdicts] y
 * [LoadRules]), y no sabe de las que se vuelven a preguntar al terminar porque la pasada definitiva no pudo casarlas
 * con su serie ([Reconciliation]): cuenta las dudas que le pasan, y si esas entran en la cuenta lo decide quien la
 * llama.
 */
object DoubtBudget {
    fun place(
        doubtCount: Int,
        maxRest: Int,
    ): Placement {
        require(doubtCount >= 0) { "no hay un número negativo de dudas: $doubtCount" }
        require(maxRest >= 0) { "el tope de preguntas en los descansos no es negativo: $maxRest" }
        val inRest = minOf(doubtCount, maxRest)
        return Placement(inRest = inRest, atEnd = doubtCount - inRest, unreliable = doubtCount > maxRest)
    }
}
