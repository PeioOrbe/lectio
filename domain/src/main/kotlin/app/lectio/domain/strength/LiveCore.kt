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
import app.lectio.core.model.StrengthSetRecord
import app.lectio.domain.IdSource
import app.lectio.engine.strength.AnswerRules
import app.lectio.engine.strength.DoubtBudget
import app.lectio.engine.strength.DoubtDraft
import app.lectio.engine.strength.LoadDoubt
import app.lectio.engine.strength.LoadHints
import app.lectio.engine.strength.LoadReading
import app.lectio.engine.strength.RepObservation
import app.lectio.engine.strength.SetJudge
import app.lectio.engine.strength.StrengthTotals
import java.time.Clock
import kotlinx.coroutines.CancellationException

/**
 * Lo que una sesión en vivo escribe de su sesión (fase 12, contrato de la capa D, §4.1; G759): apuntar su analizador,
 * cerrar una serie, contestar, corregir, enseñar una duda y cerrar las que quedan. **La misma regla en el descanso, al
 * terminar y sin la sesión en vivo**: la usan el actor ([LiveMachine]) y, cuando el proceso murió o ya se salió de
 * «Sesión terminada», [AnswerStrengthDoubt] con un [ledger] leído de la base y sin lecturas ([live] a false).
 *
 * - **Dónde se pregunta cada duda del detector.** En el descanso mientras quepan en `maxRestDoubts` —que cuenta solo
 *   las del detector puestas en un descanso en la sesión ([DoubtBudget])— y al final las demás; las de la serie que se
 *   cierra al parar, y las que abre una respuesta fuera del descanso de su serie, al final, porque no queda descanso.
 * - **«Poco fiable»** en cuanto las del detector de la sesión, **todas** —las de los descansos, las del final y las que
 *   nacen de una respuesta con la sesión en vivo—, pasan del tope (`setUnreliable`, una vez). Las que abre el usuario
 *   no cuentan en nada: no dicen nada del detector.
 * - **Sin la sesión en vivo, lo que abre una respuesta es del usuario** (L2-3): las lecturas de los discos solo viven
 *   en memoria, así que pasar unas dominadas a una barra juzga la carga sin ninguna, y esa duda no la abrió el
 *   detector —no dice nada de él—, sino la corrección. Va con `raisedBy = USER`, al final, y no cuenta para el tope,
 *   ni para «poco fiable», ni entre las dudas del PC. No hay un momento «en el registro» (`DoubtMoment` no lo tiene, y
 *   no se añade): el registro la distingue por ser del usuario.
 * - **Primero la base y después la memoria**: el [ledger] solo cambia tras escribir, así que es siempre lo que hay
 *   escrito. Un fallo al escribir sube, y lo que no llegó a escribirse tampoco está aquí.
 */
