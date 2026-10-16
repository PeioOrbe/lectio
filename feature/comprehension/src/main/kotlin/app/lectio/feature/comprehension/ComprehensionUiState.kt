package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.domain.StepQuestionSplit
import app.lectio.engine.metrics.Comprehension

/**
 * La pantalla de comprensión, en tres momentos: cargando, respondiendo y corregido. Además, «sin medir», un
 * fallo que se dice y, en un paso, que el paso ya no está.
 *
 * El tercero **no es opcional**. Contestar sin ver qué se falló convierte el cuestionario en un
 * examen; verlo lo convierte en parte de la lectura, que es para lo que está (docs/07 §5).
 */
sealed interface ComprehensionUiState {

    data object Loading : ComprehensionUiState

    /**
     * No hay preguntas para este bloque: **comprensión no medida**, y se dice con esas palabras.
     * No es un error ni una pantalla vacía: es el resultado, y por eso tiene su propio estado
     * (docs/00 P1, docs/06 §3.3).
     */
    data class Unmeasured(
        val reason: UnmeasuredReason,
        /**
         * La lectura con su WPM y «sin medir» al lado; null en una retención, que no leyó nada: el WPM
         * de aquella lectura ya salió con su comprensión inmediata.
         */
        val result: BlockResult?,
        /** El paso de una sesión con plan, si lo es: entonces se sigue con el paso siguiente. */
        val step: StepContext? = null,
    ) : ComprehensionUiState

    /** Respondiendo, una pregunta cada vez. */
    data class Answering(
        val questions: List<QuestionRecord>,
        val index: Int,
        /** Lo elegido en cada pregunta, por su identificador. Ausente = todavía sin responder. */
        val selected: Map<String, Int> = emptyMap(),
        /** 1..4 por pregunta; vacío si el ajuste de confianza está apagado (docs/10 §79b). */
        val confidence: Map<String, Int> = emptyMap(),
        val askConfidence: Boolean = true,
        /** El paso de una sesión con plan, si lo es; en una retención, la cabecera dice hace cuánto se leyó. */
        val step: StepContext? = null,
    ) : ComprehensionUiState {
        val current: QuestionRecord get() = questions[index]
        val total: Int get() = questions.size
        val isLast: Boolean get() = index == questions.lastIndex
        val currentSelection: Int? get() = selected[current.id]
        val currentConfidence: Int? get() = confidence[current.id]

        /** Se puede pasar de pregunta sin responder: dejarla en blanco es una respuesta posible. */
        val answeredCount: Int get() = questions.count { selected.containsKey(it.id) }
    }

    /** Corregido: qué se acertó, dónde estaba cada respuesta y los tres números. */
    data class Reviewed(
        val items: List<ReviewedItem>,
        /** Los tres números de la lectura; null en una retención, que no leyó nada. */
        val result: BlockResult?,
        /** El aviso de la trampa, si se falló (docs/06 §3.1). */
        val trapFailed: Boolean,
        /** Los tipos que el generador no pudo cubrir (docs/06 §3.2). */
        val missingTypes: Map<QuestionType, Int> = emptyMap(),
        /** El paso de una sesión con plan, si lo es: entonces se sigue con el paso siguiente. */
        val step: StepContext? = null,
        /**
         * Los aciertos en recuento, en un paso: con menos de cuatro ítems se enseñan así y no como
         * porcentaje (G51, [Tally.measuresAlone]), y en una retención, siempre.
         */
        val tally: Tally? = null,
    ) : ComprehensionUiState

    /**
     * Las preguntas no se pudieron preparar, o lo respondido no se pudo guardar (docs/07 §8: un fallo se dice,
     * no se deja cargando), y cada cosa se dice con su frase ([StepFailure]).
     *
     * En un paso ([ofStep]) el paso sigue pendiente en los dos casos: al volver al anfitrión de la sesión se
     * puede intentar otra vez. En el cuestionario libre (`ofStep = false`) no hay paso ni sesión que siga, y
     * la frase es otra: lo que no se escribió queda sin medir, sin prometer recuperarlo. Al cargar, el libre no
     * lo afirma sin condición, porque el fallo puede ser el de leer una corrección que ya estaba guardada.
     */
    data class Failed(
        val failure: StepFailure,
        val ofStep: Boolean = true,
    ) : ComprehensionUiState

