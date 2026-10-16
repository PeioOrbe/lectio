package app.lectio.feature.experiments

import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.TextGenre
import app.lectio.domain.ChunkFitNote
import app.lectio.domain.ConfigDivergence
import app.lectio.domain.ExperimentPlan
import app.lectio.domain.ExperimentReport
import app.lectio.domain.ExperimentRow
import app.lectio.domain.ExperimentSlotProblem
import app.lectio.domain.FramePeriodNote
import app.lectio.domain.LeftOutReadings
import app.lectio.domain.OtherDeviceNote
import app.lectio.domain.SettingsDrift
import app.lectio.engine.metrics.ArmSeries
import app.lectio.engine.metrics.PredictionVerdict
import java.time.Instant

/*
 * El experimento y su informe (docs/08 §3.2), en valores de presentación.
 *
 * **Aquí no se calcula ninguna medida.** Las cinco filas, la diferencia, la dispersión propia, el
 * veredicto de la predicción, lo que se quedó fuera, la divergencia de configuración, el periodo de
 * fotograma y la nota de la condición agrupada los arma `experimentReportOf` en `:domain`, que es
 * quien reutiliza el camino del panel: un segundo camino daría dos números para la misma lectura, que
 * es el defecto G331. Lo de aquí solo traduce lo que el informe ya sabe a lo que la pantalla pinta.
 *
 * Tres reglas mandan sobre todo este fichero:
 *  - **Ningún WPM de resultado sin su comprensión** (CLAUDE.md regla 2). [ReportRow] no es un resumen
 *    presentable: es **una** fila de las cinco, y [RunContent.Ready.rows] las lleva siempre todas y en
 *    el orden de docs/08 §3.2, así que la de WPM real no se puede pintar sin la de comprensión.
 *  - **La app no declara ganador** (docs/10 §132b). Ningún tipo de aquí ordena los dos brazos: el signo
 *    de [ReportRow.difference] es el del orden que congeló el preregistro y nada más.
 *  - **El veredicto de la predicción y [ReportRow.distinguishes] son dos cosas distintas**, y viajan en
 *    dos campos porque una predicción se puede cumplir con una diferencia más pequeña que la variación
 *    normal del lector (docs/08 §3.2, G351).
 */

/**
 * Una celda de la tabla: una condición, su media en esa medida y sobre cuántas sesiones va.
 *
 * @property arm el **nombre** que congeló el preregistro, no un `ReadingMode`: una fila de hace un año
 *   puede nombrar un modo que esta versión ya no conozca, y entonces se dice el nombre tal cual.
 * @property mean **null = ninguna sesión que contar**, que no es un cero: un cero se leería como una
 *   medida —un WPM de cero, una comprensión de cero— y aquí no se midió nada (`ArmSeries.mean`).
 * @property sessions cuántos valores hay detrás de esa media, que es su denominador. En la fatiga
 *   visual no tiene por qué coincidir con las lecturas: la declara el lector al terminar, y una sesión
 *   sin informe de fatiga no aporta valor.
 */
data class ArmValue(
    val arm: String,
    val mean: Double?,
    val sessions: Int,
)

/**
 * Una fila del informe: una medida, sus dos condiciones y lo que se puede decir de la diferencia.
 *
 * @property comparable si la medida compara algo **entre estas dos condiciones**. Falso en los
 *   retrocesos cuando una condición es de página: el modo 1 no los cuenta, guarda marcas de relectura
 *   (docs/03 §2.4). La fila se enseña igual, sin números y con su motivo: si faltara se leería como
 *   «esa medida no se midió», que es otra cosa.
 * @property verdict el veredicto de la predicción del lector; solo en la fila que la predicción nombra.
 */
data class ReportRow(
    val metric: ExperimentMetric,
    val first: ArmValue,
    val second: ArmValue,
    val difference: Double?,
    val dispersion: Double?,
    val distinguishes: Boolean?,
    val comparable: Boolean,
    val verdict: PredictionVerdict?,
)

/**
 * Lo que el preregistro congeló y ya no se puede cambiar (docs/08 §3.1). Se enseña porque es contra lo
 * que se lee el informe: sin la hipótesis delante, los números no dicen de qué eran la respuesta.
 *
 * El **WPM objetivo** puede ir solo: es una consigna y no un resultado (docs/10 §179a).
 */
