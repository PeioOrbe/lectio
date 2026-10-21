package app.lectio.domain

import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.engine.ingest.PageMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/*
 * Dónde va la lectura de un libro (fase 9): el marcador —un trozo y una palabra— y el lugar que eso es
 * en el libro —capítulo, página y porcentaje—. Lo enseñan el inicio, la ficha y el lector de corrido, y
 * los tres lo sacan de aquí para decir lo mismo.
 */

/**
 * Dónde sigue la lectura del libro: [chunk], el trozo de «Seguir leyendo»
 * ([ReadingSuggestion.continueWith]), y [word], la primera palabra sin leer de él, contada desde 0
 * dentro del trozo, como la cuenta el lector.
 *
 * No es una columna: la palabra sale de lo que ya se guarda, el `endWordIndex` del fragmento más
 * reciente del trozo ([SessionRepository.lastWordReadIn]). Así hay una sola fuente de verdad, y viaja
 * en el respaldo con las sesiones.
 */
data class ReadingPosition(
    val chunk: ChunkEntry,
    val word: Int,
)

/** Dónde está una palabra en el libro, como lo dicen el lector, la ficha y el inicio. */
data class BookPlace(
    /**
     * La etiqueta del capítulo tal como la guardó `SegmentPlanner` («Parte I · Capítulo 1»), y no un
     * ordinal: el preámbulo sin título también es un capítulo. Vacía sin título, y entonces no se nombra
     * ningún capítulo.
     */
    val chapterLabel: String,
    /**
     * La página del PDF original, desde 1, que no es la numeración impresa del libro. null sin mapa de
     * páginas (`text.pageMap`) o sin página localizada para esa palabra.
     */
    val page: Int?,
    /** `text.sourcePageCount`; null exactamente cuando [page] lo es: nunca una página suelta sin total. */
    val pageCount: Int?,
    /** Por palabras, redondeado hacia abajo: 100 solo al terminar. */
    val percent: Int,
    val finished: Boolean,
)

/**
 * Lo que el lector necesita para situar cualquier palabra de su trozo en el libro, calculado una vez al
 * preparar la lectura ([ReadingMaterial.book]) para no tocar la base mientras se presenta.
 *
 * El índice de palabra global —el del mapa de páginas— es [wordsBefore] más la palabra dentro del trozo.
 * Vale porque `SegmentPlanner` cuenta en cada trozo las mismas palabras que el tokenizador del lector
 * cuando lee el trozo aparte, y porque los trozos cubren el cuerpo sin huecos (lo vigila una propiedad
 * de `SegmentPlannerTest`).
 */
@Suppress("LongParameterList") // todo lo que sitúa una palabra, cada cosa con su nombre
class BookContext(
    /** El capítulo del trozo: el segmento CHAPTER que contiene su `charStart`; null sin capítulos. */
    val chapterId: String?,
    /** Su etiqueta; vacía sin título. */
    val chapterLabel: String,
    /** El trozo es el primero de su capítulo: el lector enseña entonces el título en grande. */
    val firstChunkOfChapter: Boolean,
    /** Las palabras de los trozos anteriores, por `orderIndex`. */
    val wordsBefore: Int,
    /** Las palabras del trozo (`wordCount`). */
    val chunkWords: Int,
    /** Las palabras de todos los trozos del texto. */
    val totalWords: Int,
    /** El mapa de páginas; null sin páginas, en un PDF anterior a la v11 o si no se localizó ninguna. */
    val pageMap: PageMap?,
    /** `text.sourcePageCount`, solo con [pageMap]. */
    val pageCount: Int?,
) {
    /**
     * El lugar de la palabra [word] del trozo (desde 0; `chunkWords` es el final del trozo). La palabra
     * global es `wordsBefore + word`, con [word] acotada al trozo; el porcentaje, el suelo de
     * `100 · global / totalWords`, así que llega a 100 solo cuando no queda nada; y la página, la del
     * mapa en esa palabra más 1. Una página que se saliera del total del documento no se enseña: diría
     * «página 301 de 300», y es mejor no decir página.
     */
    fun placeAt(word: Int): BookPlace {
        val global = wordsBefore + word.coerceIn(0, chunkWords)
        val percent = if (totalWords > 0) (PERCENT * minOf(global, totalWords) / totalWords).toInt() else 0
        val page = pageMap?.pageAt(global)?.plus(1)?.takeIf { pageCount != null && it <= pageCount }
        return BookPlace(
            chapterLabel = chapterLabel,
            page = page,
            pageCount = pageCount.takeIf { page != null },
            percent = percent,
            finished = totalWords > 0 && global >= totalWords,
        )
    }

    companion object {
        private const val PERCENT = 100L

        /**
         * El contexto de [segment], uno de los trozos de [text]. [chunks] y [chapters] son los segmentos
         * CHUNK y CHAPTER del texto, en cualquier orden. El capítulo es el que contiene el `charStart`
         * del trozo, como en la ficha (`ObserveTextOverview`); el mapa de páginas se decodifica aquí, y
         * uno vacío («pm1:») cuenta como ninguno.
         */
        fun of(
            text: TextRecord,
            chunks: List<TextSegmentRecord>,
            chapters: List<TextSegmentRecord>,
            segment: TextSegmentRecord,
        ): BookContext {
            val ordered = chunks.sortedBy { it.orderIndex }
            val sortedChapters = chapters.sortedBy { it.orderIndex }

            fun chapterOf(chunk: TextSegmentRecord): TextSegmentRecord? =
                sortedChapters.firstOrNull { chunk.charStart >= it.charStart && chunk.charStart < it.charEnd }

            val chapter = chapterOf(segment)
            val before = ordered.filter { it.orderIndex < segment.orderIndex }
            val map = PageMap.decode(text.pageMap)?.takeIf { it.size > 0 }
            return BookContext(
                chapterId = chapter?.id,
                chapterLabel = chapter?.label.orEmpty(),
                // los capítulos son contiguos: basta con mirar si el trozo anterior es de otro
                firstChunkOfChapter = before.isEmpty() || chapterOf(before.last())?.id != chapter?.id,
                wordsBefore = before.sumOf { it.wordCount },
                chunkWords = segment.wordCount,
                totalWords = ordered.sumOf { it.wordCount },
                pageMap = map,
                pageCount = text.sourcePageCount.takeIf { map != null },
            )
        }
    }
}

