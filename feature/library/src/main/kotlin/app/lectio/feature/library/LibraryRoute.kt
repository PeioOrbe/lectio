package app.lectio.feature.library

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.core.ui.layout.isWideWindow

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
 *
 * **En la tableta** (`isWideWindow`, G659), tocar un libro lo elige y no navega: su ficha va al lado, con su propio
 * ViewModel en la entrada de la biblioteca, y sus botones navegan por [onRead], [onReadConventional], [onReadGuided],
 * [onReadPaced], [onReadContinuously], [onReadInPages] y [onOpenBookQuiz], los mismos que la ficha a pantalla
 * completa. Los enlaces de autor y serie de esa ficha cambian de pestaña sin navegar (G661), y «Volver a la
 * biblioteca», tras quitar el libro, vuelve a elegir el primero de lo que se ve. Atrás desde un lector vuelve aquí
 * con el mismo libro elegido: la elección vive en el ViewModel. En el móvil, [onOpenText] abre la ficha.
 */
@Composable
fun LibraryRoute(
    onOpenText: (textId: String) -> Unit,
    onImportFile: () -> Unit,
    onImportWatched: (uri: String, documentId: String) -> Unit,
    onPasteText: () -> Unit,
    onBack: () -> Unit,
    onRead: (textId: String, segmentId: String) -> Unit,
    onReadConventional: (textId: String, segmentId: String) -> Unit,
    onReadGuided: (textId: String, segmentId: String) -> Unit,
    onReadPaced: (textId: String, segmentId: String) -> Unit,
    onReadContinuously: (textId: String) -> Unit,
    onReadInPages: (textId: String, bodyOffset: Int?) -> Unit,
    onOpenBookQuiz: (textId: String) -> Unit,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val wide = isWideWindow()
    LaunchedEffect(viewModel, wide) { viewModel.setWide(wide) }
    LifecycleResumeEffect(viewModel) {
        viewModel.onResumed()
        onPauseOrDispose { }
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        tree?.let { viewModel.onIntent(LibraryIntent.FolderChosen(it.toString())) }
    }
    val detailActions = remember(
        viewModel,
        onRead,
        onReadConventional,
        onReadGuided,
        onReadPaced,
        onReadContinuously,
        onReadInPages,
        onOpenBookQuiz,
    ) {
        TextDetailActions(
            onRead = onRead,
            onReadConventional = onReadConventional,
            onReadGuided = onReadGuided,
            onReadPaced = onReadPaced,
            onReadContinuously = onReadContinuously,
            onReadInPages = onReadInPages,
            onOpenBookQuiz = onOpenBookQuiz,
            onShowAuthor = { author -> viewModel.showGroup(author = author, series = null) },
            onShowSeries = { series -> viewModel.showGroup(author = null, series = series) },
            // fija el libro antes de quitarlo: si no, el panel saltaría al primero y el aviso se iría al instante
            onRemoving = viewModel::select,
            // «Volver a la biblioteca» desde el aviso de quitado: el primero de lo que se ve
            onBack = { viewModel.select(null) },
        )
    }
    val back = { state.backIntent(wide)?.let(viewModel::onIntent) ?: onBack() }
    BackHandler(enabled = state.backIntent(wide) != null) { back() }
    val navigation = LibraryNavigation(
        // en la tableta, abrir un texto lo elige para la ficha al lado, sin navegar (G659)
        onOpenText = { textId -> if (wide) viewModel.select(textId) else onOpenText(textId) },
        onImportFile = onImportFile,
        onImportWatched = onImportWatched,
        onPasteText = onPasteText,
        onChooseFolder = {
            try {
                folderPicker.launch(null)
            } catch (ignored: ActivityNotFoundException) {
                viewModel.onIntent(LibraryIntent.FolderPickerMissing)
            }
        },
        onBack = back,
    )
    LibraryScreen(
        state = state,
        wide = wide,
        onIntent = { intent ->
            viewModel.onIntent(intent)
            navigation.dispatch(intent)
        },
        detailPane = { modifier ->
            state.selectedId?.let { textId ->
                TextDetailHost(
                    textId = textId,
                    actions = detailActions,
                    embedded = true,
                    viewModel = hiltViewModel(key = DETAIL_PANE_KEY),
                    modifier = modifier,
                )
            }
        },
    )
}

/**
 * Lo que atrás cierra antes de salir de la biblioteca (G662): el grupo abierto, después la búsqueda —vaciándola— y,
 * en la tableta, donde el campo está siempre en la barra, lo escrito en él. null: no queda nada y atrás sale.
 */
internal fun LibraryUiState.backIntent(wide: Boolean): LibraryIntent? = when {
    group != null -> LibraryIntent.CloseGroup
    searchOpen -> LibraryIntent.ToggleSearch
    wide && filters.query.isNotEmpty() -> LibraryIntent.QueryChanged("")
    else -> null
}

/** A dónde llevan los intents de la biblioteca que no son estado: la ruta los reparte aquí. */
private class LibraryNavigation(
    val onOpenText: (textId: String) -> Unit,
    val onImportFile: () -> Unit,
    val onImportWatched: (uri: String, documentId: String) -> Unit,
    val onPasteText: () -> Unit,
    val onChooseFolder: () -> Unit,
    val onBack: () -> Unit,
) {
    fun dispatch(intent: LibraryIntent) {
        when (intent) {
            is LibraryIntent.OpenText -> onOpenText(intent.textId)
            LibraryIntent.ImportFile -> onImportFile()
            LibraryIntent.PasteText -> onPasteText()
            is LibraryIntent.ImportWatched -> onImportWatched(intent.row.uri, intent.row.documentId)
            LibraryIntent.ChooseFolder -> onChooseFolder()
            LibraryIntent.Back -> onBack()
            else -> Unit
        }
    }
}

/** La clave del ViewModel de la ficha al lado en la entrada de la biblioteca: uno solo, que cambia de libro. */
private const val DETAIL_PANE_KEY = "detail"
