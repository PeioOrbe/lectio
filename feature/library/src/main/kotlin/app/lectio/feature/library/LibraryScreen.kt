package app.lectio.feature.library

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.icons.LineIcons

/**
 * La biblioteca en el móvil (docs/05 §6, capa E de la fase 11, la maqueta «Biblioteca en lista», al estilo ReadEra):
 * la barra con la búsqueda y «Filtrar», las cuatro pestañas —«Libros», «Autores», «Series» y «Corpus»— y «Añadir».
 * En «Libros», los estantes con su cuenta, el aviso de la carpeta vigilada y una fila por libro con su portada, su
 * lugar y cuándo se leyó; en «Corpus», los textos con los que se mide.
 *
 * Sin estado (docs/02 §3.1): recibe el estado y devuelve intents. Ningún WPM (CLAUDE.md, regla 2): la lista dice
 * dónde va cada libro, un sitio y no un resultado, y el corpus da la comprensión de la primera lectura sin velocidad.
 * Los vacíos van dentro de su pestaña, que siguen a la vista (G674): recién instalada la app no hay libros y el corpus
 * tiene que poder abrirse.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    Scaffold(
        topBar = { LibraryTopBar(state, onIntent) },
        floatingActionButton = { if (state.tab != LibraryTab.CORPUS) AddButton(onIntent) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (state.searchOpen) SearchField(state.filters.query, onIntent)
            LibraryTabRow(state.tab, onIntent)
            if (!state.loading) {
                // Una lista por pestaña y por grupo: cada una empieza arriba y no hereda lo rodado en otra.
                key(state.tab, state.group?.key) {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = LIST_BOTTOM),
                    ) {
                        state.notice?.let { notice -> item(key = "notice") { NoticeCard(notice, onIntent) } }
                        when (state.tab) {
                            LibraryTab.BOOKS -> booksTab(state, onIntent)
                            LibraryTab.AUTHORS, LibraryTab.SERIES -> groupsTab(state, onIntent)
                            LibraryTab.CORPUS -> corpusTab(state, onIntent)
                        }
                    }
                }
            }
        }
        LibrarySheets(state, onIntent)
    }
}

/**
 * La barra (la maqueta): «Atrás», el título, la búsqueda —que se despliega bajo la barra, docs/07 §8, G662— y
 * «Filtrar». El icono de filtrar va en teja mientras hay un género o una dificultad elegidos.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryTopBar(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    val filtering = state.filters.genres.isNotEmpty() || state.filters.difficulty != null
    TopAppBar(
        // Una línea: la barra de Material 3 no crece, y con la letra grande un título de varias líneas se cortaría.
        title = { Text(stringResource(I18nR.string.nav_library), maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            IconButton(onClick = { onIntent(LibraryIntent.Back) }) {
                Icon(LineIcons.back, contentDescription = stringResource(I18nR.string.common_back))
            }
        },
        actions = {
            IconButton(onClick = { onIntent(LibraryIntent.ToggleSearch) }) {
                if (state.searchOpen) {
                    Icon(LineIcons.close, contentDescription = stringResource(R.string.library_search_close))
                } else {
                    Icon(LineIcons.search, contentDescription = stringResource(R.string.library_search_open))
                }
            }
            IconButton(onClick = { onIntent(LibraryIntent.OpenFilters) }) {
                Icon(
                    LineIcons.filter,
                    contentDescription = stringResource(
                        if (filtering) R.string.library_filter_active else R.string.library_filter,
                    ),
                    tint = if (filtering) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

/** El campo de búsqueda bajo la barra, con el foco al abrirse; la equis lo vacía sin cerrarlo. */
@Composable
private fun SearchField(
    query: String,
    onIntent: (LibraryIntent) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    OutlinedTextField(
        value = query,
        onValueChange = { onIntent(LibraryIntent.QueryChanged(it)) },
        placeholder = { Text(stringResource(R.string.library_search)) },
        leadingIcon = { Icon(LineIcons.search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onIntent(LibraryIntent.QueryChanged("")) }) {
                    Icon(LineIcons.close, contentDescription = stringResource(R.string.library_search_clear))
                }
            }
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .focusRequester(focus),
    )
}

