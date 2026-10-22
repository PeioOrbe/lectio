package app.lectio.feature.bookreader.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReaderTheme
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.marks.MarksList
import app.lectio.core.ui.marks.markRowsOf
import app.lectio.domain.BookChapter
import app.lectio.domain.TextMarks
import app.lectio.feature.bookreader.R

/**
 * «Marcadores y subrayados» dentro del lector cómodo (G612, maqueta «Nueva · Marcadores y subrayados»): la cabecera
 * con el título del libro y «Volver a la página», y debajo la lista que comparte con la pestaña «Marcas» de la ficha
 * ([MarksList], en `:core:ui`), en el orden del libro, con el capítulo y el porcentaje de cada marca.
 *
 * - Tocar una marca es [onOpen] con su offset del cuerpo: para el lector, un **salto** (G581).
 * - Quitar una es [onDelete] con su [MarkKey] —el marcador o el subrayado, con su id—: quien llama va a
 *   `MarkActions.removeBookmark` o `removeHighlight`. Un subrayado con nota pregunta antes (la lista lo hace).
 * - Añadir o editar la nota de un subrayado es [onEditNote] con su id: el lector abre [NoteEditorSheet].
 *
 * [percentAt] da el porcentaje del libro de un offset del cuerpo (en el lector, `BodyWordMap.percentAt` de
 * `wordAt`), que es un **sitio** y no lo leído. [theme] es el tema del lector: las rayas de color son el tono con que
 * ese tema pinta cada subrayado ([swatchColor]).
 */
@Composable
fun MarksSheet(
    marks: TextMarks,
    chapters: List<BookChapter>,
    percentAt: (bodyOffset: Int) -> Int,
    theme: ReaderTheme,
    onOpen: (bodyOffset: Int) -> Unit,
    onDelete: (MarkKey) -> Unit,
    onEditNote: (highlightId: String) -> Unit,
    onDismiss: () -> Unit,
    bookTitle: String? = null,
    onTouched: () -> Unit = {},
) {
    ToolSheet(onDismiss, onTouched) {
        MarksSheetContent(
            marks = marks,
            chapters = chapters,
            percentAt = percentAt,
            theme = theme,
            onOpen = onOpen,
            onDelete = onDelete,
            onEditNote = onEditNote,
            onClose = onDismiss,
            bookTitle = bookTitle,
        )
    }
}

/** Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal. */
@Composable
internal fun MarksSheetContent(
    marks: TextMarks,
    chapters: List<BookChapter>,
    percentAt: (bodyOffset: Int) -> Int,
    theme: ReaderTheme,
    onOpen: (bodyOffset: Int) -> Unit,
    onDelete: (MarkKey) -> Unit,
    onEditNote: (highlightId: String) -> Unit,
    onClose: () -> Unit,
    bookTitle: String? = null,
) {
    val rows = remember(marks, chapters, percentAt) { markRowsOf(marks, chapters, percentAt) }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(I18nR.string.marks_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (!bookTitle.isNullOrBlank()) {
                    Text(
                        bookTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = secondaryText(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(onClick = onClose) { Text(stringResource(R.string.tools_marks_close)) }
        }
        MarksList(
            rows = rows,
            swatch = { swatchColor(it, theme) },
            onOpen = onOpen,
            onDelete = onDelete,
            onEditNote = onEditNote,
        )
    }
}
