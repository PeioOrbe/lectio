package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.DelayBucket
import app.lectio.core.model.ExperimentRunRecord
import app.lectio.core.model.ExperimentSlotRecord
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.ModeFamily
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.asPaged
import app.lectio.core.model.coherent
import app.lectio.engine.orp.OrpStrategyId
import app.lectio.engine.tokenizer.LanguageProfile
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/*
 * La sesión de un experimento (docs/08 §3.1): qué plaza toca, con qué brazo, qué texto lee y a qué WPM
 * —el **congelado en la fila**, nunca el del adaptativo—, más el aviso de que algún ajuste se movió a
 * mitad del experimento.
 *
 * Aquí **no se sortea nada y no hay ninguna semilla de reparto**: el reparto entero lo escribió el
 * preregistro al empezar ([ExperimentRunner]) y desde entonces no cambia, así que esto solo lee la plaza
 * que toca y la vuelve a contar como plan. Lo único que escribe es atar la plaza a su sesión
 * ([ClaimExperimentSlot]), y se hace **al empezar a leerla**.
 *
 * Como la línea base y la ronda de transferencia, **el plan es datos y no escribe la sesión**: la escribe
 * [StartExperimentSession], al final de este mismo fichero, que además ata la plaza en el acto. Lo que
 * esto pedía y no existía era un `planKind` propio —una sesión de dos pasos no puede nacer como `READING`,
 * que el repositorio mantiene con su paso 0 de espejo, y los otros tres dirían de ella algo que no es—:
 * `SessionPlanKind.EXPERIMENT` se añadió para eso, y no necesita migración porque el valor se guarda por
 * su nombre.
 */

/**
 * Los ítems que pide la medida de una sesión de experimento: los mismos que la línea base
 * ([BASELINE_QUESTIONS]), porque es la misma clase de medida —las **dos variantes curadas del texto a la
 * vez y sin reparto**, que son 10–12 ítems (docs/06 §2.4)— y porque el presupuesto del corpus cuenta
 * **dos conjuntos por cada sesión de experimento**: 48 para las 24 de una ejecución (docs/06 §2.5).
 *
 * Es lo que se **pide**: lo que de verdad se enseña son las variantes que queden sin usar, y eso lo
 * resuelve el paso al prepararse (`PrepareStepQuestions.measure`, que ya contempla `Purpose.EXPERIMENT`).
 */
const val EXPERIMENT_QUESTIONS = BASELINE_QUESTIONS

/**
 * El experimento en curso y la plaza que le toca (docs/08 §3.1).
 *
 * @property slot la primera plaza sin cumplir, que es la que se lee ahora ([ExperimentRepository.nextSlot]);
 *   **null cuando están todas**, que es cuando al experimento ya solo le queda cerrarse
 *   ([ExperimentRepository.finish]). Null no es «no hay nada»: hay experimento, y eso es lo que distingue
 *   este caso de que no haya ninguno en curso.
 */
data class DueExperimentSlot(
    val run: ExperimentRunRecord,
    val slot: ExperimentSlotRecord?,
)

/**
 * El experimento en curso y su plaza pendiente, o null si no hay ninguno en curso —como mucho hay uno
 * (docs/03 §2.9)—. Solo lee: qué plaza toca **no es una bandera** sino la primera sin sesión, así que
 * preguntarlo dos veces da lo mismo y nada se gasta por preguntar.
 */
class NextExperimentSlot(private val experiments: ExperimentRepository) {
    suspend operator fun invoke(): DueExperimentSlot? =
        experiments.runInProgress()?.let { DueExperimentSlot(it, experiments.nextSlot(it.id)) }
}

/**
 * Por qué la plaza que toca no se puede leer. Ninguno de los cuatro es el caso normal: el preregistro
 * los comprobó todos al escribir el reparto (docs/08 §3.1), así que llegar aquí significa que algo cambió
 * después —o que la fila viene de un volcado de otra versión (docs/03 §5)—. Se dice y no se salta la
 * plaza: saltarla la gastaría, y una plaza gastada sin leer no se puede recuperar.
 */
enum class ExperimentSlotProblem {
    /**
     * El brazo de la plaza no se puede presentar: un nombre de modo que esta versión no conoce, o uno
     * que no presenta un texto con su propio ritmo (`ModeFamily.of` nulo, [armConditionOf] nulo). La fila
     * guarda el brazo por su nombre a propósito ([ExperimentSlotRecord.arm]), así que una fila de otra
     * versión tiene que poder entrar y contarse sin tumbar la pantalla.
     */
    UNKNOWN_ARM,

