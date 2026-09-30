package app.lectio.domain

import app.lectio.core.model.SegmentKind
import app.lectio.core.model.TextSegmentRecord

/**
 * Cómo se reparte un libro en unidades para la cola del modelo del PC (fase 9, docs/10 §148b): sus
 * trozos, sus capítulos, qué trozos caen en cada capítulo y **qué niveles de resumen existen**.
 *
 * Los niveles no son todos siempre, y la razón es no preguntar dos veces lo mismo:
 *
 *  - **El de capítulo** existe con dos capítulos o más ([hasChapterLevel]). Con uno solo, el capítulo y
 *    el libro son el mismo texto y sus preguntas saldrían repetidas; sin títulos no hay capítulos.
 *  - **El de libro** existe con dos unidades o más ([hasBookLevel]): capítulos si hay nivel de capítulo,
 *    trozos si no. Un texto de un solo trozo solo tiene preguntas de trozo, porque el resumen del libro
 *    sería el del trozo.
 *
 * Sin nivel de capítulo, todos los trozos son de un único capítulo, el 0, y su etiqueta es `""`, que es
 * como se envía «sin títulos».
 *
 * Kotlin puro y sin estado más allá de las dos listas: lo construye quien tenga los segmentos del texto
 * (`TextRepository.segments`) y no lee nada más.
 */
class BookOutline(
    chapters: List<TextSegmentRecord>,
    chunks: List<TextSegmentRecord>,
) {
    init {
        require(chapters.all { it.kind == SegmentKind.CHAPTER }) { "en chapters solo van capítulos" }
        require(chunks.all { it.kind == SegmentKind.CHUNK }) { "en chunks solo van trozos" }
    }

    /** Los capítulos, por `orderIndex`. */
    val chapters: List<TextSegmentRecord> = chapters.sortedBy { it.orderIndex }

    /** Los trozos, por `orderIndex`. */
    val chunks: List<TextSegmentRecord> = chunks.sortedBy { it.orderIndex }

    /** Dos capítulos o más: con uno, el capítulo sería el libro. */
    val hasChapterLevel: Boolean = this.chapters.size >= MIN_UNITS

    /** Dos unidades o más —capítulos si hay nivel de capítulo, trozos si no—. */
    val hasBookLevel: Boolean = (if (hasChapterLevel) this.chapters else this.chunks).size >= MIN_UNITS

    /** [chunks] agrupados por [chapterIndexOf], calculado una vez: la cola lo pide por cada capítulo. */
    private val byChapter: Map<Int, List<TextSegmentRecord>> by lazy { this.chunks.groupBy { chapterIndexOf(it) } }

    /**
     * La posición en [chapters] del capítulo en que **empieza** [chunk] (`charStart <= chunk.charStart <
     * charEnd`), o 0 sin nivel de capítulo.
     *
     * [NO_CHAPTER] si, con nivel de capítulo, no cae en ninguno. No debería pasar —los capítulos cubren
     * el cuerpo entero y ningún trozo los cruza (`SegmentPlanner`)—, y si pasa no se le inventa uno: ese
     * trozo no espera a ningún capítulo ni ningún capítulo lo espera a él, igual que la ficha lo pone
     * aparte en vez de meterlo en el anterior.
     */
    fun chapterIndexOf(chunk: TextSegmentRecord): Int = if (!hasChapterLevel) {
        0
    } else {
        chapters.indexOfFirst { chunk.charStart >= it.charStart && chunk.charStart < it.charEnd }
            .takeIf { it >= 0 } ?: NO_CHAPTER
    }

    /**
     * Los trozos del capítulo en la posición [chapterIndex], por `orderIndex`. Sin nivel de capítulo,
     * todos están en el 0; los de [NO_CHAPTER] se piden con ese mismo índice.
     */
    fun chunksOfChapter(chapterIndex: Int): List<TextSegmentRecord> = byChapter[chapterIndex].orEmpty()

    /**
     * La etiqueta del capítulo en la posición [chapterIndex]: su título, que puede estar vacío (el
     * preámbulo de un libro es un capítulo sin etiqueta). `""` sin nivel de capítulo o fuera de rango.
     */
    fun chapterLabel(chapterIndex: Int): String =
        if (hasChapterLevel) chapters.getOrNull(chapterIndex)?.label.orEmpty() else ""

    companion object {
        /** Lo que devuelve [chapterIndexOf] para un trozo fuera de todo capítulo. */
        const val NO_CHAPTER = -1

        /** Con menos de dos unidades un nivel repetiría el de debajo (ver la clase). */
        private const val MIN_UNITS = 2

        /** Separa en capítulos y trozos los segmentos de un texto (`TextRepository.observeSegments`). */
        fun of(segments: List<TextSegmentRecord>): BookOutline = BookOutline(
            chapters = segments.filter { it.kind == SegmentKind.CHAPTER },
            chunks = segments.filter { it.kind == SegmentKind.CHUNK },
        )
    }
}
