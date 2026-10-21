package app.lectio.feature.library

import app.lectio.core.ui.marks.MarkRow
import app.lectio.core.ui.marks.markRowsOf
import app.lectio.domain.ComfortBook
import app.lectio.domain.ComfortOpening
import app.lectio.domain.ComfortUnavailable
import app.lectio.domain.OpenComfortBook
import app.lectio.domain.TextMarks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * La pestaña «Marcas» de la ficha (G655): cuántas marcas tiene el libro, para «Marcas · 7», y sus filas cuando la
 * pestaña está abierta.
 *
 * - [count]: los marcadores y los subrayados del libro.
 * - [rows]: las filas, con el capítulo y el porcentaje de cada una, los mismos que la hoja del lector
 *   (`markRowsOf` con los capítulos del libro); null mientras la pestaña no se ha abierto o no se han calculado, y
 *   entonces no se pinta nada. Vacía con un libro sin marcas.
 * - [bodyMissing]: el cuerpo del libro no está en el móvil (una restauración no lo trae): la pestaña lo dice y no
 *   inventa sitios.
 * - [unreadable]: las marcas, o el libro para situarlas, no se pudieron leer: la pestaña lo dice y la ficha sigue.
 */
data class DetailMarks(
    val count: Int = 0,
    val rows: List<MarkRow>? = null,
    val bodyMissing: Boolean = false,
    val unreadable: Boolean = false,
)

/**
 * Las filas de «Marcas» (G655). Para decir el capítulo y el porcentaje de cada marca hace falta el libro entero —el
 * cuerpo, sus capítulos y el mapa de palabras—, así que se abre con [openBook] **solo cuando la pestaña se abre** y
 * con alguna marca, en [worker], y se guarda: una vez por libro. El porcentaje es el de la hoja del lector,
 * `percentAt(wordAt(offset))`, un **sitio** del libro y no lo leído.
 *
 * Lo usa el ViewModel de la ficha desde su ámbito, siempre en el mismo hilo; el trabajo pesado va a [worker].
 */
internal class MarkRowsSource(
    private val openBook: OpenComfortBook,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) {
    /** El último libro abierto, con su id: uno de otro libro no vale. */
    private var opened: Opened? = null

    /**
     * La pestaña de [textId] con [marks] (null: no se pudieron leer). Con la pestaña cerrada ([shown] false) solo la
     * cuenta, sin abrir el libro; abierta y sin marcas, la lista vacía, sin abrirlo tampoco.
     */
    suspend fun of(
        textId: String,
        marks: TextMarks?,
        shown: Boolean,
    ): DetailMarks {
        if (marks == null) return DetailMarks(unreadable = true)
        val count = marks.bookmarks.size + marks.highlights.size
        return when {
            !shown -> DetailMarks(count = count)
            count == 0 -> DetailMarks(count = 0, rows = emptyList())
            else -> rowsOf(textId, marks, count)
        }
    }

    private suspend fun rowsOf(
        textId: String,
        marks: TextMarks,
        count: Int,
    ): DetailMarks = when (val book = openedOf(textId)) {
        null -> DetailMarks(count = count, unreadable = true)
        is Opened.BodyMissing -> DetailMarks(count = count, bodyMissing = true)
        // un curado, quitado o sin trozos no tiene pestañas: no hay nada que enseñar
        is Opened.Closed -> DetailMarks(count = count)
        is Opened.Book -> runCatching { withContext(worker) { rowsIn(book.book, marks) } }
            .onFailure { if (it is CancellationException) throw it }
            .fold(
                onSuccess = { DetailMarks(count = count, rows = it) },
                onFailure = { DetailMarks(count = count, unreadable = true) },
            )
    }

    /** El libro de [textId], abierto ahora o antes; null si abrirlo falló, y se vuelve a intentar la próxima vez. */
    private suspend fun openedOf(textId: String): Opened? {
        val cached = opened?.takeIf { it.textId == textId }
        if (cached != null) return cached
        return open(textId)?.also { opened = it }
    }

    private suspend fun open(textId: String): Opened? {
        val opening = runCatching { withContext(worker) { openBook(textId) } }
            .onFailure { if (it is CancellationException) throw it }
            .getOrNull()
        return when (opening) {
            null -> null
            is ComfortOpening.Ready -> Opened.Book(textId, opening.book)
            is ComfortOpening.Unavailable -> if (opening.reason == ComfortUnavailable.BODY_MISSING) {
                Opened.BodyMissing(textId)
            } else {
                Opened.Closed(textId)
            }
        }
    }

    /** Lo que dio abrir un libro, por su id. */
    private sealed interface Opened {
        val textId: String

        class Book(
            override val textId: String,
            val book: ComfortBook,
        ) : Opened

        class BodyMissing(override val textId: String) : Opened

        class Closed(override val textId: String) : Opened
    }
}

/** Las filas de [marks] en el libro [book], como las de la hoja del lector (`markRowsOf`). */
private fun rowsIn(
    book: ComfortBook,
    marks: TextMarks,
): List<MarkRow> = markRowsOf(marks, book.chapters) { offset -> book.words.percentAt(book.words.wordAt(offset)) }
