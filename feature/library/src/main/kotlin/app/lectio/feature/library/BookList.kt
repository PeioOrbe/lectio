package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.ui.cover.BookCover
import app.lectio.core.ui.icons.LineIcons
import app.lectio.domain.Shelf
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * «Libros» (la maqueta «Biblioteca en lista»): los chips de los estantes, el aviso de la carpeta vigilada y una fila
 * por libro; o el vacío que toque (G674). Los chips ruedan de lado para que con la letra grande no se corten (G672).
 */
internal fun LazyListScope.booksTab(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    if (state.chips.isNotEmpty()) item(key = "chips") { ShelfChips(state.chips, onIntent) }
    state.watched?.let { banner -> item(key = "watched") { WatchedBannerCard(banner, onIntent) } }
    val empty = state.empty
    if (empty != null) {
        emptyItem(empty, state, onIntent)
    } else {
        bookItems(state.books, onIntent)
    }
}

/** Las filas de unos libros, en «Libros» o dentro de un autor o una serie. */
internal fun LazyListScope.bookItems(
    books: List<BookRow>,
    onIntent: (LibraryIntent) -> Unit,
) {
    items(books, key = { "book-${it.id}" }) { book ->
        BookRowItem(book, onClick = { onIntent(LibraryIntent.OpenText(book.id)) })
    }
}

/**
 * Los estantes (G642): el elegido en tinta, los demás con borde; tocar el elegido enseña todos. [edge] es el margen de
 * los lados: el de la lista del móvil, o el de la rejilla de la tableta (G659).
 */
@Composable
internal fun ShelfChips(
    chips: List<ShelfChip>,
    onIntent: (LibraryIntent) -> Unit,
    edge: Dp = LIST_EDGE,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = edge, end = edge, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        chips.forEach { chip ->
            FilterChip(
                selected = chip.selected,
                onClick = { onIntent(LibraryIntent.SelectShelf(chip.shelf)) },
                label = { Text(chipLabel(chip), style = MaterialTheme.typography.labelLarge) },
                shape = RoundedCornerShape(percent = 50),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    labelColor = MaterialTheme.colorScheme.onSurface,
                    selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = chip.selected,
                    borderColor = MaterialTheme.colorScheme.outline,
                    selectedBorderWidth = 0.dp,
                ),
            )
        }
    }
}

/** «Leyendo · 3» en el móvil; «Leyendo» y «Todos» sin cuenta en la tableta. */
@Composable
private fun chipLabel(chip: ShelfChip): String {
    val name = stringResource(chip.shelf?.let(::shelfName) ?: R.string.library_shelf_all)
    return chip.count?.let { stringResource(R.string.library_shelf_count, name, it) } ?: name
}

/** El nombre de un estante, sin cuenta. */
@StringRes
internal fun shelfName(shelf: Shelf): Int = when (shelf) {
    Shelf.READING -> R.string.library_shelf_reading
    Shelf.TO_READ -> R.string.library_shelf_to_read
    Shelf.READ -> R.string.library_shelf_read
}

/**
 * El aviso de la carpeta vigilada (§3.4), bajo los chips: los nuevos con «Ver», el tope del recorrido si se cortó
 * (G648), o que la carpeta ya no se puede leer con «Elegir». [edge], como en [ShelfChips].
 */
@Composable
internal fun WatchedBannerCard(
    banner: WatchedBanner,
    onIntent: (LibraryIntent) -> Unit,
    edge: Dp = LIST_EDGE,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = edge, vertical = 8.dp),
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 12.dp, end = 4.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(LineIcons.folder, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                bannerTitle(banner)?.let { title ->
                    Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                }
                bannerLines(banner).forEach { line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            when (banner) {
                is WatchedBanner.Fresh -> BannerAction(R.string.library_watched_view) {
                    onIntent(LibraryIntent.ShowWatched)
                }
                WatchedBanner.Lost -> BannerAction(R.string.library_watched_choose_again) {
                    onIntent(LibraryIntent.ChooseFolder)
                }
                is WatchedBanner.Truncated -> Unit
            }
        }
    }
}

@Composable
private fun bannerTitle(banner: WatchedBanner): String? = when (banner) {
    is WatchedBanner.Fresh ->
        pluralStringResource(R.plurals.library_watched_fresh, banner.count, banner.count, banner.folder)
    WatchedBanner.Lost -> stringResource(R.string.library_watched_lost)
    is WatchedBanner.Truncated -> null
}

@Composable
private fun bannerLines(banner: WatchedBanner): List<String> = when (banner) {
    is WatchedBanner.Fresh -> listOfNotNull(
        stringResource(R.string.library_watched_fresh_note),
        stringResource(R.string.library_watched_truncated).takeIf { banner.truncated },
    )
    is WatchedBanner.Truncated -> listOf(stringResource(R.string.library_watched_truncated))
    WatchedBanner.Lost -> listOf(stringResource(R.string.library_watched_lost_note))
}

