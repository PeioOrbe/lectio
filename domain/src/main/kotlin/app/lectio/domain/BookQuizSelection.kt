package app.lectio.domain

import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.QuestionType
import app.lectio.core.model.SummaryLevel
import app.lectio.engine.drills.SeededDraws
import java.util.Locale

/*
 * Qué preguntas entran en un cuestionario del libro y en qué orden (fase 9). Kotlin puro y sin puertos:
 * recibe la ficha del texto, las preguntas guardadas y cuántas veces salió ya cada una, y devuelve las
 * elegidas con sus opciones barajadas. Todo lo que sortea sale de una semilla (`SeededDraws`), que se
 * guarda en `book_quiz.seed`: con ella y [BookQuizSelection.ID] se reproduce lo que se enseñó.
 */

/** Un capítulo del texto tal como lo ve la selección: su sitio en el libro y lo que se enseña de él. */
data class QuizChapter(
    /** Su posición en `TextOverview.chapters`, que es el orden del libro. */
    val index: Int,
    /** El segmento CHAPTER; null en un texto sin títulos y en los trozos que no caen en ningún capítulo. */
    val segmentId: String?,
    /** El `orderIndex` de ese segmento; null con [segmentId]. */
    val order: Int?,
    /** Su título tal como vino; `""` si no tenía. */
    val label: String,
)

/** Una pregunta que se puede preguntar hoy, situada en el libro. Lo que devuelve [BookQuizSelection.eligible]. */
data class QuizCandidate(
    val question: QuestionRecord,
    val level: SummaryLevel,
    /** El capítulo sobre el que pregunta, o el que contiene su trozo; null en las del libro entero. */
    val chapter: QuizChapter?,
    /** El trozo de una pregunta de trozo, que es donde está su evidencia; null en las de capítulo y de libro. */
    val chunkSegmentId: String?,
    /** La posición de ese trozo entre todos los del texto, desde 0; null con [chunkSegmentId]. */
    val chunkPosition: Int?,
    /** Cuántas veces salió ya en un cuestionario de este texto; 0 = nunca. */
    val timesAsked: Int,
)

/**
 * Una pregunta elegida con el barajado de sus opciones: `optionOrder[i]` es el índice en las opciones de
 * la pregunta original de la que se enseña en la posición `i`, una permutación de sus índices.
 */
data class QuizPick(
    val candidate: QuizCandidate,
    val optionOrder: List<Int>,
) {
    init {
        require(optionOrder.sorted() == candidate.question.options.indices.toList()) {
            "el barajado de ${candidate.question.id} no es una permutación de sus opciones: $optionOrder"
        }
    }

    /** Las opciones en el orden en que se enseñan. */
    val shownOptions: List<String>
        get() = optionOrder.map { candidate.question.options[it] }

    /** La correcta en el orden en que se enseña: contra esta se corrige, que es la que se vio. */
    val shownCorrectIndex: Int
        get() = optionOrder.indexOf(candidate.question.correctIndex)
}

