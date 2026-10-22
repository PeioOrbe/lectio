package app.lectio.domain

import app.lectio.core.model.BlockRecord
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
import kotlin.math.abs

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
    /**
     * Las lecturas que se hicieron en **otro móvil** que el del preregistro (docs/10 §14a, docs/08 §8
     * decisión 8). No están en ninguna otra cuenta de este informe —ni en las filas, ni en [leftOut], ni en
     * [configDivergence], ni en [framePeriod], ni en [chunkFit]—: se apartan antes de calcular nada. Vacío
     * por defecto, que es lo que dice un informe cuyas lecturas son todas del mismo móvil.
     */
    val otherDevice: OtherDeviceNote = OtherDeviceNote(),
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
 * en lo que el snapshot no guarda: el tamaño de la pantalla o el brillo no están ahí. Tampoco en lo que una
 * lectura anterior a la v12 no registró —el interlineado, el justificado, los guiones y la animación del
 * paso de página (G588)—: se compara con [sameConditionAs], que eso no lo cuenta ni como igual ni como
 * distinto.
 */
data class ConfigDivergence(
    val divergentFirst: Int = 0,
    val divergentSecond: Int = 0,
) {
    val any: Boolean get() = divergentFirst > 0 || divergentSecond > 0
}

/**
 * Las lecturas de un experimento que se hicieron en otro móvil que el del preregistro.
 *
 * **Un experimento vale en un solo móvil** (docs/10 §14a): el refresco y el tamaño de la pantalla entran
 * en lo que se mide, y media ejecución en otra pantalla no se compara con la otra media. El preregistro
 * congela `deviceModel` justo para poder comprobarlo (docs/08 §8, decisión 8), y esto es la comprobación:
 * **detección, no prevención** —empezar una plaza en otro móvil no se impide—. Esas lecturas no entran en
 * la comparación y no se cuentan entre las que quedaron fuera de las medias, que es otra cosa: no es que
 * no midieran, es que midieron en otra pantalla.
 *
 * Los dos lados salen del mismo sitio (`deviceContext`, con `DeviceModel.of`), así que comparten formato:
 * una diferencia aquí es un móvil distinto y no otra forma de escribir el mismo.
 *
 * @property count cuántas lecturas, contadas como las demás del informe (las de sesiones cerradas).
 * @property models los móviles en que se hicieron, sin repetir y en orden alfabético.
 */
data class OtherDeviceNote(
    val count: Int = 0,
    val models: List<String> = emptyList(),
) {
    val any: Boolean get() = count > 0
}

/**
 * El periodo de fotograma medido de las lecturas del experimento (docs/09 G172, docs/08 §3.2).
 *
 * **No filtra y no inventa ningún umbral**, que es la decisión: `timingValid` ya excluye el jitter, y
 * descartar lecturas porque el display fue a otro ritmo del que declaraba pediría un umbral que nadie ha
 * medido. Lo que se dice es el dato: de cuántas lecturas se midió el periodo y cuál fue la mayor desviación
 * relativa observada respecto del declarado.
 *
 * El periodo medido vive en el fragmento (`session_block.framePeriodNanos`, docs/03 §2.4) y el declarado,
 * en el paso que lo presentó (`session_step.displayRefreshHz`).
 *
 * @property measured las lecturas con **algún** fragmento que midió el periodo. Con 0 no se sabe nada, que
 *   no es lo mismo que que todo fuera bien: las lecturas anteriores a la v7 no lo midieron, y el modo 1
 *   sin marcapasos no lo mide nunca, porque no presenta nada (su medida es el cronómetro).
 * @property readings las lecturas del informe, que son el denominador.
 * @property worstRelativeDeviation la mayor `|medido − declarado| / declarado` de esos fragmentos, en
 *   periodos. **null = no hay ninguna que calcular** —ningún fragmento medido, o ninguno con su refresco
 *   declarado—, y nunca un cero: un cero diría que se midió y cuadró (docs/00 P1).
 */
data class FramePeriodNote(
    val measured: Int = 0,
    val readings: Int = 0,
    val worstRelativeDeviation: Double? = null,
)

