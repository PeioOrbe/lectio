package app.lectio.feature.comprehension

import androidx.annotation.StringRes
import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.SummaryLevel
import app.lectio.domain.BookGeneration
import app.lectio.domain.BookQuizGroup
import app.lectio.domain.BookQuizOffer
import app.lectio.domain.BookQuizUnavailable
import app.lectio.domain.QueueProblem

/**
 * El cuestionario del libro (fase 9): unas quince preguntas que el modelo del PC escribió sobre lo ya leído
 * de un texto propio, por trozos, por capítulos y del libro entero. Desde la fase 11 (G595), también el de **un
 * capítulo** —unas ocho, de sus trozos leídos y del capítulo entero, nunca del libro—, con la misma pantalla y
 * su título ([BookQuizSubject]).
 *
 * **No es una medida, y la pantalla lo dice en todos sus estados**: sus respuestas no van a `answer` ni a
 * ninguna sesión, así que no cuentan en ninguna media ni mueven el adaptativo. Por lo mismo no enseña nunca
 * un porcentaje ni un WPM (CLAUDE.md, regla 2): el resultado va en recuento, en total y por capítulo, porque
 * con una a tres preguntas por capítulo un porcentaje fingiría una resolución que no hay (G51) y se leería
 * como la comprensión medida (docs/00 P1). Tampoco pide la seguridad 1-4 de docs/10 §79b: esa escala sirve
 * para separar el azar dentro de una medida, y aquí no hay medida que filtrar.
 *
 * Se parece al cuestionario de siempre y comparte sus piezas —`QuestionCard`, `ReviewList` y la evidencia
 * de `evidenceOf`—, pero tiene dos estados que aquel no tiene: **esperar** a que el PC termine lo pendiente
 * y **no disponible**, con su motivo, que se dice distinto según se arregle esperando, en Ajustes o leyendo.
 */
sealed interface BookQuizUiState {

    data object Loading : BookQuizUiState

    /**
     * Hay algo que el PC todavía puede traer, o ya lo trajo y se espera a que se empiece: lo pendiente al día
     * y dos salidas, empezar con las que están listas o seguir esperando. **La pantalla no empieza sola desde
     * aquí** ni despierta la cola del modelo, que tiene una sola dueña (la puerta de la cola): empezar
     * congela la selección, y las que lleguen después entran en el cuestionario siguiente.
     *
     * Solo se llega aquí de entrada si lo pendiente espera **a tu PC** ([BookQuizOffer.waitingForPc]). Lo
     * que espera a Ajustes no se espera: con preguntas listas se empieza, y sin ellas es «no disponible».
     */
    data class Waiting(
        /** Las que se pueden preguntar hoy, sobre lo leído ([BookQuizOffer.eligible]). */
        val ready: Int,
        /**
         * Cuántas tendría el cuestionario si se empieza ahora ([BookQuizOffer.quizSize]): es el número que
         * promete «Empezar con N preguntas», y puede ser menor que [ready] por los topes de la selección.
         */
        val quizSize: Int,
        /** Hay uno empezado con el alcance de hoy: «Empezar» lo retoma. */
        val resumable: Boolean,
        /** Lo que el PC tiene pendiente de este libro, si los ajustes le dejan enviar y por qué no avanza. */
        val generation: BookGeneration,
        /** El modelo de Ajustes, el que envía la cola: el que se nombra si a tu PC le falta ([stalledBy]). */
        val model: String,
        val scope: BookQuizScope,
    ) : BookQuizUiState {
        val canStart: Boolean get() = quizSize > 0 || resumable

        /**
         * Lo pendiente puede llegar solo ([BookGeneration.waitingForPc], la regla de la oferta): hay cola que
         * se puede pedir, los ajustes dejan enviar y el último intento no dice que al PC le falte el modelo o
         * que no entienda la petición.
         */
        val waitingForPc: Boolean get() = generation.waitingForPc

        /** Hay cola, pero con los ajustes como están no se envía: espera a Ajustes y no a tu PC (P1). */
        val blockedBySettings: Boolean get() = !generation.access.sends && !generation.nothingPending

        /**
         * Los ajustes dejan enviar y aun así lo pendiente no va a llegar solo (R1): lo que contesta en la
         * dirección no es un Ollama que entienda la petición, o a tu PC le falta el modelo. Se dice con la
         * frase de su motivo y se ofrece abrir Ajustes; null si no es ninguno de los dos.
         */
        val stalledBy: BookQuizUnavailable?
            get() = when {
                !generation.access.sends -> null
                generation.lastProblem == QueueProblem.SERVER_INCOMPATIBLE -> BookQuizUnavailable.SERVER_INCOMPATIBLE
                generation.lastProblem == QueueProblem.MODEL_MISSING -> BookQuizUnavailable.MODEL_MISSING
                else -> null
            }

        /**
         * Hay trozos leídos cuyo texto falta en el móvil (una restauración no lo trae): no esperan a tu PC, que
         * no los recibirá nunca, sino a que se vuelva a importar el original. Con los ajustes sin dejar enviar
         * no se dice: lo primero que hay que arreglar está en Ajustes.
         */
        val bodyMissing: Boolean get() = generation.access.sends && generation.chunksWithoutBody > 0

        /** Lo que falta se arregla en Ajustes o en el PC, no esperando: se ofrece abrir Ajustes. */
        val offersSettings: Boolean get() = blockedBySettings || stalledBy != null
    }