    /**
     * El brazo agrupa y la fila no dice con cuántas palabras por fijación, o dice una: con una palabra
     * por presentación no hay grupos ([FixationLimits.MIN_WORDS_PER_FIXATION] es el modo 2) y el
     * experimento D compararía el modo 4 contra sí mismo. Es la misma regla con la que el preregistro se
     * niega (`PreregisterResult.MissingChunkSize`).
     */
    NO_CHUNK_SIZE,

    /** El texto o el trozo de la plaza ya no están, o el trozo no es de su texto: no hay qué leer. */
    TEXT_GONE,

    /**
     * Al trozo no le queda ninguna variante curada de **calidad A sin usar**, así que la lectura no se
     * podría medir y la regla de oro no admite otra cosa (docs/06 §1, CLAUDE.md regla 8). El preregistro
     * exigió que la hubiera, de modo que esto es que se gastó después.
     */
    NO_UNUSED_CURATED_VARIANT,
}

/**
 * Que los ajustes de **ahora** presentarían la sesión anterior del experimento de otra manera, es decir
 * que algo que no congela la fila se movió a mitad (docs/09 G336).
 *
 * Es un **aviso y no un bloqueo**: la fila congela lo que define la condición —el WPM objetivo y las
 * palabras por fijación (docs/08 §3.1)— y de lo demás se encarga el informe, que al final cuenta cuántas
 * lecturas divergen dentro de cada brazo. Esto es la mitad preventiva: lo ve venir antes de gastar otra
 * plaza. Quien lo pinte dice qué sesión y de cuándo, **no qué campo cambió**: nombrar el campo pide un
 * vocabulario de cadenas que `:domain` no tiene, y para decidir si se sigue o se cambian los ajustes
 * de vuelta basta con saber que la condición no es la misma.
 *
 * @property previousSessionId la sesión con la que se comparó: la de la última plaza cumplida.
 * @property readAt cuándo empezó esa sesión, que es cuándo se leyó con los otros ajustes.
 * @property arm el brazo de esa sesión, que es el que se rehízo con los ajustes de hoy para compararlo.
 */
data class SettingsDrift(
    val previousSessionId: String,
    val readAt: Instant,
    val arm: String,
)

/** Lo que toca hacer del experimento en curso: leer la plaza que viene, cerrarlo, o decir qué falta. */
sealed interface ExperimentPlan {
    val run: ExperimentRunRecord

    /**
     * La plaza que toca, con todo lo que hace falta para leerla. La forma es la de [TrainingPlan]
     * —pasos con su texto y su configuración congelada— y **no es un [TrainingPlan]**, por lo mismo que
     * [TransferPlan] no lo es: `SessionPlanKind` no tiene ningún valor para una sesión de experimento y
     * `TrainingPlan.Ready` exige un paso del nivel en todo lo que no sea la línea base, y una sesión de
     * experimento no cuenta para ningún nivel (docs/04 §6.6).
     *
     * @property arm el brazo de la plaza, que **es** el modo en que se lee (docs/08 §3: los brazos de los
     *   cinco experimentos son modos de lectura).
     * @property steps dos: la lectura y sus preguntas inmediatas, como cada texto de la línea base.
     *   Ninguno es del nivel y ninguno es un calentamiento —un calentamiento entrena, y esto mide—.
     * @property drift el aviso de [SettingsDrift], o null si la condición sigue siendo la misma.
     */
    data class Ready(
        override val run: ExperimentRunRecord,
        val slot: ExperimentSlotRecord,
        val arm: ReadingMode,
        val text: PlannedText,
        val steps: List<PlannedStep>,
        val drift: SettingsDrift?,
    ) : ExperimentPlan {
        init {
            require(steps.map { it.index } == steps.indices.toList()) { "los pasos van de 0 a ${steps.size - 1}" }
            require(steps.none { it.forLevel }) {
                "una sesión de experimento no cuenta para ningún nivel (docs/04 §6.6)"
            }
            require(steps.count { it.reading != null } == 1) { "una sesión de experimento lee un texto: el suyo" }
            require(steps.count { it.kind == BlockKind.TEST } == 1) {
                "la lectura de un experimento lleva sus preguntas detrás: sin ellas no mide nada (regla 2)"
            }
            require(reading.reading?.segment?.id == slot.segmentId) {
                "el paso de lectura tiene que leer el trozo ${slot.segmentId} que la plaza ${slot.id} reserva"
            }
            require(arm.name == slot.arm) { "el brazo del plan (${arm.name}) es el de la plaza (${slot.arm})" }
        }

        /** El paso que lee el trozo de la plaza. */
        val reading: PlannedStep get() = steps.first { it.reading != null }

        /** El paso que pregunta por esa lectura, en la ventana inmediata. */
        val questions: PlannedStep get() = steps.first { it.kind == BlockKind.TEST }
    }

