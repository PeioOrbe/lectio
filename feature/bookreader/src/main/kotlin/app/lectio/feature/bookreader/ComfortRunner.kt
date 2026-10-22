package app.lectio.feature.bookreader

import app.lectio.core.ui.reading.ReadingStopwatch
import app.lectio.domain.ChunkBounds
import app.lectio.domain.ComfortEffect
import app.lectio.domain.ComfortEvent
import app.lectio.domain.ComfortPresentation
import app.lectio.domain.ComfortRules
import app.lectio.domain.ComfortSitting
import app.lectio.domain.ComfortState
import app.lectio.domain.ComfortStep
import app.lectio.domain.ComfortTracker
import app.lectio.domain.DeviceContext
import app.lectio.domain.PageSpan
import java.util.EnumSet
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * El ejecutor de la sesión cómoda (fase 11, capas-cd §3 «El ejecutor»): lo que la máquina pide escribir
 * (`ComfortTracker`) llega a la base por aquí, **en el orden en que se pidió y de uno en uno**. Es un [Channel]
 * con un solo consumidor, sobre un hilo de paralelismo 1, porque [ComfortSitting] tiene estado y no es segura
 * entre hilos: la usa este actor y nadie más.
 *
 * - [submit]: los efectos de un paso, con la presentación y el dispositivo con que se abre una sesión nueva.
 * - [checkStillOpen]: al volver a primer plano, el barrido de los 30 minutos (G629) y si la sesión abierta
 *   sigue abierta.
 * - [closeOrphan]: la sesión que dejó abierta un proceso que murió (G634).
 * - [drain]: espera a que todo lo pedido antes esté escrito. «Entrenar desde aquí» y «Atrás» lo llaman antes
 *   de navegar: el RSVP y el inicio tienen que ver la sesión ya cerrada.
 *
 * **Tolerante.** `ComfortSitting.apply` ya no lanza: un fallo de escritura es un run perdido. Lo demás que falle
 * —el barrido, cerrar la huérfana— se deja estar: no se ha perdido nada que la máquina tenga abierto. Lo que
 * sale por [report], tras cada tarea, son los runs perdidos —el lector manda un `Lapsed` por cada uno— y la tanda
 * y la sesión abiertas, para guardarlas por si muere el proceso.
 *
 * **Vive más que el ViewModel.** Su ámbito no es el del ViewModel: lo que se pidió al salir —el último
 * fragmento, el cierre de la sesión— se escribe aunque el ViewModel ya no exista. [close] no admite más tareas;
 * las que ya estaban se terminan y el consumidor acaba.
 */
