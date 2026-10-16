package app.lectio.domain

import app.lectio.core.model.BookQuizItemRecord
import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SummaryLevel
import java.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/*
 * El cuestionario del libro (fase 9): ofrecerlo, empezarlo o retomarlo, y entregarlo. **No es una
 * medida** (docs/08 §8): ninguno de los tres casos de uso recibe un puerto que escriba sesiones,
 * respuestas del cuestionario de siempre o el adaptativo, así que no hay por dónde contar sus respuestas
 * en ninguna media. El resultado se da en recuento, nunca en porcentaje ni junto a un WPM (CLAUDE.md,
 * regla 2).
 *
 * Qué tiene pendiente el modelo del PC, y si los ajustes le dejan enviar, sale de una sola casa:
 * [BookGeneration], con su [BookGeneration.access]. Ninguno de estos casos de uso lee los ajustes por
 * su cuenta, para no decir «apagado» con un dato y «esperando a tu PC» con otro.
 */

/**
 * Lo que la ficha de un texto enseña de su cuestionario del libro, al día ([ObserveBookQuizOffer]): si
 * se ofrece, cuántas preguntas hay listas, qué falta y el último resultado.
 */
data class BookQuizOffer(
    val textId: String,
    /**
     * El texto puede ir al modelo del PC (`SummaryPlanner.isEligible`): propio, no reservado y en la
     * biblioteca. Uno curado o reservado no tiene ni va a tener preguntas del libro, y ofrecerle la
     * tarjeta diría «todavía ninguna» para siempre.
     */
    val textEligible: Boolean,
    /** Las preguntas que se pueden preguntar hoy, sobre lo leído (`BookQuizSelection.eligible`). */
    val eligible: Int,
    /**
     * Cuántas tendría un cuestionario empezado ahora (`BookQuizSelection.sizeOf`): como mucho unas 15,
     * con los topes de las del libro y las de cada capítulo. Es el número que se puede prometer en
     * «Empezar con N preguntas»; [eligible] no.
     */
    val quizSize: Int,
    val chunksRead: Int,
    val chunkCount: Int,
    /** `chunksRead == chunkCount > 0`: solo entonces entran las preguntas del libro entero. */
    val bookFinished: Boolean,
    /** Lo que el modelo del PC tiene pendiente de este libro y si los ajustes le dejan enviar. */
    val generation: BookGeneration,
    /**
     * El más reciente **del libro** empezado y sin entregar **si su alcance es el de hoy**: el que «Empezar»
     * retoma. Uno de capítulo (v12, G595) no sale aquí: esta oferta es la del libro.
     */
    val openQuiz: BookQuizRecord?,
    /** El último **del libro** entregado, con su recuento; null si no se entregó ninguno. */
    val lastCompleted: BookQuizSummary?,
) {
    /** La función está encendida en Ajustes, deje o no enviar todavía ([BookGeneration.access]). */
    val enabled: Boolean
        get() = generation.access != RemoteModelAccess.OFF

    /**
     * Lo pendiente puede llegar solo: hay algo en la cola que se puede pedir, los ajustes dejan enviar y al
     * PC no le falta el modelo ni deja de entender la petición ([BookGeneration.waitingForPc]). Con la cola
     * llena y el acceso en otro estado, lo pendiente no espera a tu PC sino a Ajustes (P1); con el modelo
     * sin descargar, a que alguien lo descargue (R1 de la revisión de la fase 9).
     */
    val waitingForPc: Boolean
        get() = generation.waitingForPc

    /**
     * Si la ficha enseña la tarjeta: solo en un texto que puede ir al modelo ([textEligible]), y en él,
     * con la función encendida o con algo que enseñar —preguntas, uno empezado o uno entregado—. Apagada
     * y sin nada, una tarjeta que dijera «apagado» en cada texto sería ruido.
     */
    val visible: Boolean
        get() = textEligible && (enabled || eligible > 0 || openQuiz != null || lastCompleted != null)

    /**
     * Por qué no se puede empezar ahora, o null si se puede: hay uno empezado que retomar o preguntas
     * listas. Es la misma regla que aplica [StartBookQuiz], para que la pantalla no ofrezca lo que al
     * tocarlo no se puede hacer. [BookQuizUnavailable.WAITING_FOR_PC] es el único motivo que se arregla
     * esperando. Sin nada leído no hay ni preguntas ni uno empezado, así que el orden de los motivos es el
     * de [BookQuizUnavailable.withoutQuestions] entero.
     */
    val unavailable: BookQuizUnavailable?
        get() = when {
            openQuiz != null || eligible > 0 -> null
            else -> BookQuizUnavailable.withoutQuestions(textEligible, chunksRead, generation)
        }
}