/**
 * Por qué el informe **no filtra** por la precondición de duración del modo agrupado (docs/09 G63 y G93).
 *
 * Aparece solo si algún brazo agrupa. Lo que dice: con el coste fijo de aparición, el tope es
 * `maxChunkedWpm` —por encima no hay texto que cuadre—, y por debajo **sigue siendo posible** que un
 * texto de frases muy cortas no cuadre, porque las pausas comen el mismo presupuesto fijo. Comprobarlo
 * lectura a lectura pediría rehacer el plan con su texto delante. Así que el informe lo dice y no lo
 * filtra, que es la mitad que G63 dejaba elegir.
 *
 * **No atribuye la comprobación al preregistro**, que es lo que hacía la primera versión. El preregistro
 * solo comprueba el tope con la temporización que hubiera puesta al preregistrar, y con `Proportional`
 * no comprueba nada; la temporización de los grupos **no se congela en la fila** (docs/08 §3.1), y un
 * cambio posterior «lo tiene que ver el informe». Lo que sí se congela es la de cada lectura
 * (`SessionConfigSnapshot.chunkTimingId`), y de ahí salen los dos recuentos.
 *
 * @property fixedCostMillis el coste fijo con que se calcula [maxWpm]. Es el de
 *   [ChunkTiming.DEFAULT_FIXED_COST_MILLIS] porque no se configura: `ChunkTiming.byId` devuelve siempre
 *   ese, así que lo único que puede cambiar de una lectura a otra es `Proportional` frente a coste fijo.
 *   Si el coste fijo llegara a configurarse, habría que congelarlo en el snapshot para leerlo aquí.
 * @property proportionalReadings las lecturas de la condición agrupada presentadas con `Proportional`,
 *   que no tiene coste fijo: para ellas el tope no aplica.
 * @property fixedCostReadings las presentadas con coste fijo (`FixedPlusLinear`), que son a las que el
 *   tope se aplica. Una lectura con un identificador que esta versión no reconoce no está en ninguno de
 *   los dos recuentos.
 */
data class ChunkFitNote(
    val targetWpm: Int,
    val maxWpm: Int,
    val wordsPerFixation: Int?,
    val fixedCostMillis: Int = ChunkTiming.DEFAULT_FIXED_COST_MILLIS,
    val proportionalReadings: Int = 0,
    val fixedCostReadings: Int = 0,
) {
    /**
     * El objetivo congelado pasa del tope: con coste fijo ningún texto cuadra a ese WPM, y las lecturas que
     * se presentaron con él duraron más de lo que dice el nominal (G63: más lentas, nunca más rápidas).
     */
    val overCeiling: Boolean get() = targetWpm > maxWpm
}

/**
 * Arma el informe de [run] con lo que hay guardado. Es una función y no una clase con puertos porque no
 * consulta nada: quien la llama —la pantalla de la capa D, a través de su ViewModel— ya tiene las sesiones
 * y los pasos del panel, y así el informe se puede probar entero sin Room.
 *
 * **El orden importa, y es la mitad del arreglo de docs/10 §14a**: primero se apartan las sesiones de otro
 * móvil que el del preregistro, y todo lo demás —filas, diferencia, dispersión, veredicto, lo que queda
 * fuera, la divergencia, el periodo de fotograma y la nota de la condición agrupada— se calcula sobre las
 * del móvil del preregistro. Las apartadas solo se cuentan, en [ExperimentReport.otherDevice].
 *
 * @param slots las plazas del experimento, que dicen qué sesión cumplió cada brazo.
 * @param fatigue los informes de fatiga de esas sesiones, que son de la **sesión** y no de la lectura.
 * @param blocks los fragmentos de esas sesiones, de donde sale el periodo de fotograma **medido**
 *   (`session_block.framePeriodNanos`). Sin ellos, el informe dice que no se midió en ninguna lectura.
 */
@Suppress("LongParameterList") // los seis orígenes del informe, todos datos ya leídos
fun experimentReportOf(
    run: ExperimentRunRecord,
    slots: List<ExperimentSlotRecord>,
    sessions: List<SessionRecord>,
    steps: List<SessionStepRecord>,
    fatigue: List<FatigueReportRecord> = emptyList(),
    blocks: List<BlockRecord> = emptyList(),
): ExperimentReport {
    val armOf = slots.mapNotNull { slot -> slot.sessionId?.let { it to slot.arm } }.toMap()
    val (sameDevice, otherDevice) = sessions
        .filter { it.id in armOf }
        .partition { it.deviceModel == run.deviceModel }
    val ownIds = sameDevice.mapTo(HashSet()) { it.id }
    val readings = dashboardReadingsOf(sameDevice, steps)
    val measured = readings.filterIsInstance<DashboardReading.Measured>()
    val score = SameScoreFormula.of(measured)
    val first = run.arms.firstOrNull().orEmpty()
    val second = run.arms.getOrNull(1).orEmpty()
    val byArm = score.readings.groupBy { armOf[it.context.sessionId].orEmpty() }
    val fatigueByArm = fatigue
        .filter { it.sessionId in ownIds }
        .groupBy { armOf[it.sessionId].orEmpty() }
    val chunked = readings.filter { armOf[it.context.sessionId] == ReadingMode.CHUNKED.name }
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
        framePeriod = framePeriodOf(score.readings, steps, blocks),
        chunkFit = chunkFitOf(run, chunked, steps),
        otherDevice = otherDeviceOf(otherDevice, steps),
    )
}