/** Las cuatro pestañas, desplazables para que con la letra grande no se corten (G672). */
@Composable
private fun LibraryTabRow(
    selected: LibraryTab,
    onIntent: (LibraryIntent) -> Unit,
) {
    val tabs = LibraryTab.entries
    PrimaryScrollableTabRow(
        selectedTabIndex = tabs.indexOf(selected),
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.primary,
        edgePadding = TAB_EDGE,
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onIntent(LibraryIntent.SelectTab(tab)) },
                text = {
                    Text(stringResource(tabLabel(tab)), fontWeight = if (tab == selected) FontWeight.Bold else null)
                },
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@StringRes
internal fun tabLabel(tab: LibraryTab): Int = when (tab) {
    LibraryTab.BOOKS -> R.string.library_tab_books
    LibraryTab.AUTHORS -> R.string.library_tab_authors
    LibraryTab.SERIES -> R.string.library_tab_series
    LibraryTab.CORPUS -> R.string.library_tab_corpus
}

/** «Añadir» (la maqueta): importar un archivo, pegar un texto o vigilar una carpeta. */
@Composable
private fun AddButton(onIntent: (LibraryIntent) -> Unit) {
    ExtendedFloatingActionButton(
        onClick = { onIntent(LibraryIntent.ShowAddOptions) },
        icon = { Icon(LineIcons.plus, contentDescription = null) },
        text = { Text(stringResource(R.string.library_add), fontWeight = FontWeight.Bold) },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    )
}

/** Lo que salió mal al pedir algo, con su frase y «Cerrar». */
@Composable
private fun NoticeCard(
    notice: LibraryNotice,
    onIntent: (LibraryIntent) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(noticeText(notice)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onIntent(LibraryIntent.DismissNotice) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET),
            ) { Text(stringResource(I18nR.string.common_close)) }
        }
    }
}

@StringRes
private fun noticeText(notice: LibraryNotice): Int = when (notice) {
    LibraryNotice.FOLDER_REFUSED -> R.string.library_folder_refused
    LibraryNotice.FOLDER_FAILED -> R.string.library_folder_failed
    LibraryNotice.NO_FOLDER_PICKER -> R.string.library_folder_no_picker
    LibraryNotice.WATCHED_NOT_SAVED -> R.string.library_watched_not_saved
}

/**
 * Un vacío dentro de su pestaña (G674): la frase y, si hay algo que hacer, cómo. Sin libros, las tres maneras de
 * empezar; con filtros, quitarlos.
 */
internal fun LazyListScope.emptyItem(
    empty: LibraryEmpty,
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    item(key = "empty") { EmptyMessage(empty, state, onIntent) }
}

@Composable
private fun EmptyMessage(
    empty: LibraryEmpty,
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(emptyText(empty, state), style = MaterialTheme.typography.bodyLarge)
        when (empty) {
            LibraryEmpty.NO_BOOKS -> {
                EmptyAction(R.string.library_import_file) { onIntent(LibraryIntent.ImportFile) }
                EmptyAction(R.string.library_paste_text) { onIntent(LibraryIntent.PasteText) }
                EmptyAction(R.string.library_watch_folder) { onIntent(LibraryIntent.ChooseFolder) }
            }
            LibraryEmpty.NO_MATCHES -> EmptyAction(R.string.library_filters_clear) {
                onIntent(LibraryIntent.ClearFilters)
            }
            LibraryEmpty.EMPTY_SHELF, LibraryEmpty.NO_AUTHORS, LibraryEmpty.NO_SERIES -> Unit
        }
    }
}

@Composable
private fun emptyText(
    empty: LibraryEmpty,
    state: LibraryUiState,
): String = when (empty) {
    LibraryEmpty.NO_BOOKS -> stringResource(R.string.library_empty)
    LibraryEmpty.EMPTY_SHELF -> stringResource(
        R.string.library_empty_shelf,
        stringResource(state.shelf?.let(::shelfName) ?: R.string.library_shelf_all),
    )
    LibraryEmpty.NO_AUTHORS -> stringResource(R.string.library_no_authors)
    LibraryEmpty.NO_SERIES -> stringResource(R.string.library_no_series_any)
    LibraryEmpty.NO_MATCHES -> stringResource(
        when (state.tab) {
            LibraryTab.BOOKS -> R.string.library_no_matches_books
            LibraryTab.AUTHORS -> R.string.library_no_matches_authors
            LibraryTab.SERIES -> R.string.library_no_matches_series
            LibraryTab.CORPUS -> R.string.library_no_matches_corpus
        },
    )
}

@Composable
private fun EmptyAction(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET),
    ) { Text(stringResource(label)) }
}

/** El tamaño mínimo de un control (docs/07 §10). */
internal val TOUCH_TARGET = 48.dp

/** Lo que se deja bajo la lista para que «Añadir» no tape la última fila. */
private val LIST_BOTTOM = 96.dp
private val TAB_EDGE = 12.dp

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun LibraryScreenPreview() {
    LectioTheme(dynamicColor = false) {
        LibraryScreen(state = LibrarySamples.books(), onIntent = {})
    }
}

@Preview(name = "corpus", locale = "es", showBackground = true)
@Composable
private fun LibraryCorpusPreview() {
    LectioTheme(dynamicColor = false) {
        LibraryScreen(state = LibrarySamples.corpus(), onIntent = {})
    }
}

@Preview(name = "vacía", locale = "es", showBackground = true)
@Composable
private fun LibraryEmptyPreview() {
    LectioTheme(dynamicColor = false) {
        LibraryScreen(state = LibrarySamples.empty(), onIntent = {})
    }
}
