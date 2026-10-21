package app.lectio.domain.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.FieldOrigin
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthConfigSnapshot
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.domain.IdSource
import app.lectio.engine.strength.AnswerOutcome
import app.lectio.engine.strength.AnswerRules
import app.lectio.engine.strength.DoubtBudget
import app.lectio.engine.strength.DoubtDraft
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.Reconciliation
import app.lectio.engine.strength.RepObservation
import app.lectio.engine.strength.SetJudge
import java.time.Instant
import kotlin.math.abs

/**
 * Lo que la pasada del fichero hace con una sesión (capa C, contrato de la capa C1 §3.3; docs/04 §9.3), **sin escribir
 * nada**: [FilePassPlanner] lo decide y `ApplyFilePass` lo escribe. Es lo que el directo habría dado con la grabación
 * entera, más lo que el usuario ya contestó.
 *
 * @property write lo que hay que escribir en una transacción; null si lo escrito **ya es** esta pasada —la misma
 *   detección con el mismo analizador ([FilePassPlanner.alreadyApplied])—, y entonces no se sustituye nada.
 * @property notDefinitive por qué no puede ser definitiva, con las razones del directo ([NotDefinitive]); vacío si lo
 *   es.
 */
internal class FilePassPlan(
    val write: FilePassWrite?,
    val notDefinitive: Set<NotDefinitive>,
) {
    val definitive: Boolean
        get() = notDefinitive.isEmpty()
}

/**
 * La pasada del fichero de una sesión, **con las reglas del directo** (G815; contrato de la capa C1 §3.3):
 *
 * 1. **Los eventos, por [DetectionFeed]**, la misma pieza que el directo, como si llegaran por una sola conexión: el
 *    analizador de la respuesta primero, y después los eventos en su orden. Cada serie sale cuando el directo la habría
 *    cerrado, y se juzga con las lecturas que habían llegado hasta entonces —las mismas que habría tenido el directo—.
 * 2. **Las series de antes se casan con las nuevas** por su inicio ([Reconciliation], con la tolerancia congelada). La
 *    nueva que casa **hereda el id** de la de antes: así las dudas que preguntaban por ella —que no cuelgan de la serie
 *    por clave ajena, y no se reescriben (G771)— siguen siendo de su serie, y el registro las enseña con ella.
 * 3. **Lo contestado de una serie casada se conserva y se aplica a la nueva** con [AnswerRules], la misma regla del
 *    descanso, **en el orden en que se contestó en toda la sesión**, cada respuesta en cuanto su serie está cerrada y
 *    detrás de todo lo que se contestó antes, que es como lo recibió el directo. Desde la capa C2a importa: la
 *    respuesta de la carga de una serie llega a las que la siguen ([AnswerRules]), y «Están bien» sobre una arrastrada
 *    y después «Corregir» su raíz no es lo mismo al revés; aplicadas serie a serie, la confirmación vieja se volvería a
 *    aplicar sobre la carga corregida y la deshacería. Se compara con lo que detectó **esta** pasada: un «5»
 *    contestado sobre un 5 detectado es una confirmación, y sobre un 6, una corrección. Lo que ya se contestó no se
 *    vuelve a preguntar. Lo que una respuesta vuelve a juzgar de las series ya cerradas sale igual que en el directo,
 *    con sus dudas, que se preguntan al terminar.
 * 4. **Lo contestado de una serie que no casa se vuelve a preguntar al terminar** (`DoubtMoment.END`), enlazando la
 *    anterior (`reaskOf`): de la serie nueva sin pareja que se solapa con ella en el vídeo y empieza más cerca, que es
 *    la que ahora ocupa su sitio. Si ninguna se solapa, la pasada dice que allí no hubo serie, y no hay nada que
 *    preguntar: lo contestado sigue en su fila, entre las respuestas de series que ya no están.
 * 5. **Lo dudoso de la pasada se pregunta al terminar**: ya no queda ningún descanso. Cuenta para «poco fiable» como en
 *    el directo: todas las dudas del detector, con su tope congelado.
 * 6. **Lo que quedaba pendiente** de antes deja de tener sentido (`MOOT`): preguntaba por lo que dijo otra pasada.
 *
 * **Definitiva solo si la pasada está completa**, con las razones del directo que valen aquí: ningún evento malformado,
 * ninguno que rompa la promesa del `progress`, un solo analizador, y el último `progress` hasta el final de la
 * grabación; **y nunca con un detector sin calibrar** (`StrengthDefinitions.UNCALIBRATED_ANALYZER_PREFIX`), cuyas
 * series se escriben igual pero no son todavía una medida que deje borrar la grabación. Si no, se escribe igual —es la
 * mejor pasada que hay— y la sesión **se queda provisional**; con un análisis de otro analizador, se vuelve a pasar.
 */
