package app.lectio.feature.library

import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.cover.CoverArt
import app.lectio.core.ui.text.genreLabel
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * La biblioteca (docs/05 §6): la lista de textos con su portada generada, la búsqueda por título y
 * autor (docs/10 §72a) y los filtros por género, dificultad y «sin terminar». «Tiene preguntas»
 * llega con la fase 3, cuando haya preguntas que tener.
 *
 * Sin estado: recibe el estado y devuelve intents (docs/02 §3.1). Ningún WPM: aquí no hay ninguna
 * medida de comprensión que lo acompañe (CLAUDE.md, regla 2).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                // Una línea: la barra de Material 3 no crece, y con la letra grande del sistema un
                // título de varias líneas se corta por la mitad en lugar de acabar en puntos.
                title = {
                    Text(
                        stringResource(I18nR.string.nav_library),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(LibraryIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
                actions = {
                    TextButton(onClick = { onIntent(LibraryIntent.ToggleFilters) }) {
                        Text(
                            stringResource(
                                if (state.filtersExpanded) {
                                    R.string.library_filters_hide
                                } else {
                                    R.string.library_filters_show
                                },
                            ),
                        )
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(onClick = { onIntent(LibraryIntent.ShowAddOptions) }) {
                Text(stringResource(R.string.library_add))
            }
        },
    ) { padding ->
        // Búsqueda, filtros y lista en la misma LazyColumn: si el panel de filtros fuera hermano de
        // la lista en un Column, se comería la altura y con el tamaño de letra grande del sistema
        // —que hay que respetar fuera del lector, docs/07 §10— dejaría «Quitar los filtros», que es
        // la única salida de «Ningún texto coincide», fuera de la pantalla y sin nada que rodar.
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "search") { SearchField(state.filters.query, onIntent) }
            if (state.filtersExpanded) {
                item(key = "filters") { FilterPanel(state.filters, onIntent) }
            }
            when {
                state.empty -> item(key = "empty") { EmptyLibrary(onIntent) }
                state.noMatches -> item(key = "no-matches") { NoMatches(onIntent) }
                else -> items(state.items, key = { it.id }) { item ->
                    TextCard(item, onClick = { onIntent(LibraryIntent.OpenText(item.id)) })
                }
            }
        }
        if (state.addOptionsOpen) {
            AddOptionsSheet(onIntent)
        }
    }
}