data class FrozenSetup(
    val hypothesis: String,
    val genre: TextGenre,
    val targetWpm: Int,
    val chunkWordsPerFixation: Int?,
    val deviceModel: String,
)

/** Cuántas plazas tiene cada condición: el «12 + 12 sesiones» de la cabecera de docs/08 §3.2. */
data class ArmSessions(
    val first: Int,
    val second: Int,
)

/**
 * Lo que toca del experimento en curso (`PlanExperimentSession`).
 *
 * **Solo [Ready] ofrece empezar**, porque es el único estado en el que hay una plaza que leer: los
 * otros tres dicen qué pasa —están todas leídas, esta no se puede leer, no se pudo preparar— y no
 * llevan botón. Un botón que no hiciera nada sería peor que la frase (docs/09 G293, G325, G326).
 */
sealed interface NextSession {
    /**
     * La plaza que toca, con su número y su condición.
     *
     * @property drift el aviso de que algún ajuste que la fila no congela se movió desde la sesión
     *   anterior (`SettingsDrift`, G336): no bloquea nada, y el informe cuenta al final cuántas
     *   lecturas divergen.
     */
    data class Ready(
        val sessionNumber: Int,
        val totalSessions: Int,
        val arm: String,
        val drift: SettingsDrift?,
    ) : NextSession

    /** No queda plaza sin cumplir: lo que queda es cerrarlo y leer su informe. */
    data class AllRead(val totalSessions: Int) : NextSession

    /** La plaza que toca no se puede leer, y se dice por qué en vez de saltarla: saltarla la gastaría. */
    data class Blocked(val problem: ExperimentSlotProblem) : NextSession

    /** No se pudo preparar. Se dice: callarlo dejaría la sección vacía sin que nada lo explicara. */
    data object Failed : NextSession
}

/** El contenido de la pantalla: el experimento con su informe, o por qué no hay ninguno que enseñar. */
sealed interface RunContent {
    data object Loading : RunContent

    /**
     * @property rows **las cinco de docs/08 §3.2, siempre y en su orden**. Es lo que hace que la fila de
     *   WPM real no pueda pintarse sin la de comprensión (regla 2).
     * @property predicted la fila que la predicción nombra: es una de [rows] y se repite aquí porque es
     *   la única que el preregistro eligió.
     * @property hasData si alguna fila tiene las dos condiciones con datos. Sin eso no hay tabla que
     *   enseñar, y lo que se dice es que no hay datos todavía, no un cero.
     * @property anySession si alguna condición tiene ya alguna sesión medida. Con [hasData] a false y
     *   esto a true, lo que falta es la **otra** condición, que es otra frase: decir «no hay datos» de
     *   unas lecturas que sí se midieron sería el error simétrico de P1 (G315).
     * @property otherDevice las lecturas hechas en otro móvil que el del preregistro, que no entran en
     *   ninguna fila (docs/10 §14a). Con `count` a 0 no se pinta nada.
     */
    data class Ready(
        val runId: String,
        val name: String,
        val templateId: ExperimentId,
        val arms: List<String>,
        val prediction: PredictedOutcome,
        val frozen: FrozenSetup,
        val done: Int,
        val planned: Int,
        val perArm: ArmSessions,
        val endedAt: Instant?,
        val rows: List<ReportRow>,
        val predicted: ReportRow,
        val hasData: Boolean,
        val anySession: Boolean,
        val leftOut: LeftOutReadings,
        val scoreFormulaId: String?,
        val otherScoreFormula: Int,
        val unknownScoreFormula: Int,
        val divergence: ConfigDivergence,
        val framePeriod: FramePeriodNote,
        val chunkFit: ChunkFitNote?,
        val next: NextSession?,
        val otherDevice: OtherDeviceNote = OtherDeviceNote(),
    ) : RunContent {
        val closed: Boolean get() = endedAt != null
    }

    /** El identificador de la ruta no corresponde a ningún experimento guardado. */
    data object NotFound : RunContent

    /** No se pudo leer. Se dice en lugar de quedarse cargando, y se puede volver a intentar. */
    data object Failed : RunContent
}

