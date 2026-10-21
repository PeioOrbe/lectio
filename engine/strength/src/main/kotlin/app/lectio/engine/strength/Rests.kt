package app.lectio.engine.strength

/** Lo que ocupa una serie en el vídeo: del `start` de su primera rep al `end` de la última, en micros del vídeo. */
data class SetSpan(
    val startMicros: Long,
    val endMicros: Long,
) {
    init {
        require(startMicros <= endMicros) { "una serie acaba después de empezar: $startMicros, $endMicros" }
    }
}

/**
 * Los descansos de una sesión (docs/04 §9, encargo §2): del `end` de la última rep de una serie al `start` de la
 * primera de la siguiente. Cambiar discos y salir del plano están dentro del descanso.
 *
 * **No se guardan, se derivan** de dos series consecutivas (G770): guardarlos sería guardar dos veces lo mismo, y dos
 * copias se separan sin que nadie lo note (G309). Este objeto es el que los deriva.
 *
 * Lo que **no** hace: no cuenta el descanso que corre en la pantalla grande —ese lo cuenta la tableta con `nanoTime`
 * desde el instante del vídeo en que se cerró la serie (encargo §3)— ni filtra por ejercicio o por si la serie cuenta,
 * que es cosa de [StrengthTotals.meanRestMicros].
 */
object Rests {
    /**
     * Los `n - 1` descansos entre [spans] tomadas en orden de inicio (y de fin, si empiezan a la vez): el `i`-ésimo
     * va de la serie `i` a la `i + 1`. Una o ninguna serie, ningún descanso. Dos series que se solapan no son dos
     * series de verdad, y se rechazan; dos que se tocan tienen un descanso de 0.
     */
    fun between(spans: List<SetSpan>): List<Long> = spans
        .sortedWith(compareBy<SetSpan> { it.startMicros }.thenBy { it.endMicros })
        .zipWithNext { previous, next ->
            require(next.startMicros >= previous.endMicros) { "dos series se solapan: $previous y $next" }
            next.startMicros - previous.endMicros
        }
}
