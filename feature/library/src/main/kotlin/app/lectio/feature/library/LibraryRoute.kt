package app.lectio.feature.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Entrada de navegación de la biblioteca (docs/02 §3.1): recoge el ViewModel y traduce en navegación los intents que
 * no son estado. **Ningún callback lleva valor por defecto**: uno sin conectar no haría nada y no se notaría.
 *
 * - [onImportWatched]: un nuevo de la carpeta vigilada, a la importación con su `documentId` (G649), que lo da por
 *   visto al guardarlo. En la app es `importWatched`, con `launchSingleTop`.
 * - **La carpeta se elige con el selector del sistema** (`OpenDocumentTree`), lanzado desde aquí; el URI vuelve al
 *   ViewModel en cuanto el selector se cierra, que es cuando la concesión temporal deja tomar el permiso persistente
 *   de lectura. Sin red y sin permiso de almacenamiento (CLAUDE.md, regla 7).
 * - **Atrás** cierra primero el grupo abierto y después la búsqueda, vaciándola, y solo entonces sale (G662); el
 *   «Atrás» de la barra hace lo mismo que el del sistema.
 * - Al volver a primer plano, el ViewModel revisa la carpeta si hace bastante de la última (G673).
 */
@Composable
fun LibraryRoute(
    onOpenText: (textId: String) -> Unit,
    onImportFile: () -> Unit,
    onImportWatched: (uri: String, documentId: String) -> Unit,
    onPasteText: () -> Unit,
    onBack: () -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let { viewModel.onIntent(LibraryIntent.FolderChosen(it.toString())) }
    }
    val back = {
        when {
            state.group != null -> viewModel.onIntent(LibraryIntent.CloseGroup)
            state.searchOpen -> viewModel.onIntent(LibraryIntent.ToggleSearch)
            else -> onBack()
        }
    }
    BackHandler(enabled = state.group != null || state.searchOpen) { back() }
    LibraryScreen(state) { intent ->
        viewModel.onIntent(intent)
        when (intent) {
            is LibraryIntent.OpenText -> onOpenText(intent.textId)
            LibraryIntent.ImportFile -> onImportFile()
            LibraryIntent.PasteText -> onPasteText()
            is LibraryIntent.ImportWatched -> onImportWatched(intent.row.uri, intent.row.documentId)
            LibraryIntent.ChooseFolder -> try {
                folderPicker.launch(null)
            } catch (ignored: ActivityNotFoundException) {
                viewModel.onIntent(LibraryIntent.FolderPickerMissing)
            }
            LibraryIntent.Back -> back()
            else -> Unit
        }
    }
}
