package app.lectio.feature.reader

import app.lectio.core.model.InteractionType
import app.lectio.core.model.UserPreferences
import app.lectio.domain.BlockOutcome
import app.lectio.domain.ReadingMaterial
import app.lectio.engine.rsvp.RsvpItems
import app.lectio.engine.tokenizer.Token
import app.lectio.feature.reader.ReaderUiState.Reading
import app.lectio.feature.reader.block.BlockRunner
import app.lectio.feature.reader.block.Presented
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Una pasada por el texto (docs/02 §2.2): la reproducción, el punto de guardado y el cierre de cada
 * fragmento, con el estado que los acompaña. No sabe de sesiones: el fragmento que cierra se lo da a
 * [sink], que dice qué es y dónde se guarda, y lo que pasa al terminar o al salir lo decide
 * `ReaderViewModel` con su [SessionBinding]. La presentación fotograma a fotograma tampoco pasa por
 * aquí: vive en [BlockRunner], y la mueve la pantalla con `withFrameNanos`.
 *
 * Una pasada lee el texto una vez, desde la palabra en que empieza hasta el final o hasta salir.
 * Sobrevive a volver a medirlo por un ajuste congelado (hueco G12: [begin] otra vez, con lo que lleva
 * en [carried]); «Leer otra vez» empieza otra.
 *
 * - **Tramos y segmentos**: saltar abre un tramo; cambiar el WPM, un segmento (G1 revisado).
 * - **Punto de guardado** (G17): pasar a segundo plano cierra el fragmento en curso y lo guarda con la
 *   sesión abierta; en cuanto está guardado, otro sigue en el mismo ítem y a la misma velocidad. Si se
 *   presentaba, o estaba en la cuenta atrás o en el punto de fijación, se pausa, y al volver hay 3·2·1.
 *   Solo se guarda un fragmento que llegó a mostrar algo, y nunca dos veces (`BlockRunner.closed`).
 *   Sin [sink] —el bloque de calibración— no hay punto de guardado.
 * - **Sin foco** (docs/10 §104b, docs/07 §2.7): la cortina bajada no da segundo plano, pero nadie ve la
 *   pantalla. Se pausa igual que en segundo plano y al volver hay 3·2·1, sin punto de guardado: la
 *   actividad sigue viva, y si después llega el segundo plano, el guardado lo hace él.
 * - **Mientras se guarda o se cierra** ([closing]) no se atiende ningún intent: nada toca el runner. Lo
 *   que llega de fuera mientras se guarda —los ajustes leídos al volver de Ajustes— espera a que termine
 *   el punto de guardado ([whenSaved]).
 */