    /**
     * No se puede empezar, y por qué ([BookQuizUnavailable]). Cada motivo se dice con su frase porque se
     * arregla en un sitio distinto. [generation] es null solo sin texto, que no tiene cola; con
     * [BookQuizUnavailable.NEEDS_SETTINGS], su `access` dice qué falta en Ajustes. [model] es el de Ajustes,
     * el que envía la cola: el que [BookQuizUnavailable.MODEL_MISSING] dice que le falta a tu PC.
     */
    data class Unavailable(
        val reason: BookQuizUnavailable,
        val generation: BookGeneration?,
        val model: String,
    ) : BookQuizUiState

    /** Respondiendo, una pregunta cada vez, como el cuestionario de siempre y sin la seguridad 1-4. */
    data class Answering(
        /**
         * Las preguntas **tal como se enseñan**: las opciones en el orden barajado y la correcta reindexada,
         * que es contra la que se corrige. El id es el de la pregunta original, único en el cuestionario.
         */
        val questions: List<QuestionRecord>,
        /** Sobre qué pregunta cada una, en paralelo a [questions]: «Sobre: <capítulo>» (D12). */
        val groups: List<BookQuizGroupLabel>,
        val index: Int,
        /** Lo elegido en cada pregunta, por su identificador. Ausente = todavía sin responder. */
        val selected: Map<String, Int> = emptyMap(),
        val scope: BookQuizScope,
        /** Es uno empezado antes con el mismo alcance: las mismas preguntas, y se dice. */
        val resumed: Boolean,
    ) : BookQuizUiState {
        val current: QuestionRecord get() = questions[index]
        val currentGroup: BookQuizGroupLabel get() = groups[index]
        val total: Int get() = questions.size
        val isLast: Boolean get() = index == questions.lastIndex
        val currentSelection: Int? get() = selected[current.id]
    }

    /**
     * Entregado: el recuento total y, por capítulo en el orden del libro y el libro entero al final, su
     * recuento y su corrección con la evidencia que haya. Nunca un porcentaje.
     */
    data class Reviewed(
        val groups: List<ReviewedGroup>,
        val correct: Int,
        val asked: Int,
        val scope: BookQuizScope,
    ) : BookQuizUiState {
        /**
         * Alguna pregunta es de un capítulo o del libro entero: se escribieron con resúmenes y no señalan un
         * pasaje, y la corrección lo explica una vez en vez de dejar a la vista una evidencia que falta.
         */
        val fromSummaries: Boolean get() = groups.any { group -> group.items.any { it.scopeNote != null } }
    }

    /**
     * No se pudieron preparar las preguntas o no se pudieron guardar las respuestas, y cada cosa se dice con
     * su frase (docs/07 §8: un fallo se dice, no se deja cargando).
     */
    data class Failed(val failure: StepFailure) : BookQuizUiState
}

