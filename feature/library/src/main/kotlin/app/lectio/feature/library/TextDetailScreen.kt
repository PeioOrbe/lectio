package app.lectio.feature.library

import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.icons.LineIcons
import app.lectio.core.ui.marks.MarkFilter
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.marks.RemoveNotedHighlightDialog
import app.lectio.core.ui.marks.markTone
import app.lectio.core.ui.marks.removalNeedsConfirmation

/**
 * La ficha de un texto (docs/05 §6, capa E de la fase 11, las maquetas «Ficha del libro» y «Ficha pestaña Medir»):
 * la cabecera con su portada, la línea de progreso y, en un texto propio, «Seguir leyendo» (las páginas) y «Entrenar»
 * (el RSVP de corrido), con las cuatro pestañas fijas debajo al rodar —«Capítulos», «Marcas», «Preguntas» y
 * «Medir»—. Un curado no tiene pestañas: enseña lo de «Medir» y sus lecturas; uno reservado, para qué está y sus
 * lecturas, y ninguna manera de leerlo (G653, G668). El género, las notas, la bibliografía y quitarlo van al menú ⋮.
 *
 * Sin estado (docs/02 §3.1): lo que recuerda —el filtro de las marcas, la confirmación de quitar un subrayado con
 * nota y si el menú está abierto— es de la pantalla y no del ViewModel. Ningún WPM: la ficha no enseña ninguno
 * (docs/05 §6), así que ninguno puede quedarse sin su comprensión al lado (CLAUDE.md, regla 2). El lugar en el libro
 * es un sitio, no un resultado, y el cuestionario del libro se cuenta en aciertos, nunca en porcentaje.
 *
 * - [embedded]: dentro de otra pantalla (la biblioteca en la tableta, G659), sin barra propia ni «Atrás»; el menú ⋮
 *   va arriba a la derecha de la cabecera y el fondo es el de quien la pone.
 * - [listState]: el de la lista de la ficha; la captura de «Medir» la abre ya rodada hasta las pestañas.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextDetailScreen(
    state: TextDetailUiState,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
    embedded: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
) {
    val content = state.content
    val headerIndex = detailHeaderIndex(hasError = state.error != null)
    // G657: la barra enseña la miniatura en cuanto la cabecera deja de verse
    val compact by remember(listState, headerIndex) {
        derivedStateOf { listState.firstVisibleItemIndex > headerIndex }
    }
    Scaffold(
        modifier = modifier,
        topBar = { if (!embedded) DetailTopBar(content, compact, onIntent) },
        containerColor = if (embedded) Color.Transparent else MaterialTheme.colorScheme.background,
        contentWindowInsets = if (embedded) WindowInsets(0) else ScaffoldDefaults.contentWindowInsets,
    ) { padding ->
        when {
            state.removedMessage != null -> RemovedNotice(state.removedMessage, onIntent, Modifier.padding(padding))
            state.missing -> Message(R.string.library_detail_missing, Modifier.padding(padding))
            // Si la ficha no se pudo leer se dice: quedarse «cargando» para siempre no informa de nada.
            state.failed -> Message(R.string.library_detail_failed, Modifier.padding(padding))
            content != null -> DetailList(content, state, onIntent, embedded, listState, Modifier.padding(padding))
            else -> Unit // cargando: la ficha aparece entera o no aparece
        }
        DetailOverlays(state, onIntent)
    }
}

/**
 * La barra del móvil: «Atrás» y el menú ⋮; al rodar más allá de la cabecera, también la miniatura, el título y la
 * línea de progreso (G657).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailTopBar(
    content: TextDetailContent?,
    compact: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    TopAppBar(
        title = { if (compact && content != null) CompactTitle(content) },
        navigationIcon = {
            IconButton(onClick = { onIntent(TextDetailIntent.Back) }) {
                Icon(LineIcons.back, contentDescription = stringResource(I18nR.string.common_back))
            }
        },
        actions = { content?.let { DetailMenu(it, onIntent) } },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.background,
            scrolledContainerColor = MaterialTheme.colorScheme.background,
        ),
    )
}

/**
 * La ficha en una lista perezosa: el aviso de un fallo, la cabecera, la línea de progreso con los botones y, debajo,
 * la barra de pestañas fija arriba al rodar con lo de la pestaña elegida; sin pestañas, lo de un curado o un
 * reservado.
 */
