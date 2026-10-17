package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthExercise
import app.lectio.core.model.StrengthSetRecord

/**
 * Lo que la tableta decide de una serie al cerrarla ([SetJudge]): su fila, con cada campo y su origen, y las dudas del
 * detector que hay que preguntar, en el orden en que se preguntan.
 */
data class SetJudgement(
    val set: StrengthSetRecord,
    val doubts: List<DoubtDraft>,
)

/**
 * Una duda del detector sin fila todavía: la fila —su id, su momento, cuándo se enseñó…— la escribe `:domain`, que es
 * quien sabe si cabe en el tope de la sesión ([DoubtBudget], G759).
 *
 * El constructor rechaza lo que no puede ser una duda del detector, por lo mismo que [RepObservation]: una confianza
 * fuera de 0..1, lo detectado fuera de su forma canónica, «no era una serie» como propuesta, y razones de carga en una
 * duda que no es de la carga o una duda de la carga sin ellas.
 *
 * @property confidence la del detector en lo que detectó: la del veredicto en el ejercicio y en las reps, y la de la
 *   lectura en la carga; null en una carga sin lectura.
 * @property detected lo detectado, en su forma canónica ([StrengthDoubtValues]), para proponerlo al preguntar; null
 *   si no hay nada que proponer: un ejercicio sin ganador, o una carga sin lectura o con los dos lados distintos.
 *   Nunca `NONE`: el detector no propone «no era una serie», que solo lo dice el usuario.
 * @property loadReasons por qué es dudosa la carga ([LoadVerdict.Doubtful.reasons]), para decirlo al preguntar. Solo
 *   en las de la carga, y no se guarda: la fila guarda lo detectado y lo respondido.
 */
data class DoubtDraft(
    val kind: DoubtKind,
    val confidence: Double?,
    val detected: String?,
    val loadReasons: Set<LoadDoubt>,
) {
    init {
        require(confidence == null || confidence in 0.0..1.0) { "la confianza de una duda va de 0 a 1: $confidence" }
        require(detected == null || StrengthDoubtValues.isCanonical(kind, detected)) {
            "lo detectado va en su forma canónica: «$detected» no es un valor de $kind"
        }
        require(detected != StrengthDoubtValues.NONE) { "el detector no propone «no era una serie»" }
        require((kind == DoubtKind.LOAD) == loadReasons.isNotEmpty()) {
            "las razones son de la carga, y una carga dudosa dice por qué: $kind con $loadReasons"
        }
    }
}

/**
 * Juzga una serie al cerrarla (G758): compone [ExerciseVerdicts], [RepCountVerdicts], [LoadForSet] y [LoadRules] con
 * los umbrales, la barra y el inventario congelados en la sesión, y da la fila de la serie y sus dudas. Es la tableta
 * decidiendo con lo que detectó el PC (G723), y vale igual para la pasada del fichero, que trae las mismas entradas
 * (docs/04 §9).
 *
 * Lo dudoso entra en la fila «sin confirmar» —o «sin medir», la carga— hasta que alguien lo conteste
 * ([AnswerRules]); lo seguro, como detectado. Una serie sin ninguna duda tiene sus tres campos detectados, o la carga
 * del peso corporal en las dominadas.
 *
 * Lo que **no** hace: no parte las series ([LiveSegmenter], [SetSegmentation]), no decide dónde se pregunta cada duda
 * ([DoubtBudget]) y no busca el peso corporal ([BodyWeights]): unas dominadas llevan «el peso corporal», no su número.
 */
