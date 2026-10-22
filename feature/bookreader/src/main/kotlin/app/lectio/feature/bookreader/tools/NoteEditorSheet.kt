package app.lectio.feature.bookreader.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.feature.bookreader.R

/**
 * La nota de un subrayado (§5 «Herramientas»): la cita arriba, el campo de la nota y «Guardar». Con una nota ya
 * escrita ([note] no null) ofrece también «Quitar la nota».
 *
 * [onSave] recibe la nota que se guarda, o **null para «sin nota»** (`HighlightRecord.note`): guardar el campo en
 * blanco es quitarla, porque una nota vacía no se enseña en ningún sitio y contaría como «con nota» en la lista. Los
 * blancos de los extremos se quitan; lo de dentro, saltos de línea incluidos, se guarda tal cual.
 *
 * El borrador vive en la hoja ([rememberSaveable]); [note] es solo con lo que empieza. Cerrar sin guardar no guarda
 * nada. **Si el sistema mata el proceso con la hoja abierta, el borrador se pierde**: la hoja solo se compone mientras
 * el lector tiene el panel de la nota abierto, y el panel no se guarda por si muere el proceso —lo que el lector
 * guarda es la página, su ancla y la sesión (G634)—, así que al volver no hay hoja que recoja lo escrito. Un cambio de
 * configuración, como girar la pantalla, no lo pierde: el ViewModel sobrevive, y con él el panel abierto.
 */
@Composable
fun NoteEditorSheet(
    quote: String,
    note: String?,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
    onTouched: () -> Unit = {},
) {
    ToolSheet(onDismiss, onTouched) {
        NoteEditorSheetContent(quote, note, onSave, onCancel = onDismiss, autoFocus = true)
    }
}

/** La nota que se guarda de un borrador: sin los blancos de los extremos, y null si no queda nada. */
internal fun noteToSave(draft: String): String? = draft.trim().ifEmpty { null }

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal, que Robolectric dibuja
 * fuera de la raíz. [autoFocus] pone el cursor en el campo al abrirse; las capturas no lo piden, porque el cursor
 * parpadea.
 */
@Composable
internal fun NoteEditorSheetContent(
    quote: String,
    note: String?,
    onSave: (String?) -> Unit,
    onCancel: () -> Unit,
    autoFocus: Boolean = false,
) {
    var draft by rememberSaveable { mutableStateOf(note.orEmpty()) }
    val focus = remember { FocusRequester() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(if (note == null) R.string.tools_note_new else R.string.tools_note_edit),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        BookQuote(quote, maxLines = QUOTE_MAX_LINES)
        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            placeholder = { Text(stringResource(R.string.tools_note_hint)) },
            minLines = NOTE_MIN_LINES,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = NOTE_MAX_HEIGHT)
                .focusRequester(focus),
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (note != null) {
                TextButton(onClick = { onSave(null) }) { Text(stringResource(R.string.tools_note_remove)) }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel) { Text(stringResource(R.string.tools_note_cancel)) }
            Button(onClick = { onSave(noteToSave(draft)) }) { Text(stringResource(R.string.tools_note_save)) }
        }
    }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
}

/** Las líneas de la cita que se enseñan sobre la nota: lo justo para saber qué se anota. 🟦 */
private const val QUOTE_MAX_LINES = 4

/** El campo de la nota empieza con tres líneas y crece hasta [NOTE_MAX_HEIGHT]; de ahí, se desplaza dentro. */
private const val NOTE_MIN_LINES = 3
private val NOTE_MAX_HEIGHT = 240.dp
