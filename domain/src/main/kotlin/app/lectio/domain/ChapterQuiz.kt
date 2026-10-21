package app.lectio.domain

import app.lectio.core.model.BookQuizRecord
import app.lectio.core.model.BookQuizScope
import app.lectio.core.model.SummaryLevel

/*
 * El cuestionario de un capítulo (fase 11, G595, G631 y G633): las preguntas del modelo del PC sobre un
 * capítulo que se acaba de leer, en vez de sobre el libro leído hasta ahí. Es un **alcance** del
 * cuestionario del libro y no otra cosa: las mismas tablas (`book_quiz` con `scope = CHAPTER` y su
 * `chapterSegmentId`), los mismos casos de uso (`StartBookQuiz` y `ObserveBookQuizOffer` con el capítulo) y
 * la misma pantalla. **Tampoco es una medida** (CLAUDE.md, regla 8): no mueve el adaptativo ni entra en
 * ninguna media, por lo mismo que el del libro, y nada de este fichero recibe un puerto que pueda escribir una.
 */

/**
 * La selección `book_quiz_chapter_v1` del cuestionario de un capítulo (G595).
 *
 * **Qué se puede preguntar** ([eligible]): lo mismo que en el del libro ([BookQuizSelection.eligible]) y solo
 * del capítulo pedido —las de sus trozos leídos enteros y las del capítulo si se leyeron todos sus trozos—,
 * **nunca** las del libro entero, aunque el libro esté terminado: no preguntan por este capítulo.
 *
 * **Qué entra** ([select]): el algoritmo de `book_quiz_v1` con los topes de aquí, [TARGET] y
 * [MAX_CHAPTER_LEVEL]. Con un solo capítulo el reparto por rondas no reparte nada: se toma su cola desde el
 * principio —sus preguntas de capítulo, hasta [MAX_CHAPTER_LEVEL], y detrás las de sus trozos alternando
 * trozos, las que menos veces salieron primero—. Las veces cuentan los cuestionarios **de los dos alcances**
 * (`BookQuizRepository.timesAskedIn`): una pregunta vista en el del libro ya está vista aquí. El orden de los
 * sorteos es el de `book_quiz_v1` sin preguntas del libro que barajar; cambiarlo es cambiar [ID], o la
 * semilla guardada dejaría de reproducir lo que se enseñó.
 *
 * Los dos números son conjeturas 🟦 (docs/01): 8, algo más de la mitad de las unas 15 del libro, porque un
 * capítulo tiene unos pocos trozos y una tanda lo deja leído de una vez; y 3 de nivel de capítulo —una más
 * que en el del libro— porque aquí el capítulo entero es el tema y no una parte del cuestionario.
 */
object ChapterQuizSelection {
    /** El algoritmo de este objeto, guardado en `book_quiz.selectionId`. */
    const val ID = "book_quiz_chapter_v1"

    /** Preguntas por cuestionario de capítulo, como mucho. 🟦 */
    const val TARGET = 8

    /** Preguntas de nivel de capítulo, como mucho; las de sus trozos no cuentan aquí. 🟦 */
    const val MAX_CHAPTER_LEVEL = 3

    /**
     * Las preguntas de [stored] que se pueden preguntar hoy sobre el capítulo [chapterSegmentId] de [view],
     * situadas en el libro y con las veces que ya salieron según [asked]. Vacío si el capítulo no está en la
     * ficha. En el orden de [stored]; el suyo lo pone [select].
     */
    fun eligible(
        view: TextOverview,
        chapterSegmentId: String,
        stored: List<StoredBookQuestion>,
        asked: Map<String, Int>,
    ): List<QuizCandidate> = BookQuizSelection.eligible(view, stored, asked)
        .filter { it.level != SummaryLevel.BOOK && it.chapter?.segmentId == chapterSegmentId }

    /** Cuántas tendría un cuestionario de capítulo elegido ahora de [candidates]: el tamaño de [select]. */
    fun sizeOf(candidates: List<QuizCandidate>): Int = BookQuizSelection.sizeOf(candidates, TARGET, MAX_CHAPTER_LEVEL)

    /** Las de un cuestionario de capítulo, de [candidates] (las de [eligible]) con [seed], como se enseñan. */
    fun select(
        candidates: List<QuizCandidate>,
        seed: Long,
    ): List<QuizPick> = BookQuizSelection.select(candidates, seed, TARGET, MAX_CHAPTER_LEVEL)
}

/**
 * Los trozos del capítulo [chapterSegmentId]: (leídos, total), con la regla de leído de la ficha
 * ([ChunkEntry.read]). Son los recuentos de un cuestionario de capítulo (G631). null si el capítulo no está
 * en la ficha: es de otro texto, o los trozos del texto se rehicieron.
 */
fun TextOverview.chapterCounts(chapterSegmentId: String): Pair<Int, Int>? = chapters
    .firstOrNull { it.chapter?.id == chapterSegmentId }
    ?.let { entry -> entry.chunks.count { it.read } to entry.chunks.size }

