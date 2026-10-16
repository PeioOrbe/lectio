package app.lectio.core.ui.text

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.lectio.core.i18n.R
import app.lectio.domain.BookPlace

/*
 * El lugar de la lectura en el libro (fase 9): «La memoria · página 132 de 300 · 44 %». Lo dicen el
 * lector de corrido —sobre la cuenta atrás y en el resumen de la tanda—, la ficha y el inicio, así que
 * vive aquí y no en ninguno de los tres (docs/02 §6): con una línea por pantalla, el mismo lugar acabaría
 * escrito de tres maneras. Es un lugar y no un resultado: ninguna plantilla lleva un WPM (regla 2).
 */

/**
 * Un [BookPlace] tal como lo pinta una pantalla: lo llevan sus estados en lugar del tipo del dominio, y
 * sus capturas lo construyen a mano.
 *
 * [chapter] es la etiqueta del capítulo tal como la guardó el libro, y vacía es «sin capítulo con
 * título»: entonces no se nombra ninguno. [page] es la del PDF original, desde 1, y va con [pageCount]:
 * una página sin total no se escribe. [percent] va por palabras y hacia abajo. [finished] es el libro
 * leído entero, todos sus trozos, y se escribe «Terminado» sin nada más: quien llegue al final del
 * último trozo con alguno anterior sin leer no lo está, y su etiqueta lo tiene que llevar a false.
 */
data class BookPlaceLabel(
    val chapter: String,
    val page: Int?,
    val pageCount: Int?,
    val percent: Int,
    val finished: Boolean,
)

/** El lugar tal como lo enseña una pantalla: los mismos cinco datos, sin nada del dominio. */
fun BookPlace.toLabel(): BookPlaceLabel = BookPlaceLabel(
    chapter = chapterLabel,
    page = page,
    pageCount = pageCount,
    percent = percent,
    finished = finished,
)

/**
 * La plantilla que dice [label]. «Terminado» si lo está: con el libro acabado, el capítulo y la página
 * del final no añaden nada. Si no, el porcentaje con lo que haya delante —el capítulo, la página o los
 * dos—; sin ninguno, «Vas por el 44 %»: una posición, no lo leído. Pura, para probar la elección sin Android.
 */
@StringRes
fun bookPlaceTemplate(label: BookPlaceLabel): Int = formatOf(label).template

/** La línea entera, en el idioma de la interfaz. */
@Suppress("SpreadOperator") // cuatro argumentos a lo sumo, una vez por recomposición
@Composable
fun bookPlaceText(label: BookPlaceLabel): String {
    val format = formatOf(label)
    return stringResource(format.template, *format.args.toTypedArray())
}

/** Una plantilla con sus argumentos en su orden: se eligen juntos para que no puedan separarse. */
private class BookPlaceFormat(
    @StringRes val template: Int,
    val args: List<Any> = emptyList(),
)

private fun formatOf(label: BookPlaceLabel): BookPlaceFormat {
    val chapter = label.chapter.takeIf { it.isNotBlank() }
    val page = label.page
    val total = label.pageCount
    return when {
        label.finished -> BookPlaceFormat(R.string.book_place_finished)
        chapter != null && page != null && total != null ->
            BookPlaceFormat(R.string.book_place_chapter_page_percent, listOf(chapter, page, total, label.percent))
        page != null && total != null ->
            BookPlaceFormat(R.string.book_place_page_percent, listOf(page, total, label.percent))
        chapter != null -> BookPlaceFormat(R.string.book_place_chapter_percent, listOf(chapter, label.percent))
        else -> BookPlaceFormat(R.string.book_place_percent, listOf(label.percent))
    }
}