/**
 * La pantalla.
 *
 * La conclusión vive **fuera** de [content] porque se está escribiendo mientras el informe se vuelve a
 * leer: guardarla dentro la perdería en cada recarga, que es lo que pasa al volver de una sesión.
 *
 * @property conclusion lo que hay escrito en el campo. Es **lo único** del experimento que se puede
 *   reescribir (docs/10 §132b): la hipótesis y la predicción, que la condicionan, no.
 * @property confirmingClose el diálogo de confirmación está abierto: cerrar es decir que terminó.
 * @property starting la sesión de la plaza se está escribiendo: no se puede volver a tocar «Empezar».
 * @property startFailed no se pudo escribir. Se dice y se puede volver a intentar: no se escribió nada,
 *   así que la plaza sigue libre y el intento siguiente vuelve a por la misma.
 * @property slotTaken la plaza la había cumplido ya otra sesión, y entonces **no se ha escrito nada**
 *   (`StartExperimentSession.Started.SlotTaken`): esta lectura no contaría en el experimento, así que se
 *   dice y **no se ofrece reintentar**. Lo que hay que hacer es volver a abrir la pantalla, que
 *   planificará la plaza siguiente.
 */
data class RunUiState(
    val content: RunContent = RunContent.Loading,
    val conclusion: String = "",
    val savingConclusion: Boolean = false,
    val conclusionSaved: Boolean = false,
    val conclusionFailed: Boolean = false,
    val confirmingClose: Boolean = false,
    val closing: Boolean = false,
    val closeFailed: Boolean = false,
    val starting: Boolean = false,
    val startFailed: Boolean = false,
    val slotTaken: Boolean = false,
)

sealed interface RunIntent {
    /**
     * «Empezar la sesión N»: escribe la sesión de la plaza que toca con sus dos pasos y ata la plaza
     * (`StartExperimentSession`), y la navegación va a su anfitrión. **La resuelve la ruta**, que es
     * quien puede leer el dispositivo del momento (`deviceContext`).
     */
    data object StartSession : RunIntent

    data class ChangeConclusion(val value: String) : RunIntent

    /** Guarda la conclusión del lector. La app no escribe aquí nunca por su cuenta. */
    data object SaveConclusion : RunIntent

    /** Abre la confirmación de cerrar; [CancelClose] la retira y [ConfirmClose] cierra de verdad. */
    data object AskClose : RunIntent

    data object CancelClose : RunIntent

    data object ConfirmClose : RunIntent

    data object Retry : RunIntent

    data object Back : RunIntent
}

/**
 * Del informe de `:domain` a lo que pinta la pantalla. Son funciones puras: se prueban sin dominio ni
 * Compose, y el ViewModel solo les pasa lo que ya ha leído.
 */
internal object RunMapping {
    /**
     * El informe entero, tal como lo pinta la pantalla. Es una función y no un trozo del ViewModel
     * para que las capturas enseñen **lo mismo** que enseña la app: un segundo armado en los tests
     * probaría que el dibujo cuadra con el dibujo.
     */
    fun content(
        report: ExperimentReport,
        slots: List<ExperimentSlotRecord>,
        next: NextSession?,
    ): RunContent.Ready {
        val mapped = rows(report)
        return RunContent.Ready(
            runId = report.run.id,
            name = report.run.name,
            templateId = report.run.templateId,
            arms = report.run.arms,
            prediction = report.run.prediction,
            frozen = frozen(report.run),
            done = report.done,
            planned = report.planned,
            perArm = perArm(slots, report.run.arms),
            endedAt = report.run.endedAt,
            rows = mapped,
            predicted = row(report.predicted),
            hasData = report.hasData,
            anySession = anySession(mapped),
            leftOut = report.leftOut,
            scoreFormulaId = report.scoreFormulaId,
            otherScoreFormula = report.otherScoreFormula,
            unknownScoreFormula = report.unknownScoreFormula,
            divergence = report.configDivergence,
            framePeriod = report.framePeriod,
            chunkFit = report.chunkFit,
            next = next,
            otherDevice = report.otherDevice,
        )
    }