@Composable
private fun SearchField(
    query: String,
    onIntent: (LibraryIntent) -> Unit,
) {
    OutlinedTextField(
        value = query,
        onValueChange = { onIntent(LibraryIntent.QueryChanged(it)) },
        label = { Text(stringResource(R.string.library_search)) },
        singleLine = true,
        trailingIcon = {
            if (query.isNotEmpty()) {
                val clear = stringResource(R.string.library_search_clear)
                IconButton(onClick = { onIntent(LibraryIntent.QueryChanged("")) }) {
                    Text(
                        stringResource(R.string.library_glyph_clear),
                        modifier = Modifier.semantics { contentDescription = clear },
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Los filtros, plegados por defecto para que la lista se vea entera al entrar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterPanel(
    filters: LibraryFilters,
    onIntent: (LibraryIntent) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.library_filters_genres), style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextGenre.entries.forEach { genre ->
                Chip(
                    label = stringResource(genreLabel(genre)),
                    selected = genre in filters.genres,
                    onClick = { onIntent(LibraryIntent.ToggleGenre(genre)) },
                )
            }
        }
        Text(stringResource(R.string.library_filters_difficulty), style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DifficultyBand.entries.forEach { band ->
                Chip(
                    label = stringResource(band.label),
                    selected = filters.difficulty == band,
                    onClick = { onIntent(LibraryIntent.SelectDifficulty(band)) },
                )
            }
        }
        // En su propia fila: no es una dificultad, y bajo la etiqueta «Dificultad» lo parecería.
        Chip(
            label = stringResource(R.string.library_filter_unfinished),
            selected = filters.unfinishedOnly,
            onClick = { onIntent(LibraryIntent.ToggleUnfinished) },
        )
        if (filters.active) {
            TextButton(onClick = { onIntent(LibraryIntent.ClearFilters) }) {
                Text(stringResource(R.string.library_filters_clear))
            }
        }
    }
}

/** Un filtro. La altura mínima es la del dedo, no la del chip de Material (docs/07 §10). */
@Composable
private fun Chip(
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

@Composable
private fun TextCard(
    item: LibraryItem,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Cover(item.title)
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                item.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                Text(
                    stringResource(item.genre),
                    style = MaterialTheme.typography.labelMedium,
                )
                DifficultyBar(item.difficulty, stringResource(item.difficultyLabel))
                Text(
                    progressLabel(item),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(lastReadLabel(item.lastRead), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/**
 * La portada generada (docs/05 §6): color del hash del título e inicial encima. El par de colores
 * sale del tema, donde el color de encima ya contrasta con su fondo.
 */
@Composable
private fun Cover(title: String) {
    val colors = coverColors()
    val (background, onBackground) = colors[CoverArt.indexOf(title, colors.size)]
    val description = stringResource(R.string.library_cover, title)
    Column(
        Modifier
            .size(width = COVER_WIDTH, height = COVER_HEIGHT)
            .clip(MaterialTheme.shapes.small)
            .background(background)
            .semantics { contentDescription = description },
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            CoverArt.initialOf(title),
            color = onBackground,
            style = MaterialTheme.typography.titleLarge,
        )
    }
}

/** Los pares (fondo, encima) de Material 3: el contraste entre los dos lo garantiza el tema. */
@Composable
private fun coverColors(): List<Pair<Color, Color>> = with(MaterialTheme.colorScheme) {
    listOf(
        primaryContainer to onPrimaryContainer,
        secondaryContainer to onSecondaryContainer,
        tertiaryContainer to onTertiaryContainer,
        surfaceVariant to onSurfaceVariant,
    )
}

/** La dificultad compuesta como barra (docs/04 §5.3); para TalkBack, su etiqueta. */
@Composable
internal fun DifficultyBar(
    difficulty: Float,
    label: String,
) {
    val description = stringResource(R.string.library_difficulty, label)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LinearProgressIndicator(
            progress = { difficulty },
            modifier = Modifier
                .weight(1f)
                .clearAndSetSemantics { contentDescription = description },
        )
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

/**
 * El progreso por trozos (docs/10 §68d); un texto de la fase 1 todavía no tiene ninguno.
 *
 * Un texto que se leyó entero antes de que existieran los trozos lo dice con esas palabras: «0 de N
 * trozos» de un texto leído no es verdad, y «Sin trocear todavía» tampoco cuenta lo que pasó. En
 * cuanto tiene algún trozo leído, la cuenta informa de más y es la que se enseña.
 */
@Composable
private fun progressLabel(item: LibraryItem): String = when {
    item.finished -> stringResource(R.string.library_finished)
    item.readWholeBeforeChunks && item.chunksRead == 0 -> stringResource(R.string.library_read_before_chunks)
    item.chunkCount == 0 -> stringResource(R.string.library_no_chunks)
    // Concuerda con el total: un texto corto es un solo trozo, y «0 de 1 trozos» no está escrito
    // en ningún idioma (docs/07 §10 pide la pluralización correcta).
    else -> pluralStringResource(R.plurals.library_progress, item.chunkCount, item.chunksRead, item.chunkCount)
}

@Composable
private fun lastReadLabel(lastRead: LastRead?): String = when (lastRead) {
    null -> stringResource(R.string.library_never_read)
    LastRead.Today -> stringResource(R.string.library_last_read_today)
    is LastRead.DaysAgo -> pluralStringResource(R.plurals.library_last_read_days, lastRead.days, lastRead.days)
    // La fecha se formatea con el idioma de la app, no con el de la JVM: son el mismo en el móvil,
    // pero el segundo no lo elige el usuario.
    is LastRead.OnDate -> stringResource(
        R.string.library_last_read_date,
        lastRead.date().format(
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(LocalContext.current.resources.configuration.locales[0]),
        ),
    )
}

/** Biblioteca vacía: el mensaje y las dos maneras de empezar (docs/05 §1). */
@Composable
private fun EmptyLibrary(onIntent: (LibraryIntent) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.library_empty), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(
            onClick = { onIntent(LibraryIntent.ImportFile) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.library_import_file)) }
        OutlinedButton(
            onClick = { onIntent(LibraryIntent.PasteText) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.library_paste_text)) }
    }
}

/** Hay textos, pero ninguno pasa el filtro: lo que falta es quitar filtros. */
@Composable
private fun NoMatches(onIntent: (LibraryIntent) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.library_no_matches), style = MaterialTheme.typography.bodyLarge)
        OutlinedButton(
            onClick = { onIntent(LibraryIntent.ClearFilters) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.library_filters_clear)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddOptionsSheet(onIntent: (LibraryIntent) -> Unit) {
    ModalBottomSheet(
        onDismissRequest = { onIntent(LibraryIntent.HideAddOptions) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.library_add), style = MaterialTheme.typography.titleMedium)
            OutlinedButton(
                onClick = { onIntent(LibraryIntent.ImportFile) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_import_file)) }
            OutlinedButton(
                onClick = { onIntent(LibraryIntent.PasteText) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.library_paste_text)) }
        }
    }
}

/** El tamaño mínimo de un control (docs/07 §10). */
private val TOUCH_TARGET = 48.dp
private val COVER_WIDTH = 48.dp
private val COVER_HEIGHT = 64.dp

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun LibraryScreenPreview() {
    LectioTheme(dynamicColor = false) {
        LibraryScreen(state = LibrarySamples.withTexts(), onIntent = {})
    }
}

@Preview(name = "vacía", locale = "es", showBackground = true)
@Composable
private fun LibraryEmptyPreview() {
    LectioTheme(dynamicColor = false) {
        LibraryScreen(state = LibrarySamples.empty(), onIntent = {})
    }
}