/**
 * La selección `book_quiz_v1` del cuestionario del libro.
 *
 * **Qué se puede preguntar** ([eligible]) es lo ya leído (docs/07 §5) y nada más, aunque la cola hubiera
 * generado de más: una pregunta de trozo si su trozo está leído entero; una de capítulo si lo están todos
 * los trozos del capítulo; una del libro entero solo con el libro terminado. Y, como defensa en
 * profundidad —la puerta de verdad está en la cola—, solo idea principal, inferencia y causa, con
 * exactamente cuatro opciones distintas y no vacías, la correcta entre ellas y sin trampas: una pregunta de
 * fecha o cifra que se colara no llega a la pantalla.
 *
 * **Qué entra** ([select]), unas [TARGET]: primero las del libro, hasta [MAX_BOOK]; después los capítulos
 * leídos se reparten las plazas que quedan **por rondas**, una pregunta por capítulo y ronda, cada uno
 * sacándolas de su cola —sus preguntas de capítulo, hasta [MAX_CHAPTER_LEVEL], y detrás las de sus
 * trozos, alternando trozos—. Cuando en una ronda quedan menos plazas que capítulos con preguntas, se
 * eligen sin azar capítulos repartidos a lo largo del libro: de los `n`, los de posición
 * `⌊(2i + 1)·n / (2·plazas)⌋`. Dentro de cada clase —las del libro, las de un capítulo, las de sus
 * trozos— van primero las que menos veces se preguntaron, las nunca preguntadas antes que ninguna, y el
 * empate se sortea. El orden en que se enseñan es el del libro: por capítulo, sus trozos por posición y
 * después las del capítulo, y las del libro al final.
 *
 * **El orden de los sorteos es parte del algoritmo** y no se puede tocar sin cambiar [ID]: la semilla
 * guardada dejaría de reproducir lo que se enseñó. Con un solo `SeededDraws(seed)`, en este orden:
 *
 *  1. Nada: los candidatos se ordenan antes por (capítulo, nivel, posición del trozo, conjunto, orden en
 *     el conjunto, id) —el libro detrás de todos los capítulos; el trozo antes que el capítulo—, para que
 *     el resultado no dependa del orden en que llegan, y se quitan los repetidos por id.
 *  2. Se barajan las del libro y se ordenan, estable, por veces preguntadas.
 *  3. Por capítulo, en el orden del libro: se barajan sus preguntas de capítulo y se ordenan igual; se
 *     barajan las de cada trozo, por posición, y se ordenan igual; y se baraja el orden en que se alternan
 *     sus trozos, para que un capítulo con una sola plaza no pregunte siempre por el primero.
 *  4. Una permutación de las opciones por pregunta, en el orden en que se enseñan.
 *
 * Los tres números —15, 2 y 2— son conjeturas 🟦 (docs/01): docs/08 §8 dice «unas 15» sin fijarlas.
 *
 * El cuestionario de un capítulo (`ChapterQuizSelection`, G595) usa este mismo algoritmo con sus propios
 * topes ([sizeOf] y [select] reciben `target` y `maxChapterLevel`): con los de aquí por defecto, lo que
 * elige `book_quiz_v1` no cambia.
 */
object BookQuizSelection {
    /** El algoritmo de este fichero, guardado en `book_quiz.selectionId`. */
    const val ID = "book_quiz_v1"

    /** Preguntas por cuestionario, como mucho. 🟦 */
    const val TARGET = 15

    /** Preguntas del libro entero por cuestionario, como mucho. 🟦 */
    const val MAX_BOOK = 2

    /** Preguntas de nivel de capítulo por capítulo, como mucho; las de sus trozos no cuentan aquí. 🟦 */
    const val MAX_CHAPTER_LEVEL = 2

    /** Opciones de una pregunta que se puede preguntar: ni una más ni una menos. */
    const val OPTION_COUNT = 4

    /** Los tipos que se preguntan: los que se responden desde lo leído y no desde un dato suelto. */
    val ALLOWED_TYPES: Set<QuestionType> = setOf(QuestionType.MAIN_IDEA, QuestionType.INFERENCE, QuestionType.CAUSAL)

    /**
     * El orden de partida de la selección (paso 1): capítulo —el libro, detrás de todos—, nivel —el trozo
     * antes que el capítulo—, posición del trozo, conjunto, orden en el conjunto e id. Total: dos
     * candidatos distintos nunca empatan. Es también el orden en que se enseñan.
     */
    private val CANONICAL: Comparator<QuizCandidate> = compareBy<QuizCandidate>(
        { chapterKey(it) },
        { levelRank(it.level) },
        { it.chunkPosition ?: -1 },
        { it.question.questionSetId },
        { it.question.orderIndex },
        { it.question.id },
    )

