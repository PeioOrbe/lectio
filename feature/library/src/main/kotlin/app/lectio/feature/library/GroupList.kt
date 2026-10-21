package app.lectio.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.core.ui.icons.LineIcons

/**
 * «Autores» y «Series» (G646): la lista de grupos, cada uno con cuántos libros tiene; tocar uno enseña sus libros
 * dentro de la pestaña, de todos los estantes, con «‹ Autores» para volver. Sin grupos, el vacío que toque (G674).
 */
internal fun LazyListScope.groupsTab(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    val group = state.group
    val empty = state.empty
    when {
        group != null -> {
            item(key = "group-header") { GroupHeader(state.tab, group, onIntent) }
            bookItems(state.books, onIntent)
        }
        empty != null -> emptyItem(empty, state, onIntent)
        else -> {
            val rows = if (state.tab == LibraryTab.AUTHORS) state.authors else state.series
            items(rows, key = { "group-${it.group.key}" }) { row ->
                GroupRowItem(row, onClick = { onIntent(LibraryIntent.OpenGroup(row.group)) })
            }
        }
    }
}

/** El grupo abierto: «‹ Autores» para volver a la lista y su nombre; también encima de la rejilla de la tableta. */
@Composable
internal fun GroupHeader(
    tab: LibraryTab,
    group: LibraryGroup,
    onIntent: (LibraryIntent) -> Unit,
) {
    val tabName = stringResource(tabLabel(tab))
    val backTo = stringResource(R.string.library_group_back, tabName)
    Column(Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)) {
        TextButton(
            onClick = { onIntent(LibraryIntent.CloseGroup) },
            modifier = Modifier
                .heightIn(min = TOUCH_TARGET)
                .semantics { contentDescription = backTo },
        ) {
            Icon(LineIcons.back, contentDescription = null)
            Text(tabName, modifier = Modifier.padding(start = 4.dp))
        }
        Text(
            group.name,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 12.dp, top = 4.dp),
        )
    }
}

/** Un autor o una serie: su nombre y «3 libros». */
@Composable
private fun GroupRowItem(
    row: GroupRow,
    onClick: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = GROUP_ROW_HEIGHT)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp, alignment = Alignment.CenterVertically),
        ) {
            Text(row.group.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
            Text(
                pluralStringResource(R.plurals.library_book_count, row.count, row.count),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

private val GROUP_ROW_HEIGHT = 64.dp