@Suppress(
    "LongParameterList", // la sesión, su congelado, lo escrito, dónde, la hora, los ids y si es la de en vivo
    "TooManyFunctions", // una por cada cosa que escribe una sesión en vivo, con las privadas de cada una al lado
)
internal class LiveCore(
    val sessionId: String,
    val config: StrengthConfigSnapshot,
    val ledger: LiveLedger,
    private val store: StrengthLiveStore,
    private val clock: Clock,
    private val ids: IdSource,
    /**
     * Si es la sesión en vivo, con las lecturas de los discos en memoria ([readings]); false, la de lo escrito, que no
     * tiene ninguna ([AnswerStrengthDoubt]): entonces lo que abre una respuesta es del usuario (L2-3).
     */
    private val live: Boolean = true,
) {
    /**
     * Las lecturas de los discos que han llegado, **en orden de llegada**: con dos en el mismo instante, `LoadForSet`
     * elige la que llegó después. Sin la sesión en vivo no hay ninguna.
     */
    val readings = ArrayList<LoadReading>()

    /**
     * El analizador de la sesión, **en cuanto llega** (L2-9): se apunta en su fila aunque todavía no haya ninguna
     * serie, y solo si no tiene ninguno. Cuál es el de la sesión lo decide [DetectionGate] —el primero—; esto solo lo
     * escribe. Antes se escribía con la primera serie (G722), y una sesión analizada que no tuvo ninguna se quedaba
     * diciendo que no hubo análisis, o, si era del modo de prueba, sin que se supiera que lo era.
     */
    suspend fun adoptAnalyzer(analyzer: PcEvent.Analyzer) {
        store.setAnalyzerIfNone(sessionId, analyzer.id, analyzer.thresholdsHash)
    }

    /**
     * Cierra una serie de [reps]: la juzga `SetJudge` con todas las series de la sesión y todas las lecturas, y escribe
     * en **una transacción** la serie, sus reps —`repIndex` 0, 1…— y sus dudas, pendientes y del detector, con el
     * analizador de la sesión si todavía no tiene ninguno (G722). Con [atStop], todas las dudas van al final.
     */
    suspend fun closeSet(
        reps: List<RepObservation>,
        analyzer: PcEvent.Analyzer,
        atStop: Boolean,
    ): LiveSet {
        val judgement = SetJudge.judge(
            id = ids.newId(),
            sessionId = sessionId,
            orderIndex = ledger.nextOrderIndex,
            reps = reps,
            previousSets = ledger.sets,
            readings = readings,
            config = config,
        )
        val set = judgement.set
        val repRows = reps.mapIndexed { index, rep -> rep.toRecord(set.id, index) }
        val doubts = rowsFor(set, judgement.doubts, inRest = !atStop)
        store.closeSet(set, repRows, doubts.map { it.first }, analyzer.id, analyzer.thresholdsHash)
        ledger.putSet(set, repRows)
        doubts.forEach { (row, draft) -> ledger.addDetectorDoubt(row, draft.loadReasons, draft.loadHints) }
        markUnreliableIfOver()
        return LiveSet(set, repRows)
    }

    /**
     * [answer] a la duda [doubtId]. Una que ya no está pendiente no hace nada: dos toques seguidos contestan una vez.
     * [restSetId] es la serie cuyo descanso corre ahora, si corre alguno: lo que abra la respuesta va a ese descanso si
     * es el de su serie y cabe.
     */
    suspend fun answer(
        doubtId: String,
        answer: String,
        restSetId: String?,
    ): DoubtAnswer {
        val doubt = ledger.pending(doubtId)
        val set = doubt?.setId?.let(ledger::set)
        return when {
            doubt == null -> DoubtAnswer.NotPending
            set == null -> DoubtAnswer.NoSuchSet
            else -> apply(set, doubt, answer, restSetId, inserted = false)
        }
    }

    /**
     * «Corregir esta serie»: si la serie tiene una duda pendiente de [kind], se contesta esa; si no, el usuario abre
     * una —sin confianza, con lo que detectó el detector ([detectedBy]) y el momento de ahora: el descanso grabando, el
     * final después— y la contesta en el acto. Esa no cuenta en el tope ni en «poco fiable».
     */
    suspend fun correct(
        setId: String,
        kind: DoubtKind,
        answer: String,
        restSetId: String?,
    ): DoubtAnswer {
        val set = ledger.set(setId)
        val pending = ledger.pendingOf(setId).firstOrNull { it.kind == kind }
        val moment = if (ledger.finished) DoubtMoment.END else DoubtMoment.REST
        return when {
            set == null -> DoubtAnswer.NoSuchSet
            pending != null -> apply(set, pending, answer, restSetId, inserted = false)
            else -> {
                val opened = userDoubt(ids.newId(), set, kind, moment, detected = detectedBy(set, kind))
                apply(set, opened, answer, restSetId, inserted = true)
            }
        }
    }

    /**
     * «Las cargas de hoy» (capa C2a): «Están bien» sobre las series [setIds]. De cada una que tenga carga —detectada o
     * arrastrada, con número—, ninguna duda de la carga pendiente —esa se contesta, no se confirma por encima— y
     * ninguna confirmación suya ya hecha con esa misma carga —dos toques no dejan dos filas—, el usuario confirma la
     * carga como en «Corregir esta serie» ([correct]): una duda **del usuario** `CONFIRMED` por serie (G714), que no
     * ocupa puesto en el tope ni cuenta para «poco fiable». Una detectada pasa a confirmada; una arrastrada **sigue
     * arrastrada** (`AnswerRules`), y lo que dice que el usuario la miró es su duda. Las demás no hacen nada. Devuelve
     * lo que hizo cada confirmación, en el orden de [setIds].
     */
    suspend fun confirmLoads(setIds: List<String>): List<DoubtAnswer> = setIds.mapNotNull { id ->
        val set = ledger.set(id)
        val kg = set?.loadKg
        val confirmable = set != null &&
            kg != null &&
            set.loadOrigin in CONFIRMABLE &&
            ledger.pendingOf(id).none { it.kind == DoubtKind.LOAD } &&
            !alreadyConfirmed(id, StrengthDoubtValues.encodeLoad(kg))
        if (confirmable) correct(id, DoubtKind.LOAD, StrengthDoubtValues.encodeLoad(kg), null) else null
    }

    /** Si la serie [setId] ya tiene una confirmación del usuario de la carga con [answer]. */
    private fun alreadyConfirmed(
        setId: String,
        answer: String,
    ): Boolean = ledger.doubts.any { doubt ->
        doubt.setId == setId &&
            doubt.kind == DoubtKind.LOAD &&
            doubt.raisedBy == DoubtRaisedBy.USER &&
            doubt.outcome == DoubtOutcome.CONFIRMED &&
            doubt.answer == answer
    }

    /** La pantalla enseña [doubtId]: su `askedAt`, la primera vez y solo si sigue pendiente. */
    suspend fun shown(doubtId: String) {
        val doubt = ledger.pending(doubtId)
        if (doubt != null && doubt.askedAt == null) {
            val asked = doubt.copy(askedAt = clock.instant())
            store.updateDoubt(asked)
            ledger.putDoubt(asked)
        }
    }

    /**
     * Al parar: las del descanso que nadie contestó pasan al final, que es donde se vuelven a preguntar. Siguen
     * pendientes —su valor es «sin confirmar» hasta entonces— y conservan cuándo se enseñaron.
     */
    suspend fun restToEnd() {
        ledger.doubts.filter { it.outcome == DoubtOutcome.PENDING && it.moment == DoubtMoment.REST }.forEach { doubt ->
            val atEnd = doubt.copy(moment = DoubtMoment.END)
            store.updateDoubt(atEnd)
            ledger.putDoubt(atEnd)
        }
    }

    /**
     * Las que quedan pendientes ya no se pueden contestar: `UNANSWERED`, sin respuesta. Devuelve cuántas se cerraron.
     */
    suspend fun endQuestions(): Int {
        val closed = store.closePendingDoubts(sessionId)
        ledger.doubts.filter { it.outcome == DoubtOutcome.PENDING }.forEach { doubt ->
            ledger.putDoubt(doubt.copy(outcome = DoubtOutcome.UNANSWERED, answeredAt = null))
        }
        return closed
    }

    /**
     * La respuesta, con `AnswerRules`, y en este orden: **la duda**, con su respuesta —o la que abre el usuario—; la
     * serie y las de detrás que cambian con ella —su tramo arrastrado, o lo que vuelve a juzgar con las lecturas—,
     * juntas en una escritura (`updateSets`); las que dejan de tener sentido, a `MOOT`; las que abre la respuesta; y
     * las que abre volver a juzgar las de detrás, cada una con su serie y al final. La duda va antes que las series a
     * propósito: si el proceso muere entre las dos, queda la respuesta del usuario apuntada y la serie todavía «sin
     * confirmar», que no cuenta en ningún total, y su tramo «por confirmar», que es lo prudente; al revés quedaría una
     * serie corregida sin la intervención que la corrigió (G714).
     */
    private suspend fun apply(
        set: StrengthSetRecord,
        doubt: StrengthDoubtRecord,
        answer: String,
        restSetId: String?,
        inserted: Boolean,
    ): DoubtAnswer.Applied {
        val outcome = try {
            AnswerRules.apply(set, doubt.kind, doubt.detected, answer, readings, ledger.sets, config)
        } catch (invalid: IllegalArgumentException) {
            throw RejectedAnswerException(invalid)
        }
        val now = clock.instant()
        val answered = doubt.copy(
            answer = answer,
            outcome = outcome.outcome,
            askedAt = doubt.askedAt ?: now,
            answeredAt = now,
        )
        if (inserted) store.insertDoubt(answered) else store.updateDoubt(answered)
        ledger.putDoubt(answered)
        val changed = listOf(outcome.set) + outcome.followers
        store.updateSets(changed)
        changed.forEach { ledger.putSet(it) }
        val moot = ledger.pendingOf(set.id)
            .filter { it.kind in outcome.moot }
            .map { it.copy(outcome = DoubtOutcome.MOOT, answeredAt = null) }
        moot.forEach { stale ->
            store.updateDoubt(stale)
            ledger.putDoubt(stale)
        }
        val opened = open(outcome.set, outcome.newDoubts, inRest = restSetId == set.id && !ledger.finished)
        val openedInRun = outcome.followers.flatMap { follower ->
            outcome.followerDrafts[follower.id]?.let { drafts -> open(follower, drafts, inRest = false) }.orEmpty()
        }
        return DoubtAnswer.Applied(set = outcome.set, doubt = answered, moot = moot, opened = opened + openedInRun)
    }

    /**
     * Las dudas que abre una respuesta. Con la sesión en vivo, del detector, una a una, en el descanso si [inRest] y
     * caben, y cuentan para «poco fiable». **Sin ella, del usuario y al final** (L2-3): sin las lecturas, que solo
     * viven en memoria, la duda no la abrió el detector sino la corrección, y no cuenta en nada.
     */
    private suspend fun open(
        set: StrengthSetRecord,
        drafts: List<DoubtDraft>,
        inRest: Boolean,
    ): List<StrengthDoubtRecord> {
        if (!live) return drafts.map { draft -> openedByUser(set, draft) }
        val rows = rowsFor(set, drafts, inRest)
        rows.forEach { (row, draft) ->
            store.insertDoubt(row)
            ledger.addDetectorDoubt(row, draft.loadReasons, draft.loadHints)
        }
        markUnreliableIfOver()
        return rows.map { it.first }
    }

    /**
     * Una duda que abre una respuesta sin la sesión en vivo: del usuario, pendiente y al final, con lo que proponía
     * [draft] —sin lecturas, nada—. Se apunta sin ocupar puesto en el tope ni contar para «poco fiable».
     */
    private suspend fun openedByUser(
        set: StrengthSetRecord,
        draft: DoubtDraft,
    ): StrengthDoubtRecord {
        val row = draftedDoubt(ids.newId(), set, draft, DoubtMoment.END, DoubtRaisedBy.USER)
        store.insertDoubt(row)
        ledger.putDoubt(row)
        return row
    }

    /** Las filas de [drafts], con su momento: en el descanso las que quepan si [inRest], y las demás al final. */
    private fun rowsFor(
        set: StrengthSetRecord,
        drafts: List<DoubtDraft>,
        inRest: Boolean,
    ): List<Pair<StrengthDoubtRecord, DoubtDraft>> {
        val placed = ledger.restPlaced
        val fitting = if (inRest) DoubtBudget.place(placed + drafts.size, config.maxRestDoubts).inRest - placed else 0
        return drafts.mapIndexed { index, draft ->
            val moment = if (index < fitting) DoubtMoment.REST else DoubtMoment.END
            draftedDoubt(ids.newId(), set, draft, moment, DoubtRaisedBy.DETECTOR) to draft
        }
    }

    /**
     * Lo que detectó el detector en el campo [kind] de [set], en su forma canónica, para comparar la respuesta de una
     * duda que abre el usuario: las reps que contó y la carga que leyó —null si no leyó ninguna—, que la fila guarda
     * aparte de lo contestado. **En una arrastrada, su carga**: lo que afirma el PC es «lo de la raíz», no lo que
     * propuso su lectura propia (capa C2a); null si no tiene.
     *
     * **El ejercicio, la fila no lo guarda aparte** (L2-4), así que sale, por orden: de la primera duda del ejercicio
     * de esa serie que proponga alguno —la del detector, o una del usuario, que lo sacó de ahí o de la fila—; y si no
     * hay ninguna, de la fila mientras su ejercicio sea todavía el del detector: detectado, confirmado o sin confirmar,
     * que es el ganador del voto, el mismo que propone `SetJudge`. Uno corregido sin ninguna duda que diga qué había
     * es del usuario, y da null. Así «sin reconocer» solo sale cuando el PC de verdad no reconoció nada, y contestar lo
     * que el PC dijo —sin haberlo contestado al terminar, o después de cambiarlo— es una confirmación y no una
     * corrección.
     */
    private fun detectedBy(
        set: StrengthSetRecord,
        kind: DoubtKind,
    ): String? = when (kind) {
        DoubtKind.REPS -> StrengthDoubtValues.encodeReps(set.detectedRepCount)
        DoubtKind.LOAD -> detectedLoadOf(set)
        DoubtKind.EXERCISE -> {
            val proposed = ledger.doubts.firstOrNull { doubt ->
                doubt.setId == set.id && doubt.kind == DoubtKind.EXERCISE && doubt.detected != null
            }
            val winner = set.exercise?.takeIf { set.exerciseOrigin in DETECTOR_EXERCISE }
            proposed?.detected ?: winner?.let(StrengthDoubtValues::encodeExercise)
        }
    }

    private suspend fun markUnreliableIfOver() {
        if (!ledger.unreliable && DoubtBudget.place(ledger.detectorDoubts, config.maxRestDoubts).unreliable) {
            store.setUnreliable(sessionId)
            ledger.unreliable = true
        }
    }
}