    /**
     * El paso ya no está: su sesión se cerró —caducó pasados los 30 minutos sin actividad (docs/10 §103) o la
     * cerró otra pantalla— antes de responderlo. No se preparan preguntas ni se escribe nada, y la ruta vuelve
     * enseguida al anfitrión, que la ve cerrada y va al inicio. Solo lo da el cuestionario de un paso.
     */
    data object Gone : ComprehensionUiState
}

/**
 * Qué falló en el cuestionario: en el de un paso y, desde la auditoría de la fase 9, también en el libre
 * ([ComprehensionUiState.Failed.ofStep]). Lo que se dice de cada valor abajo es del paso; en el libre, un fallo
 * al guardar deja sin medir la comprensión de la lectura. No se amplía sin mirar el `when` de `BookQuizScreen`.
 */
enum class StepFailure {
    /** Preparar o leer las preguntas: todavía no se había respondido nada. */
    PREPARE,

    /**
     * Guardar lo respondido: la transacción del paso no se hizo, así que el paso sigue pendiente y hay que
     * responderlo otra vez. Lo que falle después de guardarlo no llega aquí: la corrección se enseña igual.
     */
    SAVE,
}

/**
 * Lo que el cuestionario de un **paso** de una sesión con plan sabe además del libre
 * (docs/06 §7, docs/06 §7): que al terminar no se va a la fatiga sino al paso siguiente,
 * si son unas preguntas de retención y hace cuánto se leyó lo que preguntan.
 */
data class StepContext(
    /** Preguntas de retención (`MIN_10`): sobre una lectura de hace un rato, no sobre la que acaba de terminar. */
    val retention: Boolean = false,
    /**
     * Los minutos **reales** entre el final de la lectura por la que se pregunta y ahora —docs/06 §7: el
     * retraso que se dice es el real, no los diez nominales—; null si la lectura no dice cuándo terminó.
     * Solo se enseña en una retención.
     */
    val delayMinutes: Long? = null,
    /**
     * La lectura es un paso del par (RSVP sin y con ORP, docs/07 §7.1): para el adaptativo, los dos pasos
     * del par son una sola observación (docs/04 §6.6), y el recuento lo dice.
     */
    val paired: Boolean = false,
    /**
     * En unas inmediatas, por qué la retención de la misma lectura —el paso diferido que pregunta por ella—
     * quedó sin medir; null si se hará, o si esto ya es la retención. El anfitrión sigue por el primer paso
     * pendiente y nunca llega a uno saltado, así que es aquí donde se dice (docs/06 §7: «la pantalla lo
     * dice»): con [UnmeasuredReason.NOT_ENOUGH_ITEMS], que al repartirlas no quedaron dos para ella; con los
     * demás, que se salta por lo mismo que estas.
     */
    val retentionUnmeasured: UnmeasuredReason? = null,
)

/** Aciertos entre los ítems que puntúan, la trampa fuera: «2 de 3». */
data class Tally(
    val correct: Int,
    val scoring: Int,
) {
    /**
     * Con cuatro ítems o más un porcentaje ya dice algo por sí solo; con menos finge una resolución que no
     * hay, y se dice el recuento (G51, `StepQuestionSplit.measuresAlone`).
     */
    val measuresAlone: Boolean get() = StepQuestionSplit.measuresAlone(scoring)
}

/** Por qué no hay medida. Cada motivo se dice distinto porque se arreglan distinto. */
enum class UnmeasuredReason {
    /** Ningún generador pudo con este trozo (docs/06 §3.3). */
    NO_QUESTIONS,

    /** No hay variante de calidad A sin usar: se agotaron, o el texto no está en el corpus (docs/06 §2.5). */
    NO_UNUSED_CURATED,