internal class ComfortRunner(
    private val sitting: ComfortSitting,
    work: CoroutineDispatcher,
    private val report: (RunnerReport) -> Unit,
) {
    private val tasks = Channel<Task>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + work.limitedParallelism(1))

    /** El run cuya sesión está abierta según lo escrito hasta ahora: el que pierde [checkStillOpen]. */
    private var openRun: Long? = null

    @Volatile
    private var closed = false

    init {
        scope.launch { for (task in tasks) perform(task) }
    }

    /** Escribe [effects] en orden, abriendo con [presentation] y [device] las sesiones que pidan. */
    fun submit(
        effects: List<ComfortEffect>,
        presentation: ComfortPresentation,
        device: DeviceContext,
    ) {
        if (effects.isNotEmpty()) offer(Task.Apply(effects, presentation, device))
    }

    /** Pasa el barrido de los 30 minutos y dice, por [report], si la sesión abierta caducó. */
    fun checkStillOpen() {
        offer(Task.StillOpen)
    }

    /** Cierra sin completar la sesión [sessionId] si sigue abierta: la de un proceso que murió. */
    fun closeOrphan(sessionId: String) {
        offer(Task.Orphan(sessionId))
    }

    /** Espera a que se haya escrito todo lo pedido hasta ahora. Cerrado, no espera nada. */
    suspend fun drain() {
        val done = CompletableDeferred<Unit>()
        if (offer(Task.Drain(done))) done.await()
    }

    /** No admite más tareas; las pedidas se terminan. */
    fun close() {
        closed = true
        tasks.close()
    }

    private fun offer(task: Task): Boolean = !closed && tasks.trySend(task).isSuccess

    private suspend fun perform(task: Task) {
        when (task) {
            is Task.Apply -> apply(task)
            Task.StillOpen -> stillOpen()
            is Task.Orphan -> tolerantly { sitting.closeOrphan(task.sessionId) }.also { reportNow(emptyList()) }
            is Task.Drain -> task.done.complete(Unit)
        }
    }

    private suspend fun apply(task: Task.Apply) {
        val lost = tolerantly { sitting.apply(task.effects, task.presentation, task.device) }
            ?: task.effects.map { it.run }.distinct()
        for (effect in task.effects) {
            when {
                effect.run in lost -> if (openRun == effect.run) openRun = null
                effect is ComfortEffect.Open -> openRun = effect.run
                effect is ComfortEffect.Finish && openRun == effect.run -> openRun = null
            }
        }
        reportNow(lost, saved = task.effects.any { it is ComfortEffect.Save && it.run !in lost })
    }

    private suspend fun stillOpen() {
        val run = openRun
        val alive = tolerantly { sitting.stillOpen() } ?: true
        if (!alive && run != null) openRun = null
        reportNow(if (!alive && run != null) listOf(run) else emptyList())
    }

    private fun reportNow(
        lost: List<Long>,
        saved: Boolean = false,
    ) = report(RunnerReport(lost, sitting.sittingId, sitting.openSessionId, saved))

    private sealed interface Task {
        class Apply(
            val effects: List<ComfortEffect>,
            val presentation: ComfortPresentation,
            val device: DeviceContext,
        ) : Task

        data object StillOpen : Task

        class Orphan(val sessionId: String) : Task

        class Drain(val done: CompletableDeferred<Unit>) : Task
    }
}

/** [block] sin dejar escapar un fallo: null si falla. La cancelación y los `Error` siguen su camino. */
private suspend fun <T> tolerantly(block: suspend () -> T): T? = runCatching { block() }
    .onFailure { if (it !is Exception || it is CancellationException) throw it }
    .getOrNull()

/**
 * Lo que dice el ejecutor tras cada tarea: los runs que se han perdido ([lapsed]) —la sesión ya estaba cerrada,
 * caducó o no se pudo escribir—, la tanda y la sesión abiertas ahora, y si se guardó algún fragmento (el ritmo de
 * «aprox. N min» cambia).
 */
internal data class RunnerReport(
    val lapsed: List<Long>,
    val sittingId: String?,
    val openSessionId: String?,
    val saved: Boolean,
)

/** Por qué el cronómetro del lector no cuenta (G585): el conjunto de las ausencias, no una sola. */
internal enum class Absence {
    /** `ON_PAUSE` u `ON_STOP`: otra app, la pantalla apagada, el diccionario o el cuestionario encima. */
    BACKGROUND,

    /** La ventana sin foco: la cortina de notificaciones, una ventana del sistema encima. */
    UNFOCUSED,

    /** Un panel propio abierto: «Aa», el índice, las marcas, la búsqueda, la nota, el diccionario. */
    SHEET,
}

/**
 * El tiempo activo del lector cómodo (G585): el de su [stopwatch], que se para mientras haya alguna [Absence] y
 * vuelve a contar cuando no queda ninguna. Las ausencias pueden llegar antes de la primera página —la ruta manda
 * `Background` o el foco cuando quiere—, y por eso esto vive desde que nace el ViewModel y el cronómetro arranca
 * ya parado si se aterriza ausente.
 */
internal class ReadingClock(private val stopwatch: ReadingStopwatch) {
    private val absences: EnumSet<Absence> = EnumSet.noneOf(Absence::class.java)

    /** El tiempo activo ahora, en nanosegundos; 0 hasta que arranca. */
    fun now(): Long = if (stopwatch.started) stopwatch.activeNanos() else 0L