/**
 * Las lecturas de [sessions] —las de otro móvil— contadas igual que las demás del informe, con los móviles
 * de las que dejaron alguna. Una sesión abierta no deja lectura, y aquí tampoco.
 */
private fun otherDeviceOf(
    sessions: List<SessionRecord>,
    steps: List<SessionStepRecord>,
): OtherDeviceNote {
    val readings = dashboardReadingsOf(sessions, steps)
    val withReadings = readings.mapTo(HashSet()) { it.context.sessionId }
    return OtherDeviceNote(
        count = readings.size,
        models = sessions.filter { it.id in withReadings }.map { it.deviceModel }.distinct().sorted(),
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

/**
 * Cuántas lecturas de cada brazo se presentaron con otra configuración que la primera de su brazo, con la
 * regla del aviso de antes de empezar ([sameConditionAs]): ni la semilla del ORP ni un campo que una de
 * las dos no registró cuentan como diferencia.
 */
private fun divergenceOf(
    first: List<DashboardReading.Measured>,
    second: List<DashboardReading.Measured>,
    steps: List<SessionStepRecord>,
): ConfigDivergence {
    val byKey = steps.associateBy { it.sessionId to it.stepIndex }
    fun divergent(readings: List<DashboardReading.Measured>): Int {
        val configs = readings.mapNotNull { byKey[it.context.sessionId to it.context.stepIndex]?.config }
        val reference: SessionConfigSnapshot = configs.firstOrNull() ?: return 0
        return configs.count { !it.sameConditionAs(reference) }
    }
    return ConfigDivergence(divergent(first), divergent(second))
}

/**
 * El periodo de fotograma medido de las lecturas del informe: cuántas lo traen y la peor desviación.
 *
 * Una lectura cuenta como medida si **alguno** de sus fragmentos (los de su sesión y su paso) trae
 * `framePeriodNanos`. La desviación se calcula fragmento a fragmento contra el refresco que declaró su
 * paso, y solo si lo declaró: sin el declarado no hay contra qué medir, y suponer 60 Hz sería inventarlo.
 */
private fun framePeriodOf(
    readings: List<DashboardReading.Measured>,
    steps: List<SessionStepRecord>,
    blocks: List<BlockRecord>,
): FramePeriodNote {
    val declaredHz = steps.associate { (it.sessionId to it.stepIndex) to it.displayRefreshHz }
    val periodsByKey: Map<Pair<String, Int>, List<Long>> = blocks
        .mapNotNull { block -> block.framePeriodNanos?.let { (block.sessionId to block.stepIndex) to it } }
        .groupBy({ it.first }, { it.second })
    val keys = readings.map { it.context.sessionId to it.context.stepIndex }
    val deviations = keys.flatMap { key ->
        val hz = declaredHz[key]?.takeIf { it > 0f }
        if (hz == null) {
            emptyList<Double>()
        } else {
            val declared = NANOS_PER_SECOND / hz
            periodsByKey[key].orEmpty().map { abs(it - declared) / declared }
        }
    }
    return FramePeriodNote(
        measured = keys.count { !periodsByKey[it].isNullOrEmpty() },
        readings = readings.size,
        worstRelativeDeviation = deviations.maxOrNull(),
    )
}

/**
 * La nota de la precondición del modo agrupado, solo si algún brazo agrupa.
 *
 * Los recuentos salen de **todas** las lecturas de la condición agrupada [chunked], midieran o no: lo que
 * se cuenta es cómo se **presentaron**, y una lectura sin comprensión medida se presentó igual.
 */
private fun chunkFitOf(
    run: ExperimentRunRecord,
    chunked: List<DashboardReading>,
    steps: List<SessionStepRecord>,
): ChunkFitNote? {
    if (run.arms.none { it == ReadingMode.CHUNKED.name }) return null
    val configByKey = steps.associate { (it.sessionId to it.stepIndex) to it.config }
    val timings = chunked.mapNotNull { reading ->
        val config = configByKey[reading.context.sessionId to reading.context.stepIndex]
        config?.let { ChunkTiming.byId(it.chunkTimingId) }
    }
    val fixedCost = ChunkTiming.DEFAULT_FIXED_COST_MILLIS
    return ChunkFitNote(
        targetWpm = run.targetWpm,
        maxWpm = maxChunkedWpm(fixedCost),
        wordsPerFixation = run.chunkWordsPerFixation,
        fixedCostMillis = fixedCost,
        proportionalReadings = timings.count { it is ChunkTiming.Proportional },
        fixedCostReadings = timings.count { it is ChunkTiming.FixedPlusLinear },
    )
}

private const val PER_HUNDRED = 100.0

/** Nanosegundos por segundo: el periodo declarado de un refresco de `hz` es `NANOS_PER_SECOND / hz`. */
private const val NANOS_PER_SECOND = 1_000_000_000.0
