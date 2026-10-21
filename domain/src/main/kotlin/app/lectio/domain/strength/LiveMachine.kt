package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtMoment
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthSetRecord
import app.lectio.engine.strength.LiveSegmenter
import app.lectio.engine.strength.LoadRuns
import app.lectio.engine.strength.RepObservation
import app.lectio.engine.strength.SetJudge
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * El estado de una sesión en vivo y lo que hace con cada entrada (fase 12, contrato de la capa D, §4.1 y §4.2; G816).
 * Lo mueve **un solo** actor, [LiveSession], entrada a entrada y en el orden en que llegan, así que nada de aquí es
 * seguro entre hilos ni tiene que serlo.
 *
 * - **Lo del PC**, por [DetectionFeed], que es la misma pieza de la pasada del fichero: cada evento de detección pasa
 *   por el analizador de su conexión ([DetectionGate]) y, si se usa, por el segmentador de la sesión —uno para toda la
 *   sesión: una reconexión sigue con la serie abierta, porque la promesa del `progress` vale para toda la sesión—. Lo
 *   que rompe la promesa —una rep o una lectura de antes del último `progress`— no entra en nada, y se cuenta.
 * - **Al cerrar una serie**, por un `progress` o por la rep que abre la siguiente, la escribe [LiveCore.closeSet], y
 *   suena el fin de serie. Al parar, la abierta se cierra con sus dudas al final, sin pitido.
 * - **Un fallo no para el actor.** Lo que no se pudo aplicar o escribir se cuenta en [LiveOutcome.failures] —el
 *   directo ya no es completo, y la sesión no queda definitiva— y, si alguien esperaba respuesta, la recibe como fallo.
 *
 * Después de cada entrada publica la vista entera ([view]), calculada del estado y no apañada a partir de la anterior.
 */
