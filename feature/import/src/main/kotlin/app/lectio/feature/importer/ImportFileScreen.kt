package app.lectio.feature.importer

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR

/**
 * Importar un fichero, sin estado (docs/02 §3.1): cada paso de [ImportStep] es una parte de la
 * pantalla. La revisión (docs/05 §4) tiene su propia barra, con [Empezar →].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportFileScreen(
    state: ImportFileUiState,
    onIntent: (ImportFileIntent) -> Unit,
) {
    val step = state.step
    if (step is ImportStep.Review) {
        ReviewScreen(step.review, onIntent)
        return
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.import_file_title)) },
                navigationIcon = {
                    TextButton(onClick = { onIntent(ImportFileIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
        bottomBar = {
            if (step is ImportStep.Pages) PagesBottomBar(step.selection, onIntent)
        },
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (step) {
                is ImportStep.Picking -> PickingContent(onIntent)
                ImportStep.Opening -> OpeningContent(state.fileName)
                is ImportStep.Password -> {
                    OpeningContent(state.fileName)
                    PasswordDialog(step, onIntent)
                }
                is ImportStep.Pages -> PagesContent(step.selection, onIntent)
                is ImportStep.Extracting -> ExtractingContent(step)
                is ImportStep.Failed -> FailedContent(step, onIntent)
                is ImportStep.Review -> Unit
            }
        }
    }
}

/** Un mensaje centrado con lo que haga falta debajo. */
@Composable
private fun CenteredMessage(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        content()
    }
}

@Composable
private fun PickingContent(onIntent: (ImportFileIntent) -> Unit) {
    CenteredMessage {
        Text(stringResource(R.string.import_picking), textAlign = TextAlign.Center)
        Button(onClick = { onIntent(ImportFileIntent.PickAnother) }) {
            Text(stringResource(R.string.import_pick_file))
        }
    }
}

@Composable
private fun OpeningContent(fileName: String?) {
    CenteredMessage {
        CircularProgressIndicator()
        Text(
            if (fileName == null) {
                stringResource(R.string.import_opening_unnamed)
            } else {
                stringResource(R.string.import_opening, fileName)
            },
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * La contraseña (docs/05 §2.1) solo existe en este campo mientras se escribe y en el ViewModel
 * mientras hace falta para extraer: no se guarda con el estado de la actividad ni en ningún otro
 * sitio. Cada intento vacía el campo.
 */
@Composable
private fun PasswordDialog(
    step: ImportStep.Password,
    onIntent: (ImportFileIntent) -> Unit,
) {
    var password by remember(step.attempt) { mutableStateOf("") }
    val submit = { if (password.isNotEmpty()) onIntent(ImportFileIntent.SubmitPassword(password)) }
    AlertDialog(
        onDismissRequest = { onIntent(ImportFileIntent.Back) },
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.import_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.import_password_body))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.import_password_field)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    isError = step.wrong,
                    supportingText = if (step.wrong) {
                        { Text(stringResource(R.string.import_password_wrong)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = password.isNotEmpty()) {
                Text(stringResource(R.string.import_password_open))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(ImportFileIntent.Back) }) {
                Text(stringResource(R.string.import_cancel))
            }
        },
    )
}

/**
 * Progreso por página en un PDF (docs/05 §2.1: un PDF grande tarda) y por partes en lo demás, que no tiene
 * páginas: los ficheros de un EPUB no son las de ningún lector (B25). Después, la primera revisión.
 */
@Composable
private fun ExtractingContent(step: ImportStep.Extracting) {
    CenteredMessage {
        if (step.cleaning) {
            Text(stringResource(R.string.import_cleaning), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text(stringResource(R.string.import_extracting), style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { if (step.total > 0) step.done.toFloat() / step.total else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            // el plural va con el total: «1 de 1 página», «12 de 52 páginas», «12 de 27 partes»
            val progress = when (step.unit) {
                ExtractionUnit.PAGES -> R.plurals.import_extracting_progress
                ExtractionUnit.PARTS -> R.plurals.import_extracting_progress_parts
            }
            Text(
                pluralStringResource(progress, step.total, step.done, step.total),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/**
 * Lo que impide revisar, y qué hacer. Con [ImportStep.Failed.canChoosePages] el mensaje dice de qué
 * páginas se habla —las elegidas, o las que se miraron para juzgar si está escaneado— y, encima de
 * «Elegir otro fichero», se puede volver al selector del mismo PDF sin perderlo.
 */
@Composable
private fun FailedContent(
    step: ImportStep.Failed,
    onIntent: (ImportFileIntent) -> Unit,
) {
    CenteredMessage {
        Text(
            when (step.problem) {
                ImportProblem.SCANNED -> stringResource(
                    if (step.canChoosePages) R.string.import_problem_scanned_pages else R.string.import_problem_scanned,
                )
                ImportProblem.UNSUPPORTED -> stringResource(R.string.import_problem_unsupported)
                ImportProblem.EMPTY -> stringResource(
                    if (step.canChoosePages) R.string.import_problem_empty_pages else R.string.import_problem_empty,
                )
                ImportProblem.UNREADABLE -> step.reason?.takeIf { it.isNotBlank() }
                    ?.let { stringResource(R.string.import_problem_unreadable, it) }
                    ?: stringResource(R.string.import_problem_unreadable_unknown)
                ImportProblem.DRM -> stringResource(R.string.import_problem_drm)
            },
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        if (step.canChoosePages) {
            Button(onClick = { onIntent(ImportFileIntent.ChoosePagesAgain) }) {
                Text(
                    stringResource(
                        if (step.problem == ImportProblem.SCANNED) {
                            R.string.import_problem_choose_text_pages
                        } else {
                            R.string.import_problem_choose_pages
                        },
                    ),
                )
            }
            OutlinedButton(onClick = { onIntent(ImportFileIntent.PickAnother) }) {
                Text(stringResource(R.string.import_problem_pick_another))
            }
        } else {
            Button(onClick = { onIntent(ImportFileIntent.PickAnother) }) {
                Text(stringResource(R.string.import_problem_pick_another))
            }
        }
        OutlinedButton(onClick = { onIntent(ImportFileIntent.Back) }) {
            Text(stringResource(I18nR.string.common_back))
        }
    }
}

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ExtractingPreview() {
    LectioTheme(dynamicColor = false) {
        ImportFileScreen(ImportFileUiState(step = ImportStep.Extracting(done = 12, total = 52)), onIntent = {})
    }
}

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun ScannedPreview() {
    LectioTheme(dynamicColor = false) {
        ImportFileScreen(ImportFileUiState(step = ImportStep.Failed(ImportProblem.SCANNED)), onIntent = {})
    }
}
