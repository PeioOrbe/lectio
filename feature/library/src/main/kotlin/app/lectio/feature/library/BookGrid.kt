package app.lectio.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import app.lectio.core.ui.cover.BookCover
import app.lectio.domain.Shelf

/**
 * La biblioteca en la tableta (G659, las maquetas «Tableta biblioteca y ficha» y «Biblioteca en rejilla»), debajo de
 * la barra y de las pestañas: a la izquierda lo de la pestaña —en «Libros» y en un autor o una serie abiertos, los
 * chips y la rejilla de portadas— con «Añadir» flotante abajo a la derecha; a la derecha, la ficha del libro elegido,
 * con el 42 % del ancho y nunca menos de 360 dp, para que quepan sus dos botones.
 *
 * [detailPane] es la ficha: la pone la ruta, con su propio ViewModel, y la captura con un estado de muestra. Sin libro
 * elegido —«Autores» o «Series» sin grupo abierto, un estante vacío— el panel dice «Elige un libro».
 */
@Composable
internal fun WideLibraryBody(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
    detailPane: (@Composable (Modifier) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val paneWidth = max(maxWidth * PANE_FRACTION, PANE_MIN_WIDTH)
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                if (!state.loading) LeftPane(state, onIntent)
                if (state.tab != LibraryTab.CORPUS) {
                    AddButton(
                        onIntent,
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(16.dp),
                    )
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                Modifier
                    .width(paneWidth)
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.surfaceContainer),
            ) {
                if (state.selectedId != null && detailPane != null) {
                    detailPane(Modifier.fillMaxSize())
                } else {
                    NoSelection()
                }
            }
        }
    }
}

/**
 * Lo de la izquierda: en «Libros» y en un grupo abierto, la rejilla; la lista de autores o de series y el corpus, como
 * en el móvil. Una por pestaña y por grupo: cada una empieza arriba y no hereda lo rodado en otra.
 */
@Composable
private fun LeftPane(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    key(state.tab, state.group?.key) {
        if (state.tab == LibraryTab.BOOKS || state.group != null) {
            BookGrid(state, onIntent)
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = GRID_BOTTOM)) {
                state.notice?.let { notice -> item(key = "notice") { NoticeCard(notice, onIntent) } }
                if (state.tab == LibraryTab.CORPUS) corpusTab(state, onIntent) else groupsTab(state, onIntent)
            }
        }
    }
}

/**
 * Los chips fijos arriba (en «Libros») y la rejilla: el aviso de algo que salió mal, el autor o la serie abiertos con
 * «‹ Autores», el aviso de la carpeta vigilada y una portada por libro; o el vacío que toque (G674).
 */
@Composable
private fun BookGrid(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    val group = state.group
    Column(Modifier.fillMaxSize()) {
        if (group == null && state.chips.isNotEmpty()) ShelfChips(state.chips, onIntent, edge = GRID_EDGE)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(TILE_MIN_WIDTH),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = GRID_EDGE - TILE_PADDING,
                end = GRID_EDGE - TILE_PADDING,
                top = 8.dp,
                bottom = GRID_BOTTOM,
            ),
            horizontalArrangement = Arrangement.spacedBy(TILE_GAP),
            verticalArrangement = Arrangement.spacedBy(TILE_ROW_GAP),
        ) {
            state.notice?.let { notice -> wholeLine("notice") { NoticeCard(notice, onIntent) } }
            if (group != null) {
                wholeLine("group-header") { GroupHeader(state.tab, group, onIntent) }
            } else {
                // a la altura de las portadas, que llevan dentro el margen de su fondo de elegidas
                state.watched?.let { banner ->
                    wholeLine("watched") { WatchedBannerCard(banner, onIntent, edge = TILE_PADDING) }
                }
            }
            val empty = state.empty
            if (empty != null) {
                wholeLine("empty") { EmptyMessage(empty, state, onIntent) }
            } else {
                items(state.books, key = { "book-${it.id}" }) { book ->
                    BookTile(
                        book,
                        selected = book.id == state.selectedId,
                        onClick = { onIntent(LibraryIntent.OpenText(book.id)) },
                    )
                }
            }
        }
    }
}

/** Un elemento que ocupa la fila entera de la rejilla. */
private fun LazyGridScope.wholeLine(
    key: String,
    content: @Composable () -> Unit,
) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }
}

/**
 * Un libro de la rejilla (la maqueta): la portada con la insignia del formato y la barra del lugar o la banda
 * «Leído», el título y dónde va, con lo mismo que dice la fila del móvil (G643). El elegido lleva el fondo de la
 * selección, y TalkBack lo dice.
 */
@Composable
private fun BookTile(
    book: BookRow,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(TILE_RADIUS))
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
            .selectable(selected = selected, onClick = onClick)
            .padding(TILE_PADDING),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        BookCover(
            book.cover,
            Modifier.fillMaxWidth(),
            format = stringResource(book.format),
            progress = book.percent?.let { it / PERCENT },
            finished = book.shelf == Shelf.READ,
        )
        Text(
            book.title,
            style = MaterialTheme.typography.titleSmall,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 1.2.em,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        WhereText(
            book.where,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** El panel sin libro elegido. */
@Composable
private fun NoSelection() {
    Box(
        Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.library_pick_book),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

/** G659 🟦: la ficha al lado se lleva esta parte del ancho, y nunca menos de [PANE_MIN_WIDTH]. */
private const val PANE_FRACTION = 0.42f
private val PANE_MIN_WIDTH = 360.dp

/** G659 🟦: el ancho mínimo de una columna de la rejilla; caben tantas como permita el ancho. */
private val TILE_MIN_WIDTH = 140.dp

/** El margen de los lados de la rejilla y de sus chips (la maqueta). */
private val GRID_EDGE = 24.dp

/**
 * El fondo del elegido sobresale esto de la portada, y los huecos se descuentan de él: entre portadas quedan los 20 dp
 * de la maqueta a lo ancho y 24 a lo alto.
 */
private val TILE_PADDING = 6.dp
private val TILE_GAP = 8.dp
private val TILE_ROW_GAP = 12.dp
private val TILE_RADIUS = 10.dp

/** Lo que se deja bajo la rejilla para que «Añadir» no tape la última fila. */
private val GRID_BOTTOM = 96.dp

private const val PERCENT = 100f