object SetJudge {
    /**
     * La serie [orderIndex] de la sesión [sessionId], con sus [reps] en orden de inicio —como las da la segmentación—,
     * y sus dudas en el orden en que se preguntan: ejercicio, reps y carga. Va del inicio de su primera rep al final
     * de la última, la misma desde la que se midió la pausa que la cerró.
     *
     * - **El ejercicio**, el ganador de [ExerciseVerdicts] —null sin ganador—, con su confianza. Si es dudoso, «sin
     *   confirmar» y una duda que propone el ganador, o nada si no lo hay.
     * - **Las reps**: tantas como [reps], detectadas y finales. Si son dudosas ([RepCountVerdicts]), «sin confirmar»
     *   y una duda que propone ese número.
     * - **La carga**, por el camino del ejercicio que salió, aunque sea dudoso: en dominadas, el peso corporal, sin
     *   nada leído y sin duda; en banca, en sentadilla o sin ejercicio, la lectura de [LoadForSet] juzgada con
     *   [LoadRules]. Leída, detectada; dudosa, «sin medir», con lo que se propone y una duda que dice por qué.
     *
     * La ventana de la lectura empieza en el final de la última de [previousSets] que **sí** era una serie: una que
     * no lo era no corta el descanso ([StrengthTotals.isNotASet]), y la barra se pudo leer en cualquier momento de
     * él. [previousSets] pueden ser todas las de la sesión: solo cuentan las de antes de esta por su `orderIndex`.
     * Las de otra sesión se rechazan, como unas reps vacías o desordenadas.
     */
    @Suppress("LongParameterList") // la identidad de la fila, sus reps y lo que la juzga: cada cosa con su nombre
    fun judge(
        id: String,
        sessionId: String,
        orderIndex: Int,
        reps: List<RepObservation>,
        previousSets: List<StrengthSetRecord>,
        readings: List<LoadReading>,
        config: StrengthConfigSnapshot,
    ): SetJudgement {
        require(reps.isNotEmpty()) { "una serie sin reps no es una serie: $id" }
        require(reps.zipWithNext().all { (a, b) -> a.startMicros <= b.startMicros }) {
            "las reps de una serie van en orden de inicio, como las da la segmentación: $id"
        }
        val previousEnd = previousSetEnd(sessionId, orderIndex, previousSets)
        val exercise = ExerciseVerdicts.of(reps, config.exerciseDoubtThreshold)
        val count = RepCountVerdicts.of(reps, config.repDoubtThreshold)
        val startMicros = reps.first().startMicros
        val load = if (exercise.exercise == StrengthExercise.PULL_UP) {
            LoadJudgement.BODY_WEIGHT
        } else {
            judgeBarLoad(startMicros, previousEnd, readings, config)
        }
        val set = StrengthSetRecord(
            id = id,
            sessionId = sessionId,
            orderIndex = orderIndex,
            exercise = exercise.exercise,
            exerciseOrigin = if (exercise.doubtful) FieldOrigin.UNCONFIRMED else FieldOrigin.DETECTED,
            exerciseConfidence = exercise.confidence,
            startMicros = startMicros,
            endMicros = reps.last().endMicros,
            detectedRepCount = reps.size,
            repCount = reps.size,
            repCountOrigin = if (count.doubtful) FieldOrigin.UNCONFIRMED else FieldOrigin.DETECTED,
            repCountConfidence = count.confidence,
            loadKg = load.loadKg,
            loadOrigin = load.origin,
            detectedLoadKg = load.detectedKg,
            loadConfidence = load.confidence,
            discsRead = load.discsRead,
            clipName = null,
            clipSha256 = null,
        )
        val doubts = listOfNotNull(exerciseDoubt(exercise), repsDoubt(count, reps.size), load.doubt)
        return SetJudgement(set = set, doubts = doubts)
    }

    /**
     * El final de la serie que limita por abajo la ventana de la lectura de la serie [orderIndex]: el de la última de
     * antes que sí era una serie; null si no hay ninguna, y entonces la ventana no tiene límite por abajo.
     */
    internal fun previousSetEnd(
        sessionId: String,
        orderIndex: Int,
        previousSets: List<StrengthSetRecord>,
    ): Long? {
        require(previousSets.all { it.sessionId == sessionId }) {
            "las series de otra sesión no dicen nada de la ventana de una de $sessionId"
        }
        return previousSets
            .filter { it.orderIndex < orderIndex && !StrengthTotals.isNotASet(it) }
            .maxByOrNull { it.orderIndex }
            ?.endMicros
    }