    /**
     * No queda plaza sin cumplir: el experimento está leído entero y lo que toca es **cerrarlo**
     * ([ExperimentRepository.finish]) y leer su informe (docs/08 §3.2). No se cierra desde aquí: el plan
     * no escribe nada.
     */
    data class AllSlotsRead(override val run: ExperimentRunRecord) : ExperimentPlan

    /** La plaza que toca no se puede leer, y se dice por qué en vez de saltarla. */
    data class Missing(
        override val run: ExperimentRunRecord,
        val slot: ExperimentSlotRecord,
        val problem: ExperimentSlotProblem,
    ) : ExperimentPlan
}

/**
 * El plan de la próxima sesión del experimento en curso (docs/08 §3.1), como datos y **sin escribir
 * nada**: lo mismo que [PlanBaselineSession] hace con la línea base y [PlanTransferSession] con una ronda
 * de transferencia, y por los mismos motivos.
 *
 * **Qué lee**: el trozo que su plaza reservó al preregistrar, y ninguna decisión más. El reparto —qué
 * brazo va en cada sesión y qué trozo lee cada plaza— se hizo entero antes de la primera sesión y es
 * reproducible por semilla (docs/10 §130b, sin parada anticipada), así que aquí elegir algo sería
 * deshacerlo.
 *
 * **A qué WPM**: al [ExperimentRunRecord.targetWpm] **congelado en la fila**, y nunca al que propondría
 * el adaptativo. Es lo que define la condición —B compara dos modos «al mismo WPM objetivo»— y por eso
 * este caso de uso no conoce [SuggestedStart]: si leyera el objetivo vigente del bucket, el experimento
 * se mediría a una velocidad distinta cada semana y las 24 sesiones no compararían nada. Los brazos que
 * **no imponen ritmo** —el modo 1 de B y de E— van sin WPM pedido: sobre una página lo pone quien lee.
 *
 * **La condición de cada brazo** ([armConditionOf]) se congela desde los ajustes de hoy, como en
 * cualquier lectura, con lo que el brazo exige puesto encima. Lo que los ajustes puedan haber movido por
 * debajo se avisa ([SettingsDrift]) y no se bloquea.
 *
 * **Las preguntas** son las de una medida comparable, del corpus curado y de calidad A (el `Purpose` sale
 * de `session.plannedBy`, docs/06 §1): si al trozo no le queda variante sin usar, el plan lo dice en vez
 * de leer sin poder medir.
 */