/**
 * Lo que una sesión en vivo sabe de su sesión, en memoria: el espejo de lo que escribió —sus series, sus reps y sus
 * dudas— y lo que no se guarda —por qué es dudosa cada carga, qué se propone en su pregunta y el puesto de cada duda
 * del descanso en el tope—. Lo cambia solo [LiveCore], después de escribir. Uno leído de la base ([sets] y [doubts] de
 * `StrengthLiveStore`) no trae las reps, ni las razones, ni las pistas: no hacen falta para contestar, y sin pistas la
 * pregunta lleva los botones de siempre.
 */
@Suppress("TooManyFunctions") // el espejo de lo escrito y lo que no se guarda, cada cosa con su lectura
internal class LiveLedger(
    sets: List<StrengthSetRecord> = emptyList(),
    doubts: List<StrengthDoubtRecord> = emptyList(),
    /** La sesión es «poco fiable», y ya está escrito. */
    var unreliable: Boolean = false,
    /** La grabación paró: lo que se abra ya no tiene descanso. */
    var finished: Boolean = false,
) {
    private val setsById = HashMap<String, StrengthSetRecord>()
    private val repsBySet = HashMap<String, List<StrengthRepRecord>>()
    private val doubtsById = LinkedHashMap<String, StrengthDoubtRecord>()
    private val reasons = HashMap<String, Set<LoadDoubt>>()
    private val hints = HashMap<String, LoadHints>()
    private val ordinals = HashMap<String, Int>()

    /** Las dudas del detector puestas en un descanso en la sesión: lo que llena el tope. */
    var restPlaced: Int
        private set

    /** Las dudas del detector de la sesión, todas: lo que decide «poco fiable». */
    var detectorDoubts: Int
        private set

    init {
        sets.forEach { setsById[it.id] = it }
        doubts.forEach { doubtsById[it.id] = it }
        val detector = doubts.filter { it.raisedBy == DoubtRaisedBy.DETECTOR }
        detectorDoubts = detector.size
        restPlaced = detector.count { it.moment == DoubtMoment.REST }
    }

    /** Las series, por `orderIndex`. */
    val sets: List<StrengthSetRecord>
        get() = setsById.values.sortedBy { it.orderIndex }

    /** Las dudas, en el orden en que se abrieron (las leídas de la base, en el suyo). */
    val doubts: List<StrengthDoubtRecord>
        get() = doubtsById.values.toList()

    /** El `orderIndex` de la próxima serie. */
    val nextOrderIndex: Int
        get() = (setsById.values.maxOfOrNull { it.orderIndex } ?: -1) + 1

    /** Una serie nueva con sus [reps], o una que cambia con una respuesta (sin [reps], que no cambian). */
    fun putSet(
        set: StrengthSetRecord,
        reps: List<StrengthRepRecord>? = null,
    ) {
        setsById[set.id] = set
        if (reps != null) repsBySet[set.id] = reps
    }

    /**
     * Una duda nueva del detector, con sus razones y sus pistas, si es de la carga: cuenta para «poco fiable» y, si es
     * del descanso, ocupa el puesto siguiente.
     */
    fun addDetectorDoubt(
        doubt: StrengthDoubtRecord,
        loadReasons: Set<LoadDoubt>,
        loadHints: LoadHints? = null,
    ) {
        doubtsById[doubt.id] = doubt
        reasons[doubt.id] = loadReasons
        loadHints?.let { hints[doubt.id] = it }
        detectorDoubts++
        if (doubt.moment == DoubtMoment.REST) ordinals[doubt.id] = ++restPlaced
    }

    /** Una duda que cambia, o una nueva del usuario, que no cuenta en nada. */
    fun putDoubt(doubt: StrengthDoubtRecord) {
        doubtsById[doubt.id] = doubt
    }

    fun set(id: String): StrengthSetRecord? = setsById[id]

    fun repsOf(setId: String): List<StrengthRepRecord> = repsBySet[setId].orEmpty()

    /** [doubtId], si sigue pendiente. */
    fun pending(doubtId: String): StrengthDoubtRecord? =
        doubtsById[doubtId]?.takeIf { it.outcome == DoubtOutcome.PENDING }

    /** Las pendientes de la serie [setId], en el orden en que se abrieron. */
    fun pendingOf(setId: String): List<StrengthDoubtRecord> =
        doubtsById.values.filter { it.setId == setId && it.outcome == DoubtOutcome.PENDING }

    /** La última serie cerrada que era una serie: la de «no era una serie» no corta ningún descanso. */
    fun lastRealSet(): StrengthSetRecord? =
        setsById.values.filterNot(StrengthTotals::isNotASet).maxByOrNull { it.orderIndex }

    fun reasonsOf(doubtId: String): Set<LoadDoubt> = reasons[doubtId].orEmpty()

    /** Lo que se propone en la pregunta de la carga [doubtId] además de lo detectado; null si no se sabe. */
    fun hintsOf(doubtId: String): LoadHints? = hints[doubtId]

    fun ordinalOf(doubtId: String): Int? = ordinals[doubtId]
}

