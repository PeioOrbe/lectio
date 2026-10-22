package app.lectio.feature.bookreader.tools

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.domain.BookChapter
import app.lectio.domain.BookSearch
import app.lectio.domain.SearchHit
import app.lectio.feature.bookreader.R

/**
 * La búsqueda en el libro (G611): un campo, cuántos aciertos hay y una fila por acierto con su capítulo y un
 * recorte del texto con la coincidencia en negrita. Tocar uno es [onPick], que para el lector es un **salto**
 * (G581): aterriza en la página de su primera palabra y no cuenta lo saltado como leído.
 *
 * **Presenta lo que le pasan**: buscar no es cosa suya. Cada cambio del campo va a [onQuery], y el ViewModel busca
 * con [BookSearch] —sin mayúsculas ni tildes, y la ñ como n, que es lo que el campo explica debajo— tras un
 * `debounce` de Flow, fuera del hilo principal; [hits] llega cuando termina, con la consulta que los dio
 * ([searchedFor]). Mientras tanto se ven los aciertos de la consulta anterior, como en cualquier búsqueda que va
 * escribiendo, pero **no se dice cuántos hay** de lo que se escribe: «Buscando…» hasta que esa consulta se ha buscado
 * ([searchStatusOf]), y no «Ningún resultado» de algo que todavía no se buscó.
 *
 * [query] es con lo que se abre (lo seleccionado, si se llegó desde la barra de la selección); el campo es de la
 * hoja ([rememberSaveable]), para que escribir no dependa de la vuelta por el ViewModel. Abierta sin nada, pone el
 * cursor en el campo.
 */
@Composable
fun SearchSheet(
    query: String,
    hits: List<SearchHit>,
    searchedFor: String?,
    chapters: List<BookChapter>,
    onQuery: (String) -> Unit,
    onPick: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
    onTouched: () -> Unit = {},
) {
    ToolSheet(onDismiss, onTouched) {
        SearchSheetContent(query, hits, searchedFor, chapters, onQuery, onPick, autoFocus = query.isBlank())
    }
}

/** Lo que dice la búsqueda de cuántos aciertos hay ([searchStatusOf]). */
internal enum class SearchStatus {
    /** Nada: el campo está vacío. */
    NOTHING,

    /** «Buscando…»: lo que hay en el campo todavía no se ha buscado. */
    SEARCHING,

    /** «Ningún resultado para «x»». */
    NONE,

    /** «Los N primeros resultados: puede haber más», en el tope de [BookSearch]. */
    CAPPED,

    /** «N resultados». */
    HITS,
}

/**
 * Lo que se dice de los aciertos con [text] en el campo: [hits] son los de la consulta [searchedFor], así que si no es
 * [text] todavía no se sabe nada de él —ni que no tenga ninguno ni que tenga los de antes—.
 */
internal fun searchStatusOf(
    text: String,
    hits: List<SearchHit>,
    searchedFor: String?,
): SearchStatus = when {
    text.isBlank() -> SearchStatus.NOTHING
    searchedFor != text -> SearchStatus.SEARCHING
    hits.isEmpty() -> SearchStatus.NONE
    hits.size >= BookSearch.DEFAULT_LIMIT -> SearchStatus.CAPPED
    else -> SearchStatus.HITS
}

/**
 * El recorte de [hit] con la coincidencia en negrita. [SearchHit.match] es el tramo dentro del recorte; se acota a
 * él por si un recorte y su tramo no casaran, que sería un fallo de quien lo hizo y no debe tumbar la hoja.
 */
internal fun snippetOf(hit: SearchHit): AnnotatedString = buildAnnotatedString {
    append(hit.snippet)
    val start = hit.match.first.coerceIn(0, hit.snippet.length)
    val end = (hit.match.last + 1).coerceIn(start, hit.snippet.length)
    if (end > start) addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
}

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal. [autoFocus] pone el
 * cursor en el campo al abrirse; las capturas no lo piden, porque el cursor parpadea.
 */
@Composable
internal fun SearchSheetContent(
    query: String,
    hits: List<SearchHit>,
    searchedFor: String?,
    chapters: List<BookChapter>,
    onQuery: (String) -> Unit,
    onPick: (SearchHit) -> Unit,
    autoFocus: Boolean = false,
) {
    var text by rememberSaveable { mutableStateOf(query) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val labels = remember(chapters) { chapters.associate { it.index to it.label } }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.tools_search_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onQuery(it)
            },
            singleLine = true,
            placeholder = { Text(stringResource(R.string.tools_search_hint)) },
            supportingText = { Text(stringResource(R.string.tools_search_folding)) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus),
        )
        SearchStatusLine(text, hits, searchedFor)
        LazyColumn(Modifier.fillMaxWidth()) {
            items(hits, key = { it.start }) { hit ->
                HitRow(hit, labels[hit.chapter].orEmpty(), onPick)
                HorizontalDivider(color = dividerColor())
            }
        }
    }
    if (autoFocus) LaunchedEffect(Unit) { focus.requestFocus() }
}

/**
 * Cuántos aciertos hay ([searchStatusOf]): nada con el campo vacío; «Buscando…» mientras lo escrito no se ha buscado;
 * «Ningún resultado para «x»» si no hay; y, si se llegó al tope de [BookSearch], que puede haber más, porque no se
 * sabe.
 */
@Composable
private fun SearchStatusLine(
    text: String,
    hits: List<SearchHit>,
    searchedFor: String?,
) {
    val status = when (searchStatusOf(text, hits, searchedFor)) {
        SearchStatus.NOTHING -> return
        SearchStatus.SEARCHING -> stringResource(R.string.tools_search_searching)
        SearchStatus.NONE -> stringResource(R.string.tools_search_none, text.trim())
        SearchStatus.CAPPED -> stringResource(R.string.tools_search_capped, hits.size)
        SearchStatus.HITS -> pluralStringResource(R.plurals.tools_search_hits, hits.size, hits.size)
    }
    Text(status, style = MaterialTheme.typography.bodyMedium, color = secondaryText())
}

/** Un acierto: su capítulo, si tiene título, y el recorte con la coincidencia en negrita, en la letra del libro. */
@Composable
private fun HitRow(
    hit: SearchHit,
    chapterLabel: String,
    onPick: (SearchHit) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = stringResource(R.string.tools_search_open)) { onPick(hit) }
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (chapterLabel.isNotBlank()) {
            Text(
                chapterLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = secondaryText(),
                maxLines = 1,
            )
        }
        Text(snippetOf(hit), fontFamily = LiterataFontFamily, style = MaterialTheme.typography.bodyLarge)
    }
}
