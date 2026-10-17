package app.lectio.core.ui.marks

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.i18n.R
import app.lectio.core.model.HighlightColor
import app.lectio.domain.BookChapter
import app.lectio.domain.MarkActions
import app.lectio.domain.TextMarks

/*
 * La lista de las marcas de un libro (fase 11, G612): sus marcadores y sus subrayados, en el orden del libro,
 * con la cita, dónde están —el capítulo y el porcentaje—, el color y la nota. La comparten el lector cómodo
 * («Marcadores y subrayados», la maqueta aprobada «Nueva · Marcadores y subrayados») y la pestaña «Marcas» de la
 * ficha (capa E), así que vive aquí y no en ninguno de los dos (docs/02 §6).
 *
 * No es una medida y no enseña ninguna: el porcentaje es un **sitio** del libro, no lo leído (como
 * `BookPlaceLabel`). Las marcas son del lector y no del instrumento.
 */

/** Qué marca es una fila, con su id: lo que necesita quien la quita para saber a qué puerto ir. */
sealed interface MarkKey {
    val id: String

    /** Un marcador (`bookmark`). */
    data class Bookmark(override val id: String) : MarkKey

    /** Un subrayado (`highlight`), con su nota si la tiene. */
    data class Highlight(override val id: String) : MarkKey
}

/**
 * Una marca tal como la pinta la lista: lo llevan los estados de las pantallas en lugar de los registros, y sus
 * capturas lo construyen a mano.
 *
 * - [bodyOffset]: dónde se salta al tocarla, en offsets del **cuerpo entero**: el del marcador o el principio del
 *   subrayado.
 * - [chapterLabel]: la etiqueta de su capítulo, tal como la guardó el libro; vacía es «sin capítulo con título», y
 *   entonces no se nombra ninguno.
 * - [percent]: su sitio en el libro, por palabras y hacia abajo, como lo dicen la ficha y el lector.
 * - [quote]: la cita guardada con la marca, tal cual.
 * - [color]: el del subrayado; null en un marcador.
 * - [note]: la del subrayado; null sin nota y siempre en un marcador.
 */
data class MarkRow(
    val key: MarkKey,
    val bodyOffset: Int,
    val chapterLabel: String,
    val percent: Int,
    val quote: String,
    val color: HighlightColor?,
    val note: String?,
) {
    /** Si tiene una nota que enseñar: una nota en blanco no se enseña ni cuenta como «con nota». */
    val hasNote: Boolean get() = !note.isNullOrBlank()

    /** La clave de la fila en una lista perezosa: una cadena, que es lo que se puede guardar en un `Bundle`. */
    internal val listKey: String
        get() = when (key) {
            is MarkKey.Bookmark -> "b:${key.id}"
            is MarkKey.Highlight -> "h:${key.id}"
        }
}

/** Los tres filtros de la lista, los de la maqueta: todo, solo los marcadores y solo lo que tiene nota. */
enum class MarkFilter {
    ALL,
    BOOKMARKS,
    NOTED,
    ;

    /** Si [row] sale con este filtro. */
    fun admits(row: MarkRow): Boolean = when (this) {
        ALL -> true
        BOOKMARKS -> row.key is MarkKey.Bookmark
        NOTED -> row.hasNote
    }
}

/**
 * Las filas de [marks], **en el orden del libro**: por [MarkRow.bodyOffset]; en el mismo sitio, el marcador antes
 * que los subrayados, y entre iguales por id, para que el orden no dependa del de los puertos.
 *
 * El capítulo de una marca es el último de [chapters] que empieza en su offset o antes —la misma regla que la
 * búsqueda (`BookSearch`)—: lo de antes del primer capítulo, si lo hubiera, es del primero. [percentAt] da el
 * porcentaje del libro de un offset del cuerpo; lo pone quien tiene el mapa de palabras (`BodyWordMap`).
 */
fun markRowsOf(
    marks: TextMarks,
    chapters: List<BookChapter>,
    percentAt: (bodyOffset: Int) -> Int,
): List<MarkRow> {
    val byStart = chapters.sortedBy { it.bodyStart }
    val labelAt = { offset: Int ->
        (byStart.lastOrNull { it.bodyStart <= offset } ?: byStart.firstOrNull())?.label.orEmpty()
    }
    val bookmarks = marks.bookmarks.map {
        MarkRow(
            key = MarkKey.Bookmark(it.id),
            bodyOffset = it.bodyOffset,
            chapterLabel = labelAt(it.bodyOffset),
            percent = percentAt(it.bodyOffset),
            quote = it.quote,
            color = null,
            note = null,
        )
    }
    val highlights = marks.highlights.map {
        MarkRow(
            key = MarkKey.Highlight(it.id),
            bodyOffset = it.startOffset,
            chapterLabel = labelAt(it.startOffset),
            percent = percentAt(it.startOffset),
            quote = it.quote,
            color = it.color,
            note = it.note,
        )
    }
    return (bookmarks + highlights).sortedWith(
        compareBy<MarkRow> { it.bodyOffset }.thenBy { it.key is MarkKey.Highlight }.thenBy { it.key.id },
    )
}

