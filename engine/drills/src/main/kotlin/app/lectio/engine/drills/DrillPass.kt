package app.lectio.engine.drills

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.ColumnLevel
import app.lectio.engine.drills.levels.VisualFieldLevel
import app.lectio.engine.drills.staircase.DrillStaircase
import app.lectio.engine.drills.staircase.ParameterUnit
import app.lectio.engine.drills.staircase.StaircaseParams
import app.lectio.engine.drills.stimulus.FieldLayout
import app.lectio.engine.drills.stimulus.StimulusGenerator
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.drills.trial.TrialTimeline
import app.lectio.engine.drills.trial.TrialTiming
import app.lectio.engine.scheduling.FramePeriodCheck

/**
 * Una pasada de un ejercicio: la escalera, los ensayos y su resultado (docs/04 §8). La pantalla la
 * conduce así, sin que el motor sepa nada de la interfaz:
 *
 * ```
 * val pass = DrillPass(config, seed, words, frameNanos)
 * while (true) {
 *     val trial = pass.nextTrial() ?: break          // null: la pasada terminó
 *     val run = trial.newRun()                       // fuera del fotograma
 *     // bucle de withFrameNanos: run.onFrame(t) → 0 fijación, 1… estímulos, máscara, -1 fin
 *     // pregunta; al responder: run.responseMillis(System.nanoTime())
 *     pass.submit(trial, run.evaluate(), given, responseMillis)
 * }
 * val result = pass.result()                          // se graba todo de una vez
 * ```
 *
 * Un ensayo marcado ([TrialTiming.flagged]) no mueve la escalera y el siguiente se presenta en el
 * mismo valor con otro estímulo (el sorteo depende del índice del ensayo). La pasada termina por la
 * escalera (ensayos o reversiones), por demasiados marcados, o porque la pantalla la para ([stop]):
 * el tiempo máximo de un bloque lo impone la pantalla, no el motor.
 *
 * El campo visual necesita `config.geometry`. Su escalera es la de la derecha: el tope es la
 * excentricidad máxima que cabe a la derecha y el suelo, la mínima a la que la sonda no pisa el
 * centro. Uno de cada `config.leftTrialEvery` ensayos va a la izquierda, a la misma excentricidad si
 * cabe o a la máxima que cabe, y no mueve la escalera; si a la izquierda no cabe nada, todos van a
 * la derecha.
 *
 * @param seed la semilla de la pasada (`drill_result.seed`); los estímulos se sortean con
 *   `SplitMix64Random`, nunca con el `Random` por defecto.
 * @param words las palabras, con su identificador (`drill_result.wordPoolId`).
 * @param frameNanos el periodo declarado del display.
 */
