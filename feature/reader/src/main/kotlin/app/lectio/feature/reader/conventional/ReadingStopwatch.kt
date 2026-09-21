package app.lectio.feature.reader.conventional

/**
 * El cronómetro del modo 1, que es **la medida** de ese modo (docs/07 §2.4): el tiempo desde que la
 * página está a la vista hasta «he terminado», sin lo pasado en segundo plano (docs/10 §104b).
 *
 * Sin descontarlo, una llamada de cinco minutos en mitad de un trozo de dos se guardaba como 71 WPM
 * de lectura de control, con el timing válido y dentro del análisis (revisión de la fase 4). Va
 * aparte del ViewModel para poder probarlo con un reloj de mentira; el de verdad es `nanoTime`, nunca
 * el reloj de pared (`CLAUDE.md`, regla 4), que un ajuste de hora movería a mitad de la lectura.
 */
internal class ReadingStopwatch(private val now: () -> Long = System::nanoTime) {
    private var startedAt = NOT_SET
    private var awayTotal = 0L
    private var awaySince = NOT_SET

    val started: Boolean get() = startedAt != NOT_SET

    fun start() {
        startedAt = now()
        awayTotal = 0L
        awaySince = NOT_SET
    }

    /** La app deja de verse. Devuelve si cambió algo: una segunda llamada seguida no cuenta dos veces. */
    fun wentAway(): Boolean {
        val changes = started && awaySince == NOT_SET
        if (changes) awaySince = now()
        return changes
    }

    /** La app vuelve a verse: lo que estuvo fuera deja de contar. */
    fun cameBack(): Boolean {
        val changes = awaySince != NOT_SET
        if (changes) {
            awayTotal += now() - awaySince
            awaySince = NOT_SET
        }
        return changes
    }

    /** El tiempo de lectura hasta ahora, en nanosegundos; si ahora mismo está fuera, hasta que se fue. */
    fun activeNanos(): Long {
        val t = now()
        val away = if (awaySince == NOT_SET) 0L else t - awaySince
        return t - startedAt - awayTotal - away
    }

    private companion object {
        const val NOT_SET = Long.MIN_VALUE
    }
}
