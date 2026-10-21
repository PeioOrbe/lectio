package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.text.genreLabel

/** Las hojas de la biblioteca: «Añadir», «Filtrar» y los nuevos de la carpeta vigilada. Una a la vez. */
@Composable
internal fun LibrarySheets(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    when {
        state.addOptionsOpen -> AddSheet(state.folder, onIntent)
        state.filtersOpen -> FilterSheet(state.filters, onIntent)
        state.watchedSheet != null -> WatchedSheet(state.watchedSheet, onIntent)
    }
}

/**
 * «Añadir»: importar un archivo, pegar un texto o vigilar una carpeta (§3.4). Con carpeta, cambiarla o dejar de
 * vigilarla. La carpeta se elige con el selector del sistema y solo se lee: Lectio no pide permiso de almacenamiento.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddSheet(
    folder: FolderChoice,
    onIntent: (LibraryIntent) -> Unit,
) {
    LibrarySheet(onDismiss = { onIntent(LibraryIntent.HideAddOptions) }) {
        SheetTitle(R.string.library_add_title)
        SheetButton(stringResource(R.string.library_import_file)) { onIntent(LibraryIntent.ImportFile) }
        SheetButton(stringResource(R.string.library_paste_text)) { onIntent(LibraryIntent.PasteText) }
        when (folder) {
            FolderChoice.None -> SheetButton(stringResource(R.string.library_watch_folder)) {
                onIntent(LibraryIntent.ChooseFolder)
            }
            is FolderChoice.Watching -> {
                val change = folder.folder?.let { stringResource(R.string.library_watch_change, it) }
                    ?: stringResource(R.string.library_watch_change_unnamed)
                SheetButton(change) { onIntent(LibraryIntent.ChooseFolder) }
                SheetButton(stringResource(R.string.library_watch_forget)) { onIntent(LibraryIntent.ForgetFolder) }
            }
        }
        Text(
            stringResource(R.string.library_watch_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * «Filtrar» (G662): los géneros, varios a la vez, y un tramo de dificultad, la escala propia de la app. Sin orden:
 * docs/05 §6 lo descartó. Los estantes no están aquí: son los chips.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    filters: LibraryFilters,
    onIntent: (LibraryIntent) -> Unit,
) {
    LibrarySheet(onDismiss = { onIntent(LibraryIntent.CloseFilters) }) {
        SheetTitle(R.string.library_filter)
        Text(stringResource(R.string.library_filters_genres), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextGenre.entries.forEach { genre ->
                SheetChip(stringResource(genreLabel(genre)), genre in filters.genres) {
                    onIntent(LibraryIntent.ToggleGenre(genre))
                }
            }
        }
        Text(stringResource(R.string.library_filters_difficulty), style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DifficultyBand.entries.forEach { band ->
                SheetChip(stringResource(band.label), filters.difficulty == band) {
                    onIntent(LibraryIntent.SelectDifficulty(band))
                }
            }
        }
        if (filters.genres.isNotEmpty() || filters.difficulty != null) {
            TextButton(
                onClick = { onIntent(LibraryIntent.ClearFilters) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET),
            ) { Text(stringResource(R.string.library_filters_clear)) }
        }
    }
}

/**
 * Los nuevos de la carpeta vigilada (§3.4): cada uno con su insignia, «Importar» —pasa por la revisión de siempre y
 * se da por visto al guardarlo (G649)— y «Descartar»; abajo, «Descartar todos», en una escritura (G651).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WatchedSheet(
    rows: List<WatchedRow>,
    onIntent: (LibraryIntent) -> Unit,
) {
    LibrarySheet(onDismiss = { onIntent(LibraryIntent.HideWatched) }) {
        SheetTitle(R.string.library_watched_sheet_title)
        if (rows.isEmpty()) {
            Text(stringResource(R.string.library_watched_none), style = MaterialTheme.typography.bodyMedium)
        } else {
            Text(
                stringResource(R.string.library_watched_sheet_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // Una carpeta recién elegida puede traer decenas: la lista rueda dentro de la hoja.
            LazyColumn(Modifier.heightIn(max = WATCHED_LIST_MAX)) {
                items(rows, key = { it.documentId }) { row -> WatchedRowItem(row, onIntent) }
            }
            OutlinedButton(
                onClick = { onIntent(LibraryIntent.DismissAllWatched) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET),
            ) { Text(stringResource(R.string.library_watched_dismiss_all)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WatchedRowItem(
    row: WatchedRow,
    onIntent: (LibraryIntent) -> Unit,
) {
    Column {
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            row.format?.let { format ->
                Text(
                    format,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(4.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            Text(row.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Row {
                TextButton(
                    onClick = { onIntent(LibraryIntent.DismissWatched(row.documentId)) },
                    modifier = Modifier.heightIn(min = TOUCH_TARGET),
                ) { Text(stringResource(R.string.library_watched_dismiss)) }
                TextButton(
                    onClick = { onIntent(LibraryIntent.ImportWatched(row)) },
                    modifier = Modifier.heightIn(min = TOUCH_TARGET),
                ) { Text(stringResource(R.string.library_watched_import), fontWeight = FontWeight.Bold) }
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** Una hoja de la biblioteca: abierta del todo, con su contenido en columna. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibrarySheet(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }
}

@Composable
private fun SheetTitle(@StringRes title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun SheetButton(
    label: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET),
    ) { Text(label) }
}

/** Un filtro. La altura mínima es la del dedo, no la del chip de Material (docs/07 §10). */
@Composable
private fun SheetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.heightIn(min = TOUCH_TARGET),
    )
}

/** Lo más que ocupa la lista de nuevos antes de rodar dentro de la hoja. */
private val WATCHED_LIST_MAX = 360.dp
