package app.lectio.feature.importer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * A4 en vertical: el hueco de cada miniatura, dibujada o no, para que la rejilla no salte al llegar
 * los dibujos; una página apaisada cabe dentro, más pequeña.
 */
private const val PAGE_ASPECT = 0.707f

/** Una página que no se importa se ve apagada, no desaparece. */
private const val UNSELECTED_ALPHA = 0.35f

/**
 * El selector de páginas de docs/05 §5: todo el documento por defecto, o un rango escrito
 * (`12-18, 25, 40-`), y debajo las miniaturas de `PdfRenderer` en una rejilla perezosa que se
 * dibujan al aparecer. Tocar una miniatura la marca o desmarca y reescribe el campo.
 */
@Composable
internal fun PagesContent(
    selection: PageSelectionUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 96.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fullWidth("options") { RangeOptions(selection, onIntent) }
        if (selection.thumbnailsAvailable) {
            fullWidth("hint") {
                Text(
                    stringResource(R.string.import_pages_thumbnails_hint),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(count = selection.pageCount, key = { it }) { page ->
                PageThumbnail(page, selection.isSelected(page), selection.thumbnails[page], onIntent)
            }
        } else {
            fullWidth("no-thumbnails") {
                Text(
                    stringResource(R.string.import_pages_no_thumbnails),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

private fun LazyGridScope.fullWidth(
    key: String,
    content: @Composable () -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun RangeOptions(
    selection: PageSelectionUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val locale = uiLocale()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.import_pages_title), style = MaterialTheme.typography.titleMedium)
        RadioRow(
            text = stringResource(R.string.import_pages_whole, formatCount(selection.pageCount, locale)),
            selected = selection.wholeDocument,
            onClick = { onIntent(ImportFileIntent.WholeDocument) },
        )
        RadioRow(
            text = stringResource(R.string.import_pages_specific),
            selected = !selection.wholeDocument,
            onClick = { onIntent(ImportFileIntent.SpecificPages) },
        )
        OutlinedTextField(
            value = selection.rangeText,
            onValueChange = { onIntent(ImportFileIntent.RangeChanged(it)) },
            label = { Text(stringResource(R.string.import_pages_field)) },
            singleLine = true,
            isError = !selection.wholeDocument && selection.error != null,
            supportingText = {
                val error = selection.error
                Text(
                    if (!selection.wholeDocument && error != null) {
                        rangeErrorText(error)
                    } else {
                        stringResource(R.string.import_pages_help)
                    },
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun rangeErrorText(error: RangeError): String = when (error) {
    RangeError.Empty -> stringResource(R.string.import_pages_error_empty)
    is RangeError.Syntax -> stringResource(R.string.import_pages_error_syntax, error.item)
    // se propone el rango al derecho: de «18-12», «12-18»
    is RangeError.Reversed -> stringResource(R.string.import_pages_error_reversed, error.item, error.to, error.from)
    is RangeError.OutOfRange -> if (error.page == 0) {
        stringResource(R.string.import_pages_error_zero, error.item)
    } else {
        stringResource(R.string.import_pages_error_out_of_range, error.item, error.page, error.pageCount)
    }
}

@Composable
private fun RadioRow(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
    }
}

/**
 * Una página: se pide al aparecer si no está dibujada (la rejilla es perezosa) y se marca o desmarca
 * entera al tocarla, con su casilla.
 */
@Composable
private fun PageThumbnail(
    page: Int,
    selected: Boolean,
    bitmap: ImageBitmap?,
    onIntent: (ImportFileIntent) -> Unit,
) {
    if (bitmap == null) LaunchedEffect(page) { onIntent(ImportFileIntent.ThumbnailNeeded(page)) }
    val label = stringResource(R.string.import_pages_thumbnail, page + 1)
    val frame = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val number = formatCount(page + 1, uiLocale())
    Column(
        modifier = Modifier
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = {
                onIntent(ImportFileIntent.TogglePage(page))
            })
            .semantics(mergeDescendants = true) { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(PAGE_ASPECT)
                .border(
                    width = if (selected) 3.dp else 1.dp,
                    color = frame,
                )
                .padding(if (selected) 3.dp else 1.dp)
                .background(if (bitmap != null) Color.White else MaterialTheme.colorScheme.surfaceVariant)
                .alpha(if (selected) 1f else UNSELECTED_ALPHA),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(8.dp))
            Text(number, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
internal fun PagesBottomBar(
    selection: PageSelectionUi,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val locale = uiLocale()
    Surface(tonalElevation = 3.dp) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (selection.canContinue) {
                Text(
                    pluralStringResource(
                        R.plurals.import_pages_count,
                        selection.selectedCount,
                        formatCount(selection.selectedCount, locale),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(
                onClick = { onIntent(ImportFileIntent.ExtractPages) },
                enabled = selection.canContinue,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.import_pages_continue))
            }
        }
    }
}