/**
 * Una respuesta que no se puede aplicar a su duda (`AnswerRules`): no está en la forma canónica de su campo, o es la
 * carga de unas dominadas, que es el peso corporal. Es un fallo de quien la manda y no de la escritura: se rechaza
 * **antes** de escribir nada, así que lo escrito sigue como estaba. Sigue siendo un `IllegalArgumentException` para
 * quien llama ([AnswerStrengthDoubt]).
 */
internal class RejectedAnswerException(cause: IllegalArgumentException) :
    IllegalArgumentException(cause.message, cause)

/** [block], o su fallo. La cancelación no se traga: es como se para una corrutina. */
internal inline fun <T> attempt(block: () -> T): Result<T> =
    runCatching(block).onFailure { if (it is CancellationException) throw it }

/**
 * Una duda pendiente y sin enseñar de la serie [set], con lo que propone [draft]: la del detector, o la que abre una
 * respuesta sin la sesión en vivo, que es del usuario ([raisedBy]).
 */
internal fun draftedDoubt(
    id: String,
    set: StrengthSetRecord,
    draft: DoubtDraft,
    moment: DoubtMoment,
    raisedBy: DoubtRaisedBy,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = set.sessionId,
    setId = set.id,
    setStartMicros = set.startMicros,
    kind = draft.kind,
    raisedBy = raisedBy,
    moment = moment,
    confidence = draft.confidence,
    detected = draft.detected,
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)

