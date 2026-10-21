package app.lectio.feature.library

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.HighlightColor
import app.lectio.core.ui.marks.EmptyMarks
import app.lectio.core.ui.marks.MarkFilter
import app.lectio.core.ui.marks.MarkFilterRow
import app.lectio.core.ui.marks.MarkKey
import app.lectio.core.ui.marks.MarkRow
import app.lectio.core.ui.marks.MarkRowItem
import java.time.Duration

/*
 * Tres de las cuatro pestañas de la ficha (G653): «Capítulos» (G654, G656), «Marcas» (G655) y «Preguntas»
 * (G670). La cuarta, «Medir», está en `DetailMeasure.kt` con lo que enseña un curado. Cada pestaña son ítems de la
 * misma lista perezosa de la ficha, debajo de la barra de pestañas, que se queda fija arriba al rodar.
 */

/**
 * La barra de pestañas (G653, G672): desplazable, para que con la letra grande o en el panel estrecho de la tableta
 * no se corte ninguna. [canvas] es el fondo de la ficha: la barra va fija encima de lo que rueda y no puede ser
 * transparente.
 */
@Composable
internal fun DetailTabRow(
    tabs: List<DetailTab>,
    selected: DetailTab,
    marks: DetailMarks,
    canvas: Color,
    onIntent: (TextDetailIntent) -> Unit,
) {
    PrimaryScrollableTabRow(
        selectedTabIndex = tabs.indexOf(selected).coerceAtLeast(0),
        containerColor = canvas,
        contentColor = MaterialTheme.colorScheme.primary,
        edgePadding = TAB_EDGE,
    ) {
        tabs.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onIntent(TextDetailIntent.SelectTab(tab)) },
                text = { Text(tabLabel(tab, marks), fontWeight = if (tab == selected) FontWeight.Bold else null) },
                selectedContentColor = MaterialTheme.colorScheme.primary,
                unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** «Marcas · 7» con la cuenta leída; sin marcas, o sin poder leerlas, «Marcas» (una cuenta falsa diría de más). */
@Composable
private fun tabLabel(
    tab: DetailTab,
    marks: DetailMarks,
): String = when (tab) {
    DetailTab.CHAPTERS -> stringResource(R.string.library_chapters)
    DetailTab.MARKS -> if (marks.count > 0 && !marks.unreadable) {
        stringResource(R.string.library_detail_tab_marks, marks.count)
    } else {
        stringResource(R.string.library_detail_tab_marks_plain)
    }
    DetailTab.QUESTIONS -> stringResource(R.string.library_detail_tab_questions)
    DetailTab.MEASURE -> stringResource(R.string.library_detail_tab_measure)
}

/**
 * «Capítulos» (G654): una fila por capítulo, con «Leído» o «Estás aquí»; tocarla abre las páginas en su comienzo,
 * que es un salto y no cambia dónde sigues —leer allí lo que no se había leído, sí—, y la nota de debajo lo dice.
 * Sin capítulos con título, lo dice. Al pie, el tiempo leído en páginas (G656), que con cero no sale.
 */
internal fun LazyListScope.chaptersTab(
    chapters: List<ChapterRow>,
    timeInPages: Duration,
    onIntent: (TextDetailIntent) -> Unit,
) {
    if (chapters.isEmpty()) {
        item(key = "chapters-none") { TabNote(R.string.library_chapters_none) }
    } else {
        items(chapters, key = { "chapter-${it.id}" }) { ChapterItem(it, onIntent) }
        item(key = "chapters-note") { TabNote(R.string.library_chapters_note) }
    }
    if (timeInPages > Duration.ZERO) {
        item(key = "pages-time") { PagesTimeCard(timeInPages) }
    }
}

@Composable
private fun ChapterItem(
    row: ChapterRow,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val label = row.label.ifEmpty { stringResource(I18nR.string.book_untitled_start) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = ROW_HEIGHT)
            .clickable(onClickLabel = stringResource(R.string.library_chapter_open)) {
                onIntent(TextDetailIntent.OpenChapter(row.bodyStart))
            }
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            // lo leído en gris, como en la maqueta: lo que queda por delante va en tinta
            color = if (row.state == ChapterState.READ) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier.weight(1f),
        )
        chapterStateText(row.state)?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@StringRes
private fun chapterStateText(state: ChapterState): Int? = when (state) {
    ChapterState.READ -> R.string.library_chapter_read
    ChapterState.HERE -> R.string.library_chapter_here
    ChapterState.NONE -> null
}

/**
 * «Leído en páginas: 3 h 10 min» y que no es una medida (G656). Es tiempo y nunca palabras ni una velocidad
 * (CLAUDE.md, regla 2).
 */
@Composable
private fun PagesTimeCard(time: Duration) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                stringResource(R.string.library_pages_time, durationText(time)),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.library_pages_time_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Hacia abajo: «3 h 10 min», «45 min», «2 h»; por debajo del minuto, «menos de 1 min» (G656). */
@Composable
private fun durationText(time: Duration): String {
    val minutes = time.toMinutes()
    val hours = minutes / MINUTES_PER_HOUR
    val rest = minutes % MINUTES_PER_HOUR
    return when {
        minutes < 1 -> stringResource(R.string.library_duration_under_minute)
        hours == 0L -> stringResource(R.string.library_duration_minutes, rest)
        rest == 0L -> stringResource(R.string.library_duration_hours, hours)
        else -> stringResource(R.string.library_duration_hours_minutes, hours, rest)
    }
}

/**
 * Lo que la pestaña «Marcas» necesita de la pantalla y no del ViewModel: el filtro elegido y cómo cambiarlo (estado
 * de la lista, como en `MarksList`), el color de cada subrayado en el tema de la app y qué hacer al quitar una, que
 * con nota pide confirmación.
 */
internal class MarksTabUi(
    val filter: MarkFilter,
    val onFilter: (MarkFilter) -> Unit,
    val swatch: (HighlightColor) -> Color,
    val onRemove: (MarkRow) -> Unit,
)

/**
 * «Marcas» (G655): los filtros y una fila por marca, las mismas de la hoja del lector, sin editar la nota —se edita
 * en el lector—. Tocar una abre las páginas en ella. Sin cuerpo en el móvil, lo dice y no inventa sitios; mientras
 * las filas no han llegado, nada.
 */
internal fun LazyListScope.marksTab(
    marks: DetailMarks,
    ui: MarksTabUi,
    onIntent: (TextDetailIntent) -> Unit,
) {
    val rows = marks.rows
    when {
        marks.unreadable -> item(key = "marks-unreadable") { TabNote(R.string.library_marks_unreadable) }
        marks.bodyMissing -> item(key = "marks-body-missing") { TabNote(R.string.library_marks_body_missing) }
        rows == null -> Unit
        rows.isEmpty() -> item(key = "marks-empty") {
            EmptyMarks(I18nR.string.marks_empty, I18nR.string.marks_empty_hint)
        }
        else -> markRows(rows, ui, onIntent)
    }
}

private fun LazyListScope.markRows(
    rows: List<MarkRow>,
    ui: MarksTabUi,
    onIntent: (TextDetailIntent) -> Unit,
) {
    item(key = "marks-filter") { MarkFilterRow(rows, ui.filter, ui.onFilter) }
    val shown = rows.filter(ui.filter::admits)
    if (shown.isEmpty()) {
        item(key = "marks-none") { EmptyMarks(emptyTextOf(ui.filter), hint = null) }
    }
    items(shown, key = ::markKeyOf) { row ->
        MarkRowItem(
            row = row,
            swatch = ui.swatch,
            onOpen = { onIntent(TextDetailIntent.OpenMark(it)) },
            onEditNote = {},
            onRemove = { ui.onRemove(row) },
            editable = false,
        )
    }
}

/** La clave de una fila en la lista de la ficha: una cadena, que se puede guardar, y distinta de las demás. */
private fun markKeyOf(row: MarkRow): String = when (val key = row.key) {
    is MarkKey.Bookmark -> "mark-b-${key.id}"
    is MarkKey.Highlight -> "mark-h-${key.id}"
}

/** Lo que dice un filtro que no deja ninguna, como la hoja del lector. */
@StringRes
private fun emptyTextOf(filter: MarkFilter): Int = when (filter) {
    MarkFilter.ALL -> I18nR.string.marks_empty
    MarkFilter.BOOKMARKS -> I18nR.string.marks_empty_bookmarks
    MarkFilter.NOTED -> I18nR.string.marks_empty_noted
}

/**
 * «Preguntas» (G670): la tarjeta del cuestionario del libro, como antes; sin tarjeta, por qué —la función apagada
 * sin nada que enseñar, un texto que no va al modelo, o que la oferta no se pudo leer, que no es lo mismo que no
 * haber preguntas—.
 */
internal fun LazyListScope.questionsTab(
    quiz: QuizTab,
    onIntent: (TextDetailIntent) -> Unit,
) {
    when (quiz) {
        QuizTab.Loading -> Unit
        is QuizTab.Card -> item(key = "book-quiz") {
            BookQuizCard(quiz.card, onIntent, Modifier.padding(horizontal = 20.dp, vertical = 16.dp))
        }
        QuizTab.Off -> item(key = "questions-off") { TabNote(R.string.library_questions_off) }
        QuizTab.NotEligible -> item(key = "questions-not-eligible") { TabNote(R.string.library_questions_not_eligible) }
        QuizTab.Unreadable -> item(key = "questions-unreadable") { TabNote(R.string.library_questions_unreadable) }
    }
}

/** Una frase de una pestaña, en gris y con el margen de la ficha. */
@Composable
internal fun TabNote(@StringRes text: Int) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
    )
}

private const val MINUTES_PER_HOUR = 60L
private val ROW_HEIGHT = 48.dp
private val TAB_EDGE = 12.dp
