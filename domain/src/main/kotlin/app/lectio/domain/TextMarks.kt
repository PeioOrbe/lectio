package app.lectio.domain

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightColor
import app.lectio.core.model.HighlightRecord
import java.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * Las marcas de un libro (fase 11, G594 y G612): sus marcadores y sus subrayados, cada lista en el orden del libro
 * que dan sus puertos. Lo que pintan las páginas, la lista «Marcadores y subrayados» del lector y la pestaña
 * «Marcas» de la ficha. **No son una medida** y no tocan ninguna sesión.
 */
data class TextMarks(
    val bookmarks: List<BookmarkRecord>,
    val highlights: List<HighlightRecord>,
) {
    companion object {
        /** Un libro sin marcas. */
        val EMPTY: TextMarks = TextMarks(bookmarks = emptyList(), highlights = emptyList())
    }
}

/** Las marcas de un libro al día: vuelve a emitir al poner o quitar un marcador y al cambiar un subrayado. */
class ObserveTextMarks(
    private val bookmarks: BookmarkRepository,
    private val highlights: HighlightRepository,
) {
    operator fun invoke(textId: String): Flow<TextMarks> =
        combine(bookmarks.observeOf(textId), highlights.observeOf(textId)) { b, h -> TextMarks(b, h) }
}

/**
 * Poner y quitar marcas desde el lector cómodo (G594 y G612). Los offsets son del **cuerpo entero** del texto,
 * como los de la página rica, y la cita la decide quien crea la marca, que es esto:
 *
 * - **Un marcador** señala una página. Ponerlo en una página que ya tiene alguno lo **quita** —el botón es un
 *   interruptor—; si no, nace en el principio de la página con sus primeros [BOOKMARK_QUOTE_CHARS] caracteres
 *   **tal cual** como cita, sin partir una letra que el sistema escribe con dos `Char` (un par sustituto).
 * - **Un subrayado** cita **exactamente** lo subrayado, `body.substring(start, end)`, y nace sin nota.
 * - Después de subrayar solo cambian el color y la nota, cada uno sin tocar el otro, y cada cambio apunta su
 *   instante (`updatedAt`), que es lo que la copia diaria mira para saber que ese día hubo actividad.
 *
 * Un offset fuera del cuerpo, o un tramo vacío, es un error de quien llama: no hay qué marcar, y lanza.
 */
class MarkActions(
    private val bookmarks: BookmarkRepository,
    private val highlights: HighlightRepository,
    private val ids: IdSource,
    private val clock: Clock,
) {
    /**
     * Pone o quita el marcador de la página `[pageStart, pageEnd)` de [body]. [existing] son los marcadores del
     * libro que tiene a la vista quien llama (`TextMarks.bookmarks`): si alguno cae en la página, se quitan todos
     * los de la página; si no, se pone uno en [pageStart].
     */
    suspend fun toggleBookmark(
        textId: String,
        body: String,
        pageStart: Int,
        pageEnd: Int,
        existing: List<BookmarkRecord>,
    ) {
        require(pageStart in 0 until pageEnd && pageEnd <= body.length) {
            "una página con texto, dentro del cuerpo de ${body.length}: [$pageStart, $pageEnd)"
        }
        val inPage = existing.filter { it.textId == textId && it.bodyOffset in pageStart until pageEnd }
        if (inPage.isNotEmpty()) {
            inPage.forEach { bookmarks.remove(it.id) }
        } else {
            bookmarks.add(
                BookmarkRecord(
                    id = ids.newId(),
                    textId = textId,
                    bodyOffset = pageStart,
                    quote = body.substring(pageStart, quoteEnd(body, pageStart, pageEnd)),
                    createdAt = clock.instant(),
                ),
            )
        }
    }

    /** Subraya `[start, end)` de [body] en [color], sin nota, y devuelve el id del subrayado. */
    suspend fun highlight(
        textId: String,
        body: String,
        start: Int,
        end: Int,
        color: HighlightColor,
    ): String {
        require(start in 0 until end && end <= body.length) {
            "un tramo con texto, dentro del cuerpo de ${body.length}: [$start, $end)"
        }
        val now = clock.instant()
        val id = ids.newId()
        highlights.add(
            HighlightRecord(
                id = id,
                textId = textId,
                startOffset = start,
                endOffset = end,
                quote = body.substring(start, end),
                color = color,
                note = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return id
    }

    /** Cambia el color de [h], con su nota como estaba. */
    suspend fun recolor(
        h: HighlightRecord,
        color: HighlightColor,
    ) = highlights.update(h.id, color = color, note = h.note, at = clock.instant())

    /** Cambia la nota de [h], con su color como estaba. [note] null la quita: «sin nota» no es una nota vacía. */
    suspend fun setNote(
        h: HighlightRecord,
        note: String?,
    ) = highlights.update(h.id, color = h.color, note = note, at = clock.instant())

    /** Quita un subrayado con su nota; uno que ya no está no es un error. */
    suspend fun removeHighlight(id: String) = highlights.remove(id)

    /** Quita un marcador; uno que ya no está no es un error. */
    suspend fun removeBookmark(id: String) = bookmarks.remove(id)

    companion object {
        /** Los caracteres de la página que lleva como cita un marcador: los que caben en una fila de la lista. */
        const val BOOKMARK_QUOTE_CHARS = 80

        /** Dónde acaba la cita de un marcador: [BOOKMARK_QUOTE_CHARS] o el final de la página, sin partir un par. */
        internal fun quoteEnd(
            body: String,
            pageStart: Int,
            pageEnd: Int,
        ): Int {
            val end = minOf(pageEnd, pageStart + BOOKMARK_QUOTE_CHARS)
            // un par partido se deja entero fuera; si es lo único de la cita, entra entero
            val splitsPair = end < body.length && body[end - 1].isHighSurrogate() && body[end].isLowSurrogate()
            return when {
                !splitsPair -> end
                end - 1 > pageStart -> end - 1
                else -> end + 1
            }
        }
    }
}