internal class LiveMachine(
    private val core: LiveCore,
    private val bodyWeight: BodyWeightRecord?,
    private var linkDown: Boolean,
) {
    val sessionId: String = core.sessionId
    private val ledger = core.ledger
    private val pauseMicros = core.config.setClosingPauseMillis * MICROS_PER_MILLI

    /**
     * Lo que hace cada evento del PC con lo detectado: **la misma pieza que la pasada del fichero** (capa C,
     * `ApplyFilePass`), con las lecturas de [core], que son con las que juzga y contesta.
     */
    private val feed = DetectionFeed(pauseMicros, core.readings)
    private val segmenter: LiveSegmenter
        get() = feed.segmenter
    private val gate: DetectionGate
        get() = feed.gate
    private var failures = 0
    private var questionsEnded = false
    private val mutableView = MutableStateFlow(
        LiveView(
            phase = LivePhase.NoDetection,
            config = core.config,
            unreliable = ledger.unreliable,
            bodyWeight = bodyWeight,
            linkDown = linkDown,
            detectorChanged = false,
        ),
    )
    private val mutableSignals = MutableSharedFlow<LiveSignal>(
        extraBufferCapacity = SIGNAL_BUFFER,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val view: StateFlow<LiveView> = mutableView.asStateFlow()

    /**
     * Sin réplica: quien no escucha no oye los de antes. Un pitido tarde no sirve de nada, y uno que no sonó no cambia
     * ningún registro.
     */
    val signals: Flow<LiveSignal> = mutableSignals.asSharedFlow()

    /**
     * Aplica [input] y publica la vista. false cuando ya no hay nada que preguntar: el actor puede acabar.
     *
     * Una respuesta rechazada ([RejectedAnswerException]) no cuenta como fallo: se rechaza antes de escribir nada, así
     * que lo escrito sigue entero, y el fallo es de quien la mandó, que lo recibe. Si la vista no se pudiera calcular,
     * se queda la anterior: lo que enseña la pantalla no es lo que se guarda, y el actor no puede caerse por ello.
     */
    suspend fun handle(input: LiveInput): Boolean {
        attempt { dispatch(input) }.onFailure { failure ->
            if (failure !is RejectedAnswerException) failures++
            (input as? LiveInput.Asking<*>)?.fail(failure)
        }
        attempt { publish() }
        return !questionsEnded
    }

    private suspend fun dispatch(input: LiveInput) {
        when (input) {
            is LiveInput.Event -> event(input.connection, input.event)
            is LiveInput.ConnectionEnded -> gate.ended(input.connection)
            is LiveInput.Link -> linkDown = input.down
            is LiveInput.Shown -> core.shown(input.doubtId)
            is LiveInput.Answer -> input.reply.complete(core.answer(input.doubtId, input.answer, restSetId()))
            is LiveInput.Correct -> input.reply.complete(
                core.correct(input.setId, input.kind, input.answer, restSetId()),
            )
            is LiveInput.ConfirmLoads -> input.reply.complete(core.confirmLoads(input.setIds))
            is LiveInput.Finish -> input.reply.complete(finish())
            is LiveInput.EndQuestions -> input.reply.complete(endQuestions())
        }
    }

    /**
     * Un evento de la conexión [connection], por [DetectionFeed]. Lo que llega después de parar —un vaciado tardío— ya
     * no entra en nada. El primer analizador de la sesión se apunta en su fila en cuanto llega (L2-9), si llega
     * grabando; si no se puede escribir, es un fallo como cualquier otro, y lo sigue poniendo la primera serie o el
     * registro definitivo. Una rep que entra cierra antes la serie que deja atrás, si deja alguna, y después suena.
     */
    private suspend fun event(
        connection: Int,
        event: PcEvent,
    ) {
        val step = feed.onEvent(connection, event, finished = ledger.finished)
        step.adopt?.let { core.adoptAnalyzer(it) }
        step.closed?.let { closeSet(it, atStop = false) }
        step.counted?.let { mutableSignals.tryEmit(LiveSignal.RepCounted(it.endMicros)) }
    }

    /**
     * Escribe la serie de [reps]. Si no se puede, se cuenta y se sigue: el segmentador ya la dio por cerrada, y lo que
     * venga detrás es de la siguiente. Suena el fin de serie salvo al parar.
     */
    private suspend fun closeSet(
        reps: List<RepObservation>,
        atStop: Boolean,
    ) {
        val analyzer = checkNotNull(gate.analyzer) { "una serie solo sale de las reps de un analizador" }
        if (attempt { core.closeSet(reps, analyzer, atStop) }.isFailure) failures++
        if (!atStop) mutableSignals.tryEmit(LiveSignal.SetClosed(reps.last().endMicros + pauseMicros))
    }

    /**
     * La grabación paró (contrato §4.3): la serie abierta se cierra y se escribe con sus dudas al final, las del
     * descanso que siguen pendientes pasan al final, y lo que hace falta para decidir si el registro es definitivo.
     * Una segunda vez solo vuelve a decir lo mismo.
     */
    private suspend fun finish(): LiveOutcome {
        if (!ledger.finished) {
            segmenter.finish()?.let { closeSet(it, atStop = true) }
            if (attempt { core.restToEnd() }.isFailure) failures++
            ledger.finished = true
        }
        return LiveOutcome(
            sets = LiveViews.sets(ledger),
            pending = LiveViews.pending(ledger),
            unreliable = ledger.unreliable,
            analyzer = gate.analyzer,
            malformed = gate.malformed,
            violations = feed.violations,
            analyzerConflict = gate.conflict,
            failures = failures,
            analyzedUpToMicros = segmenter.analyzedUpToMicros,
        )
    }

    /** Solo después de parar: grabando, las del descanso se siguen pudiendo contestar. */
    private suspend fun endQuestions(): Int =
        if (ledger.finished) core.endQuestions().also { questionsEnded = true } else 0

    /** La serie cuyo descanso corre ahora: la última cerrada que era una serie, sin ninguna abierta y sin parar. */
    private fun restSetId(): String? =
        ledger.lastRealSet()?.id?.takeIf { !ledger.finished && segmenter.openSet.isEmpty() }

    private fun publish() {
        mutableView.value = LiveView(
            phase = phase(),
            config = core.config,
            unreliable = ledger.unreliable,
            bodyWeight = bodyWeight,
            linkDown = linkDown,
            detectorChanged = gate.conflict,
        )
    }

    private fun phase(): LivePhase {
        val open = segmenter.openSet
        val rest = ledger.lastRealSet()
        return when {
            ledger.finished -> LivePhase.Ended(
                sets = LiveViews.sets(ledger),
                pending = LiveViews.pending(ledger),
                analyzed = gate.analyzer != null,
            )
            gate.analyzer == null -> LivePhase.NoDetection
            open.isNotEmpty() -> LiveViews.inSet(core, open)
            rest != null -> LiveViews.rest(ledger, rest)
            else -> LivePhase.Waiting
        }
    }

    private companion object {
        const val MICROS_PER_MILLI = 1_000L

        /**
         * Cuántos pitidos aguardan a quien los toca antes de tirar los más viejos: un vaciado de reconexión no trae
         * tantos, y los que se tiraran ya llegarían tarde.
         */
        const val SIGNAL_BUFFER = 64
    }
}

/**
 * Qué evento de detección se usa (contrato §4.1). El analizador es lo que dice qué análisis dio lo que viene detrás:
 *
 * - **El primer `Analyzer` de la sesión es el suyo**, y se escribe **al llegar** (L2-9), aunque todavía no haya ninguna
 *   serie: antes se escribía con la primera (G779), y una sesión analizada sin series se quedaba sin decir qué análisis
 *   dijo que no había ninguna —«sin analizar»—, o que era del modo de prueba.
 * - **Un evento de detección de una conexión que no ha mandado su `Analyzer` es malformado**: se cuenta y no se usa.
 * - **Otro `id` u otro `thresholdsHash`**, en una conexión posterior o en la misma, es un **conflicto**: desde ahí no
 *   se usa ningún evento de detección más, y el directo no está completo. Lo de dos análisis no se mezcla en una
 *   sesión, y el que se escribió no cambia (G819).
 */
internal class DetectionGate {
    var analyzer: PcEvent.Analyzer? = null
        private set

    var conflict: Boolean = false
        private set

    /** Los mensajes que no se entendieron y los eventos de detección de una conexión sin analizador. */
    var malformed: Int = 0
        private set

    /** Las conexiones que mandaron el analizador de la sesión y siguen abiertas. */
    private val analyzing = HashSet<Int>()

    /** El `Analyzer` que manda [connection]; true si es el primero de la sesión: el suyo, que hay que escribir. */
    fun analyzer(
        connection: Int,
        event: PcEvent.Analyzer,
    ): Boolean {
        val first = analyzer == null
        when (analyzer) {
            null -> {
                analyzer = event
                analyzing += connection
            }
            event -> analyzing += connection
            else -> conflict = true
        }
        return first
    }

    fun countMalformed() {
        malformed++
    }

    /** La conexión se acabó: nada más puede llegar de ella. */
    fun ended(connection: Int) {
        analyzing -= connection
    }

    /**
     * Si se usa un evento de detección de [connection]: tras un conflicto, ninguno, y sin su analizador es malformado.
     */
    fun admits(connection: Int): Boolean {
        val admitted = !conflict && connection in analyzing
        if (!conflict && !admitted) malformed++
        return admitted
    }
}

/** Las partes de la vista que salen del [LiveLedger] (contrato §4.2). */
internal object LiveViews {
    /** El `id` de la fila provisional de la serie abierta, que no se escribe nunca. */
    private const val PROVISIONAL_SET_ID = ""

    /** El orden en que se pregunta lo de una serie: el ejercicio, las reps y la carga. */
    private val ASKING_ORDER = listOf(DoubtKind.EXERCISE, DoubtKind.REPS, DoubtKind.LOAD)

    fun sets(ledger: LiveLedger): List<LiveSet> = ledger.sets.map { LiveSet(it, ledger.repsOf(it.id)) }

    /** Las pendientes, en el orden en que se preguntan: por serie y, en cada una, ejercicio, reps y carga. */
    fun pending(ledger: LiveLedger): List<LiveDoubt> = ledger.doubts
        .filter { it.outcome == DoubtOutcome.PENDING }
        .sortedWith(
            compareBy<StrengthDoubtRecord>(
                { doubt -> doubt.setId?.let(ledger::set)?.orderIndex ?: Int.MAX_VALUE },
                { doubt -> ASKING_ORDER.indexOf(doubt.kind) },
            ),
        )
        .map { doubtOf(ledger, it) }

    /** La serie abierta, con su ejercicio y su carga provisionales: `SetJudge` sobre ella, sin escribir nada. */
    fun inSet(
        core: LiveCore,
        open: List<RepObservation>,
    ): LivePhase.InSet {
        val judgement = SetJudge.judge(
            id = PROVISIONAL_SET_ID,
            sessionId = core.sessionId,
            orderIndex = core.ledger.nextOrderIndex,
            reps = open,
            previousSets = core.ledger.sets,
            readings = core.readings,
            config = core.config,
        )
        return LivePhase.InSet(
            orderIndex = judgement.set.orderIndex,
            reps = open,
            provisional = judgement.set,
            loadReasons = judgement.doubts.firstOrNull { it.kind == DoubtKind.LOAD }?.loadReasons.orEmpty(),
        )
    }

    /**
     * El descanso de [set], con la primera pendiente de su descanso. Si no tiene ninguna y es una arrastrada sin carga
     * (capa C2a), la duda de la carga de su raíz ([LoadRuns.rootOf]) **puesta en un descanso** que sigue pendiente: la
     * misma fila, que vuelve a enseñarse —no cuenta otra vez en el tope— porque contestarla da carga a esta serie y a
     * las demás del tramo. La de una raíz que se fue al final no se adelanta.
     */
    fun rest(
        ledger: LiveLedger,
        set: StrengthSetRecord,
    ): LivePhase.Rest {
        val doubt = ledger.pendingOf(set.id)
            .filter { it.moment == DoubtMoment.REST }
            .minByOrNull { ASKING_ORDER.indexOf(it.kind) }
            ?: rootDoubt(ledger, set)
        return LivePhase.Rest(
            set = LiveSet(set, ledger.repsOf(set.id)),
            restStartMicros = set.endMicros,
            doubt = doubt?.let { doubtOf(ledger, it) },
        )
    }

    /** La duda de la carga pendiente, puesta en un descanso, de la raíz de [set] si es una arrastrada sin carga. */
    private fun rootDoubt(
        ledger: LiveLedger,
        set: StrengthSetRecord,
    ): StrengthDoubtRecord? {
        val root = if (set.loadOrigin == LoadOrigin.CARRIED && set.loadKg == null) {
            LoadRuns.rootOf(set, ledger.sets)
        } else {
            null
        }
        return root?.let { ledger.pendingOf(it.id) }
            ?.firstOrNull { it.kind == DoubtKind.LOAD && it.moment == DoubtMoment.REST }
    }

    /**
     * Una duda como se enseña: con sus razones, sus pistas y su puesto en el tope, y, si es de la carga, los números de
     * las arrastradas sin carga de su tramo, que toman lo que se conteste («Series 2 y 3»).
     */
    private fun doubtOf(
        ledger: LiveLedger,
        doubt: StrengthDoubtRecord,
    ): LiveDoubt {
        val set = doubt.setId?.let(ledger::set)
        val waiting = if (doubt.kind == DoubtKind.LOAD && set != null) {
            LoadRuns.followers(set, ledger.sets).filter { it.loadKg == null }.map { it.orderIndex + 1 }
        } else {
            emptyList()
        }
        return LiveDoubt(
            doubt = doubt,
            loadReasons = ledger.reasonsOf(doubt.id),
            restOrdinal = ledger.ordinalOf(doubt.id)?.takeIf { doubt.moment == DoubtMoment.REST },
            loadHints = ledger.hintsOf(doubt.id),
            alsoForSetNumbers = waiting,
            setNumber = set?.let { it.orderIndex + 1 },
        )
    }
}
