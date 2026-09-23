package app.lectio.domain

import app.lectio.core.model.BlockRecord
import app.lectio.core.model.DrillResultRecord
import app.lectio.core.model.DrillTrialRecord
import app.lectio.core.model.EyeDistanceMethod
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.engine.drills.DrillPassResult
import app.lectio.engine.drills.DrillTrialRecord as EngineTrial
import java.time.Clock
import java.time.Instant

/**
 * Una pasada terminada, con lo que el motor no sabe: cuándo empezó en el reloj de pared, cuánto duró
 * en el monotónico, en qué máquina se midió y, si es un paso de una sesión con plan, cuál.
 *
 * @property activeNanos de «Empezar» al último ensayo, con `System.nanoTime`: lo que dura el paso.
 */
data class FinishedDrillRun(
    val pass: DrillPassResult,
    val startedAt: Instant,
    val activeNanos: Long,
    val device: DeviceContext,
    val sessionId: String? = null,
    val stepIndex: Int? = null,
) {
    init {
        require((sessionId == null) == (stepIndex == null)) { "la sesión y el paso van juntos, o ninguno" }
        require(activeNanos >= 0) { "duración negativa: $activeNanos" }
    }
}

/**
 * Graba una pasada de un ejercicio de una vez al terminarla (docs/fase-6-diseno.md §2.1 y §6): el
 * [DrillPassResult] del motor pasa a `drill_result` y `drill_trial` con el dispositivo, la versión, la
 * distancia ojo-pantalla y su método; y, si es un paso de una sesión con plan, su fragmento y el paso
 * `DONE` van en la misma transacción ([DrillRepository.saveRun]). Un ejercicio interrumpido no llega
 * aquí: no deja nada y se repite entero.
 *
 * El paso se lee de [sessions] para copiarlo `DONE` con su resultado: el plan lo escribió el dominio
 * (tipo, modo, ejercicio), y aquí solo se le añade lo medido.
 *
 * **Los aciertos, como dice el contrato** (docs/fase-6-diseno.md §2.1, `SessionWriteRules.requireDrillRun`):
 * `correctCount` son los aciertos de todos los ensayos no marcados, y `accuracy`, `correctCount / (trialCount
 * − flaggedCount)`. El motor cuenta solo los que mueven la escalera, y en el campo visual eso deja fuera los
 * de la izquierda, que son otra condición (docs/10 §117b): su `DrillPassResult.correctCount` no pasaría la
 * regla en cuanto se acertara uno de ellos. Aquí se cuentan de las filas de los ensayos, que llevan su lado,
 * y quien quiera la tasa de la escalera sola la saca de ellas.
 */
