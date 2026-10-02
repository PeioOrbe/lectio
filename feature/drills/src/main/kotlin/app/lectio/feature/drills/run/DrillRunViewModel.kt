package app.lectio.feature.drills.run

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.DrillType
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.StepStatus
import app.lectio.core.model.coherent
import app.lectio.domain.DeviceContext
import app.lectio.domain.DrillProgress
import app.lectio.domain.DrillRepository
import app.lectio.domain.FinishedDrillRun
import app.lectio.domain.RecordDrillRun
import app.lectio.domain.SeedSource
import app.lectio.domain.SessionLifecycle
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.WordPoolSource
import app.lectio.engine.drills.DrillConfig
import app.lectio.engine.drills.DrillPass
import app.lectio.engine.drills.DrillPassResult
import app.lectio.engine.drills.DrillTrial
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.levels.ColumnLevel
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.drills.stimulus.WordRowStimulus
import app.lectio.engine.drills.trial.TrialRun
import app.lectio.engine.drills.trial.TrialTiming
import app.lectio.engine.scheduling.frameNanosOf
import app.lectio.feature.drills.DrillFamily
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Conduce una pasada de un ejercicio (docs/04 §8.1, docs/07 §4–§5) sin saber nada de Compose: el motor da
 * el ensayo ([DrillPass.nextTrial]), la pantalla lo presenta con su [TrialRun] en el bucle de fotograma de
 * `:core:ui` y avisa al terminar la máscara ([DrillRunIntent.TrialEnded]); la respuesta llega con la marca
 * de `System.nanoTime` de quien la da, y el tiempo de respuesta se mide desde el fotograma en que terminó
 * la máscara. Al final todo se graba de una vez ([RecordDrillRun]); lo interrumpido no deja nada.
 *
 * **El tiempo máximo del bloque** es el que el plan le puso al paso (`plannedMillis`; [DEFAULT_LIMIT_MINUTES]
 * si el paso no lo dice) y se mira al responder: la pasada se cierra con lo hecho, como una parada del
 * motor. Sale del paso y no de una constante para que el ejercicio, el anfitrión y la tarjeta del plan
 * anuncien **el mismo número**: el campo visual de la completa son 3 min y el rotatorio de la corta, 2.
 * En la práctica libre no hay tope: la escalera para sola —a los 70 ensayos, a las 16 reversiones o a
 * los 20 marcados—, hacia
 * los 50 ensayos, y un tope la cortaría antes de tener bastantes reversiones para un umbral.
 *
 * **Salir o pasar a segundo plano abandona la pasada**: no se guarda nada y el ejercicio se repite entero
 * (docs/04 §8.1). Pedir salir detiene el ensayo en pantalla; si se sigue, ese ensayo queda
 * marcado por la pausa y se repite con otro estímulo, que es lo que el motor hace con un reloj detenido.
 * Perder el foco de la ventana con el ensayo en pantalla —la cortina de notificaciones baja sin que la
 * actividad se pause— hace lo mismo: el ensayo se detiene y, al volver, se repite.
 *
 * **El tiempo de respuesta es de quien responde**: el rato con el diálogo de salir abierto o sin el foco
 * de la ventana, medido con las marcas de `nanoTime` de cada intención, se descuenta. Y se descuenta
 * también del **tope del bloque** y del tiempo activo que guarda el paso: si contara, dejar el diálogo
 * abierto dos minutos cortaría la pasada a los tres de reloj con un minuto de ensayos, con menos
 * reversiones de las que el umbral pide, y el paso apuntaría como ejercicio el rato parado.
 *
 * **Un paso de una sesión caducada no se hace** (docs/10 §103 b+d): al abrirlo cierra las sesiones sin
 * actividad desde hace más de 30 minutos ([SessionLifecycle.closeExpired]), y si la suya ya no está abierta
 * —la cerró la ventana o se cerró antes— sale como con un paso hecho, sin guardar nada. La ventana solo se
 * miraba al ofrecer retomar desde el inicio, y una pantalla restaurada tras matar el proceso se la saltaba.
 */
