package app.lectio.domain

import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FatigueReportRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.engine.metrics.ArmSeries
import app.lectio.engine.metrics.ExperimentComparison
import app.lectio.engine.metrics.PredictionVerdict
import app.lectio.engine.metrics.differenceOf
import app.lectio.engine.metrics.distinguishes
import app.lectio.engine.metrics.pooledWithinArmSd
import app.lectio.engine.rsvp.ChunkTiming

/**
 * El informe de un experimento (docs/08 §3.2), armado desde las lecturas que ya lee el panel.
 *
 * **Lo que este informe no hace, y es la mitad de su diseño:** no dice cuál de las dos condiciones es
 * mejor (docs/10 §132b), no da ningún valor p ni intervalo de confianza (§131b) y no guarda nada: se
 * recalcula cada vez que se abre, así que no puede envejecer respecto de las sesiones de las que sale.
 * La conclusión la escribe el lector, y viaja aparte ([ExperimentRunRecord.conclusion]).
 *
 * **Dos cosas distintas que no se colapsan en una**, y por eso hay dos campos:
 * - si **tu predicción** se cumple, que es lo que el preregistro dejó por escrito antes de leer nada;
 * - si los datos **distinguen** las dos condiciones, es decir si la diferencia llega a tu propia
 *   variación entre sesiones. Una predicción se puede cumplir con una diferencia más pequeña que tu
 *   dispersión, y entonces las dos frases hay que decirlas juntas: la predicción se cumple **y** estos
 *   datos no distinguen las condiciones.
 *
 * **Reutiliza el camino del panel a propósito**: las medias salen de [DashboardReading.Measured] y de
 * `dashboardReadingsOf`, y la elección de fórmula de velocidad efectiva, de [SameScoreFormula]. Un
 * segundo camino habría dado dos números para la misma lectura, que es el defecto que docs/09 G331 pagó
 * un piso más arriba: una prueba igual de buena valía otro número según el ajuste que tuvieras puesto.
 */
data class ExperimentReport(
    val run: ExperimentRunRecord,
    /** Cuántas plazas se han cumplido de las planificadas: el «12 + 12 s.» de la cabecera de §3.2. */
    val done: Int,
    val planned: Int,
    /**
     * Las filas de la tabla, **siempre las cinco medidas** y en el orden de §3.2. Una fila que no se puede
     * comparar entre estos brazos viene sin números y con su motivo, en vez de faltar: quien lea el
     * informe tiene que poder ver que esa fila **existe** y que aquí no dice nada.
     */
    val rows: List<ExperimentRow>,
    /**
     * La fila de la medida que la predicción nombra, con su veredicto. Es una de [rows] y se repite aquí
     * porque es la única que el preregistro eligió: el informe la enseña arriba y las demás como contexto.
     */
    val predicted: ExperimentRow,
    /** Qué lecturas quedaron fuera y por qué (docs/09 G57): sin esto, una media no se puede leer. */
    val leftOut: LeftOutReadings,
    /** Con qué fórmula de velocidad efectiva están hechas las medias, y cuántas lecturas dejó fuera. */
    val scoreFormulaId: String?,
    val otherScoreFormula: Int,
    val unknownScoreFormula: Int,
    /** Cuántas lecturas de cada brazo se presentaron con otra configuración que la primera (docs/09 G336). */
    val configDivergence: ConfigDivergence,
    /** Lo que se sabe del periodo de fotograma medido, sin umbral y sin excluir nada (docs/09 G172). */
    val framePeriod: FramePeriodNote,
    /** Por qué no se filtra por la precondición de duración del modo agrupado, cuando aplica. */
    val chunkFit: ChunkFitNote?,
) {
    /** Si alguna fila tiene los dos brazos con datos. Sin eso el informe es una tabla vacía y lo dice. */
    val hasData: Boolean get() = rows.any { it.comparable && it.difference != null }
}

