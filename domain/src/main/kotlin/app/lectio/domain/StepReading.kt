package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionRole
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.StepStatus
import app.lectio.core.model.UserPreferences
import app.lectio.engine.rsvp.RsvpItems
import java.time.Clock
import java.time.Instant

/*
 * Leer un paso de una sesión con plan (docs/07 §7.1 y docs/02 §4): prepararlo, guardar sus
 * fragmentos y cerrarlo. Lo usa el lector a través de su costura con la sesión (`SessionBinding`)
 * cuando la navegación le pasa un `stepIndex`: se engancha a la sesión ya abierta, lee el texto, el
 * trozo y la configuración congelados del paso, guarda cada fragmento con su `stepIndex` y, al
 * terminar, marca el paso sin cerrar la sesión. Abrir y cerrar la sesión, y decidir qué paso toca,
 * es del plan (`NextStep` y el cierre), no de aquí.
 */

/**
 * Lo que el lector necesita para leer un paso: el material con la configuración congelada del paso
 * (regla 6), dónde empieza, a qué velocidad, si la puede cambiar y con qué papel.
 */
@Suppress("LongParameterList") // es un contenedor: todo lo que el lector pregunta a un paso, de una vez
class StepReading(
    val session: SessionRecord,
    val step: SessionStepRecord,
    /** El texto y el trozo del paso, congelados con su snapshot, no con los ajustes de hoy. */
    val material: ReadingMaterial,
    /** Los fragmentos ya guardados de **este** paso, en orden; vacío si no ha empezado. */
    val fragments: List<BlockRecord>,
    /** La palabra por la que empieza: 0, o la siguiente a la última vista de este paso al retomarlo. */
    val startWord: Int,
    /**
     * El WPM de partida: el que fijó el plan (`targetWpm`) o, al retomar, el del último tramo del
     * último fragmento de este paso; sin ninguno de los dos, el de los ajustes. En el par es siempre
     * el del plan. Fuera del par, dentro del rango en que el lector lo deja moverse: el tope es el
     * **congelado** en el paso (`config.maxWpm`, regla 6) y el mínimo, el de hoy, que no se congela y
     * se aplica en vivo (G22).
     */
    val wpm: Int,
    /**
     * Si el lector no deja cambiar la velocidad: los dos pasos del par de la sesión completa, que es
     * la condición de docs/07 §7.1 (docs/07 §7.1). En el resto de pasos, sí.
     */
    val speedLocked: Boolean,
    /** El papel del paso para el adaptativo (docs/04 §6.5); null si no se guardó. */
    val role: SessionRole?,
) {
    /** Si el paso ya tiene fragmentos: se sigue donde se dejó. */
    val resuming: Boolean get() = fragments.isNotEmpty()

    /**
     * El progreso del paso sobre los ítems ya medidos ([items] sale de la pantalla, docs/04 §3.2),
     * repuesto con los fragmentos y los recuentos de este paso ([restoreStep]). Es el que
     * [RecordStepBlock] espera: uno nuevo, sin reponer, sobre un paso que ya tiene fragmentos no lo
     * admite. Es el de cuando se preparó: se pide una vez por pasada y se sigue usando al guardar cada
     * fragmento; para otra pasada sobre el mismo paso se vuelve a preparar.
     */
    fun progress(items: RsvpItems): SessionProgress =
        SessionProgress(material.tokens, items, material.content).also { it.restoreStep(step, fragments) }
}

/**
 * Prepara la lectura de un paso de una sesión con plan abierta: su texto y su trozo con la
 * configuración congelada del paso ([PrepareReading] con `frozen`), y, si se retoma, la palabra y la
 * velocidad por las que sigue **con los fragmentos de ese paso solos** (docs/02 §4). Los
 * de los demás pasos son de otro trozo, y a veces de otro texto: sus índices de palabra no dicen nada
 * de este.
 *
 * El paso tiene que leer un texto y estar pendiente: uno hecho no se vuelve a leer, y uno saltado no
 * se lee.
 */
