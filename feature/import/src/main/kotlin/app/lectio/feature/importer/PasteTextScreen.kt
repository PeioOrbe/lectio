package app.lectio.feature.importer

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.genreLabel

/**
 * Pegar texto (hueco G6): título, texto y género, que se pregunta porque no hay "desconocido". Si el
 * texto llegó compartido desde otra app (docs/05 §2.4), se dice arriba.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasteTextScreen(
    state: PasteTextUiState,
    onIntent: (PasteTextIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(I18nR.string.paste_title)) },
                navigationIcon = {
                    TextButton(onClick = { onIntent(PasteTextIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        PasteForm(state, onIntent, Modifier.padding(padding))
    }
}

@Composable
private fun PasteForm(
    state: PasteTextUiState,
    onIntent: (PasteTextIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = contentSideMargin(16.dp), vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        run {
            if (state.shared) {
                Text(stringResource(R.string.import_paste_shared), style = MaterialTheme.typography.bodyMedium)
            }
            OutlinedTextField(
                value = state.title,
                onValueChange = { onIntent(PasteTextIntent.TitleChanged(it)) },
                label = { Text(stringResource(I18nR.string.paste_field_title)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            GenreSelector(state.genre) { onIntent(PasteTextIntent.GenreChanged(it)) }
            OutlinedTextField(
                value = state.text,
                onValueChange = { onIntent(PasteTextIntent.TextChanged(it)) },
                label = { Text(stringResource(I18nR.string.paste_field_text)) },
                supportingText = {
                    Text(
                        when (state.error) {
                            PasteTextError.EMPTY -> stringResource(I18nR.string.paste_error_empty)
                            PasteTextError.FAILED -> stringResource(I18nR.string.paste_error_failed)
                            null -> pluralStringResource(
                                I18nR.plurals.common_words,
                                state.approxWords,
                                state.approxWords,
                            )
                        },
                    )
                },
                isError = state.error != null,
                // Acotado por arriba: sin tope, el campo crecía con el texto pegado y «Guardar y leer»
                // quedaba muy por debajo del borde, con el arrastre comido por el campo, que se queda el
                // gesto para su propio desplazamiento. Con un tope, el texto rueda dentro del campo y el
                // botón se queda a la vista.
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FIELD_MIN_HEIGHT_DP.dp, max = FIELD_MAX_HEIGHT_DP.dp),
            )
            Button(
                onClick = { onIntent(PasteTextIntent.Save) },
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (state.saving) I18nR.string.paste_saving else I18nR.string.paste_save_and_read))
            }
            Text(
                stringResource(I18nR.string.paste_hint),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GenreSelector(
    selected: TextGenre,
    onSelected: (TextGenre) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = stringResource(genreLabel(selected)),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(I18nR.string.paste_field_genre)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            TextGenre.entries.forEach { genre ->
                DropdownMenuItem(
                    text = { Text(stringResource(genreLabel(genre))) },
                    onClick = {
                        onSelected(genre)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** Lo que el campo del cuerpo ocupa como poco y como mucho: con el tope, el botón queda alcanzable. */
private const val FIELD_MIN_HEIGHT_DP = 240
private const val FIELD_MAX_HEIGHT_DP = 320

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun PasteTextScreenPreview() {
    LectioTheme(dynamicColor = false) {
        PasteTextScreen(PasteTextUiState(title = "Un texto", text = "La casa es grande.", approxWords = 4), onIntent = {
        })
    }
}