/**
 * La lista de las marcas (G612), como la maqueta aprobada: arriba los tres filtros con su cuenta —«Todo · 5»,
 * «Marcadores · 2», «Con nota · 1»— y debajo una fila por marca, con una barra de su color a la izquierda (la de
 * un marcador, del color de acento), dónde está, la cita y la nota.
 *
 * - Tocar una fila es ir a ella: [onOpen] con su [MarkRow.bodyOffset].
 * - Cada subrayado ofrece añadir o editar su nota ([onEditNote] con su id), y cada marca, quitarla ([onDelete]).
 *   **Quitar un subrayado con nota pide confirmación**: la nota es texto del lector que no se rehace subrayando
 *   otra vez. Un marcador o un subrayado sin nota se quitan sin preguntar, porque volver a ponerlos es un toque.
 * - [swatch] es el color con que se pinta cada [HighlightColor]: lo decide quien la usa con su tema (en el lector,
 *   el tono del subrayado de su tema), como el lienzo decide el de la página. Se guarda por su nombre y lo que se
 *   pinta lo decide la interfaz.
 *
 * El filtro es estado de la lista y no del lector: se recuerda con `rememberSaveable` y no viaja a ningún
 * ViewModel. La lista ocupa la altura que le den (es perezosa): dentro de algo que ya se desplaza, quien la usa le
 * da una altura acotada.
 */
@Composable
fun MarksList(
    rows: List<MarkRow>,
    swatch: (HighlightColor) -> Color,
    onOpen: (bodyOffset: Int) -> Unit,
    onDelete: (MarkKey) -> Unit,
    onEditNote: (highlightId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var filter by rememberSaveable { mutableStateOf(MarkFilter.ALL) }
    // el id del subrayado con nota que espera confirmación; un id y no la fila, para que se pueda guardar
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val shown = remember(rows, filter) { rows.filter(filter::admits) }
    Column(modifier) {
        if (rows.isNotEmpty()) MarkFilterRow(rows, filter, onFilter = { filter = it })
        when {
            rows.isEmpty() -> EmptyMarks(R.string.marks_empty, R.string.marks_empty_hint)
            shown.isEmpty() -> EmptyMarks(emptyTextOf(filter), hint = null)
            else -> LazyColumn(Modifier.fillMaxWidth()) {
                items(shown, key = { it.listKey }) { row ->
                    MarkRowItem(
                        row = row,
                        swatch = swatch,
                        onOpen = onOpen,
                        onEditNote = onEditNote,
                        onRemove = {
                            if (row.removalNeedsConfirmation) {
                                removing = row.key.id
                            } else {
                                onDelete(row.key)
                            }
                        },
                    )
                }
            }
        }
    }
    removing?.let { id ->
        RemoveNotedHighlightDialog(
            onConfirm = {
                removing = null
                onDelete(MarkKey.Highlight(id))
            },
            onDismiss = { removing = null },
        )
    }
}

/**
 * Si quitar la marca de [this] pide confirmación (G612): solo un subrayado con una nota que enseñar, porque la nota
 * es texto del lector que no se rehace subrayando otra vez. La regla de [MarksList], pública para que la pestaña
 * «Marcas» de la ficha pregunte en el mismo caso.
 */
val MarkRow.removalNeedsConfirmation: Boolean get() = key is MarkKey.Highlight && hasNote

/**
 * La confirmación de quitar un subrayado **con nota**: «¿Quitar el subrayado?», que se lleva su nota. La usan la
 * lista y la barra de la selección del lector cómodo, para que las dos pregunten lo mismo en el mismo caso.
 */
@Composable
fun RemoveNotedHighlightDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.marks_remove_noted_title)) },
        text = { Text(stringResource(R.string.marks_remove_noted_text)) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.marks_remove_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.marks_remove_cancel)) } },
    )
}

/** El nombre de un color de subrayado, para quien no lo ve («Amarillo»). */
@StringRes
fun highlightColorName(color: HighlightColor): Int = when (color) {
    HighlightColor.YELLOW -> R.string.marks_color_yellow
    HighlightColor.GREEN -> R.string.marks_color_green
    HighlightColor.BLUE -> R.string.marks_color_blue
    HighlightColor.PINK -> R.string.marks_color_pink
}