class PrepareStepReading(
    private val sessions: SessionRepository,
    private val prepareReading: PrepareReading,
) {
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
    ): StepReading {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        require(session.planKind != SessionPlanKind.READING) {
            "la sesión $sessionId es de un texto: se lee sin pasos, con su propia sesión"
        }
        require(session.isOpen) { "la sesión $sessionId está cerrada: sus pasos ya no se leen" }
        val steps = sessions.stepsOf(sessionId)
        val step = requireNotNull(steps.firstOrNull { it.stepIndex == stepIndex }) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        val textId = requireNotNull(step.textId) { "el paso $stepIndex de $sessionId no lee ningún texto" }
        require(step.status == StepStatus.PENDING) { "el paso $stepIndex de $sessionId ya está ${step.status}" }

        val material = prepareReading(textId, step.segmentId, frozen = step.config)
        val fragments = sessions.blocksOf(sessionId).filter { it.stepIndex == stepIndex }.sortedBy { it.orderIndex }
        val target = step.targetWpm
        val locked = stepIndex in comparedPair(steps) && target != null
        return StepReading(
            session = session,
            step = step,
            material = material,
            fragments = fragments,
            startWord = nextWordAfter(fragments, material.tokens.count { it.isWord }),
            wpm = if (locked && target != null) target else startWpm(step, fragments, material.preferences),
            speedLocked = locked,
            role = SessionRole.of(step.role),
        )
    }

    /**
     * El del último tramo si se retoma; si no, el del plan; si no, el de los ajustes. Entre el mínimo
     * de hoy y el tope congelado del paso, como el lector (`ReaderViewModel`): el tope de los ajustes
     * de hoy cambiaría a mitad de la sesión lo que el plan fijó al planificarla (docs/07
     * §7.1), y un sondeo se haría a otra velocidad.
     */
    private suspend fun startWpm(
        step: SessionStepRecord,
        fragments: List<BlockRecord>,
        prefs: UserPreferences,
    ): Int {
        val resumed = fragments.lastOrNull()?.let { last ->
            sessions.segmentsOf(last.id).lastOrNull()?.nominalWpm ?: last.nominalWpm
        }
        val wpm = resumed?.takeIf { it > 0 } ?: step.targetWpm ?: prefs.defaultWpm
        val max = step.config.maxWpm
        return wpm.coerceIn(prefs.minWpm.coerceAtMost(max - 1), max)
    }
}

/**
 * El dispositivo con que empieza a leerse un paso de una sesión con plan, en la fila de la sesión (docs/03
 * §2.3), que es la que lo guarda para las lecturas: el paso no tiene columnas del dispositivo
 * (docs/03 §2.4). Lo llaman el lector y el modo 1 al empezar la lectura de un paso, con el
 * dispositivo de la pantalla que presenta, que ya pidió el modo de más refresco (`PresentationWindowEffects`).
 *
 * - **El ahorro de batería** activo ahora marca la sesión, como si lo hubiera estado al empezar (G18), y
 *   los pasos que se cierren desde ahora quedan fuera del análisis (docs/04 §6.6). Devuelve si
 *   la marca **ahora**: docs/10 §106d pide aviso **y** marca, así que quien lee sabe antes de empezar que
 *   lo que lea desde ahora no cuenta, aunque no sea la primera lectura de la sesión.
 * - **El refresco** lo toma la fila en la **primera lectura** de la sesión —ningún paso que lee ha
 *   empezado—: la sesión la abre «Entrenar», que no presenta nada ni pide el modo de más refresco, y en una
 *   pantalla de refresco adaptativo puede leer 60 Hz donde el lector presenta a 120. Quien convierta a
 *   fotogramas los errores de las muestras con el refresco de la sesión (docs/08 §7) lo haría con un
 *   periodo equivocado. Después no se toca: la fila describe las lecturas de la sesión desde la primera.
 * - **El paso guarda los dos**, su refresco y su ahorro de batería, con [stepIndex]: una sesión de 27
 *   minutos presenta en cuatro modos y una pantalla de refresco adaptativo puede cambiar de tasa entre dos
 *   pasos, y entonces la fila de la sesión ya no describe a los posteriores. Con eso, cada paso se puede
 *   convertir a fotogramas con el periodo con que se presentó, y se sabe **en cuál** se activó el ahorro,
 *   que en la fila queda marcado para siempre desde la primera vez que se ve.
 *
 * Una sesión que no existe, cerrada o de un texto no se toca: la de un texto la retoma
 * [SessionLifecycle.resume], que la cierra si el refresco cambió.
 */
suspend fun SessionRepository.noteStepDevice(
    sessionId: String,
    stepIndex: Int,
    device: DeviceContext,
): Boolean {
    val session = get(sessionId)?.takeIf { it.isOpen && it.planKind != SessionPlanKind.READING } ?: return false
    val steps = stepsOf(sessionId)
    val firstReading = steps.none { it.textId != null && it.startedAt != null }
    val marks = device.powerSaveActive && !session.powerSaveActive
    val noted = session.copy(
        powerSaveActive = session.powerSaveActive || device.powerSaveActive,
        displayRefreshHz = if (firstReading) device.displayRefreshHz else session.displayRefreshHz,
    )
    if (noted != session) update(noted)
    steps.firstOrNull { it.stepIndex == stepIndex }?.let { step ->
        val withDevice = step.copy(
            displayRefreshHz = device.displayRefreshHz,
            powerSaveActive = device.powerSaveActive,
        )
        if (withDevice != step) updateStep(withDevice)
    }
    return marks
}