@Suppress("LongParameterList") // los tres puertos, los experimentos, el corpus, el léxico y las semillas
class PlanExperimentSession(
    private val texts: TextRepository,
    private val sessions: SessionRepository,
    private val settings: SettingsRepository,
    private val experiments: ExperimentRepository,
    /** Para saber si al trozo le queda variante de calidad A sin usar: sin ella no hay medida (regla 8). */
    private val curated: CuratedSource,
    private val language: LanguageProfile,
    private val seeds: SeedSource,
) {
    private val due = NextExperimentSlot(experiments)

    /** El plan de la sesión que toca, o null si no hay ningún experimento en curso. */
    suspend operator fun invoke(): ExperimentPlan? = due()?.let { plan(it.run, it.slot) }

    /**
     * Lo que se puede hacer con [slot]. Las comprobaciones van en el orden en que se arreglan: primero lo
     * que dice la fila —el brazo y su tamaño de grupo, que no se pueden cambiar—, después el material.
     */
    private suspend fun plan(
        run: ExperimentRunRecord,
        slot: ExperimentSlotRecord?,
    ): ExperimentPlan {
        if (slot == null) return ExperimentPlan.AllSlotsRead(run)
        val base = frozenSettings()
        val arm = armOf(slot.arm)
        val config = arm?.let { armConditionOf(base, run, it) }
        val text = plannedText(slot)
        val unused = text?.let { curated.findUnused(it.segment) }
        return when {
            arm == null -> ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.UNKNOWN_ARM)
            config == null && arm == ReadingMode.CHUNKED ->
                ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.NO_CHUNK_SIZE)
            config == null -> ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.UNKNOWN_ARM)
            text == null -> ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.TEXT_GONE)
            unused == null -> ExperimentPlan.Missing(run, slot, ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT)
            else -> ready(run, slot, arm, text, config, base)
        }
    }

    private suspend fun ready(
        run: ExperimentRunRecord,
        slot: ExperimentSlotRecord,
        arm: ReadingMode,
        text: PlannedText,
        config: SessionConfigSnapshot,
        base: SessionConfigSnapshot,
    ): ExperimentPlan.Ready {
        // Lo que el lector presentará con esa configuración tiene que ser el brazo: si el plan dijera un
        // modo y el lector presentara otro, el paso se guardaría con un modo que no se vio y el
        // experimento no podría separar sus dos condiciones (`readerMode`). Los brazos de página no pasan
        // por ahí: en sus datos, el modo 1 **es** el modo 5 con una fijación por renglón y guía 0
        // (`conventionalPage`), y el modo que se guarda es el del brazo.
        check(!usesRsvpReader(arm) || config.readerMode(paged = false) == arm) {
            "la condición del brazo $arm se presentaría como ${config.readerMode(paged = false)}"
        }
        return ExperimentPlan.Ready(
            run = run,
            slot = slot,
            arm = arm,
            text = text,
            steps = steps(run, arm, text, config),
            drift = drift(run, base),
        )
    }

    /**
     * Los dos pasos: la lectura del trozo de la plaza y sus preguntas inmediatas, como cada texto de la
     * línea base (docs/07 §6.2). El paso de preguntas congela la configuración de **su** lectura, que es
     * la única que describe algo: un paso que no lee no tiene condición propia.
     */
    private fun steps(
        run: ExperimentRunRecord,
        arm: ReadingMode,
        text: PlannedText,
        config: SessionConfigSnapshot,
    ): List<PlannedStep> = listOf(
        PlannedStep(
            index = READING_STEP,
            kind = SessionStepRecord.kindFor(arm),
            mode = arm,
            plannedMillis = EXPERIMENT_READING_MILLIS,
            config = config,
            reading = text,
            // el congelado en la fila, y solo donde la app impone el ritmo (docs/08 §3.1)
            targetWpm = run.targetWpm.takeIf { imposesPace(arm) },
        ),
        PlannedStep(
            index = QUESTIONS_STEP,
            kind = BlockKind.TEST,
            mode = ReadingMode.COMPREHENSION_TEST,
            plannedMillis = EXPERIMENT_QUESTIONS_MILLIS,
            config = config,
            aboutStepIndex = READING_STEP,
            delayBucket = DelayBucket.IMMEDIATE,
            questionCount = EXPERIMENT_QUESTIONS,
        ),
    )

    /**
     * Si los ajustes de hoy presentarían de otra manera la **sesión anterior de este experimento**.
     *
     * **Se compara la condición de *su* brazo, no la de la sesión que viene**: el contrapeso ABBA alterna
     * los dos brazos y sus configuraciones son distintas por construcción (docs/08 §3.1), así que
     * comparar la de ahora con la de la anterior daría un aviso en cada alternancia —y ninguno sería un
     * ajuste movido—. Lo que se compara es lo que aquella lectura **congeló** contra lo que hoy se
     * congelaría para aquel mismo brazo: cualquier diferencia es un ajuste que cambió.
     */
    private suspend fun drift(
        run: ExperimentRunRecord,
        base: SessionConfigSnapshot,
    ): SettingsDrift? {
        val previous = previousReading(run) ?: return null
        val today = armOf(previous.arm)?.let { armConditionOf(base, run, it) }
        return if (today == null || previous.config.sameConditionAs(today)) {
            null
        } else {
            SettingsDrift(previous.session.id, previous.session.startedAt, previous.arm)
        }
    }

    /**
     * La última lectura del experimento: la plaza cumplida de mayor [ExperimentSlotRecord.sessionIndex]
     * —se cumplen en orden, así que es la más reciente—, su sesión y la configuración con que se leyó.
     *
     * La configuración sale de su **paso de lectura**, sea el de una sesión con plan o el paso 0 espejo de
     * una sesión de un texto ([stepsFor]): así vale para las dos formas y no hay que suponer ninguna. Sin
     * paso de lectura no hay con qué comparar, y eso es null y no un aviso.
     */
    private suspend fun previousReading(run: ExperimentRunRecord): PreviousReading? {
        val slot = experiments.slotsOf(run.id).filter { it.sessionId != null }.maxByOrNull { it.sessionIndex }
        val session = slot?.sessionId?.let { sessions.get(it) }
        val config = session?.let { one -> sessions.stepsFor(one).firstOrNull { it.textId != null }?.config }
        return if (slot == null || session == null || config == null) {
            null
        } else {
            PreviousReading(session, slot.arm, config)
        }
    }

    /**
     * Los ajustes de hoy congelados, como en cualquier lectura. La semilla de la alternancia A/B se
     * sortea **mirando la estrategia y no si el ORP está encendido ahora**: el brazo con ORP lo enciende
     * él ([armConditionOf]), y un brazo con ORP y estrategia A/B sin semilla no sabría alternar. Cada
     * brazo se queda con ella solo si presenta ORP.
     */
    private suspend fun frozenSettings(): SessionConfigSnapshot {
        val prefs = settings.preferences.first().coherent()
        val seed = if (prefs.orpStrategyId == OrpStrategyId.AB) seeds.nextSeed() else null
        return SessionConfigSnapshot.of(prefs, language.lexicon.id, orpAbSeed = seed)
    }

    /** El texto y el trozo de la plaza; null si alguno no está o el trozo no es de ese texto. */
    private suspend fun plannedText(slot: ExperimentSlotRecord): PlannedText? {
        val text = texts.get(slot.textId)
        val segment = texts.segment(slot.segmentId)?.takeIf { it.textId == slot.textId }
        // un texto del corpus es de un solo trozo (docs/06 §2.2): se enseña como «texto entero»
        return if (text == null || segment == null) null else PlannedText(text, segment, chunkPosition = null)
    }

    /** La última lectura del experimento, para el aviso de [SettingsDrift]. */
    private data class PreviousReading(
        val session: SessionRecord,
        val arm: String,
        val config: SessionConfigSnapshot,
    )

    private companion object {
        /** El paso que lee, y el que pregunta por él. Son los dos únicos. */
        const val READING_STEP = 0
        const val QUESTIONS_STEP = 1
    }
}