/**
 * La plantilla de dónde está una marca: el tipo, el capítulo si tiene título y el porcentaje. Pura, para probar la
 * elección sin Android; la línea entera la escribe [whereText].
 */
@StringRes
internal fun whereTemplate(row: MarkRow): Int {
    val named = row.chapterLabel.isNotBlank()
    return when (row.key) {
        is MarkKey.Bookmark -> if (named) R.string.marks_where_bookmark else R.string.marks_where_bookmark_no_chapter
        is MarkKey.Highlight -> if (named) R.string.marks_where_highlight else R.string.marks_where_highlight_no_chapter
    }
}

/**
 * La cita tal como la enseña una fila: los blancos seguidos —un salto de párrafo dentro de la cita— como un
 * espacio, y la de un marcador con «…» si se cortó, que es lo normal: guarda los primeros
 * [MarkActions.BOOKMARK_QUOTE_CHARS] caracteres de su página (uno menos si así no parte una letra en dos).
 */
internal fun displayedQuote(row: MarkRow): String {
    val text = row.quote.replace(BLANKS, " ").trim()
    val cut = row.key is MarkKey.Bookmark && row.quote.length >= MarkActions.BOOKMARK_QUOTE_CHARS - 1
    return if (cut && text.isNotEmpty()) "$text$ELLIPSIS" else text
}

/**
 * Los tres filtros de la maqueta con su cuenta —«Todo · 5», «Marcadores · 2», «Con nota · 1»—, en una fila que se
 * desplaza si no caben. Elegir uno llama a [onFilter]; el elegido lo guarda quien la usa. Pública para la pestaña
 * «Marcas» de la ficha, que pone las filas dentro de su propia lista (G655).
 */
@Composable
fun MarkFilterRow(
    rows: List<MarkRow>,
    filter: MarkFilter,
    onFilter: (MarkFilter) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // los colores, del texto y del fondo del tema: los de Material salen de `secondaryContainer` y
        // `outlineVariant`, que el esquema del lector no fija, y el filtro elegido salía malva sobre el sepia
        val onSurface = MaterialTheme.colorScheme.onSurface
        val colors = FilterChipDefaults.filterChipColors(
            labelColor = onSurface,
            selectedContainerColor = onSurface.copy(alpha = SELECTED_FILL_ALPHA).compositeOver(
                MaterialTheme.colorScheme.surface,
            ),
            selectedLabelColor = onSurface,
        )
        MarkFilter.entries.forEach { option ->
            val selected = option == filter
            FilterChip(
                selected = selected,
                onClick = { onFilter(option) },
                label = { Text(stringResource(labelOf(option), rows.count(option::admits))) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET),
                colors = colors,
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = selected,
                    borderColor = dividerColor(),
                ),
            )
        }
    }
}

/** El aviso de una lista sin marcas que enseñar: [text] y, debajo y en gris, [hint] si lo hay. */
@Composable
fun EmptyMarks(
    @StringRes text: Int,
    @StringRes hint: Int?,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
        hint?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = secondaryText()) }
    }
}

/**
 * Una fila de la lista (G612): la barra del color, dónde está, la cita, la nota y sus acciones, con la raya de
 * debajo. Tocarla llama a [onOpen] con su [MarkRow.bodyOffset]; «Quitar» llama a [onRemove] sin preguntar —la
 * confirmación la decide quien la usa, con [removalNeedsConfirmation]—. Con [editable] en false no ofrece añadir
 * ni editar la nota (la ficha: la nota se edita en el lector, G655), y [onEditNote] no se llama nunca.
 */
@Composable
fun MarkRowItem(
    row: MarkRow,
    swatch: (HighlightColor) -> Color,
    onOpen: (Int) -> Unit,
    onEditNote: (String) -> Unit,
    onRemove: () -> Unit,
    editable: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clickable(onClickLabel = stringResource(R.string.marks_open)) { onOpen(row.bodyOffset) }
            .padding(start = 16.dp, end = 8.dp, top = 14.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ColorBar(row.color, swatch)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                whereText(row),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = OVERLINE_SPACING,
                color = secondaryText(),
            )
            Text(
                displayedQuote(row),
                fontFamily = LiterataFontFamily,
                fontSize = QUOTE_SIZE,
                lineHeight = QUOTE_LINE_HEIGHT,
                maxLines = QUOTE_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.hasNote) NoteBox(row.note.orEmpty())
            MarkActionsRow(row, editable, onEditNote, onRemove)
        }
    }
    HorizontalDivider(color = dividerColor())
}