@Suppress("TooManyFunctions") // un paso de la pasada por función, cada uno con su KDoc, en el orden en que corren
internal object FilePassPlanner {
    /** La única «conexión» de la pasada del fichero: un solo flujo de eventos, de principio a fin. */
    private const val CONNECTION = 0

    private const val MICROS_PER_MILLI = 1_000L

    /** El orden en que se preguntan las dudas de una serie, y en el que se aplican las que se vuelven a preguntar. */
    private val ASKING_ORDER = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)

    /**
     * La pasada de [done] sobre lo que hay escrito de la sesión, [detail]. [ids] da los de las series que no heredan
     * uno y los de las dudas; [now], la hora de un registro que se vuelve definitivo.
     */
    fun plan(
        detail: SessionDetail,
        done: FilePassResult.Done,
        ids: IdSource,
        now: Instant,
    ): FilePassPlan {
        val session = detail.records.session
        val replay = replayOf(session.config, done)
        val notDefinitive = notDefinitive(session, replay) + listOfNotNull(
            NotDefinitive.UNCALIBRATED.takeIf { done.analyzer.isUncalibrated },
        )
        val judged = judge(session, replay, detail, ids)
        val write = if (alreadyApplied(detail, done.analyzer, judged)) {
            null
        } else {
            FilePassWrite(
                sessionId = session.id,
                sets = judged.map { it.set },
                reps = judged.flatMap { it.reps },
                supersededDoubtIds = detail.doubts.filter { it.outcome == DoubtOutcome.PENDING }.map { it.id },
                newDoubts = questions(session, detail, judged, ids),
                analyzerId = done.analyzer.id,
                analyzerThresholdsHash = done.analyzer.thresholdsHash,
                unreliable = DoubtBudget.place(judged.sumOf { it.detectorDoubts }, session.config.maxRestDoubts)
                    .unreliable,
                definitiveAt = now.takeIf { notDefinitive.isEmpty() },
            )
        }
        return FilePassPlan(write, notDefinitive)
    }

    /**
     * Los eventos de [done] por [DetectionFeed], como una sola conexión: las series en el orden en que se cierran,
     * cada una con las lecturas que habían llegado al cerrarla, y lo que hace falta para decir si está completa.
     */
    private fun replayOf(
        config: StrengthConfigSnapshot,
        done: FilePassResult.Done,
    ): Replay {
        val readings = ArrayList<LoadReading>()
        val feed = DetectionFeed(config.setClosingPauseMillis * MICROS_PER_MILLI, readings)
        val closed = ArrayList<ClosedSet>()
        feed.onEvent(CONNECTION, done.analyzer, finished = false)
        done.events.forEach { event ->
            feed.onEvent(CONNECTION, event, finished = false).closed?.let { closed += ClosedSet(it, readings.toList()) }
        }
        feed.segmenter.finish()?.let { closed += ClosedSet(it, readings.toList()) }
        return Replay(
            sets = closed,
            malformed = feed.gate.malformed,
            violations = feed.violations,
            conflict = feed.gate.conflict,
            analyzedUpToMicros = feed.segmenter.analyzedUpToMicros,
        )
    }

    /** Por qué no puede ser definitiva, con las razones del directo que valen para una pasada del fichero. */
    private fun notDefinitive(
        session: StrengthSessionRecord,
        replay: Replay,
    ): Set<NotDefinitive> = buildSet {
        val duration = session.recordedDurationMicros
        if (duration == null) add(NotDefinitive.NOTHING_RECORDED)
        if (replay.malformed > 0) add(NotDefinitive.MALFORMED)
        if (replay.violations > 0) add(NotDefinitive.PROMISE_BROKEN)
        if (replay.conflict) add(NotDefinitive.ANALYZER_CONFLICT)
        if (duration != null && replay.analyzedUpToMicros?.let { it >= duration } != true) {
            add(NotDefinitive.NOT_ANALYZED_TO_END)
        }
    }

    /**
     * Las series de la pasada, en su orden, juzgadas con `SetJudge` como en el directo, con lo contestado de las series
     * con que casan aplicado en el orden en que se contestó: después de cerrar cada serie, todo lo que ya se puede
     * aplicar —lo de las series cerradas— hasta la primera respuesta de una serie que aún no lo está, que espera, y con
     * ella todo lo que se contestó después. Así la serie que viene se juzga con lo que el directo ya sabía, y una
     * respuesta que vuelve a juzgar las series ya cerradas las encuentra como el directo.
     */
    private fun judge(
        session: StrengthSessionRecord,
        replay: Replay,
        detail: SessionDetail,
        ids: IdSource,
    ): List<JudgedSet> {
        val config = session.config
        val stored = detail.records.sets.sortedBy { it.orderIndex }
        val matches = Reconciliation.match(
            previousStarts = stored.map { it.startMicros },
            definitiveStarts = replay.sets.map { it.reps.first().startMicros },
            toleranceMicros = config.reconciliationToleranceMillis * MICROS_PER_MILLI,
        )
        val heirOf = matches.entries.associate { (previous, definitive) -> definitive to stored[previous] }
        val indexOf = heirOf.entries.associate { (index, previous) -> previous.id to index }
        // Lo contestado de las que casan, en el orden de toda la sesión; lo de las que no, se vuelve a preguntar.
        val queue = ArrayDeque(answeredInOrder(detail.doubts).filter { it.setId in indexOf })
        val judged = ArrayList<JudgedSet>()
        replay.sets.forEachIndexed { index, closed ->
            val previous = heirOf[index]
            val judgement = SetJudge.judge(
                id = previous?.id ?: ids.newId(),
                sessionId = session.id,
                orderIndex = index,
                reps = closed.reps,
                previousSets = judged.map { it.set },
                readings = closed.readings,
                config = config,
            )
            judged += JudgedSet(
                set = judgement.set,
                raw = judgement.set,
                reps = closed.reps.mapIndexed { repIndex, rep -> rep.toRecord(judgement.set.id, repIndex) },
                pending = judgement.doubts.associateByTo(LinkedHashMap<DoubtKind, DoubtDraft>()) { it.kind },
                matched = previous != null,
                detectorDoubts = judgement.doubts.size,
            )
            while (queue.isNotEmpty() && indexOf.getValue(checkNotNull(queue.first().setId)) <= index) {
                val answer = queue.removeFirst()
                applyAnswer(judged, indexOf.getValue(checkNotNull(answer.setId)), answer, closed.readings, config)
            }
        }
        return judged
    }

    /**
     * [answer] aplicado a la serie [at] de [judged], con todas las cerradas: lo que ya se contestó deja de estar
     * pendiente, como lo que una respuesta vuelve inútil, y lo que abre una respuesta se pregunta; las series que la
     * respuesta vuelve a juzgar se sustituyen, con las dudas que abren. Las que abre una respuesta son del detector,
     * como en el directo, y cuentan para «poco fiable».
     */
    private fun applyAnswer(
        judged: MutableList<JudgedSet>,
        at: Int,
        answer: StrengthDoubtRecord,
        readings: List<LoadReading>,
        config: StrengthConfigSnapshot,
    ) {
        val entry = judged[at]
        val outcome = carry(entry.set, answer, entry.pending, readings, judged.map { it.set }, config) ?: return
        val pending = LinkedHashMap(entry.pending)
        pending -= answer.kind
        pending -= outcome.moot
        outcome.newDoubts.forEach { pending[it.kind] = it }
        judged[at] = entry.copy(
            set = outcome.set,
            pending = pending,
            detectorDoubts = entry.detectorDoubts + outcome.newDoubts.size,
        )
        outcome.followers.forEach { follower ->
            val index = judged.indexOfFirst { it.set.id == follower.id }
            val before = judged[index]
            val drafts = outcome.followerDrafts[follower.id].orEmpty()
            val followerPending = LinkedHashMap(before.pending)
            drafts.forEach { followerPending[it.kind] = it }
            judged[index] = before.copy(
                set = follower,
                pending = followerPending,
                detectorDoubts = before.detectorDoubts + drafts.size,
            )
        }
    }

    /**
     * [answer] aplicado a [set] con [AnswerRules], comparado con lo que detectó esta pasada; null si no se puede
     * aplicar —la carga de una serie que ahora es de dominadas, que es el peso corporal—, y entonces no se conserva.
     * [sets] son todas las series cerradas, para lo que la respuesta vuelve a juzgar detrás de [set].
     */
    @Suppress("LongParameterList") // la serie, la respuesta, lo que propone la pasada y lo que juzga la carga
    private fun carry(
        set: StrengthSetRecord,
        answer: StrengthDoubtRecord,
        pending: Map<DoubtKind, DoubtDraft>,
        readings: List<LoadReading>,
        sets: List<StrengthSetRecord>,
        config: StrengthConfigSnapshot,
    ): AnswerOutcome? {
        val text = answer.answer ?: return null
        return try {
            AnswerRules.apply(
                set = set,
                kind = answer.kind,
                detected = detectedOf(set, answer.kind, pending),
                answer = text,
                readings = readings,
                previousSets = sets,
                config = config,
            )
        } catch (ignored: IllegalArgumentException) {
            null
        }
    }

    /**
     * Las dudas pendientes de la pasada, al final: las suyas —lo dudoso de cada serie que nadie ha contestado ya— y las
     * que vuelven a preguntar lo contestado de una serie que no casó (`reaskOf`). Si la serie nueva tiene una duda suya
     * de lo mismo, es esa la que vuelve a preguntar.
     */
    private fun questions(
        session: StrengthSessionRecord,
        detail: SessionDetail,
        judged: List<JudgedSet>,
        ids: IdSource,
    ): List<StrengthDoubtRecord> {
        val reasks = reasks(detail, judged)
        return judged.flatMapIndexed { index, entry ->
            val again = reasks[index].orEmpty()
            val kinds = ASKING_ORDER.filter { kind -> kind in entry.pending || kind in again }
            kinds.mapNotNull { kind ->
                question(session, entry.set, kind, entry.pending[kind], again[kind], ids.newId())
            }
        }
    }

    /**
     * Lo contestado de las series de antes que no casan con ninguna, por el puesto de la serie nueva que lo vuelve a
     * preguntar y por su campo: la última respuesta de cada campo, que es la que valía.
     */
    private fun reasks(
        detail: SessionDetail,
        judged: List<JudgedSet>,
    ): Map<Int, Map<DoubtKind, StrengthDoubtRecord>> {
        val answered = answeredBySet(detail.doubts)
        val heirs = judged.filter { it.matched }.mapTo(HashSet()) { it.set.id }
        val result = HashMap<Int, MutableMap<DoubtKind, StrengthDoubtRecord>>()
        detail.records.sets.filter { it.id !in heirs }.sortedBy { it.orderIndex }.forEach { lost ->
            val answers = answered[lost.id].orEmpty()
            val target = if (answers.isEmpty()) null else targetFor(lost, judged)
            if (target != null) {
                val forTarget = result.getOrPut(target) { LinkedHashMap() }
                answers.forEach { forTarget[it.kind] = it }
            }
        }
        return result
    }

    /**
     * La serie nueva sin pareja que ocupa el sitio de [lost]: la que se solapa con ella en el vídeo y empieza más
     * cerca; a igual distancia, la primera. null si ninguna se solapa.
     */
    private fun targetFor(
        lost: StrengthSetRecord,
        judged: List<JudgedSet>,
    ): Int? = judged.indices
        .filter { index ->
            val set = judged[index].set
            !judged[index].matched && set.startMicros <= lost.endMicros && lost.startMicros <= set.endMicros
        }
        .minByOrNull { abs(judged[it].set.startMicros - lost.startMicros) }

    /**
     * Una duda pendiente al final sobre [kind] de [set]: la del detector de esta pasada si la hay ([draft]), enlazando
     * la anterior que vuelve a preguntar si es eso ([previous]); o, sin duda del detector, la que vuelve a preguntar lo
     * contestado, de quien lo contestó, con lo que detectó esta pasada. null si no hay nada que preguntar: la carga de
     * unas dominadas, que es el peso corporal.
     */
    @Suppress("LongParameterList") // la sesión, la serie, el campo, sus dos orígenes posibles y el id
    private fun question(
        session: StrengthSessionRecord,
        set: StrengthSetRecord,
        kind: DoubtKind,
        draft: DoubtDraft?,
        previous: StrengthDoubtRecord?,
        id: String,
    ): StrengthDoubtRecord? {
        val bodyWeightLoad = kind == DoubtKind.LOAD && set.loadOrigin == LoadOrigin.BODY_WEIGHT
        return when {
            draft != null -> draftedDoubt(id, set, draft, DoubtMoment.END, DoubtRaisedBy.DETECTOR)
                .copy(reaskOf = previous?.id)
            previous == null || bodyWeightLoad -> null
            else -> StrengthDoubtRecord(
                id = id,
                sessionId = session.id,
                setId = set.id,
                setStartMicros = set.startMicros,
                kind = kind,
                raisedBy = previous.raisedBy,
                moment = DoubtMoment.END,
                confidence = if (previous.raisedBy == DoubtRaisedBy.DETECTOR) confidenceOf(set, kind) else null,
                detected = detectedOf(set, kind, emptyMap()),
                answer = null,
                outcome = DoubtOutcome.PENDING,
                askedAt = null,
                answeredAt = null,
                reaskOf = previous.id,
            )
        }
    }

    /**
     * Si lo escrito **ya es** esta pasada: el mismo analizador, las mismas series en los mismos instantes y con las
     * mismas reps, y lo mismo detectado de cada una en lo que una respuesta no cambia —sus confianzas, cuántas reps
     * contó y, mientras su ejercicio sea el del detector, los discos que leyó—. Es lo que hace que repetir la pasada
     * —cada vez que se abre Fuerza, mientras la sesión siga provisional— no vuelva a sustituir nada ni a abrir dudas.
     */
    private fun alreadyApplied(
        detail: SessionDetail,
        analyzer: PcEvent.Analyzer,
        judged: List<JudgedSet>,
    ): Boolean {
        val session = detail.records.session
        val stored = detail.records.sets.sortedBy { it.orderIndex }
        val storedReps = detail.records.reps.groupBy { it.setId }
        return session.analyzerId == analyzer.id &&
            session.analyzerThresholdsHash == analyzer.thresholdsHash &&
            stored.size == judged.size &&
            stored.zip(judged).all { (old, new) ->
                sameDetection(old, new.raw) &&
                    storedReps[old.id].orEmpty().sortedBy { it.repIndex }.map(::repShape) == new.reps.map(::repShape)
            }
    }

    private fun sameDetection(
        old: StrengthSetRecord,
        new: StrengthSetRecord,
    ): Boolean = old.startMicros == new.startMicros &&
        old.endMicros == new.endMicros &&
        old.detectedRepCount == new.detectedRepCount &&
        old.repCountConfidence == new.repCountConfidence &&
        old.exerciseConfidence == new.exerciseConfidence &&
        (old.exerciseOrigin !in UNANSWERED_EXERCISE || old.discsRead == new.discsRead)

    /** Una rep sin la serie de la que cuelga: lo que la hace la misma. */
    private fun repShape(rep: StrengthRepRecord): StrengthRepRecord = rep.copy(setId = "")

    /**
     * Las dudas contestadas —confirmadas o corregidas— de las series de la sesión, en el orden en que se contestaron en
     * toda ella: así se aplican, como se aplicaron.
     */
    private fun answeredInOrder(doubts: List<StrengthDoubtRecord>): List<StrengthDoubtRecord> = doubts
        .filter { it.setId != null && it.answer != null && it.outcome in ANSWERED }
        .sortedWith(compareBy<StrengthDoubtRecord, Instant?>(nullsLast()) { it.answeredAt }.thenBy { it.id })

    /** Las de [answeredInOrder], por el id de su serie, cada lista en ese orden. */
    private fun answeredBySet(doubts: List<StrengthDoubtRecord>): Map<String, List<StrengthDoubtRecord>> =
        answeredInOrder(doubts).groupBy { checkNotNull(it.setId) }

    /**
     * Lo que detectó esta pasada en el campo [kind] de [set], en su forma canónica, para comparar con una respuesta:
     * las reps que contó, la carga que leyó o propuso —en una arrastrada, la suya, que es lo que afirma el PC
     * ([detectedLoadOf])—, y el ejercicio que propone su duda o, sin duda, el de la fila mientras sea el del detector.
     * Como `LiveCore.detectedBy`, sin la memoria de las dudas de la sesión en vivo. Así «Están bien» de «Las cargas de
     * hoy» sobre una arrastrada se vuelve a casar como una confirmación.
     */
    private fun detectedOf(
        set: StrengthSetRecord,
        kind: DoubtKind,
        pending: Map<DoubtKind, DoubtDraft>,
    ): String? = when (kind) {
        DoubtKind.REPS -> StrengthDoubtValues.encodeReps(set.detectedRepCount)
        DoubtKind.LOAD -> detectedLoadOf(set)
        DoubtKind.EXERCISE -> pending[DoubtKind.EXERCISE]?.detected
            ?: set.exercise
                ?.takeIf { set.exerciseOrigin in DETECTOR_EXERCISE }
                ?.let(StrengthDoubtValues::encodeExercise)
    }

    /** La confianza del detector en el campo [kind] de [set]. */
    private fun confidenceOf(
        set: StrengthSetRecord,
        kind: DoubtKind,
    ): Double? = when (kind) {
        DoubtKind.EXERCISE -> set.exerciseConfidence
        DoubtKind.REPS -> set.repCountConfidence
        DoubtKind.LOAD -> set.loadConfidence
    }

    /** Cómo acaba una duda que alguien contestó. */
    private val ANSWERED = setOf(DoubtOutcome.CONFIRMED, DoubtOutcome.CORRECTED)

    /**
     * Los orígenes del ejercicio con los que ninguna respuesta lo ha cambiado: con ellos, los discos leídos de la fila
     * son los del detector. Una respuesta del ejercicio puede cambiar el camino de la carga, y con él los discos.
     */
    private val UNANSWERED_EXERCISE = setOf(FieldOrigin.DETECTED, FieldOrigin.UNCONFIRMED)
}

