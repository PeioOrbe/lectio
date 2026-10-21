package app.lectio.feature.bookreader.bars

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.domain.BookChapter
import app.lectio.feature.bookreader.R
import app.lectio.feature.bookreader.sheets.chapterTitle
import kotlin.math.roundToInt

/**
 * La barra de abajo del lector cómodo (§5, G607 y G608), que sale y se va con la de arriba. Sin estado, salvo la
 * posición del dedo mientras se arrastra el deslizador.
 *
 * - Arriba, «Quedan N páginas del capítulo» —o «Última página del capítulo» si [pagesLeft] es 0— y, a la derecha,
 *   «quedan aprox. N min del capítulo». Cada uno sale **solo con su dato**: [pagesLeft] es null hasta que el capítulo
 *   está cortado entero, y [minutesLeft] hasta que el ritmo de este libro en páginas tiene datos (G608). **Nunca un
 *   WPM** (CLAUDE.md, regla 2): el ritmo solo se dice como lo que queda.
 * - En medio, un deslizador por las palabras del libro, de 0 a [total], en la palabra [word], con una marca por
 *   capítulo en cada fracción de [ticks] (de 0 a 1). Mientras se arrastra, debajo dice el capítulo y el porcentaje
 *   de donde va el dedo (con un solo capítulo, solo el porcentaje); al soltarlo, [onSeek] con la palabra. Es un
 *   salto (G581): quien lo recibe aterriza en la primera página de esa palabra.
 * - Abajo, «Página X de Y» —del capítulo, G607— y el porcentaje del libro, [percent]. [pageInChapter] es el número
 *   que se enseña, **desde 1**; sin [pagesInChapter] dice solo «Página X», y sin ninguno de los dos, nada.
 *
 * Para TalkBack, el deslizador dice «Página X de Y del capítulo, N %» (o «N % del libro» sin el capítulo cortado), y
 * se mueve con sus gestos; cada movimiento es un [onSeek].
 *
 * En la tableta el contenido no pasa de 720 dp de ancho, centrado, para que el deslizador no sea más largo que el
 * renglón. Lleva su propio relleno por las barras del sistema, si se ven, y por el recorte de la cámara.
 */
@Composable
fun BottomBar(
    pagesLeft: Int?,
    minutesLeft: Int?,
    pageInChapter: Int?,
    pagesInChapter: Int?,
    percent: Int,
    word: Int,
    total: Int,
    ticks: List<Float>,
    chapters: List<BookChapter>,
    onSeek: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val chrome = comfortChrome()
    // la palabra bajo el dedo mientras se arrastra; null cuando no se arrastra
    var dragging by remember { mutableStateOf<Float?>(null) }
    Box(
        modifier
            .fillMaxWidth()
            .background(chrome.bar)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = MAX_CONTENT_WIDTH)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ChapterLeft(pagesLeft, minutesLeft, chrome)
            WordSlider(
                place = SliderPlace(word, total, ticks, pageInChapter, pagesInChapter, percent),
                dragged = dragging,
                chrome = chrome,
                onDrag = { dragging = it },
                onRelease = {
                    dragging?.let { onSeek(it.roundToInt()) }
                    dragging = null
                },
            )
            val drag = dragging
            if (drag == null) {
                PageLine(pageInChapter, pagesInChapter, percent, chrome)
            } else {
                DragLine(drag.roundToInt(), total, chapters, chrome)
            }
        }
    }
}

/**
 * Lo que queda del capítulo, en páginas y en minutos; cada parte solo con su dato, y nada sin ninguno. Van en un
 * renglón, a los dos lados; si no caben (la letra del sistema grande), los minutos bajan al renglón siguiente en vez
 * de estrujar las páginas en tres renglones.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterLeft(
    pagesLeft: Int?,
    minutesLeft: Int?,
    chrome: ComfortChrome,
) {
    if (pagesLeft == null && minutesLeft == null) return
    FlowRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            pagesLeft?.let { pagesLeftText(it) }.orEmpty(),
            color = chrome.content,
            style = MaterialTheme.typography.bodyMedium,
            // el hueco con los minutos cuando van en el mismo renglón
            modifier = Modifier.padding(end = 12.dp),
        )
        if (minutesLeft != null) {
            Text(
                stringResource(R.string.bookreader_bar_minutes_left, minutesLeft),
                color = chrome.muted,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** «Quedan N páginas del capítulo», o «Última página del capítulo» con 0. */
@Composable
private fun pagesLeftText(pagesLeft: Int): String = if (pagesLeft <= 0) {
    stringResource(R.string.bookreader_bar_last_page)
} else {
    pluralStringResource(R.plurals.bookreader_bar_pages_left, pagesLeft, pagesLeft)
}

/** Dónde está la página: en el libro, en el capítulo y en porcentaje. Lo que el deslizador pinta y dice. */
private class SliderPlace(
    val word: Int,
    val total: Int,
    val ticks: List<Float>,
    val pageInChapter: Int?,
    val pagesInChapter: Int?,
    val percent: Int,
)

