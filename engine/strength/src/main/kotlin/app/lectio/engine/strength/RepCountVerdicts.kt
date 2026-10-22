package app.lectio.engine.strength

/**
 * El número de reps de una serie según la confianza de cada una, y si hay que preguntarlo (encargo §3).
 *
 * @property confidence la de la rep menos segura, de 0 a 1: el número es tan fiable como su rep más dudosa.
 * @property doubtful si se pregunta en el descanso siguiente: alguna rep por debajo del umbral congelado.
 */
data class RepCountVerdict(
    val confidence: Double,
    val doubtful: Boolean,
)

/**
 * Si el número de reps de una serie es dudoso (encargo §3): lo es en cuanto **una** rep tiene una confianza por
 * debajo del umbral de las reps congelado en la sesión (`repDoubtThreshold`, G777). Contar es todo o nada —una rep
 * de más o de menos ya es otro número, y el criterio de la fase se mide en reps mal contadas (encargo §5)—, así que la
 * confianza de la serie es la de su rep menos segura y no una media que la diluya.
 *
 * Decide la tableta con lo que detecta el PC (G780). Lo que **no** hace: no sabe de las reps que el detector no vio
 * —una rep perdida no deja ninguna confianza que mirar—, ni decide el ejercicio ([ExerciseVerdicts]) ni la carga
 * ([LoadRules]).
 */
object RepCountVerdicts {
    fun of(
        reps: List<RepObservation>,
        threshold: Double,
    ): RepCountVerdict {
        require(reps.isNotEmpty()) { "una serie sin reps no tiene un número de reps que dudar" }
        require(threshold in 0.0..1.0) { "el umbral de las dudas va de 0 a 1: $threshold" }
        val confidence = reps.minOf { it.confidence }
        return RepCountVerdict(confidence = confidence, doubtful = confidence < threshold)
    }
}