class RecordDrillRun(
    private val drills: DrillRepository,
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    /**
     * La pasada guardada, o null si era un paso que ya no estaba pendiente: la app murió después de
     * guardarlo y se repitió, y guardarlo otra vez dejaría dos resultados de un solo ejercicio.
     */
    suspend operator fun invoke(run: FinishedDrillRun): DrillResultRecord? {
        val completedAt = clock.instant()
        val result = resultRecord(ids.newId(), run, completedAt)
        val trials = run.pass.trials.map { it.toRecord(result.id) }
        val sessionId = run.sessionId ?: return result.takeIf { drills.saveRun(result, trials) }
        val stepIndex = checkNotNull(run.stepIndex)
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) {
            "el paso $stepIndex de $sessionId no existe"
        }
        require(step.drillType == run.pass.drillType) {
            "el paso $stepIndex de $sessionId es de ${step.drillType}, no de ${run.pass.drillType}"
        }
        val block = blockRecord(ids.newId(), step, run, completedAt, sessions.blocksOf(sessionId).size)
        return result.takeIf { drills.saveRun(result, trials, block, done(step, run, completedAt)) }
    }

    private fun resultRecord(
        id: String,
        run: FinishedDrillRun,
        completedAt: Instant,
    ): DrillResultRecord {
        val pass = run.pass
        return DrillResultRecord(
            id = id,
            sessionId = run.sessionId,
            stepIndex = run.stepIndex,
            drillType = pass.drillType,
            level = pass.level,
            seed = pass.seed,
            wordPoolId = pass.wordPoolId,
            configJson = pass.configJson,
            frameNanos = pass.frameNanos,
            displayRefreshHz = run.device.displayRefreshHz,
            deviceModel = run.device.deviceModel,
            appVersionCode = run.device.appVersionCode,
            fixationFrames = pass.fixationFrames,
            maskFrames = pass.maskFrames,
            trialCount = pass.trialCount,
            correctCount = counted(pass).count { it.isCorrect },
            flaggedCount = pass.flaggedCount,
            meanResponseMillis = pass.meanResponseMillis,
            thresholdEstimate = pass.thresholdEstimate,
            thresholdUnit = pass.thresholdUnit,
            thresholdMillis = pass.thresholdMillis,
            thresholdCensoring = pass.threshold.censoring.name,
            censoredAtHardEnd = pass.threshold.censoredAtHardEnd,
            countedReversals = pass.threshold.countedReversals,
            stopReason = pass.stopReason.name,
            accuracy = accuracyOf(pass),
            timingValid = pass.timingValid,
            eccentricityDeg = pass.eccentricityDeg,
            // en la fase 6 la distancia solo se introduce a mano (docs/10 §115); la cámara, en la 10
            eyeDistanceMethod = pass.eyeDistanceCm?.let { EyeDistanceMethod.USER_ENTERED },
            eyeDistanceCm = pass.eyeDistanceCm,
            startedAt = run.startedAt,
            completedAt = completedAt,
        )
    }

    /**
     * El fragmento del paso: un ejercicio no lee palabras, así que los recuentos de lectura van a cero
     * y el pasaje a -1 (ninguna palabra), como un bloque que solo mostró una pausa. Sus ítems son los
     * ensayos presentados, y su validez, la del periodo de fotograma de la pasada; el detalle del timing
     * está en `drill_trial`, no aquí.
     */
    private fun blockRecord(
        id: String,
        step: SessionStepRecord,
        run: FinishedDrillRun,
        completedAt: Instant,
        orderIndex: Int,
    ) = BlockRecord(
        id = id,
        sessionId = step.sessionId,
        orderIndex = orderIndex,
        kind = step.kind,
        mode = step.mode,
        startedAt = run.startedAt,
        endedAt = completedAt,
        nominalWpm = 0,
        achievedWpm = 0.0,
        wordsPresented = 0,
        charsPresented = 0,
        syllablesPresented = 0,
        itemsPresented = run.pass.trialCount,
        activeMillis = run.activeNanos / NANOS_PER_MILLI,
        nominalMillis = 0L,
        backtrackCount = 0,
        timingErrorMeanNanos = 0L,
        timingJitterP95Nanos = 0L,
        timingValid = run.pass.timingValid,
        timingErrorSignedNanos = 0L,
        timingEventCount = 0,
        comprehension = null,
        comprehensionCorrected = null,
        accuracy = accuracyOf(run.pass),
        startWordIndex = NO_WORD,
        endWordIndex = NO_WORD,
        stepIndex = step.stepIndex,
    )

    /**
     * El paso hecho con lo medido. Queda fuera del análisis lo que la regla de niveles tampoco cuenta
     * —el periodo de fotograma no era el declarado, o la pasada se paró por ensayos marcados— y lo
     * medido con el ahorro de batería activo (docs/10 §106d), como una lectura.
     */
    private fun done(
        step: SessionStepRecord,
        run: FinishedDrillRun,
        completedAt: Instant,
    ): SessionStepRecord = step.copy(
        status = StepStatus.DONE,
        startedAt = run.startedAt,
        completedAt = completedAt,
        completed = true,
        activeMillis = run.activeNanos / NANOS_PER_MILLI,
        timingValid = run.pass.timingValid,
        excludedFromAnalysis = !run.pass.levelOutcome().counts || run.device.powerSaveActive,
        accuracy = accuracyOf(run.pass),
    )

    private fun EngineTrial.toRecord(resultId: String) = DrillTrialRecord(
        drillResultId = resultId,
        trialIndex = trialIndex,
        parameterValue = parameterValue,
        stimulus = stimulus,
        expected = expected,
        given = given,
        isCorrect = isCorrect,
        responseMillis = responseMillis,
        plannedStimulusFrames = plannedStimulusFrames,
        shownStimulusFrames = shownStimulusFrames,
        stimulusNanos = stimulusNanos,
        maskNanos = maskNanos,
        flagged = flagged,
        flagReason = flagReason,
        eccentricityDeg = eccentricityDeg,
        side = side,
    )

    companion object {
        private const val NANOS_PER_MILLI = 1_000_000L

        /** Los ensayos que cuentan según el contrato: los no marcados, de los dos lados. */
        fun counted(pass: DrillPassResult): List<EngineTrial> = pass.trials.filter { !it.flagged }

        /** `correctCount / (trialCount − flaggedCount)`, 0 sin ninguno que cuente (docs/fase-6-diseno.md §2.1). */
        fun accuracyOf(pass: DrillPassResult): Double {
            val counted = counted(pass)
            return if (counted.isEmpty()) 0.0 else counted.count { it.isCorrect }.toDouble() / counted.size
        }

        /** Un fragmento que no cubre ninguna palabra (`RecordBlock`). */
        private const val NO_WORD = -1
    }
}