/**
 * Ata la plaza a la sesión que la cumple, **al empezar a leerla y no al terminar**: empezar ya gasta el
 * trozo —la lectura lo marca al abrirse (`markStepStarted`)— igual que en la línea base, y una plaza que
 * se atara al cerrar dejaría fuera del experimento justo las sesiones que se abandonan a mitad, que son
 * las que más falta hace contar.
 *
 * **Una plaza cumplida no se reasigna**, y por eso esto devuelve el [ExperimentWriteOutcome] y no un
 * booleano de éxito: con `ALREADY_DONE` la plaza ya tenía otra sesión y la de quien llama **no cuenta**
 * en el experimento. Hay que enseñárselo en vez de dejarle creer que sí (el mismo criterio que la sonda
 * de retención, `ProbeWriteOutcome`).
 *
 * Lo que comprueba antes de escribir son errores de cableado, no cosas que el lector pueda provocar: una
 * sesión que no es de experimento, o que es de otro experimento o de otro brazo, atada a esta plaza
 * mediría una condición en la casilla de la otra, y eso no se arregla después.
 */
class ClaimExperimentSlot(
    private val sessions: SessionRepository,
    private val experiments: ExperimentRepository,
) {
    suspend operator fun invoke(
        slot: ExperimentSlotRecord,
        sessionId: String,
    ): ExperimentWriteOutcome {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        require(session.plannedBy == SessionOrigin.EXPERIMENT) {
            "la sesión $sessionId no es de un experimento: la planificó ${session.plannedBy}"
        }
        require(session.experimentRunId == slot.runId && session.experimentArm == slot.arm) {
            "la sesión $sessionId dice ${session.experimentRunId}/${session.experimentArm} y la plaza " +
                "${slot.id}, ${slot.runId}/${slot.arm}"
        }
        return experiments.linkSession(slot.id, sessionId)
    }
}

