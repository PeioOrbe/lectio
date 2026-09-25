package app.lectio.data.export

import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord

/**
 * `drills.csv`: una fila por pasada de ejercicio (docs/03 §5; la tabla la trajo la fase 6).
 *
 * **`accuracy` y la tasa de la escalera no son el mismo número, y las dos viajan.** El acierto que
 * se guarda y se enseña es el de todos los ensayos que cuentan; la regla de parada de niveles lee
 * la tasa de los que **mueven** la escalera (G217). En el campo visual la diferencia es grande: uno
 * de cada cuatro ensayos va a la izquierda a propósito y se acierta cerca del azar, así que la
 * pasada ronda el 69 % mientras la escalera va por su 80 %. Por eso hay
 * `staircase_trial_count` y `staircase_correct_count` además de `trial_count` y `correct_count`:
 * quien analice esto tiene que poder calcular las dos y no confundirlas.
 *
 * `threshold_estimate` vacío significa que la pasada no dejó umbral —se paró antes de las
 * reversiones que hacen falta—, y `threshold_censoring` dice si el que hay está tocando un extremo:
 * un umbral censurado no es una medida del lector, es el límite del ejercicio.
 *
 * `seed` y `config_json` están para lo mismo: volver a generar exactamente la misma pasada. Sin los
 * dos, una pasada de hace tres meses no se puede reproducir (regla de `.claude/rules/engine.md`).
 */
object DrillCsv {
    val HEADER = listOf(
        "drill_result_id",
        "session_id",
        "step_index",
        "drill_type",
        "level",
        "seed",
        "word_pool_id",
        "config_json",
        "frame_nanos",
        "display_refresh_hz",
        "device_model",
        "app_version_code",
        "fixation_frames",
        "mask_frames",
        "trial_count",
        "correct_count",
        "accuracy",
        "staircase_trial_count",
        "staircase_correct_count",
        "flagged_count",
        "mean_response_millis",
        "threshold_estimate",
        "threshold_unit",
        "threshold_millis",
        "threshold_censoring",
        "censored_at_hard_end",
        "counted_reversals",
        "stop_reason",
        "timing_valid",
        "power_save_active",
        "eccentricity_deg",
        "eye_distance_method",
        "eye_distance_cm",
        "started_at",
        "completed_at",
    )

    @Suppress("LongMethod")
    fun row(drill: DrillResultRecord): List<String> = CsvRow()
        .text(drill.id)
        .text(drill.sessionId)
        .int(drill.stepIndex)
        .text(drill.drillType.name)
        .int(drill.level)
        .long(drill.seed)
        .text(drill.wordPoolId)
        .text(drill.configJson)
        .long(drill.frameNanos)
        .number(drill.displayRefreshHz.toDouble(), decimals = 2)
        .text(drill.deviceModel)
        .int(drill.appVersionCode)
        .int(drill.fixationFrames)
        .int(drill.maskFrames)
        .int(drill.trialCount)
        .int(drill.correctCount)
        .number(drill.accuracy)
        .int(drill.staircaseTrialCount)
        .int(drill.staircaseCorrectCount)
        .int(drill.flaggedCount)
        .number(drill.meanResponseMillis, decimals = 1)
        .number(drill.thresholdEstimate)
        .text(drill.thresholdUnit)
        .number(drill.thresholdMillis)
        .text(drill.thresholdCensoring)
        .flag(drill.censoredAtHardEnd)
        .int(drill.countedReversals)
        .text(drill.stopReason)
        .flag(drill.timingValid)
        .flag(drill.powerSaveActive)
        .number(drill.eccentricityDeg)
        .text(drill.eyeDistanceMethod?.name)
        .number(drill.eyeDistanceCm, decimals = 1)
        .text(drill.startedAt.toString())
        .text(drill.completedAt.toString())
        .build()

    fun file(drills: List<DrillResultRecord>): String = Csv.file(HEADER, drills.map { row(it) })
}

/**
 * `drill_trials.csv`: cada ensayo, **marcados incluidos** (docs/03 §5).
 *
 * Los marcados van dentro a propósito y no filtrados fuera. `flagged` es el ensayo cuya presentación
 * se desvió de lo pedido —`shown_stimulus_frames` distinto de `planned_stimulus_frames`—, y la fase 6
 * decidió repetirlo; pero lo que se quiso medir y lo que se presentó de verdad son el dato con el que
 * se comprueba que la comprobación exacta funciona. Un fichero que solo trajera los buenos haría
 * imposible saber cuántos hubo.
 *
 * `drives_staircase` es la columna que separa las dos tasas de `drills.csv`: los ensayos que mueven
 * la escalera son un subconjunto de los que cuentan.
 */
object DrillTrialCsv {
    val HEADER = listOf(
        "drill_result_id",
        "trial_index",
        "parameter_value",
        "stimulus",
        "expected",
        "given",
        "is_correct",
        "response_millis",
        "planned_stimulus_frames",
        "shown_stimulus_frames",
        "stimulus_nanos",
        "mask_nanos",
        "flagged",
        "flag_reason",
        "eccentricity_deg",
        "side",
        "drives_staircase",
    )

    fun row(trial: DrillTrialRecord): List<String> = CsvRow()
        .text(trial.drillResultId)
        .int(trial.trialIndex)
        .number(trial.parameterValue)
        .text(trial.stimulus)
        .text(trial.expected)
        .text(trial.given)
        .flag(trial.isCorrect)
        .long(trial.responseMillis)
        .int(trial.plannedStimulusFrames)
        .int(trial.shownStimulusFrames)
        .long(trial.stimulusNanos)
        .long(trial.maskNanos)
        .flag(trial.flagged)
        .text(trial.flagReason)
        .number(trial.eccentricityDeg)
        .text(trial.side)
        .flag(trial.drivesStaircase)
        .build()

    fun file(trials: List<DrillTrialRecord>): String = Csv.file(HEADER, trials.map { row(it) })
}