@Suppress("TooManyFunctions") // una función por transición de la pasada; repartirlas separaría un estado que es uno
internal class ReadingPass(
    private val scope: CoroutineScope,
    private val ui: MutableStateFlow<ReaderUiState>,
    /** Reloj de pared para el `startedAt` de cada fragmento; la presentación no lo usa (regla 4). */
    private val wallClock: Clock,
    /** Dónde van los fragmentos; null en el bloque de calibración, que no guarda nada. */
    private val sink: FragmentSink?,
) {
    /**
     * Ya se presentó algo en esta pasada. Vive aquí y no solo en el estado porque volver a medir el
     * texto (G12) construye un `Reading` nuevo: sin esto, la posición del trozo reaparecería en la
     * cuenta atrás de después del panel, a mitad de la lectura (docs/07 §2.1).
     */
    var presented = false
        private set

    /** Se está guardando un fragmento o cerrando la lectura: hasta que termine, ningún intent toca el runner. */
    var closing = false
        private set

    /** Lo que un ajuste congelado (G12) deja para la próxima vez que se mida el texto; null al empezar. */
    var carried: Carried? = null

    /**
     * Lo que espera a que termine el punto de guardado en curso ([whenSaved]). Si la pasada vuelve a
     * empezar ([begin]) sobra: el texto se volvió a preparar con los ajustes de ese momento.
     */
    private var afterSaving: (() -> Unit)? = null

    private var pausedByBackground = false
    private var tokens: List<Token> = emptyList()
    private var frameNanos = 0L

    /** El texto recién medido: el runner que empieza en la palabra y a la velocidad de [opening]. */
    fun begin(
        m: ReadingMaterial,
        compiled: Presented,
        frameNanos: Long,
        opening: Opening,
    ): BlockRunner {
        tokens = m.tokens
        this.frameNanos = frameNanos
        carried = null
        closing = false
        afterSaving = null
        val first = compiled.items.firstItemOfWord(opening.word).coerceAtLeast(0)
        return runner(compiled.items, first, opening.wpm)
    }

    /** Lo que mueve la presentación: la cuenta atrás, pausas, velocidad, saltos, panel, diálogos y segundo plano. */
    @Suppress("CyclomaticComplexMethod") // un caso por intent, sin lógica anidada
    fun onIntent(
        s: Reading,
        intent: ReaderIntent,
    ): Boolean {
        val r = s.runner
        when (intent) {
            // la única entrada a PRESENTING: el reloj se reanuda aquí, venga de donde venga, y
            // `started` retira la posición del trozo, porque lo que viene ya es la lectura (§2.1)
            ReaderIntent.CountdownFinished -> if (s.phase == Phase.COUNTDOWN || s.phase == Phase.FIXATION) {
                r.clock.resume()
                presented = true
                update { it.copy(phase = Phase.PRESENTING, started = true) }
            }
            ReaderIntent.TogglePause -> when (s.phase) {
                Phase.PRESENTING -> pause(r, byBackground = false)
                // tras un toque, punto de fijación de 1 s (§38c); el 3·2·1 es para empezar, panel y segundo plano
                Phase.PAUSED -> resume(r, if (pausedByBackground) Phase.COUNTDOWN else Phase.FIXATION)
                Phase.COUNTDOWN, Phase.FIXATION, Phase.PANEL -> Unit
            }
            ReaderIntent.SpeedUp -> changeSpeed(s, +s.wpmStep, InteractionType.SPEED_UP)
            ReaderIntent.SpeedDown -> changeSpeed(s, -s.wpmStep, InteractionType.SPEED_DOWN)
            ReaderIntent.BackSentence -> r.jumpTo(r.sentenceStart(r.currentItem, back = 1), InteractionType.BACK)
            ReaderIntent.BackParagraph -> r.jumpTo(r.paragraphStart(r.currentItem, back = 1), InteractionType.BACK)
            ReaderIntent.ForwardSentence -> r.jumpTo(r.nextSentenceStart(r.currentItem), InteractionType.FORWARD)
            ReaderIntent.RestartBlock -> r.jumpTo(r.firstItem, InteractionType.RESTART)
            ReaderIntent.OpenPanel -> {
                if (s.phase == Phase.PRESENTING) r.clock.pause()
                setPhase(Phase.PANEL)
            }
            ReaderIntent.ClosePanel -> setPhase(Phase.COUNTDOWN)
            ReaderIntent.WentToBackground -> wentToBackground(s)
            is ReaderIntent.FocusChanged -> if (intent.focused) cameBack(s) else lostFocus(s)
            // los diálogos paran el bucle (Reading.presenting); al cerrarse, cuenta atrás como tras el panel
            ReaderIntent.ToggleShortcuts -> {
                val opening = !s.showShortcuts
                if (opening && s.phase == Phase.PRESENTING) r.clock.pause()
                update { it.copy(showShortcuts = opening, phase = afterDialog(s.phase, opening)) }
            }
            ReaderIntent.RequestExit -> {
                if (s.phase == Phase.PRESENTING) r.clock.pause()
                update { it.copy(confirmExit = true) }
            }
            ReaderIntent.CancelExit -> update {
                it.copy(confirmExit = false, phase = afterDialog(s.phase, opening = false))
            }
            else -> return false
        }
        return true
    }

    /**
     * La app volvió, o la ventana recuperó el foco (docs/10 §104b): si la pausa fue automática, cuenta atrás y
     * sigue. Las dos llegan al volver de segundo plano, y la segunda ya no encuentra nada que reanudar.
     */
    fun cameBack(s: Reading) {
        if (s.phase == Phase.PAUSED && pausedByBackground) resume(s.runner, Phase.COUNTDOWN)
    }

    /**
     * Un ajuste congelado interrumpe la pasada (G12): el reloj se para si presentaba y ningún intent más
     * toca el runner. Lo que lleva a la sesión siguiente va en [carried].
     */
    fun interrupt(s: Reading) {
        if (s.phase == Phase.PRESENTING) s.runner.clock.pause()
        closing = true
    }

    /** La lectura se cierra —el texto terminó, o se sale—: ningún intent más toca el runner. */
    fun close() {
        closing = true
    }

    /**
     * Hace [action] ya o, si hay un punto de guardado en curso, en cuanto termine: entonces la lectura
     * lleva el runner que lo sigue, y el que se guardaba no se toca. Si lo que está en curso es cerrar
     * la lectura o volver a medir el texto (G12), no se hace. Solo espera la última.
     */
    fun whenSaved(action: () -> Unit) {
        if (closing) afterSaving = action else action()
    }

    /**
     * Lo que el snapshot no congela —el mínimo, las teclas de volumen— se aplica sin más, y la
     * velocidad se recorta al rango nuevo abriendo un segmento, como cualquier cambio de WPM.
     */
    fun applyUnfrozen(
        s: Reading,
        prefs: UserPreferences,
    ) {
        val minWpm = prefs.minWpm.coerceAtMost(s.maxWpm - 1)
        update { it.copy(minWpm = minWpm, volumeKeysAdjustWpm = prefs.volumeKeysAdjustWpm) }
        val wpm = s.wpm.coerceIn(minWpm, s.maxWpm)
        if (wpm != s.wpm) {
            val type = if (wpm > s.wpm) InteractionType.SPEED_UP else InteractionType.SPEED_DOWN
            s.runner.changeSpeed(wpm, type)
            update { it.copy(wpm = wpm, resultingWpm = s.runner.resultingWpm) }
        }
    }

    /**
     * Guarda el fragmento en curso una sola vez, si llegó a mostrar algo. Se marca guardado **antes**
     * de escribir: quien llegue a cerrarlo mientras tanto no lo guarda otra vez.
     */
    suspend fun closeFragment(s: Reading) {
        val sink = sink ?: return
        val r = s.runner
        if (!r.hasUnsavedEvents) return
        r.closed = true
        val outcome = BlockOutcome(
            spec = sink.specOf(s.snapshot),
            items = s.compiled.items,
            recorder = r.recorder,
            startedAt = r.startedAt,
            activeNanos = r.clock.elapsedNanos,
            segments = r.segments.toList(),
            interactions = r.interactions.toList(),
            anchors = s.compiled.anchorTrace(),
            // el periodo de fotograma medido de esta presentación, para saber si el refresco declarado
            // con que se construyó la línea temporal era el real (docs/02 §2.3)
            framePeriodNanos = r.clock.framePeriod().medianIntervalNanos,
        )
        sink.save(outcome)
    }

    /**
     * Segundo plano (docs/10 §104b): presentando, pausa automática; en la cuenta atrás o la fijación,
     * también, para que al volver haya 3·2·1 y no arranque de golpe. Y en todo caso un punto de guardado.
     */
    private fun wentToBackground(s: Reading) {
        pauseAutomatically(s)
        checkpoint(s)
    }

    /**
     * La ventana perdió el foco sin pasar a segundo plano (docs/10 §104b, docs/07 §2.7): la misma pausa
     * automática, sin punto de guardado. Con un diálogo del lector encima no se hace nada: el diálogo es una
     * ventana, quita el foco al abrirse y ya paró el reloj, y al cerrarse da su cuenta atrás. En el panel,
     * tampoco: su hoja es otra ventana, y al cerrarlo hay 3·2·1.
     */
    private fun lostFocus(s: Reading) {
        if (s.modal) return
        pauseAutomatically(s)
    }

    /**
     * La pausa que no pidió quien lee: presentando, el reloj se para; en la cuenta atrás o la fijación,
     * también, para que al volver haya 3·2·1 y no arranque de golpe. Pausado o en el panel, nada, y así un
     * segundo plano que llega tras perder el foco no registra otra pausa.
     */
    private fun pauseAutomatically(s: Reading) {
        val r = s.runner
        when (s.phase) {
            Phase.PRESENTING -> pause(r, byBackground = true)
            Phase.COUNTDOWN, Phase.FIXATION -> {
                r.record(InteractionType.PAUSE, null)
                pausedByBackground = true
                setPhase(Phase.PAUSED)
            }
            Phase.PAUSED, Phase.PANEL -> Unit
        }
    }

    /** Cierra el fragmento en curso y sigue con otro en el mismo ítem, si hay algo que guardar (G17). */
    private fun checkpoint(s: Reading) {
        val r = s.runner
        if (sink == null || !r.hasUnsavedEvents) return
        closing = true
        scope.launch {
            closeFragment(s)
            val fresh = runner(s.compiled.items, r.currentItem, s.wpm)
            update { it.copy(runner = fresh, resultingWpm = fresh.resultingWpm) }
            closing = false
            afterSaving?.let { action ->
                afterSaving = null
                action()
            }
        }
    }

    private fun runner(
        items: RsvpItems,
        firstItem: Int,
        wpm: Int,
    ) = BlockRunner(items, tokens, wpm, frameNanos, firstItem, wallClock.instant())

    private fun pause(
        r: BlockRunner,
        byBackground: Boolean,
    ) {
        r.clock.pause()
        r.record(InteractionType.PAUSE, null)
        pausedByBackground = byBackground
        setPhase(Phase.PAUSED)
    }

    private fun resume(
        r: BlockRunner,
        via: Phase,
    ) {
        pausedByBackground = false
        r.record(InteractionType.RESUME, null)
        setPhase(via)
    }

    /** Cambiar la velocidad abre un segmento en el mismo ítem (G1 revisado); el fragmento sigue. */
    private fun changeSpeed(
        s: Reading,
        delta: Int,
        type: InteractionType,
    ) {
        val wpm = (s.wpm + delta).coerceIn(s.minWpm, s.maxWpm)
        if (wpm == s.wpm) return
        s.runner.changeSpeed(wpm, type)
        update { it.copy(wpm = wpm, resultingWpm = s.runner.resultingWpm) }
    }

    private fun setPhase(phase: Phase) = update { it.copy(phase = phase) }

    private fun update(transform: (Reading) -> Reading) {
        ui.update { (it as? Reading)?.let(transform) ?: it }
    }

    private fun afterDialog(
        phase: Phase,
        opening: Boolean,
    ): Phase = if (!opening && phase == Phase.PRESENTING) Phase.COUNTDOWN else phase
}