/**
 * La oferta del cuestionario del libro de un texto, al día: vuelve a emitir cuando se lee un trozo, llega
 * una pregunta, cambia lo pendiente o se crea o entrega un cuestionario. null si el texto no existe.
 *
 * Solo lee: no despierta la cola del modelo ni crea nada. La ficha lo pinta y el cuestionario lo mira
 * mientras espera.
 */
class ObserveBookQuizOffer(
    private val overview: ObserveTextOverview,
    private val quizzes: BookQuizRepository,
    private val generation: BookGenerationStatus,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(textId: String): Flow<BookQuizOffer?> = overview(textId)
        .flatMapLatest { view ->
            if (view == null) {
                flowOf(null)
            } else {
                combine(
                    quizzes.observeRemoteQuestionsOf(textId, view.text.contentHash),
                    quizzes.observeSummariesOf(textId),
                    generation.observe(textId),
                ) { stored, summaries, status -> offerOf(view, stored, summaries, status) }
            }
        }
        .distinctUntilChanged()

    private fun offerOf(
        view: TextOverview,
        stored: List<StoredBookQuestion>,
        summaries: List<BookQuizSummary>,
        status: BookGeneration,
    ): BookQuizOffer {
        // las veces preguntadas no cambian cuántas hay ni cuántas entrarían
        val candidates = BookQuizSelection.eligible(view, stored, emptyMap())
        // la oferta es la del libro: los de capítulo (v12, G595) no se retoman ni se enseñan como el último
        val ofBook = summaries.filter { it.quiz.scope == BookQuizScope.BOOK }
        val open = ofBook.filter { it.quiz.completedAt == null }
            .maxWithOrNull(compareBy<BookQuizSummary>({ it.quiz.createdAt }, { it.quiz.id }))
        val last = ofBook.filter { it.quiz.completedAt != null }
            .maxWithOrNull(compareBy<BookQuizSummary>({ it.quiz.completedAt }, { it.quiz.createdAt }, { it.quiz.id }))
        return BookQuizOffer(
            textId = view.text.id,
            textEligible = SummaryPlanner.isEligible(view.text),
            eligible = candidates.size,
            quizSize = BookQuizSelection.sizeOf(candidates),
            chunksRead = view.chunksRead,
            chunkCount = view.chunkCount,
            bookFinished = BookQuizSelection.isFinished(view),
            generation = status,
            openQuiz = open?.quiz?.takeIf { it.hasScopeOf(view) },
            lastCompleted = last,
        )
    }
}

/**
 * Por qué no se puede empezar un cuestionario del libro. Son causas distintas que se arreglan en sitios
 * distintos, y la pantalla tiene que poder decir cuál (P1): «esperan a tu PC» es falso si esperan a que
 * confirmes el envío en Ajustes o a que descargues el modelo, y «tu PC no dejó ninguna» es falso si nunca
 * se le envió nada.
 */
enum class BookQuizUnavailable {
    /** El texto ya no existe. */
    TEXT_MISSING,

    /** No hay ningún trozo leído entero: no hay nada sobre lo que preguntar. */
    NOTHING_READ,

    /**
     * El texto no va al modelo del PC (`SummaryPlanner.isEligible`): es del corpus, está reservado para
     * una medida o se quitó de la biblioteca. Encender la función no cambiaría nada.
     */
    NOT_ELIGIBLE,

    /** La función está apagada en Ajustes y no hay preguntas de antes. */
    DISABLED,

    /**
     * Encendida, pero los ajustes no dejan enviar ([RemoteModelAccess.NO_SERVER],
     * [RemoteModelAccess.CLEARTEXT_REFUSED] o [RemoteModelAccess.NOT_CONFIRMED]): falta la dirección,
     * la dirección no se admite o falta confirmar el aviso. Se arregla en Ajustes, no esperando.
     */
    NEEDS_SETTINGS,

    /**
     * Lo que contesta en la dirección de Ajustes no es un Ollama que entienda la petición
     * ([QueueProblem.SERVER_INCOMPATIBLE]): otra dirección, otro servidor o un Ollama anterior a la 0.5. Se
     * arregla en Ajustes o actualizando Ollama; la cola no lo reintenta sola.
     */
    SERVER_INCOMPATIBLE,