/**
 * Una fila del informe: una medida, sus dos brazos y lo que se puede decir de la diferencia.
 *
 * **Nunca lleva un WPM solo** (CLAUDE.md, regla 2): las cinco filas se arman juntas y de las mismas
 * lecturas, así que la fila de velocidad viaja con la de comprensión en el mismo informe, y una fila sin
 * la otra no se puede construir.
 */
data class ExperimentRow(
    val metric: ExperimentMetric,
    val first: ArmSeries,
    val second: ArmSeries,
    val difference: Double?,
    val dispersion: Double?,
    val distinguishes: Boolean?,
    /**
     * Si la medida compara algo entre **estos** brazos. Falso en los retrocesos cuando un brazo es de
     * página: el modo 1 no los cuenta, guarda marcas de relectura (docs/03 §2.4, nota de la fase 4 en
     * docs/08 §3.2), así que la fila existe y no dice nada.
     */
    val comparable: Boolean,
    /** El veredicto de tu predicción; solo en la fila que la predicción nombra. */
    val verdict: PredictionVerdict? = null,
)

/**
 * Cuántas lecturas de cada brazo se presentaron con una configuración distinta de la de la primera de su
 * brazo (docs/09 G336).
 *
 * `experiment_run` congela solo lo que **define** la condición —el WPM objetivo y las palabras por
 * fijación—, y de que ningún otro ajuste se moviera a mitad se encarga esto: **detección, no prevención**.
 * No dice qué campo cambió y no excluye nada; dice cuántas veces la condición no fue la misma, que es lo
 * que hay que saber antes de creerse una diferencia. Con `divergent = 0` no se afirma que todo fuera igual
 * en lo que el snapshot no guarda: el tamaño de la pantalla o el brillo no están ahí.
 */
data class ConfigDivergence(
    val divergentFirst: Int = 0,
    val divergentSecond: Int = 0,
) {
    val any: Boolean get() = divergentFirst > 0 || divergentSecond > 0
}

/**
 * El periodo de fotograma medido de las lecturas del experimento (docs/09 G172).
 *
 * **No filtra y no inventa ningún umbral**, que es la decisión: `timingValid` ya excluye el jitter, y
 * descartar lecturas porque el display fue a otro ritmo del que declaraba pediría un umbral que nadie ha
 * medido. Lo que se dice es el dato: de cuántas lecturas se sabe el periodo y cuál fue la mayor desviación
 * relativa observada respecto del declarado. Con [measured] a 0 no se sabe nada, que no es lo mismo que
 * que todo fuera bien: las lecturas anteriores a la v7 no lo midieron.
 */
data class FramePeriodNote(
    val measured: Int = 0,
    val readings: Int = 0,
    val worstRelativeDeviation: Double? = null,
)

/**
 * Por qué el informe **no filtra** por la precondición de duración del modo agrupado (docs/09 G63 y G93).
 *
 * Aparece solo si algún brazo agrupa. Lo que dice: el preregistro comprobó que el WPM congelado no pasa
 * del tope de `maxChunkedWpm` —por encima no hay texto que cuadre—, y por debajo **sigue siendo posible**
 * que un texto de frases muy cortas no cuadre, porque las pausas comen el mismo presupuesto fijo.
 * Comprobarlo lectura a lectura pediría rehacer el plan con su texto delante. Así que el informe lo dice y
 * no lo filtra, que es la mitad que G63 dejaba elegir.
 */
data class ChunkFitNote(
    val targetWpm: Int,
    val maxWpm: Int,
    val wordsPerFixation: Int?,
)

/**
 * Arma el informe de [run] con lo que hay guardado. Es una función y no una clase con puertos porque no
 * consulta nada: quien la llama —la pantalla de la capa D, a través de su ViewModel— ya tiene las sesiones
 * y los pasos del panel, y así el informe se puede probar entero sin Room.
 *
 * @param slots las plazas del experimento, que dicen qué sesión cumplió cada brazo.
 * @param fatigue los informes de fatiga de esas sesiones, que son de la **sesión** y no de la lectura.
 */
