package app.lectio.feature.comprehension

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.domain.AnswerRetentionProbe
import app.lectio.domain.OpenRetentionProbe
import app.lectio.domain.PrepareQuestions
import app.lectio.domain.QuestionRepository
import app.lectio.domain.RetentionProbeAnswer
import app.lectio.domain.RetentionProbeQuestions
import app.lectio.domain.RetentionRepository
import app.lectio.domain.Selection
import app.lectio.domain.SessionRepository
import app.lectio.domain.SettingsRepository
import app.lectio.domain.TextRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * La pantalla de una sonda de retención diferida (docs/06 §7): sirve sus preguntas y la cierra.
 *
 * **Compone los dos casos de uso en vez de recibirlos inyectados**, igual que [ComprehensionViewModel]
 * compone [StepQuestionnaire]: `OpenRetentionProbe` y `AnswerRetentionProbe` son Kotlin puro sin
 * anotaciones, y armarlos aquí con los puertos que ya están en el grafo evita añadir bindings a un módulo
 * de inyección que no es de esta pieza. `AnswerRetentionProbe` recibe **el mismo** [OpenRetentionProbe]
 * que sirvió las preguntas, que es lo que garantiza que se puntúe exactamente lo que se enseñó.
 *
 * **Lo que esta pantalla no hace, y es la mitad del motivo de que exista aparte:** no escribe en la fila de
 * la sesión ni en el paso de lectura. La comprensión y la velocidad efectiva de aquella lectura se midieron
 * el día que se leyó, y una sonda que las reescribiera taparía esa medida con la de días después (G311). Lo
 * que escribe está todo en `AnswerRetentionProbe`: `retention_probe.completedAt`, su `score` y las
 * respuestas con el `stepIndex` de la lectura y el `delayBucket` de la sonda.
 *
 * El tiempo de respuesta de cada pregunta se mide con `System.nanoTime` (regla 4). El **retraso** de la
 * sonda, en cambio, es una diferencia entre dos instantes de reloj de pared guardados, y lo deriva
 * `RetentionWindows` a partir de [Clock]: no es una medida de la presentación.
 *
 * **Lo que se fue de esta clase, y por qué no un `@Suppress`.** Tenía doce métodos y detekt corta en once.
 * De los doce, dos no eran trabajo de un ViewModel: derivar el retraso de una fila —que se fue a
 * `ProbeDelay.kt`, donde ya vivía cómo se dice y donde se puede probar en la JVM— y armar las
 * selecciones, que es una función de sus argumentos y está al pie de este fichero. Lo que queda dentro sí lo
 * es: los estados, el reloj de las respuestas y los dos fallos que se absorben para que no se lleven el
 * proceso.
 */