    /** El libro está terminado: `chunksRead == chunkCount > 0`, la misma definición que la de la ficha. */
    fun isFinished(overview: TextOverview): Boolean =
        overview.chunkCount > 0 && overview.chunksRead >= overview.chunkCount

    /**
     * Si una pregunta se puede preguntar por lo que es, sin mirar dónde está: un tipo de [ALLOWED_TYPES],
     * enunciado, [OPTION_COUNT] opciones no vacías y distintas —sin contar mayúsculas ni blancos en los
     * extremos, que para quien lee son la misma—, la correcta entre ellas y no trampa.
     */
    fun isAskable(question: QuestionRecord): Boolean {
        val options = question.options.map { it.trim().lowercase(Locale.ROOT) }
        return question.type in ALLOWED_TYPES &&
            !question.isTrap &&
            question.stem.isNotBlank() &&
            options.size == OPTION_COUNT &&
            options.none { it.isEmpty() } &&
            options.distinct().size == OPTION_COUNT &&
            question.correctIndex in options.indices
    }

    /**
     * Las preguntas de [stored] que se pueden preguntar hoy sobre [overview] (ver la clase), situadas en
     * el libro y con las veces que ya salieron según [timesAsked]. Una pregunta de un trozo o de un
     * capítulo que no está en la ficha —de otro texto, o de unos trozos que se rehicieron— no entra. Sin
     * repetidas: con el mismo id, la primera. En el orden de [stored]; el suyo lo pone [select].
     */
    fun eligible(
        overview: TextOverview,
        stored: List<StoredBookQuestion>,
        timesAsked: Map<String, Int>,
    ): List<QuizCandidate> {
        val finished = isFinished(overview)
        val chapters = overview.chapters.mapIndexed { i, entry ->
            QuizChapter(
                index = i,
                segmentId = entry.chapter?.id,
                order = entry.chapter?.orderIndex,
                label = entry.chapter?.label.orEmpty(),
            )
        }
        val chunks: Map<String, Pair<QuizChapter, ChunkEntry>> = overview.chapters
            .flatMapIndexed { i, entry -> entry.chunks.map { it.segment.id to (chapters[i] to it) } }
            .toMap()
        // un capítulo se pregunta con todos sus trozos leídos; uno sin trozos no tiene nada leído
        val readChapters: Map<String, QuizChapter> = overview.chapters
            .mapIndexedNotNull { i, entry ->
                entry.chapter
                    ?.takeIf { entry.chunks.isNotEmpty() && entry.chunks.all { it.read } }
                    ?.let { it.id to chapters[i] }
            }
            .toMap()
        return stored.asSequence()
            .filter { isAskable(it.question) }
            .mapNotNull { candidateOf(it, timesAsked[it.question.id] ?: 0, finished, chunks, readChapters) }
            .distinctBy { it.question.id }
            .toList()
    }

    /**
     * Cuántas preguntas tendría un cuestionario elegido ahora de [candidates] con [target] plazas: las
     * del libro hasta [MAX_BOOK], y las de cada capítulo —las de capítulo hasta [maxChapterLevel] y
     * todas las de sus trozos—, sin pasar de [target]. No sortea: es el tamaño de [select] con cualquier
     * semilla y los mismos topes, y lo que se puede prometer antes de empezar («Empezar con 15 preguntas»).
     */
    fun sizeOf(
        candidates: List<QuizCandidate>,
        target: Int = TARGET,
        maxChapterLevel: Int = MAX_CHAPTER_LEVEL,
    ): Int {
        val unique = candidates.sortedWith(CANONICAL).distinctBy { it.question.id }
        val book = minOf(unique.count { it.level == SummaryLevel.BOOK }, MAX_BOOK, target)
        val chapters = unique.filter { it.level != SummaryLevel.BOOK }
            .groupBy { chapterKey(it) }
            .values
            .sumOf { ofChapter ->
                minOf(ofChapter.count { it.level == SummaryLevel.CHAPTER }, maxChapterLevel) +
                    ofChapter.count { it.level == SummaryLevel.CHUNK }
            }
        return book + minOf(chapters, target - book)
    }