@Composable
private fun DetailList(
    content: TextDetailContent,
    state: TextDetailUiState,
    onIntent: (TextDetailIntent) -> Unit,
    embedded: Boolean,
    listState: LazyListState,
    modifier: Modifier = Modifier,
) {
    var markFilter by rememberSaveable { mutableStateOf(MarkFilter.ALL) }
    // el id del subrayado con nota que espera confirmación; un id y no la fila, para que se pueda guardar
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    val canvas = if (embedded) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.background
    val dark = canvas.luminance() < DARK_LUMINANCE
    val marksUi = MarksTabUi(
        filter = markFilter,
        onFilter = { markFilter = it },
        swatch = { markTone(it, dark) },
        // con nota pide confirmación, como la hoja del lector: la nota no se rehace subrayando otra vez
        onRemove = { row ->
            if (row.removalNeedsConfirmation) {
                removing = row.key.id
            } else {
                onIntent(TextDetailIntent.DeleteMark(row.key))
            }
        },
    )
    LazyColumn(modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
        state.error?.let { error -> item(key = "error") { ErrorNotice(error, onIntent) } }
        item(key = "header") { DetailHeader(content, embedded, onIntent) }
        item(key = "top") { DetailTop(content, state.preparing, onIntent) }
        val tabs = content.tabs
        if (tabs.isEmpty()) {
            untabbedItems(content, onIntent)
        } else {
            stickyHeader(key = "tabs") { DetailTabRow(tabs, state.tab, state.marks, canvas, onIntent) }
            when (state.tab) {
                DetailTab.CHAPTERS -> chaptersTab(content.chapters, state.timeInPages, onIntent)
                DetailTab.MARKS -> marksTab(state.marks, marksUi, onIntent)
                DetailTab.QUESTIONS -> questionsTab(state.quiz, onIntent)
                DetailTab.MEASURE -> measureItems(content, onIntent)
            }
        }
    }
    removing?.let { id ->
        RemoveNotedHighlightDialog(
            onConfirm = {
                removing = null
                onIntent(TextDetailIntent.DeleteMark(MarkKey.Highlight(id)))
            },
            onDismiss = { removing = null },
        )
    }
}

/** Dónde va la cabecera en la lista de la ficha: detrás del aviso de un fallo, si lo hay. */
internal fun detailHeaderIndex(hasError: Boolean): Int = if (hasError) 1 else 0

/**
 * Dónde va la barra de pestañas en la lista de la ficha: detrás de la cabecera y de la línea de progreso con los
 * botones. La captura de «Medir» abre la ficha rodada hasta aquí, como su maqueta.
 */
internal fun detailTabsIndex(hasError: Boolean): Int = detailHeaderIndex(hasError) + 2

/**
 * Lo que no salió. Una acción que falla —trocear, quitar, guardar el género, abrir las notas, quitar una marca— se
 * dice y se puede volver a intentar; sin esto, el único aviso era que no pasaba nada.
 */
@Composable
private fun ErrorNotice(
    error: TextDetailError,
    onIntent: (TextDetailIntent) -> Unit,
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
                stringResource(error.message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { onIntent(TextDetailIntent.DismissError) },
                modifier = Modifier.heightIn(min = TOUCH_TARGET_MIN),
            ) { Text(stringResource(I18nR.string.common_close)) }
        }
    }
}

/** Después de quitarlo, la ficha ya no tiene texto que enseñar: dice qué pasó y vuelve. */
@Composable
private fun RemovedNotice(
    @StringRes message: Int,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(message), style = MaterialTheme.typography.bodyLarge)
        Button(
            onClick = { onIntent(TextDetailIntent.Back) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.library_back_to_library)) }
    }
}

@Composable
private fun Message(
    @StringRes text: Int,
    modifier: Modifier = Modifier,
) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 24.dp),
    )
}

/** El tamaño mínimo de un control (docs/07 §10). */
private val TOUCH_TARGET_MIN = 48.dp

/** Por debajo de esta luminancia el fondo es oscuro, y los subrayados van en sus tonos apagados (`markTone`). */
private const val DARK_LUMINANCE = 0.5f

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun TextDetailPreview() {
    LectioTheme(dynamicColor = false) {
        TextDetailScreen(state = DetailSamples.chapters(), onIntent = {})
    }
}

@Preview(name = "medir", locale = "es", showBackground = true)
@Composable
private fun TextDetailMeasurePreview() {
    LectioTheme(dynamicColor = false) {
        TextDetailScreen(state = DetailSamples.measure(), onIntent = {})
    }
}