    /** Arranca el cronómetro la primera vez, y no lo vuelve a poner a cero. */
    fun startOnce() {
        if (stopwatch.started) return
        stopwatch.start()
        if (absences.isNotEmpty()) stopwatch.wentAway()
    }

    /** El lector se aparta por [absence]: el cronómetro se para con la primera. */
    fun away(absence: Absence) {
        val first = absences.isEmpty()
        absences += absence
        if (first) stopwatch.wentAway()
    }

    /** Termina la ausencia [absence]: el cronómetro vuelve a contar cuando no queda ninguna. */
    fun back(absence: Absence) {
        if (absences.remove(absence) && absences.isEmpty()) stopwatch.cameBack()
    }
}

/**
 * La sesión cómoda del lector: la máquina ([ComfortTracker]), con el tiempo de su [clock] y su [runner]. Todo lo
 * llama el hilo principal; lo único que sale de aquí son los efectos, que van al ejecutor.
 *
 * **La presentación de cada run** (regla 6, G586 y el ajuste 1) es la que había al abrirlo. Si la de ahora es
 * otra ([presentationChanged]), se guarda y se cierra la sesión, y la siguiente pasada abre otra en la misma
 * palabra.
 */
internal class ComfortDriver(
    private val bounds: ChunkBounds,
    private val runner: ComfortRunner,
    private val clock: ReadingClock,
    private val rules: ComfortRules = ComfortRules(),
) {
    /** El estado de la máquina; null antes del primer aterrizaje. */
    var state: ComfortState? = null
        private set

    private var runPresentation: ComfortPresentation? = null

    /** La presentación con que se pintó la última página de la que supo la máquina; null antes de aterrizar. */
    private var shownPresentation: ComfortPresentation? = null

    /** Desde qué palabra cuenta la página a la vista; null antes del primer aterrizaje. */
    val anchor: Int? get() = state?.anchor

    /**
     * El primer aterrizaje: arranca el cronómetro y la máquina, sin nada abierto (G580). [presentation] es con la
     * que se pinta la página en que se aterriza, para saber después si cambió (G908).
     */
    fun start(
        anchor: Int,
        page: PageSpan,
        presentation: ComfortPresentation? = null,
    ) {
        clock.startOnce()
        state = ComfortTracker.start(anchor, page, clock.now())
        shownPresentation = presentation
    }

    /** Un evento de la máquina: avanza el estado y manda sus efectos al ejecutor. null antes de aterrizar. */
    fun step(
        event: ComfortEvent,
        presentation: ComfortPresentation,
        device: DeviceContext,
    ): ComfortStep? {
        val s = state ?: return null
        val step = ComfortTracker.step(s, event, bounds, rules)
        state = step.state
        val run = step.state.run
        runPresentation = when {
            run == null -> null
            step.effects.any { it is ComfortEffect.Open && it.run == run.id } -> presentation
            else -> runPresentation
        }
        shownPresentation = presentation
        runner.submit(step.effects, presentation, device)
        return step
    }

    /**
     * Si la sesión abierta ya no describe lo que se pinta con [presentation], la guarda y la cierra (G586): la
     * siguiente pasada abre otra en la misma palabra. Sin sesión abierta, si lo que se pinta cambió desde la última
     * página de la que supo la máquina, la visita vuelve a empezar igual (G908): el tiempo que la página estuvo a la
     * vista con la presentación de antes no cuenta para la sesión que abra la siguiente pasada. Antes solo se miraba
     * con una sesión abierta, y un cambio de «Aa» que no repagina —el tema— sin sesión dejaba la visita como estaba.
     * Devuelve si algo cambió.
     */
    fun presentationChanged(
        presentation: ComfortPresentation,
        device: DeviceContext,
    ): Boolean {
        val reference = if (state?.run != null) runPresentation else shownPresentation
        val changed = reference != null && presentation.differsFrom(reference)
        if (changed) step(ComfortEvent.PresentationChanged(clock.now()), presentation, device)
        return changed
    }
}
