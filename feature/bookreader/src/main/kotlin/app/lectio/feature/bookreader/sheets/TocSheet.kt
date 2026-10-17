package app.lectio.feature.bookreader.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.domain.BookChapter
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.bars.ComfortChrome
import app.lectio.feature.bookreader.bars.TOUCH_TARGET
import app.lectio.feature.bookreader.bars.comfortChrome

/**
 * El índice del lector cómodo (§5 y ajuste 8): los capítulos del libro en una hoja desde abajo, en el tema de la
 * página. Sin estado.
 *
 * - El capítulo [current] (su `index`) va marcado con una franja del acento, en negrita y con «Estás aquí»; los
 *   leídos enteros ([read], por `index`) dicen «Leído».
 * - Tocar un capítulo es un salto (G581): [onPick] con él, y quien lo recibe aterriza en su primera página.
 * - Un capítulo con preguntas **listas** —las de [quizzes], por su `segmentId`, con su número— lleva «Preguntas (N)»
 *   a la derecha, que es su entrada al cuestionario del capítulo ([onQuiz]): así se llega a ellas aunque la página
 *   «Fin del capítulo» no saliera en el momento (G632). Quien lo llena solo pone los capítulos con
 *   `unavailable == null`, nunca los de `visible`; uno con 0 no se enseña.
 *
 * Un capítulo sin título se nombra como en el cuestionario del libro: «Antes del primer título» si tiene segmento,
 * «El texto entero» si es el único de un texto sin capítulos ([chapterTitle]).
 *
 * Al abrirse se coloca cerca del capítulo actual. En la tableta, la hoja no pasa de 560 dp de ancho.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TocSheet(
    chapters: List<BookChapter>,
    current: Int,
    read: Set<Int>,
    quizzes: Map<String, Int>,
    onPick: (BookChapter) -> Unit,
    onQuiz: (BookChapter) -> Unit,
    onDismiss: () -> Unit,
) {
    val chrome = comfortChrome()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = SHEET_MAX_WIDTH,
        containerColor = chrome.sheet,
        contentColor = chrome.content,
        dragHandle = { BottomSheetDefaults.DragHandle(color = chrome.outline) },
    ) {
        TocSheetContent(chapters, current, read, quizzes, onPick, onQuiz)
    }
}

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal, que Robolectric dibuja
 * fuera de la raíz.
 */
@Composable
internal fun TocSheetContent(
    chapters: List<BookChapter>,
    current: Int,
    read: Set<Int>,
    quizzes: Map<String, Int>,
    onPick: (BookChapter) -> Unit,
    onQuiz: (BookChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = comfortChrome()
    // el capítulo i es la fila i + 1, detrás del título: así arriba queda el de antes del actual, y se ve qué viene
    val list = rememberLazyListState(initialFirstVisibleItemIndex = current.coerceAtLeast(0))
    LazyColumn(state = list, modifier = modifier.fillMaxWidth()) {
        item {
            Text(
                stringResource(R.string.bookreader_toc_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
        }
        items(chapters, key = { it.index }) { chapter ->
            ChapterRow(
                chapter = chapter,
                current = chapter.index == current,
                read = chapter.index in read,
                questions = chapter.segmentId?.let { quizzes[it] }?.takeIf { it > 0 },
                chrome = chrome,
                onPick = { onPick(chapter) },
                onQuiz = { onQuiz(chapter) },
            )
            HorizontalDivider(color = chrome.outline)
        }
    }
}

/** Una fila del índice: el capítulo, que se toca entero, y a su derecha sus preguntas, si las tiene listas. */
@Composable
private fun ChapterRow(
    chapter: BookChapter,
    current: Boolean,
    read: Boolean,
    questions: Int?,
    chrome: ComfortChrome,
    onPick: () -> Unit,
    onQuiz: () -> Unit,
) {
    val stripe = chrome.accent
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .drawBehind {
                if (current) drawRect(stripe, size = Size(CURRENT_STRIPE.toPx(), size.height))
            },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
            modifier = Modifier
                .weight(1f)
                .heightIn(min = ROW_MIN_HEIGHT)
                .semantics { selected = current }
                .clickable(onClick = onPick)
                .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Text(
                chapterTitle(chapter),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            stateText(current, read)?.let {
                Text(it, color = chrome.muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        if (questions != null) QuizButton(chapter, questions, chrome, onQuiz)
    }
}

/** «Preguntas (N)», en el acento; TalkBack dice qué responde y de qué capítulo. */
@Composable
private fun QuizButton(
    chapter: BookChapter,
    questions: Int,
    chrome: ComfortChrome,
    onClick: () -> Unit,
) {
    val description = pluralStringResource(
        R.plurals.bookreader_toc_quiz_description,
        questions,
        questions,
        chapterTitle(chapter),
    )
    TextButton(
        onClick = onClick,
        colors = ButtonDefaults.textButtonColors(contentColor = chrome.accent),
        modifier = Modifier
            .heightIn(min = TOUCH_TARGET)
            .padding(end = 8.dp),
    ) {
        Text(
            stringResource(R.string.bookreader_toc_quiz, questions),
            fontWeight = FontWeight.Bold,
            modifier = Modifier.clearAndSetSemantics { contentDescription = description },
        )
    }
}

/** «Estás aquí», «Leído», las dos, o nada. */
@Composable
private fun stateText(
    current: Boolean,
    read: Boolean,
): String? = when {
    current && read -> stringResource(R.string.bookreader_toc_current_read)
    current -> stringResource(R.string.bookreader_toc_current)
    read -> stringResource(R.string.bookreader_toc_read)
    else -> null
}

/**
 * El nombre de un capítulo en el lector cómodo: su etiqueta, tal como vino; sin ella, «Antes del primer título» si
 * tiene segmento (lo que va antes del primer título de un libro con capítulos) o «El texto entero» si no lo tiene
 * (el único capítulo de un texto sin capítulos), como en el cuestionario del libro. «Antes del primer título» es la
 * cadena de `:core:i18n` que comparte con la pestaña «Capítulos» de la ficha (G654): el mismo tramo, el mismo nombre.
 */
@Composable
internal fun chapterTitle(chapter: BookChapter): String = when {
    chapter.label.isNotBlank() -> chapter.label
    chapter.segmentId != null -> stringResource(I18nR.string.book_untitled_start)
    else -> stringResource(R.string.bookreader_toc_whole_text)
}

/** El ancho máximo de las hojas del lector cómodo en la tableta (§5). */
internal val SHEET_MAX_WIDTH = 560.dp

/** La franja que marca el capítulo actual. */
private val CURRENT_STRIPE = 4.dp

/** El alto mínimo de una fila del índice: un objetivo táctil holgado para un título de dos renglones. */
private val ROW_MIN_HEIGHT = 56.dp
