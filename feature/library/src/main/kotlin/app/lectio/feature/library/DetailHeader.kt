package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.cover.BookCover
import app.lectio.core.ui.icons.LineIcons
import app.lectio.core.ui.text.BookPlaceLabel
import app.lectio.core.ui.text.bookPlaceText
import app.lectio.core.ui.text.genreLabel
import java.text.NumberFormat

/*
 * La parte de arriba de la ficha (G652, G675, la maqueta «Ficha del libro»): la portada con su pie «autor ·
 * serie», el título, el autor y la serie, «EPUB · 48.300 palabras · 18 capítulos» y «Narrativa · Media»; la línea
 * de progreso con su barra; y en un texto propio los dos botones, «Seguir leyendo» (las páginas) y «Entrenar» (el
 * RSVP de corrido), con su nota. Y la barra compacta del móvil al rodar más allá de la cabecera (G657).
 */

/**
 * La cabecera: la portada a la izquierda (108 dp, 116 en el panel de la tableta) y lo que se sabe del texto a la
 * derecha; debajo, a todo el ancho, las etiquetas 🟦 del género propuesto y de la dificultad compuesta (P2) y el
 * aviso de calidad baja. [embedded]: en el panel no hay barra, y el menú ⋮ va arriba a la derecha.
 */
@Composable
internal fun DetailHeader(
    content: TextDetailContent,
    embedded: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val header = content.header
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                // en el panel no hay barra encima: el margen de arriba lo pone la cabecera (la maqueta de la tableta)
                .padding(
                    start = 20.dp,
                    end = if (embedded) 4.dp else 20.dp,
                    top = if (embedded) 20.dp else 4.dp,
                    bottom = 12.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            BookCover(
                header.cover,
                Modifier.width(if (embedded) PANEL_COVER_WIDTH else COVER_WIDTH),
                describe = true,
                headline = true,
            )
            HeaderFacts(header, links = content.continuous, onIntent, Modifier.weight(1f))
            if (embedded) DetailMenu(content, onIntent)
        }
        HeaderNotes(header, Modifier.padding(horizontal = 20.dp))
    }
}

/**
 * Lo que se sabe del texto, al lado de la portada. Con [links] —un texto propio—, el autor y la serie son enlaces a la
 * biblioteca en ese autor o esa serie (G661). Un curado no está en «Autores» ni en «Series», que son de los libros
 * propios: su autor no lleva a ningún sitio y se escribe como texto.
 */
@Composable
private fun HeaderFacts(
    header: TextHeader,
    links: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(header.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        header.author?.let { author ->
            HeaderLink(
                author,
                MaterialTheme.typography.bodyLarge,
                R.string.library_detail_author_link,
                onClick = { onIntent(TextDetailIntent.ShowAuthor(author)) }.takeIf { links },
            )
        }
        header.series?.let { series ->
            HeaderLink(
                seriesText(series),
                MaterialTheme.typography.bodyMedium,
                R.string.library_detail_series_link,
                onClick = { onIntent(TextDetailIntent.ShowSeries(series.name)) }.takeIf { links },
            )
        }
        Text(
            factsText(header),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        GenreLine(header, onIntent)
    }
}

/**
 * El autor o la serie de la cabecera: con [onClick], un enlace del color de los enlaces, con su área de toque mínima
 * (docs/07 §10) y lo que hace dicho a TalkBack ([action]); sin él, texto.
 */
@Composable
private fun HeaderLink(
    text: String,
    style: TextStyle,
    @StringRes action: Int,
    onClick: (() -> Unit)?,
) {
    if (onClick == null) {
        Text(text, style = style)
        return
    }
    Text(
        text,
        style = style,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable(onClickLabel = stringResource(action), role = Role.Button, onClick = onClick),
    )
}

/**
 * «Narrativa · Media» (G675): el género es el enlace al selector; la dificultad no, porque tocarla y que cambiara el
 * género confundiría.
 */
@Composable
private fun GenreLine(
    header: TextHeader,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(genreLabel(header.genre)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clickable(
                    onClickLabel = stringResource(R.string.library_detail_genre_change),
                    role = Role.Button,
                ) { onIntent(TextDetailIntent.OpenGenrePicker) },
        )
        Text(
            stringResource(R.string.library_detail_difficulty_after, stringResource(header.difficultyLabel)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Las etiquetas 🟦 de la cabecera (P2, docs/00 §3) y el aviso de calidad baja (docs/05 §7). */
@Composable
private fun HeaderNotes(
    header: TextHeader,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth().padding(bottom = NOTES_GAP), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (!header.genreByUser) {
            // El género lo propuso la heurística; hasta que el usuario elija, sigue siendo una
            // propuesta (§71b) y, como tal, una afirmación de la app con su etiqueta (P2, docs/00 §3).
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.library_detail_genre_suggested))
        }
        // La dificultad compuesta es una escala de la app, sin calibrar: lleva su etiqueta 🟦 (P2).
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.difficulty_composite_note))
        header.lowQualityPercent?.let { percent -> LowQualityNotice(percent) }
    }
}