/**
 * La configuración congelada del brazo [arm] sobre los ajustes [base], o null si ese brazo no se puede
 * presentar: un modo que no lee un texto con su propio ritmo, o el modo 4 sin palabras por fijación en la
 * fila. Es lo que hace que un brazo **sea** una condición y no solo un nombre.
 *
 * - **Modos 2 y 3** (palabra a palabra): una palabra por presentación, con ORP o sin él. Es el ORP del
 *   brazo y no el de Ajustes: el experimento C compara justo eso.
 * - **Modo 4**: las palabras por fijación **congeladas en la fila** y el **ORP apagado**. Con el ORP
 *   encendido, D compararía dos cosas a la vez —agrupar y anclar— y su brazo rival, el modo 2, lo lleva
 *   apagado por definición (`readerMode`: con ORP sería el modo 3).
 * - **Modo 1**: la página de la condición de control, una columna y sin marcapasos, la misma que congela
 *   la línea base (docs/07 §2.4). **No lleva marcapasos ni al WPM objetivo**: el modo 1 con marcapasos es
 *   otro modo (`CONVENTIONAL_PACED`, docs/10 §54d) y guardarlo bajo el brazo `CONVENTIONAL` diría que se
 *   leyó en un modo que no fue. De ahí una limitación que conviene saber: el «mismo WPM objetivo» que
 *   docs/08 §3 pide para B **no se le puede imponer** a su brazo de página, así que lo que compara B es
 *   el modo 2 al objetivo congelado contra el modo 1 al ritmo de quien lee.
 * - **Modo 5**: la página con las zonas y la guía de los ajustes. Esas dos **no las congela la fila**, así
 *   que en el experimento E la condición se sostiene con el aviso de [SettingsDrift] y con lo que el
 *   informe cuente al final; E no es ejecutable hoy (docs/10 §176d).
 */
fun armConditionOf(
    base: SessionConfigSnapshot,
    run: ExperimentRunRecord,
    arm: ReadingMode,
): SessionConfigSnapshot? = when (arm) {
    ReadingMode.RSVP -> base.wordByWord(orp = false)
    ReadingMode.RSVP_ORP -> base.wordByWord(orp = true)
    ReadingMode.CHUNKED ->
        run.chunkWordsPerFixation
            ?.takeIf { it > FixationLimits.MIN_WORDS_PER_FIXATION }
            ?.let { base.copy(wordsPerFixation = it, orpEnabled = false, orpAbSeed = null) }
    ReadingMode.CONVENTIONAL -> base.conventionalPage(pacerWpm = null, columns = ConventionalColumns.ONE)
    ReadingMode.CONVENTIONAL_PACED -> base.conventionalPage(pacerWpm = run.targetWpm)
    ReadingMode.GUIDED_FIXATIONS -> base.asPaged()
    // ninguno presenta un texto con su propio ritmo, así que ninguno puede ser una condición
    ReadingMode.SPEED_TEST,
    ReadingMode.SKIMMING,
    ReadingMode.PERIPHERAL_DRILL,
    ReadingMode.COMPREHENSION_TEST,
    ReadingMode.ADAPTIVE,
    // la lectura en páginas no mide nada, así que tampoco puede ser una condición (G576)
    ReadingMode.COMFORT,
    -> null
}

/**
 * Si las dos configuraciones congeladas describen la **misma condición**: iguales en todo lo que **las
 * dos** registraron, menos en la semilla de la alternancia del ORP, que se sortea por sesión y no es un
 * ajuste (docs/04 §3.1), así que dos lecturas con semillas distintas se leyeron igual.
 *
 * **Lo que una de las dos no registró no se compara** (G588). Una fila anterior a la v12 —migrada o
 * subida de un volcado— lleva [SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED] en el interlineado y null
 * en el justificado, los guiones y la animación del paso de página, y una de hoy lleva lo que pintó. Lo
 * mismo una anterior a la v13 con el desplazamiento continuo, en null. Comparadas tal cual, un experimento
 * que atraviesa la actualización «cambiaría de condición» sin que nadie tocara nada. Así que un campo sin
 * registrar, en cualquiera de los dos lados, es compatible con cualquier valor del otro; todos los demás, y
 * esos cinco cuando los dos los registraron, se comparan como siempre. Lo que esto no puede decir es si
 * aquellos cinco eran iguales: no se sabe, y no se cuenta ni como igual ni como distinto. Por eso la regla
 * no es transitiva —una fila sin registrar es compatible con dos de hoy que difieran entre sí— y no se debe
 * usar para agrupar lecturas en clases.
 *
 * Lo necesitan las dos mitades de G336 y por eso la regla es una sola: el aviso de antes de empezar
 * ([SettingsDrift]) y el recuento del informe, que dice cuántas lecturas del experimento divergen de la
 * primera de su brazo (docs/08 §3.2). Con dos reglas, la prevención y la detección podrían discrepar.
 */
