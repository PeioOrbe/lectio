package app.lectio.data.export

import app.lectio.core.model.BookmarkRecord
import app.lectio.core.model.HighlightRecord

/**
 * `bookmarks.csv`: un marcador del lector cómodo por fila (`bookmark`, la v12; fase 11, G594).
 *
 * **No es una medida** y no cambia ninguna: es un sitio del libro al que el lector quiso volver. Entra en el
 * paquete por lo mismo que `book_quizzes.csv`: **el hecho no está en ningún otro fichero**, y todo lo que
 * la app guarda tiene que poder mirarse fuera de ella (P4).
 *
 * `body_offset` es un offset de carácter del **cuerpo entero del texto** `text_id` —no del trozo, que es lo
 * que miden los offsets de `questions.csv`—, y ese cuerpo no viaja en el paquete. Por eso va `quote` al
 * lado, que es lo único que dice algo de la marca sin el libro delante: la cita tal como la dio quien
 * marcó, sin recortar ni normalizar y con la longitud que él eligió (el contrato está en `BookmarkRecord`).
 * Lleva comas, comillas y saltos de línea de la prosa, y va entrecomillada como manda el CSV ([Csv.cell]).
 */
object BookmarkCsv {
    val HEADER = listOf(
        "bookmark_id",
        "text_id",
        "body_offset",
        "quote",
        "created_at",
    )

    fun row(bookmark: BookmarkRecord): List<String> = CsvRow()
        .text(bookmark.id)
        .text(bookmark.textId)
        .int(bookmark.bodyOffset)
        .text(bookmark.quote)
        .text(bookmark.createdAt.toString())
        .build()

    fun file(bookmarks: List<BookmarkRecord>): String = Csv.file(HEADER, bookmarks.map { row(it) })
}

/**
 * `highlights.csv`: un subrayado del lector cómodo por fila, con su color y su nota (`highlight`, la v12;
 * fase 11, G594).
 *
 * **No es una medida**, como los marcadores, y viaja por lo mismo. El tramo es `[start_offset, end_offset)`
 * sobre el **cuerpo entero del texto** `text_id`, no sobre un trozo: puede cruzar de un trozo al siguiente.
 * `quote` es la cita del tramo tal como la dio quien subrayó, sin recortar ni normalizar.
 *
 * `color` va por su nombre (`YELLOW`, `GREEN`, `BLUE`, `PINK`): dice la intención, no un ARGB, que depende
 * del tema con que se pinte. `note` vacía es **«sin nota»**; una nota que se escribió y se dejó vacía sale
 * igual, y las dos solo se distinguen en `lectio-full.json`. `updated_at` es el último cambio de color o de
 * nota, e igual a `created_at` si no ha cambiado: lo que se subraya no cambia de sitio, y un subrayado en
 * otro sitio es otro subrayado.
 */
object HighlightCsv {
    val HEADER = listOf(
        "highlight_id",
        "text_id",
        "start_offset",
        "end_offset",
        "quote",
        "color",
        "note",
        "created_at",
        "updated_at",
    )

    fun row(highlight: HighlightRecord): List<String> = CsvRow()
        .text(highlight.id)
        .text(highlight.textId)
        .int(highlight.startOffset)
        .int(highlight.endOffset)
        .text(highlight.quote)
        .text(highlight.color.name)
        .text(highlight.note)
        .text(highlight.createdAt.toString())
        .text(highlight.updatedAt.toString())
        .build()

    fun file(highlights: List<HighlightRecord>): String = Csv.file(HEADER, highlights.map { row(it) })
}