/**
 * Marca que la lectura de un paso **empezó**: su `startedAt`, con el instante en que su página se maquetó
 * y se vio, si no lo tenía ya. Devuelve si lo escribió esta llamada.
 *
 * Lo llama el modo 1 de un paso al abrir ([app.lectio.feature.reader] `StepConventional.open`), porque ahí
 * no hay fragmentos que lo escriban: el modo 1 no guarda nada hasta «he terminado», así que una lectura
 * abandonada a medias —o muerta con el proceso— no dejaba **ningún** rastro. Y el rastro hace falta: el
 * texto se ha visto, la biblioteca tiene que decir que se empezó, el trozo no se puede rebanar de nuevo
 * (`STEP_READ_OR_RESUMABLE`) y un texto reservado para la línea base queda gastado, que es lo que
 * [PlanBaselineSession] mira para no medir sobre un texto ya leído. Un paso de lectura con fragmentos
 * ya lo escribe al guardar el primero ([RecordStepBlock]).
 *
 * **Va después de [noteStepDevice]**, que decide si esta es la primera lectura de la sesión —y por tanto si
 * la fila toma el refresco de la pantalla— precisamente por el `startedAt` de sus pasos.
 *
 * Solo escribe una vez y solo en un paso que lee un texto: la segunda pasada sobre el mismo paso conserva
 * el instante de la primera, que es cuando el texto se vio.
 */
suspend fun SessionRepository.markStepStarted(
    sessionId: String,
    stepIndex: Int,
    at: Instant,
): Boolean {
    val step = stepsOf(sessionId)
        .firstOrNull { it.stepIndex == stepIndex && it.textId != null && it.startedAt == null }
        ?: return false
    updateStep(step.copy(startedAt = at))
    return true
}

/**
 * Los dos pasos del **par** de la sesión completa (docs/07 §7.1): la lectura RSVP y la
 * RSVP con ORP, dos trozos seguidos del mismo texto al mismo WPM del plan. Son los únicos pasos del
 * plan con esos dos tipos; si falta uno de los dos, no hay par y devuelve vacío. Los dos llevan el
 * WPM bloqueado ([StepReading.speedLocked]) y, con un conjunto curado, enseñan 3 preguntas cada uno
 * como cualquier conjunto (`PrepareStepQuestions`), para comparar lo mismo con lo mismo.
 */
fun comparedPair(steps: List<SessionStepRecord>): Set<Int> {
    val candidates = steps.filter { it.textId != null && it.targetWpm != null && it.kind in PAIR_KINDS }
    val complete = PAIR_KINDS.all { kind -> candidates.any { it.kind == kind } }
    return if (complete) candidates.map { it.stepIndex }.toSet() else emptySet()
}

private val PAIR_KINDS = setOf(BlockKind.RSVP, BlockKind.RSVP_ORP)

/** Lo que deja un fragmento de un paso: la sesión y el paso al día, y el fragmento guardado. */
data class RecordedStepBlock(
    val session: SessionRecord,
    val step: SessionStepRecord,
    val block: BlockRecord,
)

/**
 * Guarda un fragmento de un paso de lectura (docs/03 §2.4: lo leído entre dos puntos de
 * guardado, G17) con su `stepIndex`, y **suma** lo que añade a los agregados del paso y a los de la
 * sesión, las tres cosas en una transacción ([SessionRepository.saveStepBlock] con la sesión).
 *
 * - **El paso** lee un texto, así que sus agregados son los de [SessionProgress] —palabras distintas
 *   de ese trozo, tiempo, WPM nominal ponderado, retrocesos, timing—, como los de una sesión de un
 *   texto. El progreso tiene que ser el del paso guardado ([StepReading.progress]): si no lo es, falla
 *   en vez de sustituir lo guardado por lo de una pasada.
 * - **La sesión** lee varios textos: a sus agregados se les suma lo que el fragmento añadió al paso
 *   (lo de después menos lo de antes) y sus pausas y cambios de velocidad, que el paso no guarda. Así
 *   la sesión es la suma de sus pasos de lectura y nunca se queda con los de un texto solo, que es lo
 *   que haría `withProgress` (el de [RecordBlock], que sustituye). Su `timingValid` es el de todos y
 *   su jitter, el mayor. **Su velocidad no se toca**: con modos distintos en una sesión, una media de
 *   WPM no describe ninguno (G90). El nominal se queda en el de partida y el conseguido en cero hasta
 *   el cierre, que pone los del paso del nivel, su paso principal (`closedWithSteps`).
 * - **El fragmento** es del tipo y del modo del paso, que es lo que el plan dice que se lee, y su
 *   `orderIndex` sigue al mayor de la sesión: los fragmentos de todos sus pasos van en un orden.
 *
 * El paso empieza (`startedAt`) con su primer fragmento.
 */