fun SessionConfigSnapshot.sameConditionAs(other: SessionConfigSnapshot): Boolean =
    comparableWith(other) == other.comparableWith(this)

/**
 * Esta configuración con lo que no entra en [sameConditionAs] igualado: sin la semilla del ORP y con el
 * centinela en cada campo de la v12 o de la v13 que [other] no registró. Aplicada a los dos lados, los deja con el
 * centinela en los mismos campos, y lo que queda distinto es lo que de verdad se sabe distinto.
 */
private fun SessionConfigSnapshot.comparableWith(other: SessionConfigSnapshot): SessionConfigSnapshot = copy(
    orpAbSeed = null,
    lineHeightEm = if (other.lineHeightEm == SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED) {
        SessionConfigSnapshot.LINE_HEIGHT_NOT_RECORDED
    } else {
        lineHeightEm
    },
    justified = justified.takeIf { other.justified != null },
    hyphenated = hyphenated.takeIf { other.hyphenated != null },
    pageTurnAnimated = pageTurnAnimated.takeIf { other.pageTurnAnimated != null },
    continuousScroll = continuousScroll.takeIf { other.continuousScroll != null },
)

/**
 * El brazo con ese nombre, o null si esta versión no conoce ese modo. La fila lo guarda por su nombre a
 * propósito ([ExperimentSlotRecord.arm]), y un nombre desconocido es un caso previsto —una fila de un
 * volcado de otra versión— y no un fallo, como en `TransferProbe.of`.
 */
private fun armOf(name: String): ReadingMode? = ReadingMode.entries.firstOrNull { it.name == name }

/**
 * Palabra a palabra (modos 2 y 3): una palabra por presentación, con ORP o sin él. La semilla de la
 * alternancia se queda **solo si el ORP va encendido**: guardarla en una lectura sin ORP diría que hubo
 * una alternancia que no hubo.
 */
private fun SessionConfigSnapshot.wordByWord(orp: Boolean): SessionConfigSnapshot = copy(
    wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
    orpEnabled = orp,
    orpAbSeed = orpAbSeed.takeIf { orp },
)

/**
 * Si el brazo lee en el lector del RSVP (modos 2, 3 y 4), que es el que decide el modo por lo congelado
 * (`readerMode`). Los de página van por el otro lector y su modo lo dice el brazo.
 */
private fun usesRsvpReader(arm: ReadingMode): Boolean =
    ModeFamily.of(arm) == ModeFamily.WORD_BY_WORD || ModeFamily.of(arm) == ModeFamily.CHUNKED

/**
 * Si la app le impone el ritmo: entonces el paso lee al WPM congelado en la fila. Sobre una página libre
 * —el modo 1 de B y de E— el ritmo lo pone quien lee, y pedir velocidad ahí sería medir otra cosa.
 */
private fun imposesPace(arm: ReadingMode): Boolean = ModeFamily.of(arm) != ModeFamily.FREE_PAGE

/**
 * Los minutos orientativos de la lectura 🟦: docs/08 §3.1 no le pone duración a una sesión de
 * experimento, así que se usan los de una lectura de la línea base, que es la medida más parecida —un
 * texto curado de un solo trozo con sus preguntas (docs/07 §6.2)—. Como en el resto de los planes, la
 * lectura lee su trozo entero y estos minutos solo se enseñan antes de empezar.
 *
 * `PlanTransferSession` tiene los mismos números por lo mismo y los tiene privados: si aparece un tercer
 * plan con ellos, el sitio de los dos es una sola casa.
 */
private val EXPERIMENT_READING_MILLIS: Long = Duration.ofMinutes(5).toMillis()

/** Ver [EXPERIMENT_READING_MILLIS]: los tres minutos de preguntas de una lectura de la línea base. */
private val EXPERIMENT_QUESTIONS_MILLIS: Long = Duration.ofMinutes(3).toMillis()