/** La barra de color de una fila: la del subrayado, o la de acento en un marcador. Dice su color a TalkBack. */
@Composable
private fun ColorBar(
    color: HighlightColor?,
    swatch: (HighlightColor) -> Color,
) {
    val name = color?.let { stringResource(highlightColorName(it)) }
    Box(
        Modifier
            .width(BAR_WIDTH)
            .fillMaxHeight()
            .clip(RoundedCornerShape(BAR_RADIUS))
            .background(color?.let(swatch) ?: MaterialTheme.colorScheme.primary)
            .semantics { if (name != null) contentDescription = name },
    )
}

@Composable
private fun NoteBox(note: String) {
    Text(
        note,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .background(quietFill(), RoundedCornerShape(NOTE_RADIUS))
            .padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

@Composable
private fun MarkActionsRow(
    row: MarkRow,
    editable: Boolean,
    onEditNote: (String) -> Unit,
    onRemove: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val key = row.key
        if (editable && key is MarkKey.Highlight) {
            TextButton(onClick = { onEditNote(key.id) }, contentPadding = ACTION_PADDING) {
                Text(stringResource(if (row.hasNote) R.string.marks_note_edit else R.string.marks_note_add))
            }
        }
        TextButton(onClick = onRemove, contentPadding = ACTION_PADDING) {
            Text(stringResource(R.string.marks_remove))
        }
    }
}

/** Dónde está la marca, en mayúsculas como la maqueta: «SUBRAYADO · CAPÍTULO PRIMERO · 12 %». */
@Composable
private fun whereText(row: MarkRow): String {
    val template = whereTemplate(row)
    val text = if (row.chapterLabel.isBlank()) {
        stringResource(template, row.percent)
    } else {
        stringResource(template, row.chapterLabel, row.percent)
    }
    return text.uppercase(LocalConfiguration.current.locales[0])
}

@StringRes
private fun labelOf(filter: MarkFilter): Int = when (filter) {
    MarkFilter.ALL -> R.string.marks_filter_all
    MarkFilter.BOOKMARKS -> R.string.marks_filter_bookmarks
    MarkFilter.NOTED -> R.string.marks_filter_noted
}

@StringRes
private fun emptyTextOf(filter: MarkFilter): Int = when (filter) {
    MarkFilter.ALL -> R.string.marks_empty
    MarkFilter.BOOKMARKS -> R.string.marks_empty_bookmarks
    MarkFilter.NOTED -> R.string.marks_empty_noted
}

/**
 * El texto secundario: el del tema al 75 %. Sobre el fondo de cualquiera de los cuatro temas del lector queda por
 * encima del 4,5:1 (el peor, el sepia, en 5,0:1), cosa que `onSurfaceVariant` no garantiza: el esquema del lector no
 * la fija y Material pone la suya.
 */
@Composable
private fun secondaryText(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = SECONDARY_ALPHA)

/** El fondo de una nota: el color del texto al 6 % sobre el de la superficie, un tono del propio tema. */
@Composable
private fun quietFill(): Color =
    MaterialTheme.colorScheme.onSurface.copy(alpha = QUIET_FILL_ALPHA).compositeOver(MaterialTheme.colorScheme.surface)

/** La raya entre filas y el borde de un filtro: el color del texto al 12 %, que vale en cualquier tema. */
@Composable
private fun dividerColor(): Color = MaterialTheme.colorScheme.onSurface.copy(alpha = DIVIDER_ALPHA)

private val BLANKS = Regex("\\s+")
private const val ELLIPSIS = "…"
private const val SECONDARY_ALPHA = 0.75f
private const val QUIET_FILL_ALPHA = 0.06f
private const val DIVIDER_ALPHA = 0.12f
private const val SELECTED_FILL_ALPHA = 0.12f

/** Las líneas de cita que se enseñan de una marca: un subrayado de una página entera no se come la lista. 🟦 */
private const val QUOTE_MAX_LINES = 4

/** El tamaño mínimo de un control (docs/07 §10). */
private val TOUCH_TARGET = 48.dp
private val BAR_WIDTH = 5.dp
private val BAR_RADIUS = 3.dp
private val NOTE_RADIUS = 8.dp
private val QUOTE_SIZE = 16.sp
private val QUOTE_LINE_HEIGHT = 1.45.em
private val OVERLINE_SPACING = 0.04.em
private val ACTION_PADDING = PaddingValues(horizontal = 8.dp)
