package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.stimulus.AnswerSpec
import app.lectio.engine.drills.stimulus.DrillStimulus
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.engine.drills.trial.TrialTimeline

/**
 * Un ensayo por presentar ([DrillPass.nextTrial]): qué se enseña, durante cuántos fotogramas y qué
 * se pregunta. La pantalla crea su [TrialRun] con [newRun] (fuera del fotograma), precompila el
 * texto del estímulo y de la máscara, presenta, pregunta y devuelve todo con [DrillPass.submit].
 *
 * @property index el índice del ensayo en la pasada, marcados incluidos (`drill_trial.trialIndex`).
 * @property parameterValue el valor de la escalera en las unidades del parámetro: fotogramas,
 *   cifras, grados… (`drill_trial.parameterValue`).
 * @property side y [eccentricityDeg]: solo en el campo visual.
 * @property drivesStaircase si su respuesta mueve la escalera. Los ensayos del campo visual a la
 *   izquierda no: son otra condición, y la escalera es la de la derecha.
 */
data class DrillTrial(
    val index: Int,
    val drillType: DrillType,
    val parameterValue: Double,
    val timeline: TrialTimeline,
    val stimulus: DrillStimulus,
    val answer: AnswerSpec,
    val side: Side?,
    val eccentricityDeg: Double?,
    val drivesStaircase: Boolean,
) {
    /** La descripción que se guarda en `drill_trial.stimulus`. */
    val description: String get() = stimulus.description

    /** El ensayo en marcha, uno nuevo cada vez. Se construye fuera del fotograma. */
    fun newRun(): TrialRun = TrialRun(timeline)

    /** Si [given] es la respuesta correcta; ver [AnswerSpec.isCorrect]. */
    fun isCorrect(given: String?): Boolean = answer.isCorrect(given)
}
