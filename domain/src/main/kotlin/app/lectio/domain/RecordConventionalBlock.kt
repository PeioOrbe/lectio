package app.lectio.domain

import app.lectio.core.model.BlockKind
import app.lectio.core.model.BlockRecord
import app.lectio.core.model.BlockSegmentRecord
import app.lectio.core.model.InteractionRecord
import app.lectio.core.model.InteractionType
import app.lectio.core.model.PresentationSampleRecord
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.StepStatus
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.scheduling.TimingRecorder
import app.lectio.engine.scheduling.TimingReport
import java.time.Clock
import java.time.Instant

/** Una marca de relectura (docs/10 §58c): cuándo, desde el comienzo de la lectura, y en qué página. */
data class RereadMark(
    val atOffsetNanos: Long,
    /** La primera palabra de la página que estaba a la vista: es todo lo que se sabe sin eye tracking. */
    val firstWordOfPage: Int,
)

/** Lo que deja una lectura del modo 1, con o sin marcapasos. */
data class ConventionalReading(
    val startedAt: Instant,
    /** Tiempo de lectura medido con `System.nanoTime` (regla 4): la medida de este modo. */
    val elapsedNanos: Long,
    val words: Int,
    val chars: Int,
    val syllables: Int,
    val marks: List<RereadMark>,
    /** El marcapasos, si lo hubo: a qué velocidad y cómo se temporizó (docs/07 §2.4). */
    val pacer: PacerOutcome?,
)

/** El marcapasos de una lectura del modo 1: su velocidad, lo que llegó a resaltar y su timing. */
data class PacerOutcome(
    val wpm: Int,
    val itemsShown: Int,
    val nominalNanosShown: Long,
    val timing: TimingReport,
    /**
     * Su línea temporal y lo que registró, para las muestras de timing (docs/03 §2.4). Si el
     * marcapasos deja la sesión fuera del análisis, es lo que dice por qué.
     */
    val timeline: PacerTimeline? = null,
    /**
     * El periodo de fotograma **medido** por el marcapasos (`PresentationClock.framePeriod`), la
     * mediana de los intervalos entre fotogramas; null si no dio para medirlo. Sin marcapasos no hay
     * ninguno: el modo 1 no presenta nada —su medida es el cronómetro— y no hay periodo que comprobar.
     */
    val framePeriodNanos: Long? = null,
)

/** Lo que hace falta para muestrear el timing del marcapasos igual que el del lector. */
class PacerTimeline(
    val items: RsvpItems,
    val recorder: TimingRecorder,
    val anchors: AnchorTrace,
)

/**
 * Guarda la lectura del modo 1 como **un bloque** (docs/03 §2.4), con sus marcas de relectura.
 *
 * Hasta la fase 4 el modo 1 no guardaba bloques: solo cerraba la sesión con palabras y tiempo. Con
 * las marcas de §58c hace falta, porque `interaction_event` cuelga de un bloque. Lo que dice cada
 * columna de ese bloque, y por qué:
 *
 * - **Las palabras, el tiempo y el WPM son los del lector**, los mismos que la sesión: el marcapasos
 *   se puede seguir o ignorar (docs/07 §2.4), así que lo que mide este modo es cuánto tardó quien lee,
 *   no lo que avanzó el resalte.
 * - **Sin marcapasos, el timing no existe**, y se guarda así: velocidad pedida 0, ningún evento
 *   medido y `timingValid` verdadero, porque no hubo presentación que pudiera salir mal. Es el mismo
 *   criterio que los centinelas de la fase 3: lo que no se midió no se hace pasar por medido.
 * - **Con marcapasos**, la velocidad pedida es la suya y el timing es el de su resalte, que se
 *   temporiza con la misma línea temporal que el RSVP y se puede auditar igual.
 * - **Las marcas no suman a los retrocesos** ([SessionProgress.count] explica por qué).
 * - **Un segmento, el 0**, siempre: las marcas lo nombran (`segmentIndex = 0`), y sin su fila
 *   apuntaban a un tramo que no existía. Con marcapasos lleva además sus muestras de timing, las
 *   mismas que el lector ([presentationSamples]); sin él no hay nada que muestrear (auditoría de
 *   datos de la fase 4).
 */
class RecordConventionalBlock(
    private val sessions: SessionRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        session: SessionRecord,
        reading: ConventionalReading,
        mode: ReadingMode,
    ): SessionRecord {
        val fragment = ConventionalFragment.of(
            blockId = ids.newId(),
            sessionId = session.id,
            orderIndex = 0,
            spec = BlockSpec(mode, BlockKind.REAL_TEXT),
            reading = reading,
            endedAt = clock.instant(),
            timingSampleRate = session.config.timingSampleRate,
        )
        val updated = session.inheriting(fragment.block, reading)
        sessions.saveBlock(updated, fragment.block, fragment.segments, fragment.samples, fragment.events)
        return updated
    }

    /**
     * La sesión dice lo mismo que su único bloque: la velocidad pedida (0 sin marcapasos) y, con él,
     * su timing. Si no lo heredara, una lectura con el marcapasos a saltos pasaría por válida y
     * entraría en el análisis (revisión de E).
     */
    private fun SessionRecord.inheriting(
        block: BlockRecord,
        reading: ConventionalReading,
    ) = copy(
        nominalWpm = block.nominalWpm,
        wordsPresented = reading.words,
        charsPresented = reading.chars,
        syllablesPresented = reading.syllables,
        activeMillis = block.activeMillis,
        nominalMillis = block.nominalMillis,
        achievedWpm = block.achievedWpm,
        timingJitterP95Nanos = block.timingJitterP95Nanos,
        timingValid = block.timingValid,
    )
}