/**
 * De qué es el cuestionario que se pidió: del libro, como en la fase 9, o de un capítulo (fase 11, G595), que
 * es lo que dice el título de la pantalla en todos sus estados. Lo decide la ruta (`BookQuiz.chapterSegmentId`)
 * y no lo que se lee después: «Preguntas del capítulo «X»» sale ya mientras se carga.
 */
sealed interface BookQuizSubject {
    /** El libro leído hasta ahí. */
    data object Book : BookQuizSubject

    /**
     * Un capítulo, por su título tal como vino ([BookQuizGroupLabel.Chapter]) o, si no lo tiene, lo de antes del
     * primer título ([BookQuizGroupLabel.UntitledStart]) (D12). [label] es null mientras no se ha leído el
     * capítulo, o si no se pudo leer o ya no es un capítulo de este texto: el título dice entonces «del
     * capítulo» sin nombrarlo, que es lo único que se sabe.
     */
    data class Chapter(val label: BookQuizGroupLabel?) : BookQuizSubject
}

/**
 * Sobre qué se hizo el cuestionario: el alcance congelado al crearlo, o el de hoy mientras se espera. Con el
 * libro sin terminar se dice cuánto se había leído, porque las preguntas son solo de eso (docs/07 §5).
 *
 * En uno de capítulo ([BookQuizSubject.Chapter]), [chunksRead] y [chunkCount] son los **del capítulo** y
 * [bookFinished] el del libro (G631): lo que se dice es lo leído del capítulo, y [bookFinished] no se enseña.
 */
data class BookQuizScope(
    val bookFinished: Boolean,
    val chunksRead: Int,
    val chunkCount: Int,
)

/**
 * Cómo se titula un grupo de preguntas: con el título del capítulo **tal como vino** y no con un número (D12),
 * porque el capítulo sin título de un prólogo desplazaría la numeración y contradiría la del lector.
 */
sealed interface BookQuizGroupLabel {
    data class Chapter(val label: String) : BookQuizGroupLabel

    /** Un capítulo sin título: lo que va antes del primero que lo tiene. */
    data object UntitledStart : BookQuizGroupLabel

    /** El texto no tiene capítulos. */
    data object WholeText : BookQuizGroupLabel

    /** Preguntas sobre el libro entero, escritas con el resumen del libro. */
    data object WholeBook : BookQuizGroupLabel
}

/** Un grupo del resultado con su recuento («4 de 5») y sus preguntas corregidas. */
data class ReviewedGroup(
    val label: BookQuizGroupLabel,
    val correct: Int,
    val asked: Int,
    val items: List<ReviewedItem>,
)

/** Lo que la pantalla puede hacer. */
sealed interface BookQuizIntent {
    /** Empezar desde la espera con las que están listas, o seguir el empezado. */
    data object Start : BookQuizIntent

    data class Select(val optionIndex: Int) : BookQuizIntent

    /** Pasa a la siguiente; en la última, entrega. Se puede pasar sin haber respondido. */
    data object Next : BookQuizIntent

    data object Previous : BookQuizIntent
}

/** Qué hacer con una emisión de la oferta del cuestionario ([offerReadingOf]). */
internal sealed interface OfferReading {
    /** Empezar ya, o retomar el empezado. */
    data object Begin : OfferReading

    /** Enseñar la espera o «no disponible», y seguir mirando la oferta. */
    data class Show(val state: BookQuizUiState) : OfferReading
}

/**
 * Lo que la pantalla hace con la oferta de hoy. **Al entrar** ([first]): retoma uno empezado con el mismo
 * alcance; con preguntas listas y nada que espere a tu PC, empieza sin pedir otro toque (D15); con algo que
 * espera a tu PC, espera; y si no, dice por qué no se puede.
 *
 * **Después**, mientras se espera, no empieza nunca sola: pone al día la espera, o pasa a «no disponible» si
 * lo pendiente se acabó sin dejar ninguna pregunta o los ajustes cambiaron. De los motivos, solo
 * [BookQuizUnavailable.WAITING_FOR_PC] lleva a la espera; con preguntas listas y cola que no se envía, la cola
 * espera a Ajustes y no a tu PC, y entonces se empieza con las listas (P1). Lo mismo con la cola parada por un
 * modelo que falta o una dirección que no responde como Ollama (R1): la oferta no la cuenta como espera.
 *
 * Sin oferta, el texto no existe. [model] es el de Ajustes, para nombrarlo si a tu PC le falta.
 */