    /**
     * El PC contesta y no tiene el modelo ([QueueProblem.MODEL_MISSING]). Se arregla en el PC
     * (`ollama pull`) o cambiando el modelo en Ajustes; la cola lo vuelve a intentar sola, pero esperar no
     * basta.
     */
    MODEL_MISSING,

    /** Lo leído está en la cola y los ajustes dejan enviar: llegará solo. El único que se arregla esperando. */
    WAITING_FOR_PC,

    /**
     * Nada que el PC pueda recibir en la cola, y trozos que esperan **al texto**: su cuerpo falta en el
     * móvil ([BookGeneration.chunksWithoutBody], una restauración que no lo trae). Se arregla volviendo a
     * importar el original.
     */
    CONTENT_MISSING,

    /**
     * Lo último se cerró **sin enviarse** ([QueueProblem.NOT_SENDABLE]): el trozo no cabe en el contexto del
     * modelo, ya no existe o no es el que se encoló, o no había nada que resumir. El PC no recibió nada, y
     * decir que lo procesó sería falso.
     */
    NOT_SENDABLE,

    /**
     * Hay lo leído **retenido** ([BookGeneration.held], docs/10 §147): de antes de la última vez que se
     * confirmó el aviso, y no se envía hasta que se vuelva a leer el libro. Va antes de [NO_QUESTIONS] y de
     * [NOT_SENT] porque con ello dentro las dos frases podían ser falsas: lo retenido se leyó y nunca se
     * envió, así que el PC no lo procesó, y puede que otra parte del libro sí se enviara.
     */
    HELD,

    /**
     * Nada en la cola y ningún intento: de este libro no se ha enviado nada todavía. Pasa con un libro
     * leído antes de encender la función y no tocado después, que no se envía (`enqueueTouchedSince`), y
     * en el rato que va de cerrar el lector a que la cola lo recoja.
     */
    NOT_SENT,

    /**
     * El PC procesó lo que se le envió y no quedó ninguna pregunta utilizable. **Solo** cuando el último
     * intento llegó al PC y se procesó ([BookGeneration.attempted] sin [BookGeneration.lastProblem]).
     */
    NO_QUESTIONS,
    ;

    companion object {
        /**
         * El motivo cuando no hay ninguna pregunta que preguntar ni uno empezado, comprobado **en este
         * orden** (R1 de la revisión de la fase 9), que es el de lo que hay que arreglar primero: el texto no
         * va al modelo, no hay nada leído, la función está apagada, los ajustes no dejan enviar, lo que
         * contesta no entiende la petición, al PC le falta el modelo, hay algo en la cola que llegará solo,
         * falta el texto en el móvil, hay lo leído retenido hasta volver a leer el libro, lo último no se pudo
         * enviar, no se envió nada, y lo que se envió no dejó preguntas. [TEXT_MISSING], que va delante de
         * todos, lo decide quien tiene el texto.
         *
         * «No se envió nada» es todo lo que queda cuando el último intento no llegó al PC y se procesó
         * —ninguno, o uno que no se cerró—: «tu PC procesó lo leído» solo es [NO_QUESTIONS] con un intento
         * sin problema ([BookGeneration.attempted] y [BookGeneration.lastProblem] nulo).
         */
        fun withoutQuestions(
            textEligible: Boolean,
            chunksRead: Int,
            generation: BookGeneration,
        ): BookQuizUnavailable = when {
            !textEligible -> NOT_ELIGIBLE
            chunksRead == 0 -> NOTHING_READ
            generation.access == RemoteModelAccess.OFF -> DISABLED
            !generation.access.sends -> NEEDS_SETTINGS
            generation.lastProblem == QueueProblem.SERVER_INCOMPATIBLE -> SERVER_INCOMPATIBLE
            generation.lastProblem == QueueProblem.MODEL_MISSING -> MODEL_MISSING
            !generation.nothingPending -> WAITING_FOR_PC
            generation.chunksWithoutBody > 0 -> CONTENT_MISSING
            generation.held > 0 -> HELD
            generation.lastProblem == QueueProblem.NOT_SENDABLE -> NOT_SENDABLE
            generation.attempted && generation.lastProblem == null -> NO_QUESTIONS
            else -> NOT_SENT
        }
    }
}