/**
 * Guarda la lectura del modo 1 de un **paso** de una sesión con plan —la línea base lee sus dos textos
 * así (docs/07 §6.2)— como el fragmento de ese paso, con su `stepIndex`. El fragmento dice
 * lo mismo que el de [RecordConventionalBlock] —las palabras y el tiempo de quien lee, el timing del
 * marcapasos si lo hubo, las marcas de relectura—, y lo que cambia es dónde va:
 *
 * - **El paso** hereda el fragmento, como la sesión de un texto hereda su único bloque: una lectura del
 *   modo 1 se guarda entera al decir «he terminado» y no tiene puntos de guardado. Empieza (`startedAt`)
 *   cuando empezó la lectura, y **queda cerrado**: `DONE`, completo —salvo una relectura, más abajo— y con
 *   su exclusión del análisis, la regla de [CompleteReadingStep] ([closedIn]). «He terminado» es el final
 *   de la lectura: no hay nada más que guardar en el paso.
 * - **La sesión** lee varios textos: se le **suma** lo que el fragmento añadió al paso, como en
 *   [RecordStepBlock], y su velocidad no se toca (G90). Las marcas de relectura no son pausas ni cambios
 *   de velocidad: la sesión no las cuenta.
 * - **El fragmento** es del tipo y del modo del paso, y su `orderIndex` sigue al mayor de la sesión.
 *
 * Las tres cosas en una transacción ([SessionRepository.saveStepBlock] con la sesión), con el paso ya
 * cerrado. Eran dos escrituras, guardar y cerrar, y si la pantalla se cerraba o el proceso moría entre
 * las dos el paso quedaba pendiente **con** su fragmento: al retomar se volvía a leer desde la primera
 * página, con el texto ya conocido, y la lectura de control de la línea base era una relectura (revisión
 * de E1). Guardado y cerrado a la vez, un paso cerrado no admite otra lectura, y uno pendiente no tiene
 * ninguna: se lee entero, como un ejercicio interrumpido.
 *
 * **Una relectura no es una medida** (`completed = false`). Si el proceso muere a media lectura, el paso
 * sigue pendiente y se vuelve a leer desde la primera página (docs/07 §2.4), pero el texto ya se vio: su
 * `startedAt` lo dice (`markStepStarted`). Esa segunda lectura se guarda igual —sus palabras, su tiempo y
 * sus marcas son lo que pasó— y el paso se cierra `DONE` **incompleto**, y por tanto fuera del análisis
 * ([closedIn]); las preguntas de ese texto se saltan con `SOURCE_NOT_DONE` (`PrepareStepQuestions`). Media
 * lectura contamina el texto (docs/10 §84b), y dar por limpia una relectura sería afirmar lo que no se
 * midió (docs/00 P1). Lo decide quien sabe si el texto ya se había visto: la pantalla del modo 1.
 */
class RecordConventionalStep(
    private val sessions: SessionRepository,
    /** La calidad de extracción del texto del paso, para su exclusión del análisis. */
    private val texts: TextRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    /**
     * [completed] es falso cuando esta lectura es una relectura del texto del paso, que ya se había visto
     * en una pasada anterior interrumpida: el paso se cierra igual, pero incompleto y fuera del análisis.
     */
    suspend operator fun invoke(
        sessionId: String,
        stepIndex: Int,
        reading: ConventionalReading,
        completed: Boolean = true,
    ): RecordedStepBlock {
        val session = requireNotNull(sessions.get(sessionId)) { "no existe la sesión $sessionId" }
        require(session.planKind != SessionPlanKind.READING) {
            "la sesión $sessionId es de un texto: su lectura del modo 1 se guarda con RecordConventionalBlock"
        }
        val step = requireNotNull(sessions.step(sessionId, stepIndex)) {
            "la sesión $sessionId no tiene el paso $stepIndex"
        }
        require(step.textId != null) { "el paso $stepIndex de $sessionId no lee ningún texto" }
        require(step.mode in CONVENTIONAL_MODES) { "el paso $stepIndex de $sessionId no es del modo 1: ${step.mode}" }
        check(step.status == StepStatus.PENDING) { "el paso $stepIndex de $sessionId ya está ${step.status}" }
        val now = clock.instant()
        val fragment = ConventionalFragment.of(
            blockId = ids.newId(),
            sessionId = sessionId,
            orderIndex = sessions.blocksOf(sessionId).maxOfOrNull { it.orderIndex + 1 } ?: 0,
            spec = BlockSpec(step.mode, step.kind),
            reading = reading,
            endedAt = now,
            timingSampleRate = step.config.timingSampleRate,
            stepIndex = stepIndex,
        )
        val block = fragment.block
        val read = step.copy(
            startedAt = step.startedAt ?: reading.startedAt,
            wordsPresented = reading.words,
            charsPresented = reading.chars,
            syllablesPresented = reading.syllables,
            activeMillis = block.activeMillis,
            nominalMillis = block.nominalMillis,
            nominalWpm = block.nominalWpm,
            achievedWpm = block.achievedWpm,
            backtrackCount = 0,
            timingValid = block.timingValid,
            timingJitterP95Nanos = block.timingJitterP95Nanos,
        )
        val after = read.closedIn(session, texts, sessions, completed = completed, at = now)
        val updated = session.accumulating(step, after, interactions = emptyList())
        sessions.saveStepBlock(after, block, fragment.segments, fragment.samples, fragment.events, session = updated)
        return RecordedStepBlock(updated, after, block)
    }

    private companion object {
        val CONVENTIONAL_MODES = setOf(ReadingMode.CONVENTIONAL, ReadingMode.CONVENTIONAL_PACED)
    }
}