@Suppress("LongParameterList") // los cinco orígenes del informe, todos datos ya leídos
fun experimentReportOf(
    run: ExperimentRunRecord,
    slots: List<ExperimentSlotRecord>,
    sessions: List<SessionRecord>,
    steps: List<SessionStepRecord>,
    fatigue: List<FatigueReportRecord> = emptyList(),
): ExperimentReport {
    val armOf = slots.mapNotNull { slot -> slot.sessionId?.let { it to slot.arm } }.toMap()
    val readings = dashboardReadingsOf(sessions, steps).filter { it.context.sessionId in armOf }
    val measured = readings.filterIsInstance<DashboardReading.Measured>()
    val score = SameScoreFormula.of(measured)
    val first = run.arms.firstOrNull().orEmpty()
    val second = run.arms.getOrNull(1).orEmpty()
    val byArm = score.readings.groupBy { armOf[it.context.sessionId].orEmpty() }
    val fatigueByArm = fatigue
        .filter { it.sessionId in armOf }
        .groupBy { armOf[it.sessionId].orEmpty() }
    val rows = ExperimentMetric.entries.map { metric ->
        rowOf(metric, first, second, byArm, fatigueByArm, run)
    }
    val predictedRow = rows.first { it.metric == run.prediction.metric }
    val comparison = ExperimentComparison.of(run.prediction, predictedRow.first, predictedRow.second)
    return ExperimentReport(
        run = run,
        done = slots.count { it.sessionId != null },
        planned = slots.size,
        rows = rows.map { if (it.metric == run.prediction.metric) it.copy(verdict = comparison.verdict) else it },
        predicted = predictedRow.copy(verdict = comparison.verdict),
        leftOut = LeftOutReadings.of(readings),
        scoreFormulaId = score.formulaId,
        otherScoreFormula = score.otherFormula,
        unknownScoreFormula = score.unknownFormula,
        configDivergence = divergenceOf(byArm[first].orEmpty(), byArm[second].orEmpty(), steps),
        framePeriod = framePeriodOf(score.readings, steps),
        chunkFit = chunkFitOf(run),
    )
}

/** La fila de [metric]: las dos series, la diferencia, la dispersión y si compara algo entre los brazos. */
@Suppress("LongParameterList") // la medida, los dos brazos y los tres orígenes de sus valores
private fun rowOf(
    metric: ExperimentMetric,
    first: String,
    second: String,
    byArm: Map<String, List<DashboardReading.Measured>>,
    fatigueByArm: Map<String, List<FatigueReportRecord>>,
    run: ExperimentRunRecord,
): ExperimentRow {
    val comparable = metric.comparableBetween(run.arms)
    val firstSeries = ArmSeries(first, if (comparable) valuesOf(metric, first, byArm, fatigueByArm) else emptyList())
    val secondSeries = ArmSeries(second, if (comparable) valuesOf(metric, second, byArm, fatigueByArm) else emptyList())
    val difference = differenceOf(firstSeries, secondSeries)
    val dispersion = pooledWithinArmSd(firstSeries, secondSeries)
    return ExperimentRow(
        metric = metric,
        first = firstSeries,
        second = secondSeries,
        difference = difference,
        dispersion = dispersion,
        distinguishes = distinguishes(difference, dispersion),
        comparable = comparable,
    )
}