@HiltViewModel
@Suppress("LongParameterList") // los puertos que los dos casos de uso piden, cada uno con su nombre
class RetentionProbeViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val texts: TextRepository,
    private val settings: SettingsRepository,
    probes: RetentionRepository,
    questions: QuestionRepository,
    sessions: SessionRepository,
    prepare: PrepareQuestions,
    private val clock: Clock,
) : ViewModel() {

    /** La sonda que se responde: la clave es la propiedad de la ruta `RetentionProbe`. */
    private val probeId: String = checkNotNull(savedState["probeId"])

    private val open = OpenRetentionProbe(probes, sessions, texts, prepare, clock)
    private val answerProbe = AnswerRetentionProbe(open, probes, questions, clock)

    private val _state = MutableStateFlow<RetentionProbeUiState>(RetentionProbeUiState.Loading)
    val state: StateFlow<RetentionProbeUiState> = _state.asStateFlow()

    /** Lo que se sirvió, para poder corregir sobre las mismas preguntas y su mismo trozo. */
    private var served: RetentionProbeQuestions.Ready? = null

    private var askConfidence: Boolean = true
    private var questionStartedAt: Long = System.nanoTime()
    private val elapsed = mutableMapOf<String, Long>()

    /**
     * Se está cerrando: un segundo toque en «Corregir» no vuelve a cerrar. `markCompleted` ya es
     * idempotente por la fila, pero el segundo intento devolvería «ya estaba respondida» y la pantalla
     * cambiaría de la corrección recién hecha a «ya la respondiste», que es peor que no hacer nada.
     */
    private var closing = false

    init {
        viewModelScope.launch {
            askConfidence = settings.preferences.first().confidenceRatingEnabled
            _state.value = attempt(ProbeFailure.OPEN, "no se pudo abrir la sonda $probeId") {
                stateOf(open(probeId))
            }
            questionStartedAt = System.nanoTime()
        }
    }

    /**
     * [block], o [RetentionProbeUiState.Failed] con [failure] y el fallo en el registro; la cancelación
     * sigue su camino. Sin esto, una excepción de Room en un hijo de `viewModelScope` se llevaría el
     * proceso (docs/07 §8) y la pantalla se quedaría cargando para siempre.
     */
    private suspend fun attempt(
        failure: ProbeFailure,
        what: String,
        block: suspend () -> RetentionProbeUiState,
    ): RetentionProbeUiState = runCatching { block() }
        .onFailure { if (it is CancellationException) throw it }
        .getOrElse {
            Log.w(TAG, what, it)
            RetentionProbeUiState.Failed(failure)
        }

    /**
     * Lo que dijo la apertura, como estado. Los cuatro casos de `RetentionProbeQuestions` se reparten aquí
     * y en ningún otro sitio: es también lo que se enseña cuando el cierre no prende
     * ([RetentionProbeAnswer.NotAnswered] lleva el mismo sellado), así que «ya estaba respondida» se dice
     * igual viniendo de un sitio o del otro.
     */
    private suspend fun stateOf(opened: RetentionProbeQuestions): RetentionProbeUiState = when (opened) {
        is RetentionProbeQuestions.Ready -> {
            served = opened
            RetentionProbeUiState.Answering(
                context = contextOf(opened),
                questions = opened.questions,
                index = 0,
                askConfidence = askConfidence,
            )
        }

        is RetentionProbeQuestions.Answered -> {
            // `probeTimingOf` y no `RetentionWindows.classify` a pelo: esa **lanza** con una ventana que no
            // es una cita, y `OpenRetentionProbe` las rechaza **después** de mirar si está respondida, así
            // que una fila con `MIN_10` y `completedAt` puesto llegaba aquí y su excepción se enseñaba como
            // «no se pudieron preparar las preguntas», que es falso: está ahí y se respondió (docs/00 P1).
            val timing = probeTimingOf(opened.probe)
            RetentionProbeUiState.AlreadyAnswered(
                context = ProbeContext(
                    textTitle = null,
                    bucket = opened.probe.delayBucket,
                    delay = timing?.let { ProbeDelay.WhenAnswered(it.effectiveDelay) },
                    late = timing?.group?.late == true,
                ),
                point = opened.point,
            )
        }

        is RetentionProbeQuestions.Unmeasured -> RetentionProbeUiState.Unmeasured(
            context = ProbeContext(
                textTitle = null,
                bucket = opened.probe.delayBucket,
                // No hay respuesta que fechar —esta sonda **no** está respondida—, así que el dato que tiene
                // sentido es cuánto hace que se leyó, y se dice como una cuenta que sigue corriendo. Con un
                // `Duration` suelto, la cabecera decía «Respondida hace 7 días» debajo de «Comprensión no
                // medida»; el tipo es lo que ahora lo impide (docs/00 P1).
                delay = probeTimingSoFar(opened.probe, clock.instant())
                    ?.let { ProbeDelay.SoFar(it.effectiveDelay) },
            ),
            reason = opened.reason,
        )

        is RetentionProbeQuestions.Unusable -> RetentionProbeUiState.Unusable(opened.reason)
    }

    /**
     * De qué lectura es y cuánto hace que se leyó. El retraso es el **provisional** de la apertura
     * (`Ready.timingIfAnsweredNow`): entre abrir y responder pasan minutos, y el definitivo sale del
     * instante que se escribe en `completedAt`. Por eso la pantalla lo cuenta como «han pasado» y no como
     * «se respondió a las».
     */
    private suspend fun contextOf(ready: RetentionProbeQuestions.Ready): ProbeContext {
        val timing = ready.timingIfAnsweredNow
        return ProbeContext(
            textTitle = title(ready),
            bucket = ready.probe.delayBucket,
            delay = ProbeDelay.SoFar(timing.effectiveDelay),
            late = timing.group.late,
        )
    }

    /**
     * El título del texto que se leyó, o null si no se pudo leer. Un fallo aquí **no** impide responder la
     * sonda: la pantalla se queda sin el título y lo demás sigue, que es lo mismo que hace el cuestionario
     * de un paso con la evidencia.
     */
    private suspend fun title(ready: RetentionProbeQuestions.Ready): String? = runCatching {
        texts.get(ready.segment.textId)?.title
    }
        .onFailure { if (it is CancellationException) throw it }
        .onFailure { Log.w(TAG, "no se pudo leer el título del texto de la sonda $probeId", it) }
        .getOrNull()

    fun onIntent(intent: ComprehensionIntent) {
        val answering = _state.value as? RetentionProbeUiState.Answering ?: return
        when (intent) {
            is ComprehensionIntent.Select ->
                _state.value = answering.copy(
                    selected = answering.selected + (answering.current.id to intent.optionIndex),
                )

            is ComprehensionIntent.Rate ->
                _state.value = answering.copy(
                    confidence = answering.confidence + (answering.current.id to intent.confidence),
                )

            ComprehensionIntent.Next -> advance(answering)

            ComprehensionIntent.Previous ->
                if (answering.index > 0) {
                    stopClock(answering)
                    _state.value = answering.copy(index = answering.index - 1)
                }
        }
    }

    private fun advance(answering: RetentionProbeUiState.Answering) {
        if (closing) return
        stopClock(answering)
        if (!answering.isLast) {
            _state.value = answering.copy(index = answering.index + 1)
            return
        }
        closing = true
        viewModelScope.launch {
            _state.value = attempt(ProbeFailure.SAVE, "no se pudo cerrar la sonda $probeId") {
                close(answering)
            }
        }
    }

    /**
     * Cierra la sonda y enseña su corrección. Si el cierre no prendió —otro ganó la carrera—, se enseña lo
     * que dice la fila y **no** lo que se acaba de responder: `AnswerRetentionProbe` devuelve
     * [RetentionProbeAnswer.NotAnswered] con la respuesta que ya había, y enseñarla como recién medida
     * sería afirmar que se guardó algo que no se guardó (docs/00 P1).
     */
    private suspend fun close(answering: RetentionProbeUiState.Answering): RetentionProbeUiState {
        val ready = served ?: return RetentionProbeUiState.Failed(ProbeFailure.SAVE)
        return when (val result = answerProbe(probeId, selectionsOf(answering, elapsed))) {
            is RetentionProbeAnswer.Recorded -> reviewed(ready, answering, result)
            is RetentionProbeAnswer.NotAnswered -> stateOf(result.why)
        }
    }

    /**
     * La corrección: qué se acertó, dónde estaba cada respuesta y el recuento.
     *
     * El recuento sale de los ítems que se sirvieron, que en una sonda no llevan trampa, así que todos
     * puntúan. Y no hay porcentaje: con tres o cuatro ítems no llega al suelo de cuatro de G51, y la
     * retención de un paso se enseña igual (`TallyCard`).
     */
    private suspend fun reviewed(
        ready: RetentionProbeQuestions.Ready,
        answering: RetentionProbeUiState.Answering,
        recorded: RetentionProbeAnswer.Recorded,
    ): RetentionProbeUiState.Reviewed {
        val passage = passageOf(ready)
        val items = ready.questions.map { question ->
            val selected = answering.selected[question.id]
            ReviewedItem(
                question = question,
                selectedIndex = selected,
                isCorrect = selected == question.correctIndex,
                evidence = evidenceOf(question.sourceCharStart, question.sourceCharEnd, passage),
            )
        }
        val timing = recorded.timing
        return RetentionProbeUiState.Reviewed(
            context = ProbeContext(
                textTitle = title(ready),
                bucket = recorded.probe.delayBucket,
                delay = ProbeDelay.WhenAnswered(timing.effectiveDelay),
                late = timing.group.late,
            ),
            items = items,
            // Sin comprensión no hay recuento que enseñar: es «sin medir» y no un cero (docs/00 P1). El
            // `when` sobre el sellado es lo que obliga a escribir esa rama.
            tally = when (recorded) {
                is RetentionProbeAnswer.Recorded.Measured ->
                    Tally(correct = items.count { it.isCorrect }, scoring = items.size)

                is RetentionProbeAnswer.Recorded.Unscored -> null
            },
        )
    }

    /**
     * El cuerpo del trozo por el que se preguntó, para la evidencia; null si no se pudo leer. Se lee
     * **después** de cerrar la sonda, y un fallo aquí no puede esconder una corrección ya guardada: una
     * sonda se pide una vez y no insiste (docs/06 §7), así que no habría otra ocasión de verla.
     */
    private suspend fun passageOf(ready: RetentionProbeQuestions.Ready): String? = runCatching {
        texts.passageOf(ready.segment.id)
    }
        .onFailure { if (it is CancellationException) throw it }
        .onFailure { Log.w(TAG, "no se pudo leer el trozo ${ready.segment.id} para la evidencia", it) }
        .getOrNull()

    /**
     * Acumula el tiempo de la pregunta que se deja. Se **acumula** y no se sustituye: volver atrás y
     * repensar una respuesta es tiempo de esa pregunta.
     */
    private fun stopClock(answering: RetentionProbeUiState.Answering) {
        val id = answering.current.id
        val now = System.nanoTime()
        elapsed[id] = (elapsed[id] ?: 0L) + (now - questionStartedAt) / NANOS_PER_MILLI
        questionStartedAt = now
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val TAG = "Lectio"
    }
}

/**
 * Lo respondido a cada pregunta, con su tiempo acumulado; las que no se tocaron, en blanco.
 *
 * Es una función de sus dos argumentos y de nada más, así que está fuera de la clase: la pantalla ya tenía
 * doce métodos y detekt corta en once (`TooManyFunctions`). No se tapó con un `@Suppress` porque esto y la
 * derivación del retraso —que se fue a `ProbeDelay.kt`— no eran trabajo del ViewModel; lo que queda
 * dentro sí lo es: los estados, el reloj de las respuestas y los dos fallos que se absorben.
 */
private fun selectionsOf(
    answering: RetentionProbeUiState.Answering,
    elapsed: Map<String, Long>,
): List<Selection> = answering.questions.map { question ->
    Selection(
        questionId = question.id,
        selectedIndex = answering.selected[question.id],
        responseMillis = elapsed[question.id] ?: 0L,
        confidence = answering.confidence[question.id],
    )
}
