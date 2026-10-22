package app.lectio.feature.bookreader.sheets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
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
import app.lectio.core.ui.cover.BookCover
import app.lectio.core.ui.cover.CoverUi
import app.lectio.domain.BookChapter
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.bars.ComfortChrome
import app.lectio.feature.bookreader.bars.TOUCH_TARGET
import app.lectio.feature.bookreader.bars.comfortChrome
import kotlinx.coroutines.flow.first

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
 * **La cabecera** (G671): encima de «Índice», la portada del libro ([cover], 64 × 96 dp), su [title] y su [author].
 * Es donde el lector cómodo enseña la portada: no es una página del libro, que cambiaría el modelo de páginas. Sin
 * [cover], no sale.
 *
 * Al abrirse se coloca cerca del capítulo actual ([nearCurrent]): arriba del todo, con la portada, si el capítulo
 * actual cabe así; si no, con el de antes del actual arriba. En la tableta, la hoja no pasa de 560 dp de ancho.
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
    cover: CoverUi?,
    title: String,
    author: String?,
    onTouched: () -> Unit = {},
) {
    val chrome = comfortChrome()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        // cada toque dentro reinicia el plazo de la pantalla encendida, como en la página (G907)
        modifier = Modifier.notifiesTouch(onTouched),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetMaxWidth = SHEET_MAX_WIDTH,
        containerColor = chrome.sheet,
        contentColor = chrome.content,
        dragHandle = { BottomSheetDefaults.DragHandle(color = chrome.outline) },
    ) {
        TocSheetContent(chapters, current, read, quizzes, onPick, onQuiz, cover = cover, title = title, author = author)
    }
}

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede capturar sin abrir una ventana modal, que Robolectric dibuja
 * fuera de la raíz. Sin [cover], sin cabecera: «Índice» arriba, como antes de la portada.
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
    cover: CoverUi? = null,
    title: String = "",
    author: String? = null,
) {
    val chrome = comfortChrome()
    // el capítulo i es la fila i + 1, detrás de «Índice», o la i + 2 si delante va la cabecera con la portada
    val firstChapterRow = if (cover != null) 2 else 1
    val list = rememberLazyListState()
    LaunchedEffect(list) { list.nearCurrent(current.coerceAtLeast(0) + firstChapterRow) }
    LazyColumn(state = list, modifier = modifier.fillMaxWidth()) {
        if (cover != null) item { BookHeader(cover, title, author, chrome) }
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

/**
 * Al abrirse, el índice se queda arriba del todo —la portada y «Índice»— si la fila [row] del capítulo actual cabe
 * entera en lo que se ve; si no, baja hasta tener arriba la de antes del actual, para que se vea qué viene. Se decide
 * tras la primera medida, que es la que dice cuánto cabe: con la letra grande o en la tableta caben otras filas.
 */
private suspend fun LazyListState.nearCurrent(row: Int) {
    val info = snapshotFlow { layoutInfo }.first { it.totalItemsCount > 0 }
    val fits = info.visibleItemsInfo.any { it.index == row && it.offset + it.size <= info.viewportEndOffset }
    if (!fits && row < info.totalItemsCount) scrollToItem(row - 1)
}

/**
 * La cabecera del índice (G671): la portada del libro a la izquierda y, a su lado, el título y el autor. TalkBack la
 * lee de una vez, título y autor; la portada no se lee aparte, porque solo repetiría el título.
 */
@Composable
private fun BookHeader(
    cover: CoverUi,
    title: String,
    author: String?,
    chrome: ComfortChrome,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
    ) {
        BookCover(cover, Modifier.width(COVER_WIDTH))
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                maxLines = HEADER_TITLE_LINES,
                overflow = TextOverflow.Ellipsis,
            )
            author?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it,
                    color = chrome.muted,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = HEADER_AUTHOR_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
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

/** El ancho de la portada de la cabecera (G671): 64 dp, y 96 de alto por su relación 2:3, como la de una fila. */
private val COVER_WIDTH = 64.dp

/** Los renglones del título y del autor en la cabecera, antes de cortarse con «…». */
private const val HEADER_TITLE_LINES = 3
private const val HEADER_AUTHOR_LINES = 2
