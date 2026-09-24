package app.lectio.engine.adaptive

/**
 * Capa MICRO: la escalera ponderada arriba-abajo de Kaernbach (1991) dentro de la sesión
 * (docs/04 §6.1). Converge a la tasa de acierto que se le pida eligiendo la razón entre pasos:
 * `pasoArriba / pasoAbajo = (1 − p) / p`. Con p = 0,85, un fallo baja unas 5,7 veces lo que sube un
 * acierto, y esa asimetría es la que la asienta donde la tasa vale 0,85.
 *
 * **El ensayo es la pregunta, no el bloque.** Si «subir» fuera «comprensión del bloque ≥ 0,85»,
 * con seis preguntas eso exigiría seis de seis y la escalera se asentaría en el 97 % por pregunta.
 * Por eso cada pregunta cuenta: un acierto aporta `+s·(1 − p)`, un fallo `−s·p`, y la suma se
 * normaliza para que un bloque perfecto suba exactamente `s`. La deriva esperada es nula cuando la
 * tasa de acierto vale *p*.
 *
 * Es un objeto **mutable y de una sesión**: su historia son las reversiones, y no se guarda. La
 * escalera no fija el WPM de la sesión siguiente por sí sola; solo aporta observaciones a la capa
 * meso, porque con dos o tres preguntas por bloque el ruido es enorme.
 *
 * @param targetItemAccuracy tasa de acierto **bruta** por pregunta a la que debe converger. Los
 *   umbrales se configuran en escala bruta (docs/10 §175a), así que el objetivo entra tal cual:
 *   0,85 es 0,85. La escalera no convierte nada, porque trabaja pregunta a pregunta y ahí la tasa
 *   ya es bruta.
 */
class ComprehensionStaircase(
    private val targetItemAccuracy: Double,
    private val config: StaircaseConfig = StaircaseConfig(),
) {
    init {
        require(targetItemAccuracy > 0.0 && targetItemAccuracy < 1.0) {
            "la tasa objetivo tiene que estar en (0, 1): $targetItemAccuracy"
        }
    }

    /** El paso vigente: empieza en `stepWpm` y se reduce cada dos reversiones. */
    var currentStep: Double = config.stepWpm
        private set

    /** Cambios de dirección hasta ahora. */
    var reversalCount: Int = 0
        private set

    private var lastDirection = 0
    private val reversalWpms = mutableListOf<Double>()

    /**
     * El WPM del bloque siguiente. [correctWeight] y [totalWeight] son la suma ponderada
     * (docs/06 §6) de aciertos y de preguntas del bloque, **sin la pregunta trampa**.
     */
    fun next(
        currentWpm: Double,
        correctWeight: Double,
        totalWeight: Double,
    ): Double {
        require(totalWeight > 0.0) { "un bloque sin preguntas no es un ensayo: $totalWeight" }
        require(correctWeight in 0.0..totalWeight) { "aciertos fuera de rango: $correctWeight de $totalWeight" }
        val p = targetItemAccuracy
        val delta = currentStep * (correctWeight - p * totalWeight) / (totalWeight * (1 - p))
        val dir = if (delta >= 0) +1 else -1
        if (lastDirection != 0 && dir != lastDirection) {
            reversalCount++
            reversalWpms += currentWpm
            if (reversalCount % 2 == 0) currentStep = (currentStep * config.decay).coerceAtLeast(config.minStep)
        }
        lastDirection = dir
        return currentWpm + delta
    }

    /**
     * Umbral estimado: media de las últimas reversiones, descartadas las dos primeras, que son las
     * de la aproximación desde el punto de partida. `null` hasta que haya cuatro que promediar.
     */
    fun threshold(): Double? = reversalWpms.drop(WARMUP_REVERSALS).takeIf {
        it.size >= MIN_REVERSALS_FOR_THRESHOLD
    }?.average()

    private companion object {
        const val WARMUP_REVERSALS = 2
        const val MIN_REVERSALS_FOR_THRESHOLD = 4
    }
}