    /**
     * Las preguntas de un cuestionario, elegidas de [candidates] con [seed] y en el orden en que se
     * enseñan, cada una con el barajado de sus opciones: como mucho [target], y no más de
     * [maxChapterLevel] de nivel de capítulo por capítulo. El algoritmo y el orden de sus sorteos, en el
     * KDoc de la clase; los topes no cambian ese orden, solo cuántas se toman. Tiene [sizeOf] preguntas.
     */
    fun select(
        candidates: List<QuizCandidate>,
        seed: Long,
        target: Int = TARGET,
        maxChapterLevel: Int = MAX_CHAPTER_LEVEL,
    ): List<QuizPick> {
        require(target >= 0) { "un cuestionario no puede tener $target preguntas" }
        require(maxChapterLevel >= 0) { "un capítulo no puede tener $maxChapterLevel preguntas de capítulo" }
        val ordered = candidates.sortedWith(CANONICAL).distinctBy { it.question.id }
        val draws = SeededDraws(seed)
        // (2) las del libro
        val book = byUse(draws.shuffled(ordered.filter { it.level == SummaryLevel.BOOK }))
            .take(minOf(MAX_BOOK, target))
        // (3) la cola de cada capítulo, en el orden del libro (groupBy conserva el de `ordered`)
        val queues = ordered.filter { it.level != SummaryLevel.BOOK }
            .groupBy { chapterKey(it) }
            .values
            .map { queueOf(it, draws, maxChapterLevel) }
        val chosen = allocate(queues, target - book.size) + book
        // (4) las opciones, en el orden en que se enseñan
        return chosen.sortedWith(CANONICAL).map { QuizPick(it, draws.shuffled(it.question.options.indices.toList())) }
    }

    /** [stored] situada en el libro si se puede preguntar hoy por dónde está (ver [eligible]), o null. */
    private fun candidateOf(
        stored: StoredBookQuestion,
        timesAsked: Int,
        finished: Boolean,
        chunks: Map<String, Pair<QuizChapter, ChunkEntry>>,
        readChapters: Map<String, QuizChapter>,
    ): QuizCandidate? {
        val segmentId = stored.segmentId
        return when (stored.level) {
            SummaryLevel.CHUNK -> segmentId?.let { chunks[it] }
                ?.takeIf { (_, chunk) -> chunk.read }
                ?.let { (chapter, chunk) ->
                    QuizCandidate(
                        question = stored.question,
                        level = SummaryLevel.CHUNK,
                        chapter = chapter,
                        chunkSegmentId = chunk.segment.id,
                        chunkPosition = chunk.position,
                        timesAsked = timesAsked,
                    )
                }
            SummaryLevel.CHAPTER -> segmentId?.let { readChapters[it] }
                ?.let { QuizCandidate(stored.question, SummaryLevel.CHAPTER, it, null, null, timesAsked) }
            SummaryLevel.BOOK -> QuizCandidate(stored.question, SummaryLevel.BOOK, null, null, null, timesAsked)
                .takeIf { finished }
            null -> null
        }
    }