    /**
     * La carga de una serie con barra que empieza en [setStartMicros]: la lectura de su ventana ([LoadForSet]),
     * juzgada con la barra, el inventario y el umbral congelados ([LoadRules]). Leída, detectada con su confianza;
     * dudosa, «sin medir», con lo que se propone —si es un número: una suma que no cabe en un `Double` no es una
     * carga que proponer— y la confianza de la lectura, null sin ella. Los discos, los de la lectura, si la hubo.
     */
    internal fun judgeBarLoad(
        setStartMicros: Long,
        previousSetEndMicros: Long?,
        readings: List<LoadReading>,
        config: StrengthConfigSnapshot,
    ): LoadJudgement {
        val reading = LoadForSet.readingFor(readings, setStartMicros, previousSetEndMicros)
        val discsRead = reading?.let { StrengthDoubtValues.encodeDiscs(it.leftKg, it.rightKg) }
        val verdict = LoadRules.verdict(reading, config.discs, config.barWeightKg, config.loadDoubtThreshold)
        return when (verdict) {
            is LoadVerdict.Read -> LoadJudgement(
                loadKg = verdict.kg,
                origin = LoadOrigin.DETECTED,
                detectedKg = verdict.kg,
                confidence = verdict.confidence,
                discsRead = discsRead,
                doubt = null,
            )
            is LoadVerdict.Doubtful -> {
                val guess = verdict.bestGuessKg?.takeIf { it.isFinite() }
                LoadJudgement(
                    loadKg = null,
                    origin = LoadOrigin.UNMEASURED,
                    detectedKg = guess,
                    confidence = reading?.confidence,
                    discsRead = discsRead,
                    doubt = DoubtDraft(
                        kind = DoubtKind.LOAD,
                        confidence = reading?.confidence,
                        detected = guess?.let(StrengthDoubtValues::encodeLoad),
                        loadReasons = verdict.reasons,
                    ),
                )
            }
        }
    }

    private fun exerciseDoubt(verdict: ExerciseVerdict): DoubtDraft? = if (verdict.doubtful) {
        DoubtDraft(
            kind = DoubtKind.EXERCISE,
            confidence = verdict.confidence,
            detected = verdict.exercise?.let(StrengthDoubtValues::encodeExercise),
            loadReasons = emptySet(),
        )
    } else {
        null
    }

    private fun repsDoubt(
        verdict: RepCountVerdict,
        repCount: Int,
    ): DoubtDraft? = if (verdict.doubtful) {
        DoubtDraft(
            kind = DoubtKind.REPS,
            confidence = verdict.confidence,
            detected = StrengthDoubtValues.encodeReps(repCount),
            loadReasons = emptySet(),
        )
    } else {
        null
    }
}

/**
 * La carga de una serie tal como la juzga [SetJudge]: los cinco campos de la carga en la fila y, si es dudosa, su
 * duda. La usan [SetJudge] al cerrar la serie y [AnswerRules] cuando un cambio de ejercicio obliga a leerla.
 */
internal class LoadJudgement(
    val loadKg: Double?,
    val origin: LoadOrigin,
    val detectedKg: Double?,
    val confidence: Double?,
    val discsRead: String?,
    val doubt: DoubtDraft?,
) {
    companion object {
        /** Las dominadas: la carga es el peso corporal vigente, que no se lee ni se guarda en la serie (G716). */
        val BODY_WEIGHT = LoadJudgement(
            loadKg = null,
            origin = LoadOrigin.BODY_WEIGHT,
            detectedKg = null,
            confidence = null,
            discsRead = null,
            doubt = null,
        )
    }
}