/** Los valores de [metric] en el brazo [arm], uno por lectura medida (o por sesión, en la fatiga). */
private fun valuesOf(
    metric: ExperimentMetric,
    arm: String,
    byArm: Map<String, List<DashboardReading.Measured>>,
    fatigueByArm: Map<String, List<FatigueReportRecord>>,
): List<Double> {
    val readings = byArm[arm].orEmpty()
    return when (metric) {
        ExperimentMetric.EFFECTIVE_WPM -> readings.map { it.effectiveWpm }
        ExperimentMetric.ACHIEVED_WPM -> readings.map { it.context.achievedWpm }
        ExperimentMetric.COMPREHENSION_RAW -> readings.map { it.comprehensionRaw }
        ExperimentMetric.BACKTRACKS_PER_100_WORDS -> readings.mapNotNull { it.backtracksPer100OrNull() }
        // la fatiga es de la sesión y no de la lectura: una sesión de experimento tiene una sola lectura,
        // así que la serie tiene el mismo largo, y con el informe sin rellenar la sesión no aporta valor
        ExperimentMetric.VISUAL_FATIGUE -> fatigueByArm[arm].orEmpty().map { it.visualFatigue.toDouble() }
    }
}

/** Los retrocesos por cada 100 palabras de una lectura, o null si su modo no los cuenta o no leyó nada. */
private fun DashboardReading.Measured.backtracksPer100OrNull(): Double? =
    if (!context.mode.measuresBacktracks || context.wordsPresented <= 0) {
        null
    } else {
        context.backtrackCount * PER_HUNDRED / context.wordsPresented
    }

/**
 * Si [ExperimentMetric] compara algo entre estos brazos. Solo los retrocesos dependen del modo: contra un
 * modo de página no hay ← que contar (docs/08 §3.2). Las otras cuatro las miden los seis modos de lectura.
 */
private fun ExperimentMetric.comparableBetween(arms: List<String>): Boolean =
    this != ExperimentMetric.BACKTRACKS_PER_100_WORDS ||
        arms.none { it == ReadingMode.CONVENTIONAL.name || it == ReadingMode.CONVENTIONAL_PACED.name }

/** Cuántas lecturas de cada brazo se presentaron con otra configuración que la primera de su brazo. */
private fun divergenceOf(
    first: List<DashboardReading.Measured>,
    second: List<DashboardReading.Measured>,
    steps: List<SessionStepRecord>,
): ConfigDivergence {
    val byKey = steps.associateBy { it.sessionId to it.stepIndex }
    fun divergent(readings: List<DashboardReading.Measured>): Int {
        val configs = readings.mapNotNull { byKey[it.context.sessionId to it.context.stepIndex]?.config }
        val reference: SessionConfigSnapshot = configs.firstOrNull() ?: return 0
        return configs.count { it != reference }
    }
    return ConfigDivergence(divergent(first), divergent(second))
}

/** El periodo de fotograma medido de las lecturas del informe: cuántas lo traen y la peor desviación. */
private fun framePeriodOf(
    readings: List<DashboardReading.Measured>,
    steps: List<SessionStepRecord>,
): FramePeriodNote {
    val byKey = steps.associateBy { it.sessionId to it.stepIndex }
    val declared = readings.mapNotNull { reading ->
        byKey[reading.context.sessionId to reading.context.stepIndex]?.displayRefreshHz
    }
    // El periodo medido vive en el fragmento (`session_block.framePeriodNanos`, docs/03 §2.4) y el paso no
    // lo agrega, así que desde aquí solo se sabe cuántas lecturas declararon refresco. Decirlo así es la
    // decisión: inventar una desviación que no se puede calcular sería peor que no darla (docs/00 P1).
    return FramePeriodNote(measured = declared.size, readings = readings.size, worstRelativeDeviation = null)
}

/** La nota de la precondición del modo agrupado, solo si algún brazo agrupa. */
private fun chunkFitOf(run: ExperimentRunRecord): ChunkFitNote? =
    if (run.arms.none { it == ReadingMode.CHUNKED.name }) {
        null
    } else {
        ChunkFitNote(
            targetWpm = run.targetWpm,
            maxWpm = maxChunkedWpm(ChunkTiming.DEFAULT_FIXED_COST_MILLIS),
            wordsPerFixation = run.chunkWordsPerFixation,
        )
    }

private const val PER_HUNDRED = 100.0