    /**
     * La cola de un capítulo (paso 3): sus preguntas de capítulo, barajadas, por veces preguntadas y
     * hasta [maxChapterLevel]; detrás, las de sus trozos alternando trozos. Las de cada trozo se
     * barajan y se ordenan por veces preguntadas, y el orden de los turnos se sortea; la cola toma
     * primero las que menos veces salieron —las nunca preguntadas de todos sus trozos antes que
     * cualquier otra—, y entre las que salieron las mismas veces, una de cada trozo por turno.
     */
    private fun queueOf(
        ofChapter: List<QuizCandidate>,
        draws: SeededDraws,
        maxChapterLevel: Int,
    ): List<QuizCandidate> {
        val chapterLevel = byUse(draws.shuffled(ofChapter.filter { it.level == SummaryLevel.CHAPTER }))
            .take(maxChapterLevel)
        val perChunk = ofChapter.filter { it.level == SummaryLevel.CHUNK }
            .groupBy { it.chunkPosition }
            .values
            .map { byUse(draws.shuffled(it)) }
        val turnOf = IntArray(perChunk.size)
        draws.shuffled(perChunk.indices.toList()).forEachIndexed { turn, chunk -> turnOf[chunk] = turn }
        val alternated = perChunk
            .flatMapIndexed { k, ofChunk ->
                ofChunk.mapIndexed { i, candidate ->
                    // su puesto entre las de su trozo que salieron las mismas veces
                    val rank = i - ofChunk.indexOfFirst { it.timesAsked == candidate.timesAsked }
                    ChunkTurn(candidate, rank, turnOf[k])
                }
            }
            .sortedWith(compareBy<ChunkTurn>({ it.candidate.timesAsked }, { it.rank }, { it.turn }))
            .map { it.candidate }
        return chapterLevel + alternated
    }

    /**
     * Reparte [slots] plazas entre las colas de los capítulos por rondas, una por capítulo con preguntas
     * y ronda. En la ronda en que quedan menos plazas que capítulos con preguntas, van a los capítulos
     * repartidos a lo largo del libro ([spread]). Entre dos capítulos que no agotaron su cola, la
     * diferencia de preguntas es como mucho una.
     */
    private fun allocate(
        queues: List<List<QuizCandidate>>,
        slots: Int,
    ): List<QuizCandidate> {
        val taken = IntArray(queues.size)
        val chosen = ArrayList<QuizCandidate>()
        var open = queues.indices.filter { queues[it].isNotEmpty() }
        var left = slots
        while (left > 0 && open.isNotEmpty()) {
            val round = if (open.size <= left) open else spread(open, left)
            round.forEach { chosen += queues[it][taken[it]++] }
            left -= round.size
            open = open.filter { taken[it] < queues[it].size }
        }
        return chosen
    }

    /** Estable por veces preguntadas: el orden sorteado se conserva entre las que salieron las mismas veces. */
    private fun byUse(candidates: List<QuizCandidate>): List<QuizCandidate> = candidates.sortedBy { it.timesAsked }
}

/**
 * [slots] de los capítulos de [open] repartidos a lo largo del libro, sin azar: los de posición
 * `⌊(2i + 1)·n / (2·slots)⌋` para `i` en `0 until slots`, con `n = open.size > slots`. El paso entre dos
 * seguidos es `n / slots > 1`, así que no se repite ninguno.
 */
private fun spread(
    open: List<Int>,
    slots: Int,
): List<Int> = List(slots) { i -> open[(2 * i + 1) * open.size / (2 * slots)] }

/** La clave de capítulo de [candidate] en el orden de la selección: el libro, detrás de todos. */
private fun chapterKey(candidate: QuizCandidate): Int =
    if (candidate.level == SummaryLevel.BOOK) Int.MAX_VALUE else candidate.chapter?.index ?: -1

/**
 * El orden de los niveles dentro de un capítulo: el trozo, el capítulo y el libro. Escrito a mano y no por
 * `ordinal`: el orden de [SummaryLevel] es el de la cola, y moverlo no puede cambiar `book_quiz_v1`.
 */
private fun levelRank(level: SummaryLevel): Int = when (level) {
    SummaryLevel.CHUNK -> 0
    SummaryLevel.CHAPTER -> 1
    SummaryLevel.BOOK -> 2
}

/** Una pregunta de trozo en la cola de su capítulo: su puesto entre las de su trozo y el turno del trozo. */
private class ChunkTurn(
    val candidate: QuizCandidate,
    val rank: Int,
    val turn: Int,
)