/** Lo que sale de pedir un cuestionario del libro. */
sealed interface BookQuizStart {
    /**
     * Listo para responder: [items] en el orden en que se enseñan, sin corregir. [resumed] si es uno
     * empezado antes con el mismo alcance, con las mismas preguntas.
     */
    data class Ready(
        val quiz: BookQuizRecord,
        val items: List<BookQuizItemRecord>,
        val resumed: Boolean,
    ) : BookQuizStart

    /** No se puede empezar, y por qué; con lo que el modelo del PC tiene pendiente, para decirlo. */
    data class Unavailable(
        val reason: BookQuizUnavailable,
        val generation: BookGeneration,
    ) : BookQuizStart
}

/**
 * Empieza un cuestionario del libro, o retoma el que quedó sin entregar.
 *
 * Uno sin entregar se retoma **con las mismas preguntas** si el alcance no ha cambiado —los mismos trozos
 * leídos y el libro igual de terminado—: sortear otra vez al volver dejaría repetir hasta que salieran
 * las fáciles. Si se leyó más, se crea otro y el viejo se queda sin entregar, que es un hecho y no un
 * borrador (nada se borra, CLAUDE.md regla 3). Las preguntas que el PC termine después de crearlo no
 * entran en este sino en el siguiente: lo elegido se congela.
 *
 * Uno nuevo congela lo que se enseña ([BookQuizItemRecord]) y el alcance, con la semilla de [seeds]. Con
 * la función apagada y preguntas de antes, se crea igual: son del libro y ya están.
 */
class StartBookQuiz(
    private val overview: ObserveTextOverview,
    private val quizzes: BookQuizRepository,
    private val generation: BookGenerationStatus,
    private val ids: IdSource,
    private val seeds: SeedSource,
    private val clock: Clock,
) {
    suspend operator fun invoke(textId: String): BookQuizStart {
        val view = overview(textId).first()
        // también sin texto: es lo que hay, y nunca un «nada pendiente» inventado (ver BookGeneration.idle)
        val status = generation.observe(textId).first()
        return when {
            view == null -> BookQuizStart.Unavailable(BookQuizUnavailable.TEXT_MISSING, status)
            // sin nada leído no hay nada que preguntar ni uno empezado: el motivo, en su orden
            view.chunksRead == 0 -> BookQuizStart.Unavailable(reasonOf(view, status), status)
            else -> resumable(view) ?: create(view, status)
        }
    }

    private fun reasonOf(
        view: TextOverview,
        status: BookGeneration,
    ): BookQuizUnavailable = BookQuizUnavailable.withoutQuestions(
        textEligible = SummaryPlanner.isEligible(view.text),
        chunksRead = view.chunksRead,
        generation = status,
    )

    /**
     * El empezado y sin entregar **del libro** de este texto, con sus preguntas, si su alcance es el de
     * [view]. Uno de capítulo (v12, G595) no se retoma aquí aunque los recuentos coincidan: no es de lo
     * que se pide.
     */
    private suspend fun resumable(view: TextOverview): BookQuizStart.Ready? {
        val open = quizzes.openOf(view.text.id, BookQuizScope.BOOK, chapterSegmentId = null)
            ?.takeIf { it.hasScopeOf(view) }
            ?: return null
        return quizzes.itemsOf(open.id)
            .takeIf { it.isNotEmpty() }
            ?.let { BookQuizStart.Ready(open, it, resumed = true) }
    }

    private suspend fun create(
        view: TextOverview,
        status: BookGeneration,
    ): BookQuizStart {
        val textId = view.text.id
        val stored = quizzes.observeRemoteQuestionsOf(textId, view.text.contentHash).first()
        val candidates = BookQuizSelection.eligible(view, stored, quizzes.timesAskedIn(textId))
        if (candidates.isEmpty()) return BookQuizStart.Unavailable(reasonOf(view, status), status)
        val seed = seeds.nextSeed()
        val quiz = BookQuizRecord(
            id = ids.newId(),
            textId = textId,
            seed = seed,
            selectionId = BookQuizSelection.ID,
            createdAt = clock.instant(),
            completedAt = null,
            bookFinished = BookQuizSelection.isFinished(view),
            chunksRead = view.chunksRead,
            chunkCount = view.chunkCount,
            chunksPending = status.chunksPending,
            // escritos y no por defecto: es parte del alcance congelado, y aquí se decide (G595)
            scope = BookQuizScope.BOOK,
            chapterSegmentId = null,
        )
        val items = BookQuizSelection.select(candidates, seed).mapIndexed { i, pick -> pick.toItem(quiz.id, i) }
        quizzes.create(quiz, items)
        return BookQuizStart.Ready(quiz, items, resumed = false)
    }
}