class RecordStepBlock(
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
        progress: SessionProgress,
        outcome: BlockOutcome,
    ): RecordedStepBlock {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        require(session.planKind != SessionPlanKind.READING) {
            "la sesión $sessionId es de un texto: sus fragmentos se guardan con RecordBlock"
        }
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        require(step.textId != null) { "el paso $stepIndex de $sessionId no lee ningún texto" }
        check(step.status == StepStatus.PENDING) { "el paso $stepIndex de $sessionId ya está ${step.status}" }
        val before = step.withProgress(progress)
        check(before.totals() == step.totals()) {
            "el progreso no es el del paso $stepIndex guardado: se repone con StepReading.progress (restoreStep)"
        }

        val report = outcome.recorder.report()
        val tally = progress.addBlock(
            recorder = outcome.recorder,
            segments = outcome.segments,
            activeNanos = outcome.activeNanos,
            jitterP95Nanos = report.p95AbsErrorNanos,
            valid = report.timingValid,
        )
        outcome.interactions.forEach { progress.count(it.type) }
        val blockId = ids.newId()
        val block = outcome.toBlockRecord(
            blockId = blockId,
            sessionId = sessionId,
            orderIndex = sessions.blocksOf(sessionId).maxOfOrNull { it.orderIndex + 1 } ?: 0,
            tally = tally,
            endedAt = clock.instant(),
            spec = BlockSpec(step.mode, step.kind),
            stepIndex = stepIndex,
        )
        val after = step.withProgress(progress).copy(startedAt = step.startedAt ?: outcome.startedAt)
        val updated = session.accumulating(before, after, outcome.interactions)
        sessions.saveStepBlock(
            step = after,
            block = block,
            segments = outcome.segmentRecords(blockId),
            samples = outcome.sampleRecords(blockId, step.config.timingSampleRate),
            events = outcome.eventRecords(blockId),
            session = updated,
        )
        return RecordedStepBlock(updated, after, block)
    }
}

/**
 * Cierra un paso de lectura: `DONE`, con su `completedAt` y su exclusión del análisis
 * (docs/04 §6.6): fuera si no se completó, si su timing no fue válido, si el texto se
 * extrajo mal o si la sesión va con el ahorro de batería. Sus agregados ya están en él: los fue
 * sumando cada fragmento ([RecordStepBlock]). [completed] es que la lectura llegó al final y se vio
 * entera; lo decide el lector.
 *
 * `extractionQualityLow` es el del paso, o el del texto si el plan no lo marcó: es la misma medida
 * con que [SessionLifecycle.start] marca una sesión de un texto. No cierra la sesión ni toca los
 * pasos de preguntas: los que preguntan por una lectura incompleta se saltan al llegar a ellos, y los
 * de una completa pero excluida preguntan igual (`PrepareStepQuestions`). Cerrar otra vez un paso ya
 * cerrado lo devuelve como está.
 *
 * El paso del modo 1 no se cierra aquí: [RecordConventionalStep] lo cierra con la misma regla
 * ([closedIn]) en la escritura que guarda su lectura.
 */
class CompleteReadingStep(
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
        completed: Boolean,
    ): SessionStepRecord {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        requireNotNull(step.textId) { "el paso $stepIndex de $sessionId no lee ningún texto" }
        if (step.status != StepStatus.PENDING) return step
        val done = step.closedIn(session, texts, sessions, completed, clock.instant())
        sessions.updateStep(done)
        return done
    }
}

/**
 * El paso de lectura cerrado en [at] (docs/04 §6.6): `DONE`, [completed] y fuera del análisis con la
 * regla de la sesión ([isExcludedFromAnalysis], las seis causas): si no se completó, si su timing no fue
 * válido, si su texto se extrajo mal —lo marcó el plan o lo dice el texto ahora—, si [session] va con el
 * ahorro de batería, si el paso es en páginas (G577) o si su trozo ya tenía palabras leídas en páginas
 * antes de que el paso empezara (G676), que se deduce de [sessions] solo si ninguna de las otras lo aparta
 * ya (`closedWithPagesReadBefore`). Sus agregados son los que trae.
 */