@HiltViewModel
// una función por intención de la pasada, cada una corta; y los puertos que la pasada toca, cada uno con su nombre
@Suppress("TooManyFunctions", "LongParameterList")
class DrillRunViewModel @Inject constructor(
    private val drills: DrillRepository,
    private val sessions: SessionRepository,
    private val lifecycle: SessionLifecycle,
    private val settings: SettingsRepository,
    private val wordPools: WordPoolSource,
    private val record: RecordDrillRun,
    private val seeds: SeedSource,
    private val clock: Clock,
) : ViewModel() {
    private val state = MutableStateFlow<DrillRunUiState>(DrillRunUiState.Loading)
    val uiState: StateFlow<DrillRunUiState> = state.asStateFlow()

    private val eventChannel = Channel<DrillRunEvent>(Channel.BUFFERED)
    val events: Flow<DrillRunEvent> = eventChannel.receiveAsFlow()

    private var args: Args? = null
    private var level = 1

    /**
     * El tope del bloque, en minutos: **el que el plan le puso al paso** (`session_step.plannedMillis`),
     * que es el que el anfitrión y la tarjeta del plan anuncian. El campo visual de la completa son 3 min
     * y el paso rotatorio de la corta, 2; con un tope fijo de 3 el ejercicio prometía y daba tres minutos
     * donde el plan había dicho dos. null en la práctica libre, que no tiene tope.
     */
    private var limitMinutes: Int? = null
    private var words: WordPool? = null
    private var eyeDistanceCm = DrillRunUiState.NO_DISTANCE
    private var editingDistance = false
    private var surface: SurfaceMetrics? = null

    private var pass: DrillPass? = null
    private var run: TrialRun? = null
    private var timing: TrialTiming? = null
    private var device: DeviceContext? = null
    private var startedAt: Instant = Instant.EPOCH
    private var startNanos = 0L
    private var lastNanos = 0L
    private var trialNumber = 0
    private var finished: DrillPassResult? = null

    /** Desde cuándo está detenida la respuesta en curso (el diálogo de salir, sin foco); [NOT_HELD] si no. */
    private var responseHeldSince = NOT_HELD

    /** Lo que la respuesta en curso lleva detenida: no es tiempo de quien responde. */
    private var responseHeldNanos = 0L

    /**
     * Lo que la **pasada entera** lleva detenida, ensayo a ensayo: el diálogo de salir y los ratos sin
     * foco, presentando o respondiendo. Se descuenta del tope del bloque y del tiempo activo del paso:
     * dejar el diálogo abierto dos minutos no es entrenar dos minutos, y sin descontarlo la pasada se
     * cortaba a los tres minutos de reloj habiendo hecho ensayos durante uno.
     */
    private var heldNanos = 0L

    /** Ya se avisó de salir o de que el paso está hecho: un segundo toque no navega otra vez. */
    private var left = false

    private data class Args(
        val type: DrillType,
        val sessionId: String?,
        val stepIndex: Int?,
    ) {
        val inSession: Boolean get() = sessionId != null
    }

    /**
     * Abre la pasada de [type]; con [sessionId] y [stepIndex], la de ese paso de esa sesión. Solo la
     * primera llamada cuenta: la ruta la repite en cada recomposición con las mismas claves.
     */
    fun start(
        type: DrillType,
        sessionId: String? = null,
        stepIndex: Int? = null,
    ) {
        if (args != null) return
        require((sessionId == null) == (stepIndex == null)) { "la sesión y el paso van juntos" }
        args = Args(type, sessionId, stepIndex)
        load()
    }

    /** Lo que decide la pantalla, con la marca de `System.nanoTime` en que llegó (la respuesta, «Empezar»). */
    @Suppress("CyclomaticComplexMethod") // un `when` plano que reparte cada intención a su función
    fun onIntent(
        intent: DrillRunIntent,
        atNanos: Long = System.nanoTime(),
    ) {
        when (intent) {
            DrillRunIntent.Start -> Unit // la ruta lo convierte en Begin, con el dispositivo
            is DrillRunIntent.Begin -> begin(intent.device, atNanos)
            is DrillRunIntent.Measured -> measured(intent.surface)
            DrillRunIntent.EditDistance -> editDistance()
            is DrillRunIntent.SaveDistance -> saveDistance(intent.centimetres)
            DrillRunIntent.TargetSeen -> targetSeen()
            is DrillRunIntent.TrialEnded -> trialEnded(intent.trialIndex)
            is DrillRunIntent.Type -> type(intent.symbol)
            DrillRunIntent.DeleteTyped -> deleteTyped()
            is DrillRunIntent.Toggle -> toggle(intent.option)
            is DrillRunIntent.Answer -> answer(intent.given, atNanos)
            DrillRunIntent.RequestExit -> requestExit(atNanos)
            DrillRunIntent.CancelExit -> cancelExit(atNanos)
            DrillRunIntent.ConfirmExit -> abandon(DrillRunEvent.Exit)
            DrillRunIntent.WentToBackground -> wentToBackground()
            is DrillRunIntent.FocusChanged -> focusChanged(intent.focused, atNanos)
            DrillRunIntent.Retry -> retry()
            DrillRunIntent.Again -> load()
            DrillRunIntent.Done -> done()
        }
    }

    // --- antes de empezar ---

    private fun load() {
        val a = args ?: return
        state.value = DrillRunUiState.Loading
        viewModelScope.launch {
            attempt {
                // antes de leer la sesión: pasados los 30 minutos no se retoma por ningún camino (§103)
                if (a.sessionId != null) lifecycle.closeExpired()
                level = DrillProgress.verdict(a.type, drills.history(a.type)).level
                eyeDistanceCm = settings.preferences.first().eyeDistanceCm
                words = wordPools.wordPool()
                val step = a.sessionId?.let { sessions.step(it, checkNotNull(a.stepIndex)) }
                // los minutos que el plan puso al paso, con la misma cuenta que los anuncia el anfitrión
                limitMinutes = step?.plannedMinutes(whenMissing = DEFAULT_LIMIT_MINUTES)
                a.sessionId != null && (step?.status != StepStatus.PENDING || sessions.get(a.sessionId)?.isOpen != true)
            }.onSuccess { stepGone ->
                // el paso ya se hizo (la app murió después de guardarlo) o su sesión se cerró —caducada o
                // abandonada—: se sigue con la sesión, y el anfitrión decide adónde
                if (stepGone) leave(DrillRunEvent.StepDone(checkNotNull(a.sessionId))) else showIntro()
            }.onFailure {
                state.value = DrillRunUiState.Failed(FailureReason.LOAD)
            }
        }
    }

    private fun showIntro() {
        val a = args ?: return
        val family = DrillFamily.of(a.type)
        val geometry = geometry()
        val range = if (family == DrillFamily.VISUAL_FIELD && geometry != null) {
            DrillPass.eccentricityRange(DrillConfig.defaultFor(a.type, level, geometry))
        } else {
            null
        }
        val columns = DrillLevels.params(a.type, level) as? ColumnLevel
        state.value = DrillRunUiState.Intro(
            type = a.type,
            levelName = DrillLevels.name(a.type, level),
            levelCount = DrillLevels.count(a.type),
            inSession = a.inSession,
            eyeDistanceCm = eyeDistanceCm,
            editingDistance = editingDistance,
            fieldMaxDeg = range?.endInclusive,
            tooNarrow = family == DrillFamily.VISUAL_FIELD && geometry != null && range == null,
            columnsDeg = if (columns != null && geometry != null) {
                geometry.subtendedDegrees(columns.separationFraction * (geometry.widthPx - 2 * geometry.marginPx))
            } else {
                null
            },
            timeLimitMinutes = limitMinutes.takeIf { a.inSession },
        )
    }

    /**
     * La geometría del campo visual con la pantalla medida y la distancia de Ajustes; null si falta una de
     * las dos. La usan el campo visual (siempre) y las columnas (para decir la separación en grados).
     */
    private fun geometry(): FieldGeometry? {
        val s = surface
        if (s == null || eyeDistanceCm == DrillRunUiState.NO_DISTANCE) return null
        return runCatching {
            FieldGeometry(
                pxPerMm = s.pxPerMm,
                eyeDistanceCm = eyeDistanceCm.toDouble(),
                widthPx = s.widthPx,
                marginPx = s.marginPx,
                charWidthPx = s.charWidthPx,
            )
        }.getOrNull()
    }

    private fun measured(metrics: SurfaceMetrics) {
        if (metrics == surface) return
        surface = metrics
        if (state.value is DrillRunUiState.Intro) showIntro()
    }

    private fun editDistance() {
        if (state.value !is DrillRunUiState.Intro) return
        editingDistance = true
        showIntro()
    }

    private fun saveDistance(centimetres: Int) {
        if (state.value !is DrillRunUiState.Intro) return
        if (centimetres !in EyeDistanceLimits.MIN_CM..EyeDistanceLimits.MAX_CM) return
        eyeDistanceCm = centimetres
        editingDistance = false
        showIntro()
        viewModelScope.launch { settings.update { it.copy(eyeDistanceCm = centimetres).coherent() } }
    }

    // --- la pasada ---

    private fun begin(
        device: DeviceContext,
        atNanos: Long,
    ) {
        val a = args
        val ready = (state.value as? DrillRunUiState.Intro)?.canStart == true
        val pool = words
        if (a == null || !ready || pool == null) return
        val geometry = geometry().takeIf { DrillFamily.of(a.type) != DrillFamily.PROCESSING }
        runCatching {
            DrillPass(
                DrillConfig.defaultFor(a.type, level, geometry),
                seeds.nextSeed(),
                pool,
                frameNanosOf(device.displayRefreshHz),
            )
        }.onSuccess { started ->
            pass = started
            this.device = device
            startedAt = clock.instant()
            startNanos = atNanos
            lastNanos = atNanos
            trialNumber = 0
            nextTrial()
        }.onFailure {
            state.value = DrillRunUiState.Failed(FailureReason.LOAD)
        }
    }

    private fun nextTrial() {
        val p = pass ?: return
        val trial = p.nextTrial() ?: return finish()
        trialNumber++
        val stimulus = trial.stimulus
        val target = (stimulus as? WordRowStimulus)?.target
        if (target != null) {
            state.value = DrillRunUiState.Target(trial, trialNumber, target)
        } else {
            present(trial)
        }
    }

    private fun present(trial: DrillTrial) {
        val r = trial.newRun() // fuera del fotograma, como pide TrialRun
        run = r
        timing = null
        state.value = DrillRunUiState.Presenting(trial, r, trialNumber)
    }

    private fun targetSeen() {
        val s = state.value as? DrillRunUiState.Target ?: return
        if (!s.confirmingExit) present(s.trial)
    }

    private fun trialEnded(trialIndex: Int) {
        val s = state.value as? DrillRunUiState.Presenting ?: return
        if (s.trial.index != trialIndex || s.confirmingExit) return
        timing = s.run.evaluate()
        responseHeldSince = NOT_HELD
        responseHeldNanos = 0L
        state.value = DrillRunUiState.Responding(s.trial, s.trialNumber)
    }

    private fun type(symbol: Char) {
        val s = state.value as? DrillRunUiState.Responding ?: return
        if (s.typed.length < MAX_TYPED) state.value = s.copy(typed = s.typed + symbol)
    }

    private fun deleteTyped() {
        val s = state.value as? DrillRunUiState.Responding ?: return
        state.value = s.copy(typed = s.typed.dropLast(1))
    }

    private fun toggle(option: String) {
        val s = state.value as? DrillRunUiState.Responding ?: return
        state.value = s.copy(selected = if (option in s.selected) s.selected - option else s.selected + option)
    }

    private fun answer(
        given: String,
        atNanos: Long,
    ) {
        val s = (state.value as? DrillRunUiState.Responding)?.takeIf { !it.confirmingExit } ?: return
        val p = pass
        val r = run
        val t = timing
        if (p == null || r == null || t == null) return
        release(atNanos)
        // sin el rato detenido; nunca antes del final de la máscara
        val answered = maxOf(atNanos - responseHeldNanos, r.endFrameNanos)
        val millis = if (r.endFrameNanos != TrialRun.NOT_ENDED && atNanos >= r.endFrameNanos) {
            r.responseMillis(answered)
        } else {
            0L
        }
        p.submit(s.trial, t, given, millis)
        lastNanos = maxOf(lastNanos, atNanos)
        // el tope son los minutos que el plan puso al paso (N3) y se mide sobre el tiempo activo,
        // sin el rato detenido, que el tiempo de respuesta ya descuenta (N4)
        val limit = limitMinutes?.takeIf { args?.inSession == true }
        if (limit != null && activeNanos(atNanos) >= limit * NANOS_PER_MINUTE) p.stop()
        if (p.isFinished) finish() else nextTrial()
    }

    // --- salir, segundo plano ---

    private fun requestExit(atNanos: Long) {
        state.value = when (val s = state.value) {
            is DrillRunUiState.Target -> s.copy(confirmingExit = true)
            is DrillRunUiState.Presenting -> {
                s.run.pause() // lo que se vea detrás del diálogo no cuenta
                hold(atNanos)
                s.copy(confirmingExit = true)
            }
            is DrillRunUiState.Responding -> {
                hold(atNanos)
                s.copy(confirmingExit = true)
            }
            else -> return
        }
    }

    private fun cancelExit(atNanos: Long) {
        when (val s = state.value) {
            is DrillRunUiState.Target -> state.value = s.copy(confirmingExit = false)
            is DrillRunUiState.Responding -> {
                release(atNanos)
                state.value = s.copy(confirmingExit = false)
            }
            is DrillRunUiState.Presenting -> {
                release(atNanos)
                repeatTrial(s)
            }
            else -> Unit
        }
    }

    /**
     * La ventana perdió o recuperó el foco. Con el ensayo en pantalla, perderlo lo detiene —lo que haya
     * encima tapa el estímulo— y recuperarlo lo repite; el diálogo de salir también quita el foco, y
     * entonces decide él ([cancelExit]). En la pregunta, el rato sin foco no cuenta como respuesta.
     */
    private fun focusChanged(
        focused: Boolean,
        atNanos: Long,
    ) {
        when (val s = state.value) {
            is DrillRunUiState.Presenting -> when {
                !focused && !s.held -> {
                    s.run.pause()
                    hold(atNanos)
                    state.value = s.copy(held = true)
                }
                focused && s.held && !s.confirmingExit -> {
                    release(atNanos)
                    repeatTrial(s)
                }
            }
            is DrillRunUiState.Responding -> if (focused) release(atNanos) else hold(atNanos)
            else -> Unit
        }
    }

    /** El ensayo se detuvo: queda marcado y se repite con otro estímulo, sin preguntar nada. */
    private fun repeatTrial(s: DrillRunUiState.Presenting) {
        val p = pass ?: return
        p.submit(s.trial, s.run.evaluate(), null, 0L)
        if (p.isFinished) finish() else nextTrial()
    }

    /** Desde [atNanos] la pasada está detenida; si ya lo estaba, sigue desde cuando empezó. */
    private fun hold(atNanos: Long) {
        if (responseHeldSince == NOT_HELD) responseHeldSince = atNanos
    }

    /** La pasada sigue en [atNanos]: el rato detenido se descuenta, del ensayo y de la pasada. */
    private fun release(atNanos: Long) {
        if (responseHeldSince == NOT_HELD) return
        val held = maxOf(atNanos - responseHeldSince, 0L)
        responseHeldNanos += held
        heldNanos += held
        responseHeldSince = NOT_HELD
    }

    /**
     * El tiempo de la pasada hasta [atNanos] sin lo que estuvo detenida: lo que mide el tope del bloque
     * y lo que se guarda como tiempo activo del paso. Si sigue detenida ahora mismo, hasta que se detuvo.
     */
    private fun activeNanos(atNanos: Long): Long {
        val holding = if (responseHeldSince == NOT_HELD) 0L else maxOf(atNanos - responseHeldSince, 0L)
        return atNanos - startNanos - heldNanos - holding
    }

    private fun wentToBackground() {
        if (state.value !is DrillRunUiState.InPass) return
        val inSession = args?.inSession == true
        abandon(null)
        state.value = DrillRunUiState.Abandoned(inSession)
    }

    /** Deja la pasada sin guardar nada (docs/04 §8.1); con [event], además se sale. */
    private fun abandon(event: DrillRunEvent?) {
        (state.value as? DrillRunUiState.Presenting)?.run?.pause()
        pass = null
        run = null
        timing = null
        if (event != null) leave(event)
    }

    /** Avisa a la ruta de que se sale o de que el paso está hecho, una sola vez. */
    private fun leave(event: DrillRunEvent) {
        if (left) return
        left = true
        viewModelScope.launch { eventChannel.send(event) }
    }

    // --- el final ---

    private fun finish() {
        val p = pass ?: return
        finished = p.result()
        pass = null
        run = null
        timing = null
        save()
    }

    private fun save() {
        val a = args
        val result = finished
        val d = device
        if (a == null || result == null || d == null) return
        state.value = DrillRunUiState.Saving
        viewModelScope.launch {
            val run = FinishedDrillRun(result, startedAt, activeNanos(lastNanos), d, a.sessionId, a.stepIndex)
            attempt { record(run) }
                .onSuccess { saved ->
                    finished = null
                    if (saved == null) {
                        // el paso ya no estaba pendiente: otro guardado se adelantó, y la sesión sigue sin este
                        leave(DrillRunEvent.StepDone(checkNotNull(a.sessionId)))
                    } else {
                        val history = attempt { drills.history(a.type) }.getOrElse { listOf(saved) }
                        state.value = SummaryMapping.summary(result, saved, history, a.inSession)
                    }
                }
                .onFailure { state.value = DrillRunUiState.Failed(FailureReason.SAVE) }
        }
    }

    private fun retry() {
        val s = state.value as? DrillRunUiState.Failed ?: return
        when (s.reason) {
            FailureReason.SAVE -> save()
            FailureReason.LOAD -> load()
        }
    }

    private fun done() {
        val a = args ?: return
        leave(if (a.sessionId != null) DrillRunEvent.StepDone(a.sessionId) else DrillRunEvent.Exit)
    }

    /** [block] como un `Result`: un fallo se dice; la cancelación no es un fallo y sigue su camino. */
    private inline fun <T> attempt(block: () -> T): Result<T> =
        runCatching(block).onFailure { if (it is CancellationException) throw it }

    companion object {
        /**
         * El tope que se usa si el paso no dice minutos (los migrados, con 0): los 3 min del campo visual
         * de docs/07 §7.1. Lo normal es que el plan lo diga, y entonces es el suyo.
         */
        const val DEFAULT_LIMIT_MINUTES = 3

        const val NANOS_PER_MINUTE = 60_000_000_000L

        /** Los nanos del tope de [minutes]. */
        fun limitNanosOf(minutes: Int): Long = minutes * NANOS_PER_MINUTE

        /** Lo más que se teclea: el tope de las cifras (12) con holgura. */
        private const val MAX_TYPED = 16

        /** La respuesta en curso no está detenida. */
        private const val NOT_HELD = Long.MIN_VALUE
    }
}
