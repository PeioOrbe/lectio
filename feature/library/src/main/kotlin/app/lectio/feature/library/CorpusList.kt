package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lectio.core.model.GenreFamily
import app.lectio.core.ui.text.genreLabel
import app.lectio.domain.ReadingReservation

/**
 * «Corpus» (G647, la maqueta «El corpus aparte»): los textos con los que se mide, por género y título, con una barra
 * del color de su familia de género. Cada uno dice si está sin leer, empezado o leído —con la comprensión de su
 * primera lectura, o «sin medir»—, y un reservado dice para qué medida y no ofrece «Medir» (regla 8, G668).
 *
 * «Medir» y la fila abren la ficha, que es la que decide qué se puede leer (G647, G669): son dos toques a propósito.
 * «Medir» sale solo en un texto sin empezar; en uno empezado o leído ya no queda ninguna primera lectura que medir, y
 * el mismo botón dice «Ver». Ningún curado se abre en páginas ni se lee de corrido desde aquí.
 */
internal fun LazyListScope.corpusTab(
    state: LibraryUiState,
    onIntent: (LibraryIntent) -> Unit,
) {
    item(key = "corpus-intro") {
        Text(
            stringResource(R.string.library_corpus_intro),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 10.dp),
        )
    }
    val empty = state.empty
    if (empty != null) {
        emptyItem(empty, state, onIntent)
    } else {
        items(state.corpus, key = { "corpus-${it.id}" }) { row ->
            CorpusRowItem(row, onOpen = { onIntent(LibraryIntent.OpenText(row.id)) })
        }
    }
}

@Composable
private fun CorpusRowItem(
    row: CorpusRow,
    onOpen: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen)
                .height(IntrinsicSize.Min)
                .heightIn(min = CORPUS_ROW_HEIGHT)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .padding(vertical = 2.dp)
                    .fillMaxHeight()
                    .width(TONE_WIDTH)
                    .background(familyTone(GenreFamily.of(row.genre)), RoundedCornerShape(TONE_WIDTH / 2)),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(row.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                Text(
                    metaText(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when (val state = row.state) {
                is CorpusRowState.Reserved -> Text(
                    stringResource(reservedFor(state.reservation)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = RESERVED_WIDTH),
                )
                CorpusRowState.Unread -> CorpusButton(R.string.library_corpus_measure, onOpen)
                // empezado o leído: su primera lectura ya no está por hacer, y el botón no dice «Medir»
                CorpusRowState.Started, is CorpusRowState.Read -> CorpusButton(R.string.library_corpus_open, onOpen)
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}

/** «Medir» o «Ver» ([label]), en teja con borde: abre la ficha del texto, que propone qué medir si queda algo. */
@Composable
private fun CorpusButton(
    @StringRes label: Int,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        border = BorderStroke(MEASURE_BORDER, MaterialTheme.colorScheme.primary),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
        contentPadding = ButtonDefaults.TextButtonContentPadding,
    ) {
        Text(stringResource(label), fontWeight = FontWeight.Bold)
    }
}

/** «Divulgación · sin leer», «… · leído · comprensión 83 %», «… · leído · comprensión sin medir», «… · reservado». */
@Composable
private fun metaText(row: CorpusRow): String {
    val genre = stringResource(genreLabel(row.genre))
    val state = when (val state = row.state) {
        CorpusRowState.Unread -> stringResource(R.string.library_corpus_unread)
        CorpusRowState.Started -> stringResource(R.string.library_corpus_started)
        is CorpusRowState.Read -> stringResource(R.string.library_corpus_read, scoreText(state.score))
        is CorpusRowState.Reserved -> stringResource(R.string.library_corpus_reserved)
    }
    return stringResource(R.string.library_corpus_meta, genre, state)
}

@StringRes
private fun reservedFor(reservation: ReadingReservation): Int = when (reservation) {
    ReadingReservation.BASELINE -> R.string.library_corpus_for_baseline
    ReadingReservation.TRANSFER -> R.string.library_corpus_for_transfer
    ReadingReservation.UNKNOWN -> R.string.library_corpus_for_unknown
}

/**
 * El tono de la barra de una familia de género (la maqueta). Es un adorno: el género va escrito al lado, así que no
 * necesita el contraste de un texto. Los mismos en el tema oscuro, que son tonos medios.
 */
private fun familyTone(family: GenreFamily): Color = when (family) {
    GenreFamily.NARRATIVE -> NARRATIVE_TONE
    GenreFamily.INFORMATIVE -> INFORMATIVE_TONE
    GenreFamily.ARGUMENTATIVE -> ARGUMENTATIVE_TONE
    GenreFamily.SPECIALIZED -> SPECIALIZED_TONE
}

private val NARRATIVE_TONE = Color(0xFFB98A6A)
private val INFORMATIVE_TONE = Color(0xFF7E8FA6)
private val ARGUMENTATIVE_TONE = Color(0xFF8C8577)
private val SPECIALIZED_TONE = Color(0xFF9AA27E)

private val CORPUS_ROW_HEIGHT = 64.dp
private val TONE_WIDTH = 6.dp
private val RESERVED_WIDTH = 96.dp
private val MEASURE_BORDER = 1.5.dp