/**
 * «El último capítulo terminado» de una tanda (G609 y G633): se recorren los trozos que la tanda dejó leídos
 * ([finishedChunkIds], en el orden en que quedaron leídos), **del último al primero**, y se toma el capítulo
 * del primero cuyo capítulo tenga todos sus trozos leídos —en la ficha, así que cuentan también los leídos
 * antes de la tanda—. null si no hay ninguno.
 *
 * No vale «el capítulo del último trozo»: una tanda que termina el capítulo 3 y lee entero el primer trozo
 * del 4 deja el 3 terminado y el 4 a medias, y lo que se ofrece es el 3.
 *
 * Solo un capítulo de verdad, con su segmento CHAPTER: un texto sin títulos no tiene cuestionario de
 * capítulo —el del libro ya pregunta por todo él—, y un trozo que no cae en ningún capítulo no nombra
 * ninguno. Un trozo que no está en la ficha se salta.
 */
fun TextOverview.lastChapterFinishedAmong(finishedChunkIds: List<String>): ChapterEntry? {
    val chapterOf: Map<String, ChapterEntry> = chapters
        .flatMap { entry -> entry.chunks.map { it.segment.id to entry } }
        .toMap()
    return finishedChunkIds.asReversed()
        .asSequence()
        .mapNotNull { chapterOf[it] }
        .firstOrNull { entry -> entry.chapter != null && entry.chunks.isNotEmpty() && entry.chunks.all { it.read } }
}

/**
 * Sobre qué pregunta un cuestionario que se pide (G595 y G631): el libro, con [chapterSegmentId] nulo, o el
 * capítulo [chapterSegmentId]. Reúne lo que cambia con el alcance para que `StartBookQuiz` y
 * `ObserveBookQuizOffer` lo decidan con la misma regla: el alcance que se guarda, los recuentos, qué se puede
 * preguntar, cuántas entran, la selección y qué cuestionario es de este alcance.
 *
 * **Los recuentos son los del alcance**: los trozos del libro en uno del libro y los del capítulo en uno de
 * capítulo (G631), con (0, 0) si el capítulo no está en la ficha, que es «nada leído» y no se puede empezar.
 * Si el libro está terminado lo dice siempre el libro (`BookQuizSelection.isFinished`): es lo que se guarda
 * en `bookFinished` en los dos alcances.
 */
internal class QuizReach(
    val view: TextOverview,
    val chapterSegmentId: String?,
) {
    val scope: BookQuizScope = if (chapterSegmentId == null) BookQuizScope.BOOK else BookQuizScope.CHAPTER

    private val counts: Pair<Int, Int> = when (chapterSegmentId) {
        null -> view.chunksRead to view.chunkCount
        else -> view.chapterCounts(chapterSegmentId) ?: (0 to 0)
    }

    val chunksRead: Int get() = counts.first
    val chunkCount: Int get() = counts.second

    /** El libro, no el capítulo: `chunksRead == chunkCount > 0` del libro entero. */
    val bookFinished: Boolean get() = BookQuizSelection.isFinished(view)

    val selectionId: String get() = if (chapterSegmentId == null) BookQuizSelection.ID else ChapterQuizSelection.ID

    fun eligible(
        stored: List<StoredBookQuestion>,
        timesAsked: Map<String, Int>,
    ): List<QuizCandidate> = when (chapterSegmentId) {
        null -> BookQuizSelection.eligible(view, stored, timesAsked)
        else -> ChapterQuizSelection.eligible(view, chapterSegmentId, stored, timesAsked)
    }

    fun sizeOf(candidates: List<QuizCandidate>): Int =
        if (chapterSegmentId == null) BookQuizSelection.sizeOf(candidates) else ChapterQuizSelection.sizeOf(candidates)

    fun select(
        candidates: List<QuizCandidate>,
        seed: Long,
    ): List<QuizPick> = if (chapterSegmentId == null) {
        BookQuizSelection.select(candidates, seed)
    } else {
        ChapterQuizSelection.select(candidates, seed)
    }

    /**
     * [quiz] es de este alcance —el del libro, o el de este mismo capítulo—, haya cambiado o no lo leído desde
     * que se creó. Es lo que la oferta enseña como suyo: el del libro no es el de un capítulo, ni el de un
     * capítulo el de otro.
     */
    fun owns(quiz: BookQuizRecord): Boolean = quiz.scope == scope && quiz.chapterSegmentId == chapterSegmentId

    /**
     * [quiz] es de este alcance **y se hizo sobre lo mismo que hay leído hoy** (G631): los mismos trozos leídos
     * de los mismos —del libro en uno del libro, del capítulo en uno de capítulo—. Los trozos leídos no se
     * desleen, así que el mismo número es el mismo conjunto.
     *
     * Uno del libro mira además si el libro está igual de terminado, porque eso decide si entran las del libro
     * entero. Uno de capítulo **no** lo mira: no tiene preguntas del libro, y leer el último trozo de otro
     * capítulo no cambia lo que pregunta (G631: leer otro capítulo no rehace el cuestionario de este).
     */
    fun matches(quiz: BookQuizRecord): Boolean = owns(quiz) &&
        quiz.chunksRead == chunksRead &&
        quiz.chunkCount == chunkCount &&
        (scope == BookQuizScope.CHAPTER || quiz.bookFinished == bookFinished)
}
