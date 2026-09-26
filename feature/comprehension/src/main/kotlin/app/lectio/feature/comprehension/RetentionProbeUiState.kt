package app.lectio.feature.comprehension

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.QuestionRecord
import app.lectio.domain.ProbeUnmeasuredReason
import app.lectio.domain.ProbeUnusableReason
import app.lectio.domain.RetentionCurvePoint

/**
 * La pantalla de una **sonda de retención diferida** (docs/06 §7): las preguntas de la ventana de 24 h o
 * de 7 días sobre una lectura de hace días, que se abre desde el aviso del sistema o desde el resumen.
 *
 * **No es el cuestionario de comprensión con otro modo, y son dos pantallas a propósito.**
 * [ComprehensionViewModel] tiene su `delayBucket` clavado en `IMMEDIATE` (G230) y su corrección escribe la
 * comprensión y la velocidad efectiva **en la fila de la sesión**; una sonda que hiciera eso taparía la
 * medida del día de la lectura con la de una semana después (G311). Lo que una sonda escribe es
 * `retention_probe.score` y sus respuestas, y nada más. Además tiene dos estados que el cuestionario no
 * tiene —«ya estaba respondida» y «falta una fila»— y le falta uno que el cuestionario sí tiene: no hay
 * lectura recién terminada, así que no hay WPM ni velocidad efectiva que enseñar.
 *
 * Lo que sí se comparte, porque es lo mismo: las tarjetas (`QuestionCard`, `ReviewList`, `TallyCard`), las
 * intenciones ([ComprehensionIntent]), el recuento de [Tally] y la evidencia de cada ítem (`evidenceOf`).
 */
sealed interface RetentionProbeUiState {

    data object Loading : RetentionProbeUiState

    /**
     * Respondiendo, una pregunta cada vez, como el cuestionario inmediato. Sin trampa: una sonda no la
     * lleva (`RetentionProbeQuestions.Ready.questions`), así que aquí no hay aviso de control que dar.
     */
    data class Answering(
        val context: ProbeContext,
        val questions: List<QuestionRecord>,
        val index: Int,
        /** Lo elegido en cada pregunta, por su identificador. Ausente = todavía sin responder. */
        val selected: Map<String, Int> = emptyMap(),
        /** 1..4 por pregunta; vacío si el ajuste de confianza está apagado (docs/10 §79b). */
        val confidence: Map<String, Int> = emptyMap(),
        val askConfidence: Boolean = true,
    ) : RetentionProbeUiState {
        val current: QuestionRecord get() = questions[index]
        val total: Int get() = questions.size
        val isLast: Boolean get() = index == questions.lastIndex
        val currentSelection: Int? get() = selected[current.id]
        val currentConfidence: Int? get() = confidence[current.id]
    }

    /**
     * Corregida y **cerrada en esta llamada**: qué se acertó, dónde estaba cada respuesta y el recuento.
     *
     * [tally] es null cuando la sonda se cerró **sin nada que puntuar** (`Recorded.Unscored`): eso es «sin
     * medir» y no un cero (docs/00 P1), así que no hay número que pintar y la pantalla lo dice con esas
     * palabras. Nunca hay porcentaje: una sonda trae tres o cuatro ítems y no llega al suelo de cuatro que
     * un porcentaje necesita (G51), así que se enseña en recuento igual que la retención de un paso.
     */
    data class Reviewed(
        val context: ProbeContext,
        val items: List<ReviewedItem>,
        val tally: Tally?,
    ) : RetentionProbeUiState

    /**
     * Se puede abrir y **no hay nada que preguntar**, con su motivo (docs/00 P1). Los tres motivos son los
     * mismos que distingue el cuestionario inmediato, y se dicen con las mismas frases.
     *
     * [context] va sin título de texto: recomponerlo obligaría a repetir el paseo
     * sesión → paso → trozo → texto que hace `OpenRetentionProbe` por dentro, y dos copias de ese paseo
     * pueden divergir. Lo que sí se dice es de qué ventana es y cuánto ha pasado, que sale de la fila.
     */
    data class Unmeasured(
        val context: ProbeContext,
        val reason: ProbeUnmeasuredReason,
    ) : RetentionProbeUiState

