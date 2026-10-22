package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextStyles
import app.lectio.engine.tokenizer.LanguageProfile
import kotlinx.coroutines.flow.first

/** Lo que da abrir un libro en el lector cómodo ([OpenComfortBook]): el libro, o por qué no se abre. */
sealed interface ComfortOpening {
    /** El libro, listo para paginarlo. */
    data class Ready(val book: ComfortBook) : ComfortOpening

    /** No se abre, por [reason]: el lector lo dice y vuelve, sin escribir nada. */
    data class Unavailable(val reason: ComfortUnavailable) : ComfortOpening
}

/** Por qué un texto no se abre en el lector cómodo; cada uno se dice con su frase. */
enum class ComfortUnavailable {
    /** No hay ningún texto con ese id: lo borraron, o la ruta es de otra instalación. */
    NOT_FOUND,

    /** Es del corpus curado: se lee trozo a trozo con sus preguntas, porque es una medida (G579). */
    CURATED,

    /** Se quitó de la biblioteca: se devuelve a ella antes de leerlo (G579). */
    REMOVED,

    /**
     * La fila está y el cuerpo no ([TextBodyMissingException]): lo que deja restaurar desde la nube. Se arregla
     * reimportando el original.
     */
    BODY_MISSING,

    /** No tiene trozos ni se pueden hacer: un texto sin ninguna palabra. */
    NO_CHUNKS,
}

/**
 * Un libro abierto en el lector cómodo: todo lo que la página rica y la máquina de la sesión necesitan, leído una
 * vez al abrirlo.
 *
 * - [text] y [body]: la fila y el cuerpo entero (`texts/{id}.txt`), sobre el que se maqueta y se anclan las marcas.
 * - [styles]: los estilos del cuerpo (G591), o [TextStyles.EMPTY] si no tiene fichero o no se entiende: se pinta en
 *   redonda y sin títulos.
 * - [chapters]: los capítulos del índice ([BookChapter]); uno solo, con el cuerpo entero, en un texto sin títulos.
 * - [chunks]: los trozos, **por `orderIndex`**: el trozo `k` de los efectos de la máquina es el `k`-ésimo de esta
 *   lista, como en [ChunkBounds] y en [words].
 * - [words]: de offset del cuerpo a palabra del libro, y al revés (G603).
 */
class ComfortBook(
    val text: TextRecord,
    val body: String,
    val styles: TextStyles,
    val chapters: List<BookChapter>,
    val chunks: List<TextSegmentRecord>,
    val words: BodyWordMap,
)

/**
 * Abre un libro en el lector cómodo (fase 11, G579 y G603).
 *
 * **Decide antes de leer nada** si el texto se abre ([ComfortReading.refusalOf]): un curado o uno quitado no se
 * abren por ningún camino —una ruta restaurada, un enlace, un destino escrito a mano—, y el lector dice por qué y
 * vuelve. Ni el cuerpo ni los trozos se leen para decirlo.
 *
 * Después lee el cuerpo y los trozos. Un texto de la fase 1, que se guardó sin trozos, se trocea aquí como antes de
 * leerlo en el RSVP ([EnsureSegments]): las sesiones cómodas son por trozo (G580). Un cuerpo que falta
 * ([TextBodyMissingException], directa o como causa) es [ComfortUnavailable.BODY_MISSING], y no un fallo cualquiera,
 * para que la pantalla diga cómo se arregla (docs/00 P1). Unos trozos que no caben en el cuerpo son una base
 * corrupta y no se disfrazan de nada: el fallo sale.
 */