/**
 * La que abre el usuario al corregir [set] sin que se le pregunte: sin confianza, con lo que detectó el detector
 * ([detected], `LiveCore.detectedBy`).
 */
private fun userDoubt(
    id: String,
    set: StrengthSetRecord,
    kind: DoubtKind,
    moment: DoubtMoment,
    detected: String?,
): StrengthDoubtRecord = StrengthDoubtRecord(
    id = id,
    sessionId = set.sessionId,
    setId = set.id,
    setStartMicros = set.startMicros,
    kind = kind,
    raisedBy = DoubtRaisedBy.USER,
    moment = moment,
    confidence = null,
    detected = detected,
    answer = null,
    outcome = DoubtOutcome.PENDING,
    askedAt = null,
    answeredAt = null,
    reaskOf = null,
)

/**
 * Lo que afirma el detector de la carga de [set], en su forma canónica: en una arrastrada, su carga —«lo de la raíz»—;
 * en las demás, lo que leyó o propuso (`detectedLoadKg`). null si no hay nada. Lo comparten la sesión en vivo y la
 * pasada del fichero, para que una respuesta igual a eso sea una confirmación en los dos sitios.
 */
internal fun detectedLoadOf(set: StrengthSetRecord): String? {
    val kg = if (set.loadOrigin == LoadOrigin.CARRIED) set.loadKg else set.detectedLoadKg
    return kg?.let(StrengthDoubtValues::encodeLoad)
}

/** Los orígenes de la carga que «Están bien» confirma: lo que el detector dio por sabido. */
private val CONFIRMABLE = setOf(LoadOrigin.DETECTED, LoadOrigin.CARRIED)

/**
 * Los orígenes con los que el ejercicio de una serie es todavía el del detector (L2-4): detectado, confirmado —el
 * usuario dijo que sí a lo que proponía— o sin confirmar, que es el ganador del voto aunque sea dudoso.
 */
internal val DETECTOR_EXERCISE = setOf(FieldOrigin.DETECTED, FieldOrigin.CONFIRMED, FieldOrigin.UNCONFIRMED)

/** La fila de una rep, la [index]-ésima de la serie [setId]. */
internal fun RepObservation.toRecord(
    setId: String,
    index: Int,
): StrengthRepRecord = StrengthRepRecord(
    setId = setId,
    repIndex = index,
    startMicros = startMicros,
    turnMicros = turnMicros,
    endMicros = endMicros,
    confidence = confidence,
    bottomReached = bottomReached,
    topReached = topReached,
    meanConcentricVelocityCmPerS = meanConcentricVelocityCmPerS,
    rangeOfMotionCm = rangeOfMotionCm,
)