@Composable
private fun BannerAction(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = TOUCH_TARGET)) {
        Text(stringResource(label), fontWeight = FontWeight.Bold)
    }
}

/**
 * Una fila (§3.3, la maqueta): la portada de 64×96 con la barra del lugar o la banda «Leído», el título, el autor, la
 * serie, la insignia del formato, dónde va y, leyendo, cuándo. TalkBack la lee entera de una vez y la portada no se
 * lee aparte: ya dice el título y el autor.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BookRowItem(
    book: BookRow,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        BookCover(
            book.cover,
            Modifier.width(ROW_COVER_WIDTH),
            progress = book.percent?.let { it / PERCENT },
            finished = book.shelf == Shelf.READ,
        )
        Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                book.title,
                style = MaterialTheme.typography.titleMedium,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 1.25.em,
            )
            book.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            seriesLine(book)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FlowRow(
                Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                FormatBadge(stringResource(book.format))
                WhereText(book.where)
                book.lastRead?.let { lastRead ->
                    Text(
                        whenText(lastRead),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** «Episodios nacionales · 1», «Sin serie» en un EPUB que no la declara, o nada. */
@Composable
private fun seriesLine(book: BookRow): String? = when {
    book.series != null -> seriesText(book.series)
    book.noSeries -> stringResource(R.string.library_no_series)
    else -> null
}

/** La insignia del formato: en mayúsculas pequeñas, con borde. */
@Composable
private fun FormatBadge(format: String) {
    Text(
        format,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = BADGE_SPACING,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

/**
 * Dónde va el libro (G643), en la fila y en la rejilla de la tableta. «Cap. 7 de 18» se lee entero en TalkBack
 * («Capítulo 7 de 18»): la abreviatura es para la vista.
 */
@Composable
internal fun WhereText(
    where: BookWhere,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = Color.Unspecified,
) {
    val spoken = (where as? BookWhere.Chapter)?.let {
        stringResource(R.string.library_where_chapter_spoken, it.number, it.of)
    }
    Text(
        whereText(where),
        style = style,
        color = color,
        modifier = if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier,
    )
}

@Composable
private fun whereText(where: BookWhere): String = when (where) {
    BookWhere.Reading -> stringResource(R.string.library_shelf_reading)
    is BookWhere.Chapter -> stringResource(R.string.library_where_chapter, where.number, where.of)
    is BookWhere.Percent -> stringResource(R.string.library_detail_percent, where.value)
    // Concuerda con el total, como en la ficha: «0 de 1 trozo», «9 de 10 trozos».
    is BookWhere.Chunks -> pluralStringResource(R.plurals.library_progress, where.of, where.read, where.of)
    BookWhere.ReadBeforeChunks -> stringResource(R.string.library_read_before_chunks)
    BookWhere.ToRead -> stringResource(R.string.library_shelf_to_read)
    is BookWhere.Finished -> finishedText(where)
}

/** «Última lectura en sept.», con el año si no es este; sin fecha, «Leído». */
@Composable
private fun finishedText(where: BookWhere.Finished): String {
    val day = where.epochDay ?: return stringResource(R.string.library_where_read)
    val pattern = if (where.sameYear) MONTH else MONTH_YEAR
    val month = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern(pattern, appLocale()))
    return stringResource(R.string.library_where_finished, month)
}

/** «Hoy», «Ayer», «Hace 4 días» o la fecha. */
@Composable
private fun whenText(lastRead: LastRead): String = when (lastRead) {
    LastRead.Today -> stringResource(R.string.library_when_today)
    is LastRead.DaysAgo -> if (lastRead.days == 1) {
        stringResource(R.string.library_when_yesterday)
    } else {
        pluralStringResource(R.plurals.library_when_days, lastRead.days, lastRead.days)
    }
    is LastRead.OnDate -> lastRead.date().format(
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(appLocale()),
    )
}

/**
 * El idioma de la app, no el de la JVM: son el mismo en el móvil, pero el segundo no lo elige el usuario.
 */
@Composable
private fun appLocale(): Locale = LocalContext.current.resources.configuration.locales[0]

private val ROW_COVER_WIDTH = 64.dp

/** El margen de los lados de la lista del móvil. */
private val LIST_EDGE = 16.dp
private const val PERCENT = 100f
private val BADGE_SPACING = 0.04.em

/** El mes abreviado («sept.») y, de otro año, con él («sept. 2025»). */
private const val MONTH = "LLL"
private const val MONTH_YEAR = "LLL y"
