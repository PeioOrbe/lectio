package app.lectio.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la biblioteca (docs/02 §3.1): recoge el ViewModel y traduce en
 * navegación los intents que no son estado.
 */
@Composable
fun LibraryRoute(
    onOpenText: (textId: String) -> Unit,
    onImportFile: () -> Unit,
    onPasteText: () -> Unit,
    onBack: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LibraryScreen(state) { intent ->
        viewModel.onIntent(intent)
        when (intent) {
            is LibraryIntent.OpenText -> onOpenText(intent.textId)
            LibraryIntent.ImportFile -> onImportFile()
            LibraryIntent.PasteText -> onPasteText()
            LibraryIntent.Back -> onBack()
            else -> Unit
        }
    }
}