/** «EPUB · 48.300 palabras · 18 capítulos»; sin capítulos con título, sin la última parte. */
@Composable
private fun factsText(header: TextHeader): String {
    val source = stringResource(header.source)
    val words = pluralStringResource(I18nR.plurals.common_words, header.wordCount, header.wordCount)
    if (header.chapterCount == 0) return stringResource(R.string.library_detail_facts, source, words)
    val count = header.chapterCount
    val chapters = pluralStringResource(R.plurals.library_detail_chapter_count, count, count)
    return stringResource(R.string.library_detail_facts_chapters, source, words, chapters)
}

/** «Episodios nacionales · 1», «· 2,5» con la coma del idioma; sin número, el nombre solo. También en la lista. */
@Composable
internal fun seriesText(series: SeriesLabel): String {
    val index = series.index ?: return series.name
    val number = NumberFormat.getNumberInstance(LocalConfiguration.current.locales[0]).format(index)
    return stringResource(R.string.library_detail_series_index, series.name, number)
}

/**
 * La calidad de la extracción cuando baja del umbral (docs/05 §7): la cifra, el aviso —la misma
 * cadena que la revisión de la importación, en :core:i18n— y su etiqueta 🟦, porque la fórmula y sus
 * pesos son una hipótesis de la app sin calibrar (P2, docs/00 §3).
 */
@Composable
private fun LowQualityNotice(percent: Int) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(I18nR.string.quality_extraction, percent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Text(
                stringResource(I18nR.string.quality_extraction_low),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(I18nR.string.quality_extraction_note))
        }
    }
}

/**
 * Lo que va entre la cabecera y las pestañas: la línea de progreso, si hay alguna lectura, y los botones. Un
 * curado o uno reservado no tienen ninguna de las dos cosas: lo suyo va debajo (G653, G668).
 */
@Composable
internal fun DetailTop(
    content: TextDetailContent,
    preparing: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content.progress?.let { ProgressLine(it) }
        DetailActions(content, preparing, onIntent)
    }
}

/**
 * La línea de progreso (G643): el capítulo del lugar —o la página del PDF— y su porcentaje con la barra;
 * «Terminado» con la barra llena; y con trozos leídos detrás del marcador, «9 de 10 trozos leídos» sin barra, porque
 * el porcentaje del marcador sería una posición y no lo leído (P1).
 */