class OpenComfortBook(
    private val texts: TextRepository,
    private val assets: TextAssetRepository,
    private val ensureSegments: EnsureSegments,
    private val profile: LanguageProfile,
) {
    @Suppress("ReturnCount") // cada salida temprana es una de las negativas, en el orden en que se deciden
    suspend operator fun invoke(textId: String): ComfortOpening {
        val text = texts.get(textId) ?: return unavailable(ComfortUnavailable.NOT_FOUND)
        ComfortReading.refusalOf(text)?.let { return unavailable(it.asUnavailable()) }
        val read = readable(textId) ?: return unavailable(ComfortUnavailable.BODY_MISSING)
        if (read.chunks.isEmpty()) return unavailable(ComfortUnavailable.NO_CHUNKS)
        return ComfortOpening.Ready(bookOf(text, read))
    }

    /** El cuerpo y los trozos, o null si el cuerpo no está ([TextBodyMissingException]). */
    private suspend fun readable(textId: String): Readable? = runCatching {
        // el cuerpo primero: los trozos pueden pedirlo otra vez para trocear un texto de la fase 1
        val body = texts.content(textId)
        Readable(body, ensureSegments(textId).sortedBy { it.orderIndex })
    }.onFailure { if (!it.isBodyMissing()) throw it }.getOrNull()

    private suspend fun bookOf(
        text: TextRecord,
        read: Readable,
    ): ComfortBook {
        val words = BodyWordMap(read.body, read.chunks, profile)
        val chapters = texts.segments(text.id, SegmentKind.CHAPTER).sortedBy { it.orderIndex }
        return ComfortBook(
            text = text,
            body = read.body,
            styles = assets.stylesOf(text.id) ?: TextStyles.EMPTY,
            chapters = BookChapters.of(read.body, chapters, read.chunks, words.bounds),
            chunks = read.chunks,
            words = words,
        )
    }

    /** Un cuerpo que falta, dicho directamente o como causa de otro fallo. */
    private fun Throwable.isBodyMissing(): Boolean =
        generateSequence(this) { it.cause.takeIf { cause -> cause !== it } }.any { it is TextBodyMissingException }

    private fun unavailable(reason: ComfortUnavailable): ComfortOpening = ComfortOpening.Unavailable(reason)

    private fun ComfortRefusal.asUnavailable(): ComfortUnavailable = when (this) {
        ComfortRefusal.CURATED -> ComfortUnavailable.CURATED
        ComfortRefusal.REMOVED -> ComfortUnavailable.REMOVED
    }

    private class Readable(
        val body: String,
        val chunks: List<TextSegmentRecord>,
    )
}

/**
 * Los capítulos de un libro como los usa el lector cómodo ([BookChapter]), sacados de sus segmentos.
 *
 * Sin segmentos CHAPTER, uno solo: sin segmento ni etiqueta, con el cuerpo entero y todas las palabras. Con ellos,
 * uno por segmento en su orden, con su `[charStart, charEnd)`. Sus palabras son las de **los trozos que empiezan en
 * él**, la misma regla que la ficha (`TextProgress`) y el lector (`BookContext.chapterOf`): de la primera palabra del
 * primer trozo que empieza en el capítulo o después, a la primera del primero que empieza en el siguiente. Como los
 * capítulos cubren el cuerpo seguidos y los trozos no los cruzan (`SegmentPlanner`), cada palabra del libro es de un
 * capítulo y uno sin trozos se queda sin palabras, `[w, w)`.
 */
internal object BookChapters {
    fun of(
        body: String,
        chapters: List<TextSegmentRecord>,
        chunks: List<TextSegmentRecord>,
        bounds: ChunkBounds,
    ): List<BookChapter> {
        if (chapters.isEmpty()) {
            return listOf(BookChapter(0, null, "", 0, body.length, 0, bounds.totalWords))
        }
        val chunkStarts = IntArray(chunks.size) { chunks[it].charStart }

        // la primera palabra de lo que empieza en el offset [at] o después: la del primer trozo que empieza ahí
        fun wordFrom(at: Int): Int = firstAbove(chunkStarts, at - 1)
            .let { chunk -> if (chunk == chunks.size) bounds.totalWords else bounds.startOf(chunk) }
        return chapters.mapIndexed { i, chapter ->
            BookChapter(
                index = i,
                segmentId = chapter.id,
                label = chapter.label,
                bodyStart = chapter.charStart,
                bodyEnd = chapter.charEnd,
                firstWord = wordFrom(chapter.charStart),
                endWord = wordFrom(chapter.charEnd),
            )
        }
    }
}

/**
 * «Ir al primero sin leer» de la página «Fin» (G583): el primer trozo **sin leer** del libro por su orden, y la
 * palabra donde se quedó la última lectura de ese trozo —la siguiente a la última leída, como el marcador
 * (`BookProgresses`)—, acotada al trozo; la 0 si nunca se leyó nada de él. null si no queda ninguno sin leer, el
 * texto no tiene trozos o no existe.
 *
 * No es el marcador del libro (`ObserveBookProgress`), que sigue donde se quedó la última lectura
 * (`ReadingSuggestion.continueWith`): desde «Fin» se busca lo que falta **empezando por el principio**.
 */
class FindFirstUnread(
    private val overview: ObserveTextOverview,
    private val sessions: SessionRepository,
) {
    /** El id del trozo y la palabra local donde aterrizar, o null si no queda nada sin leer. */
    suspend operator fun invoke(textId: String): Pair<String, Int>? {
        val chunk = overview(textId).first()?.chunks?.firstOrNull { !it.read } ?: return null
        val last = (chunk.segment.wordCount - 1).coerceAtLeast(0)
        val word = (sessions.lastWordReadIn(chunk.segment.id)?.plus(1) ?: 0).coerceIn(0, last)
        return chunk.segment.id to word
    }
}
