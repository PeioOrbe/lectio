package app.lectio.engine.strength

import app.lectio.core.model.StrengthExercise

/**
 * El ejercicio de una serie según sus reps, y si hay que preguntarlo (encargo §3).
 *
 * @property exercise el que gana el voto; null si ninguna rep trae ejercicio o si hay empate arriba. Con empate no
 *   se elige ninguno: un ejercicio elegido por el orden del enum sería un valor inventado (docs/00 P1).
 * @property confidence el apoyo del más votado, de 0 a 1: la suma de las confianzas de sus reps entre **todas** las
 *   reps de la serie. Una rep sin ejercicio no apoya a ninguno, así que rebaja la del que gane. Con empate es la de
 *   cualquiera de los empatados, que es la misma; sin ninguna rep con ejercicio, 0.
 * @property doubtful si se pregunta en el descanso siguiente: sin ejercicio, con empate, o con la confianza por
 *   debajo del umbral congelado.
 */
data class ExerciseVerdict(
    val exercise: StrengthExercise?,
    val confidence: Double,
    val doubtful: Boolean,
)

/**
 * El ejercicio de una serie, por voto de sus reps ponderado por la confianza de cada una en el suyo (encargo §3: el
 * ejercicio se reconoce por la postura, rep a rep). Una serie es de un solo ejercicio; las reps que el detector
 * clasifica de otro, o no clasifica, le quitan confianza al que gana, y con poca se pregunta.
 *
 * Lo que **no** hace: no parte la serie si el ejercicio cambia a mitad —eso lo dice la pausa, [SetSegmentation]—, y
 * no decide las dudas de las reps ([RepCountVerdicts]) ni de la carga ([LoadRules]).
 */
object ExerciseVerdicts {
    /**
     * El veredicto de una serie con [reps], contra el umbral del ejercicio congelado en la sesión
     * (`exerciseDoubtThreshold`, G777). Decide la tableta y no el PC, que solo da su confianza rep a rep (G780).
     *
     * La confianza se compara en doble precisión: en la frontera exacta, el redondeo de la suma puede dejarla un ulp
     * por debajo del umbral, y entonces se pregunta. Preguntar de más cuesta un toque; dar por buena una duda,
     * un dato sucio.
     */
    fun of(
        reps: List<RepObservation>,
        threshold: Double,
    ): ExerciseVerdict {
        require(reps.isNotEmpty()) { "una serie sin reps no tiene ejercicio que votar" }
        require(threshold in 0.0..1.0) { "el umbral de las dudas va de 0 a 1: $threshold" }
        val scores = LinkedHashMap<StrengthExercise, Double>()
        for (rep in reps) {
            val exercise = rep.exercise ?: continue
            scores[exercise] = (scores[exercise] ?: 0.0) + rep.exerciseConfidence
        }
        val best = scores.values.maxOrNull()
            ?: return ExerciseVerdict(exercise = null, confidence = 0.0, doubtful = true)
        val winner = scores.filterValues { it == best }.keys.singleOrNull()
        val confidence = best / reps.size
        return ExerciseVerdict(
            exercise = winner,
            confidence = confidence,
            doubtful = winner == null || confidence < threshold,
        )
    }
}