/**
 * La ficha de un texto con el marcador y el lugar (fase 9). [position] es null si el texto está
 * terminado o no tiene trozos; [place] es el de [position] o, terminado, el final del libro con
 * «terminado» y 100 %; null sin trozos.
 */
data class BookProgress(
    val overview: TextOverview,
    val position: ReadingPosition?,
    val place: BookPlace?,
)

/** El cálculo de [BookProgress], sin flujos ni base: lo que [ObserveBookProgress] hace en cada emisión. */
object BookProgresses {
    private const val DONE_PERCENT = 100

    /**
     * [lastWord] es la última palabra leída del trozo de «Seguir leyendo»
     * ([SessionRepository.lastWordReadIn]); null sin fragmentos. La posición es la palabra siguiente,
     * acotada a la última del trozo: quien vio la última sin dejar el trozo leído —se saltó alguna—
     * sigue en ella. Sin fragmentos, la palabra 0.
     */
    fun of(
        overview: TextOverview,
        lastWord: Int?,
    ): BookProgress {
        val chunks = overview.chunks
        val segments = chunks.map { it.segment }
        val chapters = overview.chapters.mapNotNull { it.chapter }

        fun contextOf(chunk: ChunkEntry): BookContext = BookContext.of(overview.text, segments, chapters, chunk.segment)

        val position = overview.suggestion.continueWith?.let { chunk ->
            val last = (chunk.segment.wordCount - 1).coerceAtLeast(0)
            ReadingPosition(chunk, (lastWord?.plus(1) ?: 0).coerceIn(0, last))
        }
        val finished = overview.chunkCount > 0 && overview.chunksRead >= overview.chunkCount
        val place = when {
            position != null -> contextOf(position.chunk).placeAt(position.word)
            finished && chunks.isNotEmpty() -> contextOf(chunks.last()).end()
            else -> null
        }
        return BookProgress(overview, position, place)
    }

    /** El final del libro: tras la última palabra del último trozo, terminado y al 100 % aunque no tenga palabras. */
    private fun BookContext.end(): BookPlace = placeAt(chunkWords).copy(percent = DONE_PERCENT, finished = true)
}

/**
 * La ficha de un texto con su marcador y su lugar en el libro, al día (fase 9). Es un `map` sobre
 * [ObserveTextOverview] que hace **una** consulta [SessionRepository.lastWordReadIn] por emisión: la
 * ficha vuelve a emitir con cada fragmento guardado —el paso de la lectura cambia—, así que el marcador
 * no se queda atrás. [ObserveTextOverview] no cambia de firma, y los planes, que no necesitan la palabra,
 * siguen leyendo de él.
 *
 * Lo usan el inicio, la ficha, el lector y la lista de la biblioteca; null si el texto no existe. La lista
 * lo pide con `countApart` false (G644): no enseña las notas ni la bibliografía, y así no las lee del disco
 * ([ObserveTextOverview]).
 */
class ObserveBookProgress(
    private val overview: ObserveTextOverview,
    private val sessions: SessionRepository,
) {
    operator fun invoke(
        textId: String,
        countApart: Boolean = true,
    ): Flow<BookProgress?> = overview(textId, countApart).map { o ->
        o?.let { BookProgresses.of(it, lastWordOf(it)) }
    }

    /** La última palabra leída del trozo de «Seguir leyendo»; sin trozo que seguir, no se pregunta. */
    private suspend fun lastWordOf(text: TextOverview): Int? =
        text.suggestion.continueWith?.let { sessions.lastWordReadIn(it.segment.id) }
}