    /**
     * Las cinco filas **en el orden de la tabla de docs/08 §3.2** —WPM real, comprensión, velocidad
     * efectiva, retrocesos y fatiga—, que **no** es el del enum: `ExperimentMetric` se guarda por su
     * nombre y su orden es el de cuándo se añadió cada medida, así que reordenarlo invalidaría datos ya
     * escritos (el KDoc del enum lo dice). Se ordena al pintar, que es donde el orden significa algo.
     * La primera versión decía que el del informe ya era el del documento, y no lo era: lo encontró la
     * revisión de la capa D.
     */
    fun rows(report: ExperimentReport): List<ReportRow> = report.rows
        .sortedBy { REPORT_ORDER.indexOf(it.metric) }
        .map(::row)

    /** El orden de la tabla de docs/08 §3.2, de arriba abajo. */
    private val REPORT_ORDER = listOf(
        ExperimentMetric.ACHIEVED_WPM,
        ExperimentMetric.COMPREHENSION_RAW,
        ExperimentMetric.EFFECTIVE_WPM,
        ExperimentMetric.BACKTRACKS_PER_100_WORDS,
        ExperimentMetric.VISUAL_FATIGUE,
    )

    /**
     * Una fila. La media y el recuento salen de [ArmSeries] y no se recalculan: la media es su propia
     * propiedad y el recuento, cuántos valores la componen, que es su denominador.
     */
    fun row(source: ExperimentRow): ReportRow = ReportRow(
        metric = source.metric,
        first = arm(source.first),
        second = arm(source.second),
        difference = source.difference,
        dispersion = source.dispersion,
        distinguishes = source.distinguishes,
        comparable = source.comparable,
        verdict = source.verdict,
    )

    /** Lo que el preregistro congeló, tal cual: ni se interpreta ni se recalcula nada. */
    fun frozen(run: ExperimentRunRecord): FrozenSetup = FrozenSetup(
        hypothesis = run.hypothesis,
        genre = run.genre,
        targetWpm = run.targetWpm,
        chunkWordsPerFixation = run.chunkWordsPerFixation,
        deviceModel = run.deviceModel,
    )

    /**
     * Cuántas plazas tiene cada condición, contadas de **las plazas que hay** y no de
     * `plannedSessionsPerArm`: el reparto las escribe todas en la misma transacción que la fila, así
     * que contar las que existen no puede decir que faltan sesiones que nadie repartió. Es el mismo
     * criterio con el que la lista cuenta las planificadas.
     */
    fun perArm(
        slots: List<ExperimentSlotRecord>,
        arms: List<String>,
    ): ArmSessions = ArmSessions(
        first = slots.count { it.arm == arms.firstOrNull() },
        second = slots.count { it.arm == arms.getOrNull(1) },
    )

    /**
     * Si alguna condición tiene ya alguna sesión que contar. Se mira sobre **todas** las filas y no
     * sobre una: la de fatiga visual la rellena el lector y puede tener valores donde las demás no, y
     * las que no comparan vienen vacías a propósito.
     */
    fun anySession(rows: List<ReportRow>): Boolean = rows.any { it.first.sessions > 0 || it.second.sessions > 0 }

    /**
     * Lo que toca del experimento **que se está mirando**. Null cuando no hay ningún plan o cuando el
     * que hay es de otro: `PlanExperimentSession` planifica el que está en curso, y con un experimento
     * cerrado delante enseñar la plaza de otro diría que es de este.
     */
    fun next(
        plan: ExperimentPlan?,
        runId: String,
        totalSessions: Int,
    ): NextSession? = plan
        ?.takeIf { it.run.id == runId }
        ?.let { own ->
            when (own) {
                is ExperimentPlan.Ready -> NextSession.Ready(
                    sessionNumber = own.slot.sessionIndex + FIRST_SESSION_NUMBER,
                    totalSessions = totalSessions,
                    arm = own.arm.name,
                    drift = own.drift,
                )
                is ExperimentPlan.AllSlotsRead -> NextSession.AllRead(totalSessions)
                is ExperimentPlan.Missing -> NextSession.Blocked(own.problem)
            }
        }

    private fun arm(series: ArmSeries): ArmValue = ArmValue(
        arm = series.arm,
        mean = series.mean,
        sessions = series.values.size,
    )

    /** Las plazas se numeran desde 0 en la base y desde 1 para quien lee: «la sesión 5 de 24». */
    private const val FIRST_SESSION_NUMBER = 1
}
