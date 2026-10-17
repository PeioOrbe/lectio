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
 * `debounce` de Flow, fuera del hilo principal; [hits] llega cuando termina. Mientras tanto se ven los aciertos de
 * la consulta anterior, como en cualquier búsqueda que va escribiendo.
 *
 * [query] es con lo que se abre (lo seleccionado, si se llegó desde la barra de la selección); el campo es de la
 * hoja ([rememberSaveable]), para que escribir no dependa de la vuelta por el ViewModel. Abierta sin nada, pone el
 * cursor en el campo.
 */
@Composable
fun SearchSheet(
    query: String,
    hits: List<SearchHit>,
    chapters: List<BookChapter>,
    onQuery: (String) -> Unit,
    onPick: (SearchHit) -> Unit,
    onDismiss: () -> Unit,
) {
    ToolSheet(onDismiss) {
        SearchSheetContent(query, hits, chapters, onQuery, onPick, autoFocus = query.isBlank())
    }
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
        SearchStatus(text, hits)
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
 * Cuántos aciertos hay: nada con el campo vacío; «Ningún resultado para «x»» si no hay; y, si se llegó al tope de
 * [BookSearch], que puede haber más, porque no se sabe.
 */
@Composable
private fun SearchStatus(
    text: String,
    hits: List<SearchHit>,
) {
    if (text.isBlank()) return
    val status = when {
        hits.isEmpty() -> stringResource(R.string.tools_search_none, text.trim())
        hits.size >= BookSearch.DEFAULT_LIMIT -> stringResource(R.string.tools_search_capped, hits.size)
        else -> pluralStringResource(R.plurals.tools_search_hits, hits.size, hits.size)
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