/**
 * El deslizador por palabras, con el carril y el pulgar de la maqueta: un carril fino, lo recorrido en el acento,
 * una marca por capítulo y un pulgar redondo. [dragged] es la posición del dedo, si se arrastra.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordSlider(
    place: SliderPlace,
    dragged: Float?,
    chrome: ComfortChrome,
    onDrag: (Float) -> Unit,
    onRelease: () -> Unit,
) {
    val description = stringResource(R.string.bookreader_bar_slider)
    val state = sliderStateText(place)
    // sin palabras (no debería llegar: un texto sin trozos no se abre) el deslizador no se mueve
    val end = place.total.coerceAtLeast(1).toFloat()
    Slider(
        value = (dragged ?: place.word.toFloat()).coerceIn(0f, end),
        onValueChange = onDrag,
        enabled = place.total > 0,
        onValueChangeFinished = onRelease,
        thumb = { Thumb(chrome) },
        track = { slider -> Track(slider, place.ticks, chrome) },
        valueRange = 0f..end,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = description
                stateDescription = state
            },
    )
}

/** «Página X de Y del capítulo, N %», o «N % del libro» sin el capítulo cortado. */
@Composable
private fun sliderStateText(place: SliderPlace): String {
    val page = place.pageInChapter
    val pages = place.pagesInChapter
    return if (page != null && pages != null) {
        stringResource(R.string.bookreader_bar_slider_state, page, pages, place.percent)
    } else {
        stringResource(R.string.bookreader_bar_slider_state_percent, place.percent)
    }
}

/** El pulgar: un círculo del acento, con una sombra corta para que se vea sobre lo recorrido. */
@Composable
private fun Thumb(chrome: ComfortChrome) {
    Spacer(
        Modifier
            .size(THUMB_SIZE)
            .shadow(2.dp, CircleShape)
            .background(chrome.accent, CircleShape),
    )
}

/** El carril: entero en su color, una marca por capítulo encima y lo recorrido en el acento. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Track(
    slider: SliderState,
    ticks: List<Float>,
    chrome: ComfortChrome,
) {
    val range = slider.valueRange
    val span = range.endInclusive - range.start
    val fraction = if (span > 0f) ((slider.value - range.start) / span).coerceIn(0f, 1f) else 0f
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(TICK_HEIGHT),
    ) {
        val middle = size.height / 2
        val line = TRACK_HEIGHT.toPx()
        drawLine(chrome.track, Offset(0f, middle), Offset(size.width, middle), line, StrokeCap.Round)
        ticks.forEach { tick ->
            val x = tick.coerceIn(0f, 1f) * size.width
            drawLine(chrome.tick, Offset(x, 0f), Offset(x, size.height), TICK_WIDTH.toPx())
        }
        if (fraction > 0f) {
            drawLine(chrome.accent, Offset(0f, middle), Offset(fraction * size.width, middle), line, StrokeCap.Round)
        }
    }
}

/** «Página X de Y» (o «Página X») y el porcentaje del libro, en el color secundario. */
@Composable
private fun PageLine(
    pageInChapter: Int?,
    pagesInChapter: Int?,
    percent: Int,
    chrome: ComfortChrome,
) {
    val page = when {
        pageInChapter != null && pagesInChapter != null ->
            stringResource(R.string.bookreader_bar_page_of, pageInChapter, pagesInChapter)
        pageInChapter != null -> stringResource(R.string.bookreader_bar_page, pageInChapter)
        else -> ""
    }
    BottomLine(page, stringResource(R.string.bookreader_bar_percent, percent), chrome)
}

/**
 * Mientras se arrastra: el capítulo de la palabra [word] y su porcentaje del libro, con la regla de `BookContext` y
 * `BodyWordMap.percentAt` (⌊100 · palabra / total⌋), para que diga lo mismo que dirá la página al soltar.
 */
@Composable
private fun DragLine(
    word: Int,
    total: Int,
    chapters: List<BookChapter>,
    chrome: ComfortChrome,
) {
    val percent = if (total > 0) (HUNDRED * word.coerceIn(0, total) / total).toInt() else 0
    val chapter = chapters.takeIf { it.size > 1 }?.let { chapterOf(it, word) }
    val label = if (chapter != null) chapterTitle(chapter) else ""
    BottomLine(label, stringResource(R.string.bookreader_bar_percent, percent), chrome)
}

/** El capítulo que tiene la palabra [word]: el último que empieza en ella o antes y no se ha quedado sin palabras. */
private fun chapterOf(
    chapters: List<BookChapter>,
    word: Int,
): BookChapter? = chapters.lastOrNull { word >= it.firstWord && word < it.endWord }
    ?: chapters.lastOrNull { it.firstWord <= word }

/** Un renglón de la barra en el color secundario: algo a la izquierda, cortado si no cabe, y algo a la derecha. */
@Composable
private fun BottomLine(
    start: String,
    end: String,
    chrome: ComfortChrome,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            start,
            color = chrome.muted,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(12.dp))
        Text(end, color = chrome.muted, style = MaterialTheme.typography.bodySmall)
    }
}

/** Lo más ancho que se pone el contenido de la barra, en la tableta. */
private val MAX_CONTENT_WIDTH = 720.dp

/** El pulgar del deslizador, como en la maqueta. */
private val THUMB_SIZE = 20.dp

/** El grosor del carril. */
private val TRACK_HEIGHT = 4.dp

/** El alto de las marcas de capítulo, que es el del carril dibujado. */
private val TICK_HEIGHT = 10.dp

/** El grosor de una marca de capítulo. */
private val TICK_WIDTH = 2.dp

/** Para el porcentaje, en Long: 100 · palabra no desborda con un libro largo. */
private const val HUNDRED = 100L