internal fun offerReadingOf(
    offer: BookQuizOffer?,
    first: Boolean,
    model: String,
): OfferReading {
    val reason = offer?.unavailable
    return when {
        offer == null ->
            OfferReading.Show(BookQuizUiState.Unavailable(BookQuizUnavailable.TEXT_MISSING, null, model))
        first && offer.openQuiz != null -> OfferReading.Begin
        first && reason == null && !offer.waitingForPc -> OfferReading.Begin
        reason == null || reason == BookQuizUnavailable.WAITING_FOR_PC -> OfferReading.Show(offer.toWaiting(model))
        else -> OfferReading.Show(BookQuizUiState.Unavailable(reason, offer.generation, model))
    }
}

/** La espera con la oferta de hoy y el modelo de Ajustes. */
internal fun BookQuizOffer.toWaiting(model: String): BookQuizUiState.Waiting = BookQuizUiState.Waiting(
    ready = eligible,
    quizSize = quizSize,
    resumable = openQuiz != null,
    generation = generation,
    model = model,
    scope = BookQuizScope(bookFinished = bookFinished, chunksRead = chunksRead, chunkCount = chunkCount),
)

/** El alcance congelado del cuestionario. */
internal fun BookQuizRecord.toScope(): BookQuizScope =
    BookQuizScope(bookFinished = bookFinished, chunksRead = chunksRead, chunkCount = chunkCount)

/**
 * La pregunta **tal como se enseñó**: las opciones en el orden barajado y la correcta reindexada, que es la
 * que vio quien respondía. Ninguna es trampa: la selección no las admite.
 */
internal fun BookQuizItemRecord.asQuestion(): QuestionRecord = QuestionRecord(
    id = questionId,
    questionSetId = questionSetId,
    orderIndex = orderIndex,
    type = type,
    stem = stem,
    options = options,
    correctIndex = correctIndex,
    optionCount = options.size,
    sourceCharStart = sourceCharStart,
    sourceCharEnd = sourceCharEnd,
    isTrap = false,
)

/** Sobre qué pregunta esta pregunta, para «Sobre: <grupo>». */
internal fun BookQuizItemRecord.groupLabel(): BookQuizGroupLabel =
    if (level == SummaryLevel.BOOK) BookQuizGroupLabel.WholeBook else chapterLabelOf(chapterSegmentId, chapterLabel)

/** El título de un grupo del resultado. */
internal fun BookQuizGroup.label(): BookQuizGroupLabel =
    if (wholeBook) BookQuizGroupLabel.WholeBook else chapterLabelOf(chapterSegmentId, chapterLabel)

/**
 * La pregunta corregida, con la [evidence] que se pudo recortar de su trozo. Las de capítulo y de libro llevan
 * además la nota de sobre qué preguntan: no tienen pasaje que señalar.
 */
internal fun BookQuizItemRecord.reviewed(evidence: String?): ReviewedItem = ReviewedItem(
    question = asQuestion(),
    selectedIndex = selectedIndex,
    isCorrect = isCorrect == true,
    evidence = evidence,
    scopeNote = scopeNoteOf(level),
)

/** La nota de alcance de una pregunta que no es de un trozo; null en las de trozo. */
@StringRes
internal fun scopeNoteOf(level: SummaryLevel): Int? = when (level) {
    SummaryLevel.CHUNK -> null
    SummaryLevel.CHAPTER -> R.string.book_quiz_scope_item_chapter
    SummaryLevel.BOOK -> R.string.book_quiz_scope_item_book
}

/**
 * Un capítulo por su título tal como vino; sin capítulo, el texto no los tiene; con el título vacío, es lo de
 * antes del primer título (D12).
 */
internal fun chapterLabelOf(
    chapterSegmentId: String?,
    chapterLabel: String,
): BookQuizGroupLabel = when {
    chapterSegmentId == null -> BookQuizGroupLabel.WholeText
    chapterLabel.isBlank() -> BookQuizGroupLabel.UntitledStart
    else -> BookQuizGroupLabel.Chapter(chapterLabel.trim())
}