/** Lo que dio pasar los eventos de la respuesta por [DetectionFeed]. */
private class Replay(
    val sets: List<ClosedSet>,
    val malformed: Int,
    val violations: Int,
    val conflict: Boolean,
    val analyzedUpToMicros: Long?,
)

/** Una serie cerrada por la pasada, con las lecturas de los discos que habían llegado al cerrarla. */
private class ClosedSet(
    val reps: List<RepObservation>,
    val readings: List<LoadReading>,
)

/**
 * Una serie de la pasada, juzgada.
 *
 * @property set la fila, con lo contestado de la serie con que casa ya aplicado.
 * @property raw la fila tal como la juzgó `SetJudge`, sin nada contestado: lo detectado, para ver si ya está escrita.
 * @property pending las dudas del detector que quedan por preguntar, por su campo.
 * @property matched casa con una serie de antes, y hereda su id.
 * @property detectorDoubts las dudas del detector que abrió: las de `SetJudge` y las que abre lo contestado al
 *   aplicarlo, que en el directo también son del detector. Es lo que cuenta para «poco fiable».
 */
private data class JudgedSet(
    val set: StrengthSetRecord,
    val raw: StrengthSetRecord,
    val reps: List<StrengthRepRecord>,
    val pending: Map<DoubtKind, DoubtDraft>,
    val matched: Boolean,
    val detectorDoubts: Int,
)