    /**
     * Ya estaba respondida: **no se vuelve a abrir**, porque la segunda respuesta mediría la prueba
     * anterior y no el texto (docs/06 §7). Es también lo que sale de dos cierres que se cruzan.
     *
     * [point] es el sellado del dominio y no un `Double?` a propósito: una sonda respondida **sin nada que
     * puntuar** existe, y con un nulo se perdería. Lo que la pantalla **no** hace es enseñar el número de
     * [RetentionCurvePoint.Measured] como porcentaje: `retention_probe` no guarda cuántos ítems
     * puntuaron, así que aquí no se puede saber si llega al suelo de cuatro de G51, y un porcentaje sobre
     * tres ítems finge una resolución que no hay. Se dice que se respondió y si midió algo.
     */
    data class AlreadyAnswered(
        val context: ProbeContext,
        val point: RetentionCurvePoint,
    ) : RetentionProbeUiState

    /**
     * No se puede abrir porque **falta una fila** que la propia app escribió
     * ([ProbeUnusableReason]). No es «sin medir»: no dice nada del material ni de la medida, dice que
     * hay un hueco en los datos, y por eso tiene su propio estado y su propio título. No se escribe
     * nada: la sonda se queda pendiente.
     */
    data class Unusable(val reason: ProbeUnusableReason) : RetentionProbeUiState

    /**
     * Abrirla o guardar lo respondido falló (docs/07 §8: un fallo se dice, no se deja cargando). La sonda
     * sigue pendiente en los dos casos, así que se puede intentar otra vez.
     */
    data class Failed(val failure: ProbeFailure) : RetentionProbeUiState
}

/** Qué falló en una sonda. */
enum class ProbeFailure {
    /** Abrirla o resolver sus preguntas: todavía no se había respondido nada. */
    OPEN,

    /**
     * Cerrarla: `markCompleted` no llegó a escribir, así que la sonda sigue sin responder y lo que se
     * acaba de contestar no está en la base. Lo que falle **después** de cerrarla no llega aquí: la
     * corrección se enseña igual, sin evidencia si es lo que falló.
     */
    SAVE,
}

/**
 * De qué lectura es la sonda y **cuánto ha pasado**, que es el dato de una prueba diferida (docs/06 §7).
 *
 * @property textTitle el título del texto que se leyó; null cuando no se pudo leer o cuando la sonda no
 *   llegó a abrirse del todo. Sin él la pantalla dice la ventana y el retraso, que es lo que sí sabe.
 * @property bucket la ventana que se pidió: una **etiqueta de plan**, no un retraso medido (docs/03 §5).
 * @property delay el **retraso efectivo** desde que terminó la lectura (`RetentionWindows.effectiveDelay`),
 *   que es lo que docs/07 §8.2 pone en el eje de la curva; nunca el nominal de la ventana ni el
 *   `overshoot` sobre la cita, que con una sonda puntual daría cero. **Lleva dentro si está respondido o si
 *   sigue corriendo** ([ProbeDelay]), porque de eso depende la frase: con un `Duration` y un booleano al
 *   lado, el estado «sin medir» pintaba «Comprensión no medida» y «Respondida hace 7 días» a la vez. Null =
 *   no se puede saber, y también se dice.
 * @property late la respuesta pasó la gracia del 25 % (`RetentionTiming.Late`). **No la descarta**: la
 *   agrupa aparte (docs/10 §95b), y la pantalla lo dice en lugar de callarlo.
 */
data class ProbeContext(
    val textTitle: String?,
    val bucket: DelayBucket,
    val delay: ProbeDelay?,
    val late: Boolean = false,
)