    /**
     * Una sonda de retención diferida sobre un texto del corpus: le tocaría la variante **C**, y
     * la C **no está escrita todavía** (docs/06 §7 y §2.4). Los doce textos del MVP traen la A y
     * la B, y la prueba inmediata de la sesión ya las usó.
     *
     * No es lo mismo que [NO_UNUSED_CURATED], y por eso es un motivo aparte: allí las variantes
     * existían y se gastaron; aquí nunca se escribieron. Tampoco es [NO_QUESTIONS]: no es que
     * ningún generador pudiera, es que servir la A o la B mediría memoria de la prueba y no del
     * texto, y quemaría una variante que una medida comparable necesita virgen (docs/10 §97b).
     */
    NO_PARALLEL_VARIANT,

    /**
     * El corpus de este texto todavía no está revisado (A5), así que no es de calidad A y una medida
     * comparable no puede usarlo (docs/06 §2.4). No es [NO_UNUSED_CURATED]: las variantes están ahí sin
     * gastar, y lo que falta es la revisión.
     */
    CURATED_UNSIGNED,

    /** El bloque no se terminó: preguntar por lo que no se leyó no mide comprensión. */
    BLOCK_INCOMPLETE,

    /**
     * El texto está reservado para la línea base o para una prueba de transferencia (docs/06
     * §2.2). Gastar sus variantes fuera de esa medida no se puede deshacer, y lo gastaría tanto
     * entrenar como una sonda de retención diferida: las dos caen por aquí (docs/06 §7).
     */
    RESERVED_TEXT,

    /**
     * Una retención a la que el reparto 3 + 3 dejó menos de dos ítems (docs/06 §7): con
     * uno solo no se mide nada.
     */
    NOT_ENOUGH_ITEMS,

    /** Quien entrena saltó el paso. */
    SKIPPED,
}

/** Una pregunta ya corregida, tal como se enseña. */
data class ReviewedItem(
    val question: QuestionRecord,
    val selectedIndex: Int?,
    val isCorrect: Boolean,
    /** El trozo del texto donde estaba la respuesta; null en la idea principal y en la trampa. */
    val evidence: String?,
    /**
     * Sobre qué pregunta, cuando no es un pasaje: en el cuestionario del libro, «sobre el capítulo entero» o
     * «sobre el libro entero» (fase 9), que se escribieron con resúmenes y no tienen evidencia que enseñar.
     * null en todo lo demás, que pregunta por el trozo que se leyó.
     */
    @StringRes val scopeNote: Int? = null,
)

/**
 * Los tres números de docs/10 §123, juntos y en este orden, con la velocidad efectiva destacada.
 *
 * Juntos porque separados mienten: un WPM sin su comprensión es el número que la regla 2 de
 * `CLAUDE.md` prohíbe enseñar solo, y la velocidad efectiva es la única de las tres que dice algo
 * sobre la sesión entera.
 */
data class BlockResult(
    val achievedWpm: Double,
    /** `null` = sin medir. Es la escala **bruta**, que es la que se enseña (docs/10 §76b). */
    val comprehension: Comprehension?,
    /** `null` cuando no hay comprensión: sin ella no hay velocidad efectiva que calcular. */
    val effectiveWpm: Double?,
    val scoreFormulaId: String,
    val wordsPresented: Int,
    val activeMillis: Long,
) {
    /** Lo que la tarjeta de los tres números pinta de este bloque. */
    val figures: ResultFigures get() = ResultFigures(achievedWpm, comprehension?.raw, effectiveWpm)
}

/**
 * Los tres números tal como se pintan (docs/10 §123), sin el resto del bloque: es lo que comparten
 * el cuestionario, que los tiene de un [BlockResult] recién corregido, y el resumen de la sesión
 * (docs/07 §7.4), que los lee de la fila guardada, donde la comprensión es un número y no un
 * `Comprehension` con sus ítems.
 *
 * @property comprehensionRaw la escala **bruta**, que es la que se enseña (docs/10 §76b); `null` es
 *   sin medir, y se dice con esas palabras.
 */
data class ResultFigures(
    val achievedWpm: Double,
    val comprehensionRaw: Double?,
    val effectiveWpm: Double?,
)