/**
 * La respuesta a una pregunta, por su posición en el cuestionario: [selectedIndex] en el orden enseñado,
 * null en blanco; [responseMillis], lo que estuvo delante, medido con `System.nanoTime`.
 */
data class BookQuizAnswer(
    val orderIndex: Int,
    val selectedIndex: Int?,
    val responseMillis: Long,
)

/**
 * Las preguntas de un cuestionario sobre un mismo capítulo, o sobre el libro entero ([wholeBook]), con
 * su recuento. Se titula con [chapterLabel], el título tal como vino; qué decir cuando está vacío —antes
 * del primer título, todo el texto— lo decide la pantalla con [chapterSegmentId].
 */
data class BookQuizGroup(
    val wholeBook: Boolean,
    /** null en el libro entero y en un texto sin capítulos. */
    val chapterSegmentId: String?,
    val chapterOrder: Int?,
    val chapterLabel: String,
    /** En el orden en que se enseñaron. */
    val items: List<BookQuizItemRecord>,
) {
    val asked: Int = items.size

    /** Solo las acertadas: una en blanco no lo es, y una sin corregir tampoco. */
    val correct: Int = items.count { it.isCorrect == true }
}

/** Los grupos del resultado de un cuestionario del libro. */
object BookQuizGroups {
    /**
     * Un grupo por capítulo, por su `chapterOrder` —el de sin capítulo, primero—, y el del libro entero
     * al final; dentro de cada uno, en el orden en que se enseñaron. Sin grupos vacíos.
     */
    fun of(items: List<BookQuizItemRecord>): List<BookQuizGroup> {
        val (book, chapters) = items.sortedBy { it.orderIndex }.partition { it.level == SummaryLevel.BOOK }
        val byChapter = chapters.groupBy { it.chapterSegmentId }
            .values
            .map { group ->
                val first = group.first()
                BookQuizGroup(
                    wholeBook = false,
                    chapterSegmentId = first.chapterSegmentId,
                    chapterOrder = first.chapterOrder,
                    chapterLabel = first.chapterLabel,
                    items = group,
                )
            }
            .sortedWith(compareBy<BookQuizGroup, Int?>(nullsFirst<Int>()) { it.chapterOrder })
        val wholeBook = book.takeIf { it.isNotEmpty() }?.let {
            BookQuizGroup(wholeBook = true, chapterSegmentId = null, chapterOrder = null, chapterLabel = "", items = it)
        }
        return byChapter + listOfNotNull(wholeBook)
    }
}

/**
 * Un cuestionario entregado: el cuestionario, sus preguntas corregidas y si **esta** entrega es la que
 * se guardó ([recorded]). Con `false`, ya estaba entregado y lo que hay aquí es lo guardado, no lo que
 * se acaba de enviar.
 */
data class BookQuizOutcome(
    val quiz: BookQuizRecord,
    val items: List<BookQuizItemRecord>,
    val recorded: Boolean,
) {
    val groups: List<BookQuizGroup> = BookQuizGroups.of(items)
    val asked: Int = items.size
    val correct: Int = items.count { it.isCorrect == true }
}

/**
 * Entrega un cuestionario del libro: corrige cada pregunta **contra la correcta enseñada** —la del orden
 * barajado, que es la que se vio— y guarda las respuestas de una vez, solo si no estaba entregado.
 *
 * Una pregunta sin respuesta va **en blanco**: `selectedIndex` nulo, no acertada y 0 ms. Una respuesta
 * de una pregunta que no es del cuestionario, repetida o con una opción que no existe es un error de quien
 * llama y no se guarda nada. Un segundo envío —un doble toque— no corrige dos veces: devuelve lo guardado
 * con `recorded = false`.
 */