class DrillPass(
    val config: DrillConfig,
    val seed: Long,
    val words: WordPool,
    val frameNanos: Long,
) {
    private val fieldLevel = config.levelParams as? VisualFieldLevel
    private val geometry = config.geometry

    /** Los parámetros de la escalera ya convertidos a este display (el tope real, entre otros). */
    val staircaseParams: StaircaseParams
    private val staircase: DrillStaircase
    private val generator: StimulusGenerator

    /** La excentricidad más alta de la rejilla que cabe a la izquierda; null si no cabe ninguna. */
    private val leftCeiling: Double?

    init {
        require(frameNanos > 0) { "periodo de fotograma no positivo: $frameNanos" }
        require(config.generatorVersion == DrillConfig.GENERATOR_VERSION) {
            "estos generadores son de la versión ${DrillConfig.GENERATOR_VERSION}, no ${config.generatorVersion}"
        }
        staircaseParams = paramsFor(config, frameNanos)
        staircase = DrillStaircase(staircaseParams)
        generator = StimulusGenerator.of(config.drillType, config.levelParams, words, frameNanos, geometry)
        leftCeiling = if (fieldLevel != null && geometry != null) {
            val fits = geometry.maxEccentricityDeg(Side.LEFT, fieldLevel.maxWordLength)
            val index = staircaseParams.indexOf(fits).let {
                if (staircaseParams.valueAt(it) > fits) it - 1 else it
            }
            if (index >= 0 && staircaseParams.valueAt(index) <= fits) staircaseParams.valueAt(index) else null
        } else {
            null
        }
    }

    private val trialRecords = ArrayList<DrillTrialRecord>()
    private val fixationIntervals = ArrayList<Long>()
    private var pending: DrillTrial? = null
    private var flagged = 0

    /** Por qué terminó la pasada; null mientras sigue. */
    var stopReason: StopReason? = null
        private set

    val isFinished: Boolean get() = stopReason != null

    /** Los ensayos ya respondidos, en orden. */
    val records: List<DrillTrialRecord> get() = trialRecords.toList()

    /** El valor que presentaría ahora la escalera, en las unidades del parámetro. */
    val currentValue: Double get() = staircase.value

    /**
     * En el campo visual, hasta cuántos grados caben a la derecha: lo que la pantalla dice antes de
     * empezar (docs/04 §8.1). Null en los demás ejercicios.
     */
    val maxEccentricityDeg: Double? get() = if (fieldLevel != null) staircaseParams.ceiling else null

    /**
     * El siguiente ensayo, o null si la pasada terminó. Hasta que se responde con [submit], devuelve
     * el mismo.
     */
    fun nextTrial(): DrillTrial? {
        if (stopReason == null && pending == null) pending = drawTrial()
        return pending
    }

    /** Sortea el ensayo siguiente: su lado, su valor y su estímulo. */
    private fun drawTrial(): DrillTrial {
        val index = trialRecords.size
        val side = sideOf(index)
        val parameter = if (side == Side.LEFT) minOf(staircase.value, checkNotNull(leftCeiling)) else staircase.value
        val generated = generator.generate(parameter, side, SeededDraws.forTrial(seed, index), agreesOf(index))
        val timeline = TrialTimeline.of(frameNanos, config.fixationMillis, generated.stimulusFrames, config.maskMillis)
        return DrillTrial(
            index = index,
            drillType = config.drillType,
            parameterValue = parameter,
            timeline = timeline,
            stimulus = generated.stimulus,
            answer = generated.answer,
            side = generated.side,
            eccentricityDeg = generated.eccentricityDeg,
            drivesStaircase = side != Side.LEFT,
        )
    }

    /**
     * La respuesta al ensayo [trial]: lo que midió su [TrialTiming], lo que se respondió ([given];
     * null si no hubo respuesta) y el tiempo de respuesta en milisegundos (con `nanoTime`, desde el
     * final de la máscara; 0 si el ensayo se abandonó). Devuelve la fila de `drill_trial`.
     */
    fun submit(
        trial: DrillTrial,
        timing: TrialTiming,
        given: String?,
        responseMillis: Long,
    ): DrillTrialRecord {
        check(trial === pending) { "se responde a un ensayo que no es el pendiente (${trial.index})" }
        require(responseMillis >= 0) { "tiempo de respuesta negativo: $responseMillis" }
        val correct = trial.isCorrect(given)
        val record = DrillTrialRecord(
            trialIndex = trial.index,
            parameterValue = trial.parameterValue,
            stimulus = trial.description,
            expected = trial.answer.expected,
            given = given,
            isCorrect = correct,
            responseMillis = responseMillis,
            plannedStimulusFrames = timing.plannedStimulusFrames,
            shownStimulusFrames = timing.shownStimulusFrames,
            stimulusNanos = timing.stimulusNanos,
            maskNanos = timing.maskNanos,
            flagged = timing.flagged,
            flagReason = timing.flagReason,
            eccentricityDeg = trial.eccentricityDeg,
            side = trial.side?.name,
            drivesStaircase = trial.drivesStaircase,
        )
        trialRecords += record
        fixationIntervals += timing.fixationIntervalsNanos
        pending = null
        if (timing.flagged) {
            flagged++
        } else if (trial.drivesStaircase) {
            staircase.record(correct)
        }
        stopReason = when {
            staircase.trialCount >= staircaseParams.maxTrials -> StopReason.MAX_TRIALS
            staircase.reversalCount >= staircaseParams.maxReversals -> StopReason.MAX_REVERSALS
            timing.flagged && flagged >= config.staircase.maxFlaggedTrials -> StopReason.TOO_MANY_FLAGGED
            else -> null
        }
        return record
    }

    /** La pantalla para la pasada (tiempo máximo, o quien entrena). El ensayo pendiente se descarta. */
    fun stop() {
        if (stopReason == null) stopReason = StopReason.STOPPED_EARLY
        pending = null
    }

    /** El resultado, con todos los ensayos. Si la pasada no había terminado, la da por parada. */
    fun result(): DrillPassResult {
        stop()
        // cuentan todos los ensayos no marcados, de los dos lados (docs/03 §2.4): la izquierda
        // del campo visual no mueve la escalera, pero sus aciertos son aciertos de la pasada
        val counted = trialRecords.filter { !it.flagged }
        val correct = counted.count { it.isCorrect }
        // …y de ellos, los que mueven la escalera: su tasa es la que lee la regla de parada de niveles,
        // porque el 70 % está calibrado contra una escalera que converge al 80 % (docs/04 §8)
        val driving = counted.filter { it.drivesStaircase }
        val answered = counted.filter { it.given != null }
        val estimate = staircase.estimate()
        val framesUnit = config.staircase.unit == ParameterUnit.FRAMES
        val threshold = DrillThreshold(
            value = estimate.value,
            unit = config.staircase.unit,
            millis = estimate.value?.takeIf { framesUnit }?.let { TrialTimeline.millisOf(it, frameNanos) },
            censoring = estimate.censoring,
            censoredAtHardEnd = estimate.censoredAtHardEnd,
            countedReversals = estimate.countedReversals,
        )
        val period = FramePeriodCheck.evaluate(
            fixationIntervals,
            frameNanos,
            config.framePeriodTolerance,
            config.minFrameIntervals,
        )
        return DrillPassResult(
            drillType = config.drillType,
            level = config.level,
            seed = seed,
            wordPoolId = StimulusGenerator.poolIdOf(config.drillType, words),
            configJson = config.toJson(),
            frameNanos = frameNanos,
            fixationFrames = TrialTimeline.framesFor(config.fixationMillis.toDouble(), frameNanos),
            maskFrames = TrialTimeline.framesFor(config.maskMillis.toDouble(), frameNanos),
            trialCount = trialRecords.size,
            correctCount = correct,
            staircaseTrialCount = driving.size,
            staircaseCorrectCount = driving.count { it.isCorrect },
            flaggedCount = flagged,
            meanResponseMillis = if (answered.isEmpty()) 0.0 else answered.map { it.responseMillis }.average(),
            threshold = threshold,
            accuracy = if (counted.isEmpty()) 0.0 else correct.toDouble() / counted.size,
            timingValid = period.valid,
            framePeriod = period,
            eccentricityDeg = eccentricity(),
            eyeDistanceCm = geometry?.eyeDistanceCm?.takeIf { usesGeometry() },
            stopReason = checkNotNull(stopReason),
            trials = trialRecords.toList(),
            reachesAdvance = config.reachesAdvance(threshold),
        )
    }

    private fun usesGeometry(): Boolean =
        config.drillType == DrillType.VISUAL_FIELD || config.drillType == DrillType.COLUMN_SWITCH

    private fun eccentricity(): Double? {
        val g = geometry ?: return null
        return when (val level = config.levelParams) {
            is VisualFieldLevel -> staircaseParams.ceiling
            is ColumnLevel -> g.subtendedDegrees(level.separationFraction * (g.widthPx - 2 * g.marginPx))
            else -> null
        }
    }

    /**
     * El lado del ensayo [index] en el campo visual: en cada tanda de `leftTrialEvery` ensayos, uno
     * a la izquierda en una posición sorteada con la semilla de la pasada (tres de cada cuatro a la
     * derecha, docs/10 §117b 🟦). Null fuera del campo visual.
     */
    private fun sideOf(index: Int): Side? = when {
        fieldLevel == null -> null
        leftCeiling == null -> Side.RIGHT
        else -> {
            val every = config.leftTrialEvery
            val leftSlot = SeededDraws(SeededDraws.trialSeed(seed xor SIDE_SALT, index / every)).nextInt(every)
            if (index % every == leftSlot) Side.LEFT else Side.RIGHT
        }
    }

    /**
     * En la concordancia, si el ensayo [index] concuerda: en cada tanda de [AGREEMENT_BATCH] ensayos,
     * la mitad sí y la mitad no, en un orden sorteado con la semilla de la pasada y el número de la
     * tanda (docs/04 §8.2). Así responder siempre lo mismo da el 50 % y no arrastra la escalera. Un
     * ensayo marcado se repite con el índice siguiente, que puede ser de otro tipo: la tanda queda
     * descompensada en uno, y la siguiente vuelve a estar equilibrada. Null fuera de la concordancia.
     */
    private fun agreesOf(index: Int): Boolean? {
        if (config.drillType != DrillType.AGREEMENT) return null
        val order = SeededDraws(SeededDraws.trialSeed(seed xor AGREEMENT_SALT, index / AGREEMENT_BATCH))
            .shuffled(List(AGREEMENT_BATCH) { it < AGREEMENT_BATCH / 2 })
        return order[index % AGREEMENT_BATCH]
    }

    companion object {
        /** Separa el sorteo de los lados del de los estímulos, que usan la misma semilla. */
        private const val SIDE_SALT = 0x5D1E_5A17_0000_0001L

        /** Separa el orden de cada tanda de la concordancia de los demás sorteos. */
        private const val AGREEMENT_SALT = 0x0C0C_0D0A_0000_0002L

        /** Los ensayos de una tanda de la concordancia: dos concuerdan y dos no. */
        const val AGREEMENT_BATCH = 4

        /** Un periodo cualquiera: los grados no dependen del display. */
        private const val ANY_FRAME_NANOS = 16_666_666L

        /**
         * En el campo visual, las excentricidades que puede presentar la escalera en la pantalla de
         * `config.geometry`, del suelo al tope de su rejilla: lo que la pantalla dice antes de
         * empezar. Null si no cabe ni el suelo —la pantalla es demasiado estrecha para el nivel— o
         * si el ejercicio no es el campo visual. Con null, [DrillPass] no se puede construir.
         */
        fun eccentricityRange(config: DrillConfig): ClosedFloatingPointRange<Double>? {
            if (config.levelParams !is VisualFieldLevel || config.geometry == null) return null
            return runCatching { paramsFor(config, ANY_FRAME_NANOS) }.getOrNull()?.let { it.floor..it.ceiling }
        }

        /**
         * La escalera de [config] en un display de [frameNanos]; en el campo visual, estrechada a lo
         * que cabe en la pantalla: el tope, la excentricidad máxima a la derecha; el suelo, la mínima
         * a la que la sonda no pisa el centro.
         */
        private fun paramsFor(
            config: DrillConfig,
            frameNanos: Long,
        ): StaircaseParams {
            val level = config.levelParams as? VisualFieldLevel
                ?: return config.staircase.toParams(frameNanos, config.targetAccuracy)
            val geometry = requireNotNull(config.geometry) { "el campo visual necesita la geometría de la pantalla" }
            return config.staircase.toParams(
                frameNanos = frameNanos,
                target = config.targetAccuracy,
                ceilingLimit = geometry.maxEccentricityDeg(Side.RIGHT, level.maxWordLength),
                floorLimit = FieldLayout.minEccentricityDeg(level, geometry),
            )
        }
    }
}