@Composable
private fun ProgressLine(progress: DetailProgress) {
    when (progress) {
        is DetailProgress.At -> BarLine(
            left = placeLeft(progress.place),
            right = stringResource(R.string.library_detail_percent, progress.place.percent),
            fraction = progress.place.percent / FULL,
            description = bookPlaceText(progress.place),
        )
        DetailProgress.Finished -> {
            val finished = stringResource(R.string.library_finished)
            BarLine(finished, stringResource(R.string.library_detail_percent, FULL.toInt()), 1f, finished)
        }
        is DetailProgress.Chunks -> Text(
            pluralStringResource(R.plurals.library_detail_chunks_read, progress.of, progress.read, progress.of),
            style = MaterialTheme.typography.bodyMedium,
        )
        DetailProgress.ReadBeforeChunks -> Text(
            stringResource(R.string.library_read_before_chunks),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** A la izquierda, el capítulo; si no tiene, la página del PDF; si tampoco, nada. */
@Composable
private fun placeLeft(place: BookPlaceLabel): String {
    val page = place.page
    val pages = place.pageCount
    return when {
        place.chapter.isNotBlank() -> place.chapter
        page != null && pages != null -> stringResource(R.string.library_detail_place_page, page, pages)
        else -> ""
    }
}

/** Una línea con su barra: TalkBack la lee entera, como el lugar se dice en el resto de la app. */
@Composable
private fun BarLine(
    left: String,
    right: String,
    fraction: Float,
    description: String,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                left,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(right, style = MaterialTheme.typography.bodyMedium)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .clip(RoundedCornerShape(BAR_HEIGHT / 2))
                .background(MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

/**
 * Los botones de lectura (G652, G663): un texto sin trozos, «Leer», que lo trocea (fase 1); uno propio terminado,
 * «Leer en páginas», que abre en «Fin»; uno propio a medias o sin empezar, «Seguir leyendo» (o «Empezar a leer») y
 * «Entrenar», en un `FlowRow` para que con la letra grande vayan uno debajo del otro (G672), y su nota.
 */
@Composable
private fun DetailActions(
    content: TextDetailContent,
    preparing: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    when {
        content.needsSegments -> Button(
            onClick = { onIntent(TextDetailIntent.ReadWholeText) },
            enabled = !preparing,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = BUTTON_HEIGHT),
        ) { Text(stringResource(R.string.library_read), fontWeight = FontWeight.Bold) }
        // un curado o un reservado: lo que se puede leer va debajo, sin pestañas
        content.tabs.isEmpty() -> Unit
        content.finished -> Button(
            onClick = { onIntent(TextDetailIntent.ReadInPages) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = BUTTON_HEIGHT),
        ) { Text(stringResource(R.string.library_read_in_pages), fontWeight = FontWeight.Bold) }
        else -> ContinueButtons(content.anyReading, onIntent)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContinueButtons(
    anyReading: Boolean,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val pages = if (anyReading) R.string.library_continue_reading else R.string.library_start_reading
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = { onIntent(TextDetailIntent.ReadInPages) },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BUTTON_HEIGHT),
            ) { Text(stringResource(pages), fontWeight = FontWeight.Bold) }
            OutlinedButton(
                onClick = { onIntent(TextDetailIntent.ReadContinuously) },
                border = BorderStroke(TRAIN_BORDER, MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = BUTTON_HEIGHT),
            ) {
                Icon(LineIcons.train, contentDescription = null, modifier = Modifier.size(ICON_SIZE))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.library_detail_train), fontWeight = FontWeight.Bold)
            }
        }
        Text(
            stringResource(
                if (anyReading) R.string.library_detail_buttons_note else R.string.library_detail_buttons_note_start,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * La barra compacta del móvil (G657, la maqueta «Medir»): la miniatura, el título y la línea de progreso en una
 * línea, cuando la cabecera ya no se ve.
 */
@Composable
internal fun CompactTitle(content: TextDetailContent) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // a 40 dp el pie no se leería: la miniatura lleva el título y nada más, como la maqueta
        BookCover(content.header.cover.copy(caption = null), Modifier.width(COMPACT_COVER_WIDTH))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                content.header.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            progressText(content.progress)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** La línea de progreso en una sola frase, para la barra compacta: «Capítulo VII · 38 %». */
@Composable
private fun progressText(progress: DetailProgress?): String? = when (progress) {
    null -> null
    is DetailProgress.At -> bookPlaceText(progress.place)
    DetailProgress.Finished -> stringResource(R.string.library_finished)
    is DetailProgress.Chunks ->
        pluralStringResource(R.plurals.library_detail_chunks_read, progress.of, progress.read, progress.of)
    DetailProgress.ReadBeforeChunks -> stringResource(R.string.library_read_before_chunks)
}

private val COVER_WIDTH = 108.dp
private val PANEL_COVER_WIDTH = 116.dp
private val COMPACT_COVER_WIDTH = 40.dp
private val BAR_HEIGHT = 4.dp
private val BUTTON_HEIGHT = 52.dp
private val TRAIN_BORDER = 1.5.dp
private val ICON_SIZE = 20.dp

/** El 100 % de la barra. */
private const val FULL = 100f

/** El aire entre las etiquetas de la cabecera y la línea de progreso, que si no quedaban pegadas. */
private val NOTES_GAP = 12.dp