/** El fragmento de una lectura del modo 1, con su segmento, sus muestras y sus marcas, listo para guardar. */
private class ConventionalFragment(
    val block: BlockRecord,
    val segments: List<BlockSegmentRecord>,
    val samples: List<PresentationSampleRecord>,
    val events: List<InteractionRecord>,
) {
    companion object {
        /** El modo 1 sin marcapasos no pide ninguna velocidad: la pone quien lee. */
        private const val NO_REQUESTED_SPEED = 0
        private const val NO_WORD = -1

        @Suppress("LongParameterList") // de quién es el fragmento y qué se leyó, cada cosa con su nombre
        fun of(
            blockId: String,
            sessionId: String,
            orderIndex: Int,
            spec: BlockSpec,
            reading: ConventionalReading,
            endedAt: Instant,
            timingSampleRate: Int,
            stepIndex: Int = 0,
        ): ConventionalFragment {
            val pacer = reading.pacer
            val block = BlockRecord(
                id = blockId,
                sessionId = sessionId,
                orderIndex = orderIndex,
                kind = spec.kind,
                mode = spec.mode,
                startedAt = reading.startedAt,
                endedAt = endedAt,
                nominalWpm = pacer?.wpm ?: NO_REQUESTED_SPEED,
                achievedWpm = RecordBlock.wpm(reading.words, reading.elapsedNanos),
                wordsPresented = reading.words,
                charsPresented = reading.chars,
                syllablesPresented = reading.syllables,
                itemsPresented = pacer?.itemsShown ?: 0,
                activeMillis = reading.elapsedNanos / RecordBlock.NANOS_PER_MILLI,
                nominalMillis = (pacer?.nominalNanosShown ?: 0L) / RecordBlock.NANOS_PER_MILLI,
                backtrackCount = 0,
                timingErrorMeanNanos = pacer?.timing?.meanAbsErrorNanos ?: 0L,
                timingJitterP95Nanos = pacer?.timing?.p95AbsErrorNanos ?: 0L,
                timingValid = pacer?.timing?.timingValid ?: true,
                timingErrorSignedNanos = pacer?.timing?.meanSignedErrorNanos ?: 0L,
                timingEventCount = pacer?.timing?.eventCount ?: 0,
                framePeriodNanos = pacer?.framePeriodNanos,
                comprehension = null,
                comprehensionCorrected = null,
                accuracy = null,
                startWordIndex = if (reading.words > 0) 0 else NO_WORD,
                endWordIndex = reading.words - 1,
                stepIndex = stepIndex,
            )
            val events = reading.marks.map {
                InteractionRecord(
                    blockId = blockId,
                    segmentIndex = 0,
                    atOffsetNanos = it.atOffsetNanos,
                    type = InteractionType.REREAD_MARK,
                    wordIndex = it.firstWordOfPage,
                    valueAfter = null,
                )
            }
            val samples = pacer?.timeline?.let {
                presentationSamples(blockId, it.items, it.recorder, it.anchors, timingSampleRate)
            }.orEmpty()
            return ConventionalFragment(block, listOf(segmentOf(block)), samples, events)
        }

        /** El único segmento del bloque, el 0: el que nombran las marcas. */
        private fun segmentOf(block: BlockRecord) = BlockSegmentRecord(
            blockId = block.id,
            segmentIndex = 0,
            nominalWpm = block.nominalWpm,
            startItem = 0,
            wordsPresented = block.wordsPresented,
            activeMillis = block.activeMillis,
            nominalMillis = block.nominalMillis,
            timingErrorMeanNanos = block.timingErrorMeanNanos,
            timingJitterP95Nanos = block.timingJitterP95Nanos,
        )
    }
}