/**
 * Empieza la sesión de la plaza que toca: la escribe con sus dos pasos y **ata la plaza en el acto**
 * ([ClaimExperimentSlot]).
 *
 * **Por qué las dos cosas van juntas y aquí.** Escribir la sesión sin atar la plaza dejaría una lectura
 * de experimento que el informe no vería —las lecturas las encuentra por las plazas— y, peor, la plaza
 * seguiría libre: la siguiente sesión volvería a repartir el mismo trozo y una de las dos lecturas
 * mediría sobre un texto ya leído. Atar sin escribir no se puede: la plaza nombra una sesión.
 *
 * **Se ata al empezar y no al terminar**, por lo mismo que la línea base gasta su texto al abrirlo: una
 * plaza que se atara al cerrar dejaría fuera del experimento justo las sesiones que se abandonan a
 * mitad, que son las que más falta hace contar (KDoc de [ClaimExperimentSlot]).
 *
 * **Lo que devuelve no es solo el identificador**, y eso es lo que impide una medida fantasma: si la
 * plaza ya tenía sesión, esta lectura **no cuenta** en el experimento y quien llama tiene que decirlo en
 * vez de llevar a leer. Por eso [Started.SlotTaken] llega **sin** haber escrito nada.
 */
class StartExperimentSession(
    private val sessions: SessionRepository,
    private val experiments: ExperimentRepository,
    private val claim: ClaimExperimentSlot,
    private val clock: Clock,
    private val ids: IdSource,
) {
    private val starting = Mutex()

    /** Qué pasó al intentar empezar. */
    sealed interface Started {
        /** La sesión escrita y la plaza atada: se puede ir a leer. */
        data class Ready(val sessionId: String) : Started

        /**
         * La plaza ya la cumplió otra sesión, así que **no se ha escrito nada**: escribir una lectura que
         * el experimento no va a contar gastaría su texto para nada.
         */
        data object SlotTaken : Started
    }

    suspend operator fun invoke(
        plan: ExperimentPlan.Ready,
        device: DeviceContext,
    ): Started = starting.withLock {
        // Se vuelve a leer la plaza **dentro** del cerrojo: entre planificar y empezar puede haberla
        // cumplido otra sesión, y entonces no hay nada que escribir. El `linkSession` de abajo sigue
        // siendo la garantía de verdad —es atómico en la base—; esto solo evita la sesión vacía.
        val fresh = experiments.slotsOf(plan.run.id).firstOrNull { it.id == plan.slot.id }
        if (fresh == null || fresh.sessionId != null) return@withLock Started.SlotTaken
        val sessionId = write(plan, device)
        when (claim(plan.slot, sessionId)) {
            ExperimentWriteOutcome.APPLIED -> Started.Ready(sessionId)
            // Carrera perdida contra otra escritura: la sesión queda abierta, sin leer y sin gastar su
            // texto —la lectura lo marca al abrirse, y a esta no se va a ir—, y caduca como cualquier
            // otra sesión abierta. Lo que no puede pasar es llevar a leerla como si contara.
            ExperimentWriteOutcome.ALREADY_DONE -> Started.SlotTaken
        }
    }

    /** La fila de la sesión y sus dos pasos, con lo que congeló el preregistro. */
    private suspend fun write(
        plan: ExperimentPlan.Ready,
        device: DeviceContext,
    ): String {
        val reading = plan.reading
        val session = SessionOpening(
            mode = ReadingMode.ADAPTIVE,
            text = plan.text.text,
            segmentId = null,
            config = reading.config,
            // El WPM de la fila del experimento en los brazos con marcapasos; en el modo 1 nadie pide
            // velocidad, como en la línea base, y por eso el plan deja `targetWpm` nulo (`imposesPace`).
            initialWpm = reading.targetWpm ?: NO_REQUESTED_SPEED,
            origin = SessionOrigin.EXPERIMENT,
            role = reading.role,
            // Un experimento no cuenta para ningún nivel (docs/10 §118b) y no alimenta la curva
            // (docs/04 §6.6): sin nivel, como la línea base.
            levelId = null,
            planKind = SessionPlanKind.EXPERIMENT,
            experimentRunId = plan.run.id,
            experimentArm = plan.arm.name,
        ).record(ids.newId(), clock.instant(), device)
        sessions.createWithSteps(session, plan.steps.map { it.toRecord(session.id) })
        return session.id
    }

    private companion object {
        /** Sin ritmo impuesto no hay velocidad pedida: 0, como en la lectura libre del modo 1. */
        const val NO_REQUESTED_SPEED = 0
    }
}
