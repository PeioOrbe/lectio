package app.lectio.engine.strength

import app.lectio.core.model.StrengthExercise

/**
 * Una rep tal como la da el detector del PC, antes de ser una fila (docs/04 §9, encargo §3): sus tres instantes en
 * **micros del vídeo** —el `presentationTimeUs` del fotograma menos el del primero de la grabación (PTS − PTS₀,
 * G776), nunca la hora de llegada por la red, que depende de la Wi-Fi y no de lo que se hizo— y lo que se midió de
 * ella. El PC solo detecta; lo que se decide con esto —la serie, el ejercicio, si se pregunta— lo decide la tableta
 * (G780). Es la entrada de [LiveSegmenter] y [SetSegmentation], que las juntan en series, y de [SetJudge], que juzga
 * cada serie con [ExerciseVerdicts] y [RepCountVerdicts]; la fila que se guarda es `StrengthRepRecord`, que lleva
 * además su serie y su índice.
 *
 * **Toda rep cuenta** (encargo §2): una parcial o una fallida es una rep con sus atributos en falso. Lo que el plano
 * frontal no deja medir es null, nunca adivinado.
 *
 * El constructor rechaza lo que no puede ser una rep —un giro fuera de su inicio y su fin, una confianza fuera de
 * 0..1 o que no es un número—, porque un valor así dentro de una medida no se distingue de una medida (docs/00 P1).
 * Qué hacer con un mensaje del PC que trae algo así lo decide quien lo traduce, antes de llegar aquí.
 */
data class RepObservation(
    val startMicros: Long,
    /** El punto de giro: abajo en banca y sentadilla, arriba en dominadas. */
    val turnMicros: Long,
    val endMicros: Long,
    /** El ejercicio que el detector reconoce en esta rep por la postura; null si no encaja en ninguno. */
    val exercise: StrengthExercise?,
    /** La confianza en [exercise], de 0 a 1. Con [exercise] null no la lee nadie. */
    val exerciseConfidence: Double,
    /** La confianza en que esto fue una rep, de 0 a 1. */
    val confidence: Double,
    /** Sentadilla: cadera bajo la rodilla. Banca: barra al pecho. Dominadas: brazos extendidos. null = sin medir. */
    val bottomReached: Boolean?,
    /** Banca y sentadilla: bloqueo arriba. Dominadas: barbilla sobre la barra. null = sin medir. */
    val topReached: Boolean?,
    /** Con la escala del disco de 20 kg; null sin disco en la barra o sin su diámetro (encargo §3). */
    val meanConcentricVelocityCmPerS: Double?,
    val rangeOfMotionCm: Double?,
) {
    init {
        require(startMicros <= turnMicros && turnMicros <= endMicros) {
            "una rep va de su inicio a su fin pasando por el giro: $startMicros, $turnMicros, $endMicros"
        }
        require(exerciseConfidence in 0.0..1.0) { "la confianza en el ejercicio va de 0 a 1: $exerciseConfidence" }
        require(confidence in 0.0..1.0) { "la confianza en la rep va de 0 a 1: $confidence" }
    }
}