internal suspend fun SessionStepRecord.closedIn(
    session: SessionRecord,
    texts: TextRepository,
    sessions: SessionRepository,
    completed: Boolean,
    at: Instant,
): SessionStepRecord {
    val qualityLow = extractionQualityLow ||
        textId?.let { texts.get(it) }?.let { it.extractionQuality < SessionLifecycle.LOW_EXTRACTION_QUALITY } == true
    val done = copy(
        status = StepStatus.DONE,
        completed = completed,
        completedAt = at,
        extractionQualityLow = qualityLow,
    )
    return sessions.closedWithPagesReadBefore<SessionStepRecord>(
        readings = listOf(done),
        excluded = { it.excludedFromAnalysis },
    ) { pages ->
        done.copy(
            excludedFromAnalysis = isExcludedFromAnalysis(
                completed = completed,
                timingValid = timingValid,
                extractionQualityLow = qualityLow,
                powerSaveActive = session.powerSaveActive,
                mode = mode,
                readInPagesBefore = pages,
            ),
        )
    }
}

/** Los agregados de un paso de lectura a partir de lo acumulado en su texto, como `withProgress` en la sesión. */
internal fun SessionStepRecord.withProgress(progress: SessionProgress): SessionStepRecord = copy(
    wordsPresented = progress.wordsPresented,
    charsPresented = progress.charsPresented,
    syllablesPresented = progress.syllablesPresented,
    activeMillis = progress.activeNanos / RecordBlock.NANOS_PER_MILLI,
    nominalMillis = RecordBlock.roundedMillis(progress.nominalNanos),
    nominalWpm = progress.nominalWpm,
    achievedWpm = RecordBlock.wpm(progress.wordsPresented, progress.activeNanos),
    backtrackCount = progress.backtrackCount,
    timingValid = progress.timingValid,
    timingJitterP95Nanos = progress.timingJitterP95Nanos,
)

/**
 * La sesión con lo que un fragmento añadió a su paso ([after] menos [before]) y sus pausas y cambios
 * de velocidad ([interactions]), que el paso no guarda (docs/03 §2.4). Suma recuentos y tiempos, y la
 * validez y el jitter de todos sus pasos; su WPM nominal y el conseguido no los toca (G90, [RecordStepBlock]).
 */
internal fun SessionRecord.accumulating(
    before: SessionStepRecord,
    after: SessionStepRecord,
    interactions: List<InteractionDraft>,
): SessionRecord = copy(
    wordsPresented = wordsPresented + after.wordsPresented - before.wordsPresented,
    charsPresented = charsPresented + after.charsPresented - before.charsPresented,
    syllablesPresented = syllablesPresented + after.syllablesPresented - before.syllablesPresented,
    activeMillis = activeMillis + after.activeMillis - before.activeMillis,
    nominalMillis = nominalMillis + after.nominalMillis - before.nominalMillis,
    backtrackCount = backtrackCount + after.backtrackCount - before.backtrackCount,
    pauseCount = pauseCount + interactions.count { it.type == InteractionType.PAUSE },
    speedAdjustCount = speedAdjustCount + interactions.count { it.type in SPEED_CHANGES },
    timingValid = timingValid && after.timingValid,
    timingJitterP95Nanos = maxOf(timingJitterP95Nanos, after.timingJitterP95Nanos),
)

private val SPEED_CHANGES = setOf(InteractionType.SPEED_UP, InteractionType.SPEED_DOWN)

/** Lo que un paso acumula de sus fragmentos, en las unidades en que se guarda. */
private data class StepTotals(
    val words: Int,
    val chars: Int,
    val syllables: Int,
    val activeMillis: Long,
    val nominalMillis: Long,
    val nominalWpm: Int,
    val backtracks: Int,
    val timingValid: Boolean,
    val jitterP95Nanos: Long,
)

private fun SessionStepRecord.totals() = StepTotals(
    words = wordsPresented,
    chars = charsPresented,
    syllables = syllablesPresented,
    activeMillis = activeMillis,
    nominalMillis = nominalMillis,
    nominalWpm = nominalWpm,
    backtracks = backtrackCount,
    timingValid = timingValid,
    jitterP95Nanos = timingJitterP95Nanos,
)