class CompleteBookQuiz(
    private val quizzes: BookQuizRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        quizId: String,
        answers: List<BookQuizAnswer>,
    ): BookQuizOutcome {
        val quiz = requireNotNull(quizzes.quiz(quizId)) { "no existe el cuestionario $quizId" }
        val items = quizzes.itemsOf(quizId)
        val byIndex = answers.associateBy { it.orderIndex }
        require(byIndex.size == answers.size) { "respuestas repetidas en el cuestionario $quizId" }
        val known = items.associateBy { it.orderIndex }
        answers.forEach { answer ->
            val item = requireNotNull(known[answer.orderIndex]) { "la pregunta ${answer.orderIndex} no es de $quizId" }
            require(answer.selectedIndex == null || answer.selectedIndex in item.options.indices) {
                "la pregunta ${answer.orderIndex} de $quizId no tiene la opción ${answer.selectedIndex}"
            }
            require(answer.responseMillis >= 0) { "tiempo negativo en la pregunta ${answer.orderIndex} de $quizId" }
        }
        val at = clock.instant()
        val answered = items.map { item ->
            val answer = byIndex[item.orderIndex]
            item.copy(
                selectedIndex = answer?.selectedIndex,
                isCorrect = answer?.selectedIndex == item.correctIndex,
                responseMillis = answer?.responseMillis ?: 0L,
                answeredAt = at,
            )
        }
        return if (quizzes.complete(quizId, answered, at)) {
            BookQuizOutcome(quiz.copy(completedAt = at), answered, recorded = true)
        } else {
            val stored = checkNotNull(quizzes.quiz(quizId)) { "el cuestionario $quizId desapareció al entregarlo" }
            BookQuizOutcome(stored, quizzes.itemsOf(quizId), recorded = false)
        }
    }
}

/**
 * El cuestionario **del libro** se hizo sobre lo mismo que hay leído en [view]: es del libro y no de un
 * capítulo (v12, G595), y lo leído es lo mismo —los mismos trozos leídos de los mismos y el libro igual de
 * terminado—. Los trozos leídos no se desleen, así que el mismo número es el mismo conjunto.
 *
 * El alcance va primero: el de un capítulo con los mismos recuentos no pregunta por lo mismo, y retomarlo
 * como el del libro enseñaría solo las preguntas de ese capítulo. El alcance de un capítulo se compara en
 * la capa que lo selecciona.
 */
private fun BookQuizRecord.hasScopeOf(view: TextOverview): Boolean {
    val finished = BookQuizSelection.isFinished(view)
    return scope == BookQuizScope.BOOK &&
        chapterSegmentId == null &&
        chunksRead == view.chunksRead &&
        chunkCount == view.chunkCount &&
        bookFinished == finished
}

/**
 * La pregunta de [quizId] en la posición [orderIndex], congelada tal como se enseña: opciones barajadas,
 * la correcta reindexada y el capítulo con su título. La evidencia solo en una de trozo —su trozo es el
 * `segmentId` de su conjunto, nunca el de una sesión, que aquí no hay— y nunca en una idea principal
 * (docs/06 §2.2): las de capítulo y de libro se escribieron con resúmenes y no tienen pasaje.
 */
private fun QuizPick.toItem(
    quizId: String,
    orderIndex: Int,
): BookQuizItemRecord {
    val question = candidate.question
    val chunk = candidate.level == SummaryLevel.CHUNK
    val chapter = candidate.chapter.takeIf { candidate.level != SummaryLevel.BOOK }
    val evidence = question.passageSpan().takeIf { chunk && question.type != QuestionType.MAIN_IDEA }
    return BookQuizItemRecord(
        quizId = quizId,
        orderIndex = orderIndex,
        questionId = question.id,
        questionSetId = question.questionSetId,
        level = candidate.level,
        chapterSegmentId = chapter?.segmentId,
        chapterOrder = chapter?.order,
        chapterLabel = chapter?.label.orEmpty(),
        evidenceSegmentId = candidate.chunkSegmentId.takeIf { chunk },
        type = question.type,
        stem = question.stem,
        options = shownOptions,
        optionOrder = optionOrder,
        correctIndex = shownCorrectIndex,
        sourceCharStart = evidence?.first,
        sourceCharEnd = evidence?.second,
    )
}

/**
 * `[sourceCharStart, sourceCharEnd)` de la pregunta si los dos están y forman un tramo no vacío que
 * empieza en el cuerpo del trozo; si no, null. Que acabe dentro del trozo lo mira quien lo recorta, que
 * tiene el cuerpo.
 */
private fun QuestionRecord.passageSpan(): Pair<Int, Int>? {
    val start = sourceCharStart
    val end = sourceCharEnd
    return if (start != null && end != null && start in 0 until end) start to end else null
}
