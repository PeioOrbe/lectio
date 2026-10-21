package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.icons.LineIcons
import app.lectio.core.ui.text.genreLabel

/*
 * Lo que la ficha abre encima de sí misma (G652): el menú ⋮ —el género, las notas al pie, la bibliografía y
 * quitarla de la biblioteca—, el selector de género, el diálogo de quitar y las hojas de notas y de bibliografía.
 * Las hojas y el diálogo son los de antes de la capa E; lo que cambia es que se llega a ellos desde el menú.
 */

/**
 * El menú ⋮ de la ficha: «Cambiar el género» siempre (docs/10 §71b), «Notas al pie (N)» y «Bibliografía (N)» si se
 * apartó algo al importar (§63b, §64b) y «Quitar de la biblioteca» si se puede (un curado no se quita). Abierto o
 * cerrado es estado de la pantalla y no del ViewModel: no hay nada que recordar si se gira el móvil.
 */
@Composable
internal fun DetailMenu(
    content: TextDetailContent,
    onIntent: (TextDetailIntent) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val choose = { intent: TextDetailIntent ->
        open = false
        onIntent(intent)
    }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(LineIcons.more, contentDescription = stringResource(R.string.library_detail_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuEntry(stringResource(R.string.library_detail_genre_change)) { choose(TextDetailIntent.OpenGenrePicker) }
            if (content.noteCount > 0) {
                MenuEntry(stringResource(R.string.library_notes, content.noteCount)) {
                    choose(TextDetailIntent.OpenNotes)
                }
            }
            if (content.bibliographyCount > 0) {
                MenuEntry(stringResource(R.string.library_bibliography, content.bibliographyCount)) {
                    choose(TextDetailIntent.OpenBibliography)
                }
            }
            if (content.header.removable) {
                MenuEntry(stringResource(R.string.library_remove)) { choose(TextDetailIntent.AskRemove) }
            }
        }
    }
}

@Composable
private fun MenuEntry(
    text: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(text = { Text(text) }, onClick = onClick)
}

/** Lo que el estado tiene abierto encima de la ficha: el selector de género, el diálogo de quitar y las hojas. */
@Composable
internal fun DetailOverlays(
    state: TextDetailUiState,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val content = state.content
    if (state.genrePickerOpen && content != null) {
        GenrePicker(content.header.genre, onIntent)
    }
    if (state.removeAsked && content != null) {
        RemoveDialog(content.header.title, onIntent)
    }
    state.notes?.let { NotesSheet(it, onIntent) }
    state.bibliography?.let { BibliographySheet(it, onIntent) }
}

/** El género se cambia a mano y entonces se guarda como del usuario (docs/10 §71b). */
@Composable
private fun GenrePicker(
    selected: TextGenre,
    onIntent: (TextDetailIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(TextDetailIntent.CloseGenrePicker) },
        title = { Text(stringResource(R.string.library_detail_genre)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TextGenre.entries.forEach { genre ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = SHEET_TOUCH_TARGET)
                            .selectable(
                                selected = genre == selected,
                                onClick = { onIntent(TextDetailIntent.ChangeGenre(genre)) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = genre == selected, onClick = null)
                        Text(stringResource(genreLabel(genre)), Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.CloseGenrePicker) }) {
                Text(stringResource(I18nR.string.common_close))
            }
        },
    )
}

/** Quitar de la biblioteca (docs/03 §2.1): con sesiones se conserva la ficha, sin ellas se borra. */
@Composable
private fun RemoveDialog(
    title: String,
    onIntent: (TextDetailIntent) -> Unit,
) {
    AlertDialog(
        onDismissRequest = { onIntent(TextDetailIntent.CancelRemove) },
        title = { Text(stringResource(R.string.library_remove_title, title)) },
        text = { Text(stringResource(R.string.library_remove_body)) },
        confirmButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.ConfirmRemove) }) {
                Text(stringResource(R.string.library_remove_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(TextDetailIntent.CancelRemove) }) {
                Text(stringResource(R.string.library_remove_cancel))
            }
        },
    )
}

/** Las notas al pie se consultan aquí; no entran en la sesión ni en el recuento (docs/10 §63b). */
@Composable
private fun NotesSheet(
    notes: List<String>,
    onIntent: (TextDetailIntent) -> Unit,
) {
    ApartSheet(
        items = notes,
        title = stringResource(R.string.library_notes, notes.size),
        hint = R.string.library_notes_hint,
        empty = R.string.library_notes_empty,
        close = R.string.library_notes_close,
        onClose = { onIntent(TextDetailIntent.CloseNotes) },
    )
}

/**
 * La bibliografía apartada al importar (docs/10 §64b), en la misma hoja que las notas: el dominio la
 * guarda entrada por entrada, así que se consulta sin apagar el limpiador ni volver a importar.
 */
@Composable
private fun BibliographySheet(
    entries: List<String>,
    onIntent: (TextDetailIntent) -> Unit,
) {
    ApartSheet(
        items = entries,
        title = stringResource(R.string.library_bibliography, entries.size),
        hint = R.string.library_bibliography_hint,
        empty = R.string.library_bibliography_empty,
        close = R.string.library_bibliography_close,
        onClose = { onIntent(TextDetailIntent.CloseBibliography) },
    )
}

/**
 * Lo que se apartó del cuerpo al importar y se consulta aquí: las notas al pie o la bibliografía.
 * Las dos se enseñan igual —título con su cuenta, por qué están aquí, las entradas y cerrar—, así
 * que es una sola hoja con sus cadenas.
 *
 * Va en una `LazyColumn` y no en un `Column`: el contenido de un `ModalBottomSheet` no rueda solo, y
 * un PDF académico deja decenas o cientos de notas (docs/05 §3.8 las aparta todas). Con un `Column`
 * liso, las últimas entradas y el botón de cerrar quedaban fuera de la pantalla.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ApartSheet(
    items: List<String>,
    title: String,
    @StringRes hint: Int,
    @StringRes empty: Int,
    @StringRes close: Int,
    onClose: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "title") { Text(title, style = MaterialTheme.typography.titleMedium) }
            item(key = "hint") {
                Text(stringResource(hint), style = MaterialTheme.typography.bodySmall)
            }
            item(key = "divider") { HorizontalDivider() }
            // El recuento del texto y lo guardado pueden no coincidir —un reimportado, por
            // ejemplo—: se dice, en vez de abrir una hoja vacía sin explicación.
            if (items.isEmpty()) {
                item(key = "empty") {
                    Text(stringResource(empty), style = MaterialTheme.typography.bodyMedium)
                }
            }
            // Sin clave: dos entradas pueden tener el mismo texto y la posición las distingue igual.
            items(items) { entry ->
                Text(entry, style = MaterialTheme.typography.bodyMedium)
            }
            item(key = "close") {
                TextButton(onClick = onClose) { Text(stringResource(close)) }
            }
        }
    }
}

/** El tamaño mínimo de un control (docs/07 §10). */
private val SHEET_TOUCH_TARGET = 48.dp
