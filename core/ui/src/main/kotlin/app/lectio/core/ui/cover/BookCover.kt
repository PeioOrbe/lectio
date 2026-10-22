// El fichero se llama como el composable que lo justifica, BookCover, y no como su único tipo, CoverUi.
@file:Suppress("MatchingDeclarationName")

package app.lectio.core.ui.cover

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.lectio.core.designsystem.theme.LectioFontFamily
import app.lectio.core.designsystem.theme.LiterataFontFamily
import app.lectio.core.i18n.R

/**
 * Lo que una pantalla sabe de una portada (G640). [caption] es el pie de la generada: el autor corto
 * (`CoverArt.shortAuthor`) en la lista, la rejilla y el inicio, y «autor · serie» en la cabecera de la ficha; null o
 * en blanco, sin pie. [imagePath] es la ruta de la portada real, la de `CoverLookup.pathOf` ya resuelta, o null.
 */
data class CoverUi(
    val title: String,
    val caption: String?,
    val imagePath: String?,
)

/**
 * La portada de un libro (G640), la de las maquetas aprobadas: la real (`covers/{contentHash}.jpg`) recortada a 2:3
 * si hay ruta y se deja leer, y si no, la generada —un color de [CoverArt.PALETTE] con el título en Literata
 * negrita arriba y el pie abajo, los dos en papel—.
 *
 * - El tamaño lo pone [modifier], en relación 2:3 (la portada la impone si solo se le da el ancho). Todo lo de
 *   dentro **escala con el ancho** y no con la letra del sistema: la portada es una imagen, y con la letra al 200 %
 *   el título se saldría de ella.
 * - [format]: la insignia de arriba a la derecha («EPUB», en la rejilla), ya traducida.
 * - [progress]: la barra de abajo, de 0 a 1 (un libro que se está leyendo); null, sin barra.
 * - [finished]: la banda «Leído» de abajo, en lugar de la barra; el pie sube por encima de ella.
 * - [describe]: con la descripción «Portada de «título»» para TalkBack. Sin ella, la portada no se lee: en una fila
 *   que ya dice el título y el autor, leerla repetiría las dos cosas.
 * - [headline]: la portada de una cabecera (la ficha), con el título más grande, como en su maqueta.
 *
 * No enseña ninguna medida: la barra es el sitio del libro que le pasa quien la pinta, el mismo de la ficha (G643).
 */
@Composable
fun BookCover(
    cover: CoverUi,
    modifier: Modifier = Modifier,
    format: String? = null,
    progress: Float? = null,
    finished: Boolean = false,
    describe: Boolean = false,
    headline: Boolean = false,
) {
    val description = if (describe) stringResource(R.string.cover_description, cover.title) else null
    val bitmap = rememberCoverBitmap(cover.imagePath)
    BoxWithConstraints(
        modifier
            .aspectRatio(COVER_RATIO)
            .clearAndSetSemantics { if (description != null) contentDescription = description },
    ) {
        val width = if (constraints.hasBoundedWidth) maxWidth else FALLBACK_WIDTH
        val metrics = coverMetricsOf(width, headline)
        val shape = RoundedCornerShape(metrics.radius)
        Box(
            Modifier
                .fillMaxSize()
                .shadow(metrics.elevation, shape)
                .clip(shape)
                .background(CoverArt.PALETTE[CoverArt.indexOf(cover.title)]),
        ) {
            if (bitmap != null) {
                Image(
                    bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            } else {
                if (width < THUMBNAIL_MAX_WIDTH) {
                    InitialFace(cover, width)
                } else {
                    GeneratedFace(cover, metrics, width, finished, clearOfBadge = format != null)
                }
            }
            if (format != null) FormatBadge(format, metrics, Modifier.align(Alignment.TopEnd))
            if (finished) {
                FinishedBand(metrics, Modifier.align(Alignment.BottomCenter))
            } else if (progress != null) {
                ProgressBar(progress, metrics, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

/**
 * La cara de una miniatura (la barra compacta de la ficha): solo la inicial del título. En unos 40 dp no cabe ni una
 * palabra larga del título, y Android la partiría por la mitad («Trafalg / ar»).
 */
@Composable
private fun InitialFace(
    cover: CoverUi,
    width: Dp,
) {
    Box(Modifier.fillMaxSize().padding(width * INITIAL_INSET), contentAlignment = Alignment.TopStart) {
        Text(
            CoverArt.initialOf(cover.title),
            style = coverText(LiterataFontFamily, FontWeight.Bold, width * INITIAL_SHARE, CoverArt.PAPER, 1.em),
            maxLines = 1,
        )
    }
}

/**
 * La cara de la portada generada: el título arriba, que se corta con «…» si no cabe y con la letra encogida si una
 * palabra sola no cabe en el ancho ([fitLongestWord], G905), y el pie abajo. Con [clearOfBadge], el título empieza
 * debajo de la insignia del formato: a su lado, un título de una palabra larga («La Regenta», «Los pazos de»)
 * pasaba por debajo de ella.
 */
@Composable
private fun GeneratedFace(
    cover: CoverUi,
    metrics: CoverMetrics,
    width: Dp,
    finished: Boolean,
    clearOfBadge: Boolean,
) {
    val top = if (clearOfBadge) {
        metrics.badgeOffset + metrics.badgeText * BADGE_LINE_FACTOR + BADGE_VERTICAL_PADDING * 2 + metrics.gap
    } else {
        metrics.top
    }
    Column(
        Modifier
            .fillMaxSize()
            .padding(
                start = metrics.side,
                end = metrics.side,
                top = top,
                bottom = if (finished) metrics.band + metrics.gap else metrics.bottom,
            ),
    ) {
        val title = coverText(LiterataFontFamily, FontWeight.Bold, metrics.title, CoverArt.PAPER, TITLE_LINE_HEIGHT)
        Text(
            cover.title,
            style = fitLongestWord(cover.title, title, available = width - metrics.side * 2),
            maxLines = TITLE_MAX_LINES,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val caption = cover.caption?.takeIf { it.isNotBlank() }
        if (caption != null) {
            Text(
                caption,
                style = coverText(LiterataFontFamily, FontWeight.Normal, metrics.caption, CoverArt.PAPER, CAPTION_LINE),
                maxLines = CAPTION_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * [style] con la letra encogida lo justo para que la palabra más larga de [title] quepa en [available] (G905):
 * Android parte por la mitad una palabra más ancha que el renglón («Trafalg / ar»), y un título sin espacios —el
 * nombre de un fichero— se partía así en la portada. Se mide la palabra sola, sin partir; si cabe, el estilo es el
 * de siempre, y ninguna portada de antes cambia. Por debajo de [TITLE_MIN_SCALE] no se encoge más: una palabra que
 * no cabe ni así se parte, que es mejor que una letra ilegible.
 */
@Composable
private fun fitLongestWord(
    title: String,
    style: TextStyle,
    available: Dp,
): TextStyle {
    val longest = title.split(WHITESPACE).maxByOrNull { it.length }.orEmpty()
    val availablePx = with(LocalDensity.current) { available.toPx() }
    val measurer = rememberTextMeasurer()
    val widthPx = if (longest.isEmpty() || availablePx <= 0f) {
        0f
    } else {
        measurer.measure(AnnotatedString(longest), style, softWrap = false, maxLines = 1).size.width.toFloat()
    }
    return if (widthPx <= availablePx) {
        style
    } else {
        style.copy(fontSize = style.fontSize * (availablePx / widthPx).coerceAtLeast(TITLE_MIN_SCALE))
    }
}

/** La insignia del formato: papel casi opaco con la letra en tinta, arriba a la derecha. */
@Composable
private fun FormatBadge(
    format: String,
    metrics: CoverMetrics,
    modifier: Modifier,
) {
    Text(
        format,
        style = coverText(LectioFontFamily, FontWeight.Bold, metrics.badgeText, INK, BADGE_LINE)
            .copy(letterSpacing = BADGE_SPACING),
        maxLines = 1,
        modifier = modifier
            .padding(top = metrics.badgeOffset, end = metrics.badgeOffset)
            .background(BADGE_BACKGROUND, RoundedCornerShape(metrics.badgeRadius))
            .padding(horizontal = metrics.badgePadding, vertical = BADGE_VERTICAL_PADDING),
    )
}

/** La barra de abajo: el sitio del libro sobre una franja oscura. */
@Composable
private fun ProgressBar(
    progress: Float,
    metrics: CoverMetrics,
    modifier: Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(metrics.bar)
            .background(BAR_TRACK),
    ) {
        Box(
            Modifier
                .fillMaxWidth(progress.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(BAR_FILL),
        )
    }
}

/** La banda «Leído» de un libro terminado, de lado a lado. */
@Composable
private fun FinishedBand(
    metrics: CoverMetrics,
    modifier: Modifier,
) {
    Box(
        modifier
            .fillMaxWidth()
            .height(metrics.band)
            .background(BAND),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.cover_finished),
            style = coverText(LectioFontFamily, FontWeight.Bold, metrics.bandText, CoverArt.PAPER, BADGE_LINE),
            textAlign = TextAlign.Center,
            maxLines = 1,
        )
    }
}

/**
 * Un estilo entero para el texto de la portada, sin heredar nada de `LocalTextStyle`: el tamaño sale de [size] en
 * dp convertido a sp **sin la escala de letra del sistema** (`toSp` la deshace), y el interlineado va en em.
 */
@Composable
private fun coverText(
    family: FontFamily,
    weight: FontWeight,
    size: Dp,
    color: Color,
    lineHeight: TextUnit,
): TextStyle = TextStyle(
    color = color,
    fontFamily = family,
    fontWeight = weight,
    fontSize = with(LocalDensity.current) { size.toSp() },
    lineHeight = lineHeight,
)

/** Las medidas de una portada de un ancho dado: todas lineales con el ancho (§2.3, G640). */
private data class CoverMetrics(
    val title: Dp,
    val caption: Dp,
    val top: Dp,
    val side: Dp,
    val bottom: Dp,
    val bar: Dp,
    val band: Dp,
    val bandText: Dp,
    val gap: Dp,
    val badgeText: Dp,
    val badgeOffset: Dp,
    val badgePadding: Dp,
    val badgeRadius: Dp,
    val radius: Dp,
    val elevation: Dp,
)

/** Una medida que crece con el ancho de la portada: [base] más [perWidth] por cada dp de ancho. 🟦 */
private class Linear(
    val base: Float,
    val perWidth: Float,
) {
    fun at(width: Dp): Dp = base.dp + width * perWidth
}

/**
 * Las medidas de una portada de ancho [width]. Las rectas salen de las maquetas aprobadas (la fila de 64 dp, la
 * rejilla del móvil de 117, la de la tableta de 144, la cabecera de 108 y la miniatura de 40) y son conjeturas 🟦.
 */
private fun coverMetricsOf(
    width: Dp,
    headline: Boolean,
): CoverMetrics = CoverMetrics(
    title = (if (headline) HEADLINE_TITLE else TITLE).at(width),
    caption = CAPTION.at(width),
    top = TOP.at(width),
    side = SIDE.at(width),
    bottom = BOTTOM.at(width),
    bar = BAR.at(width),
    band = BAND_HEIGHT.at(width),
    bandText = BAND_TEXT.at(width),
    gap = GAP.at(width),
    badgeText = BADGE_TEXT.at(width),
    badgeOffset = BADGE_OFFSET.at(width),
    badgePadding = BADGE_PADDING.at(width),
    badgeRadius = BADGE_RADIUS.at(width),
    radius = RADIUS.at(width),
    elevation = ELEVATION.at(width),
)

/** Ancho entre alto. */
private const val COVER_RATIO = 2f / 3f

/** El ancho que se supone si quien la pinta no le da ninguno (no debería pasar): el de una fila del móvil. */
private val FALLBACK_WIDTH = 64.dp

private const val TITLE_MAX_LINES = 5

/** Hasta dónde se encoge la letra del título para que quepa su palabra más larga ([fitLongestWord]). 🟦 */
private const val TITLE_MIN_SCALE = 0.5f

private val WHITESPACE = Regex("\\s+")

/** Por debajo de este ancho la portada generada lleva solo la inicial ([InitialFace]). 🟦 */
private val THUMBNAIL_MAX_WIDTH = 56.dp

/** El tamaño de la inicial de una miniatura y su margen, en fracción del ancho. 🟦 */
private const val INITIAL_SHARE = 0.5f
private const val INITIAL_INSET = 0.14f
private const val CAPTION_MAX_LINES = 2

private val TITLE = Linear(4.5f, 0.087f)
private val HEADLINE_TITLE = Linear(4.5f, 0.125f)
private val CAPTION = Linear(5f, 0.042f)
private val TOP = Linear(1.5f, 0.087f)
private val SIDE = Linear(0.6f, 0.079f)
private val BOTTOM = Linear(2.5f, 0.093f)
private val BAR = Linear(3f, 0.014f)
private val BAND_HEIGHT = Linear(13.3f, 0.074f)
private val BAND_TEXT = Linear(6.7f, 0.037f)
private val GAP = Linear(0f, 0.04f)
private val BADGE_TEXT = Linear(3.3f, 0.0465f)
private val BADGE_OFFSET = Linear(0f, 0.055f)
private val BADGE_PADDING = Linear(0f, 0.035f)
private val BADGE_RADIUS = Linear(0f, 0.025f)
private val RADIUS = Linear(2.4f, 0.012f)
private val ELEVATION = Linear(0f, 0.02f)

private val TITLE_LINE_HEIGHT = 1.15.em
private val CAPTION_LINE = 1.2.em
private val BADGE_LINE = 1.2.em

/** El alto de la línea de la insignia en veces su letra: [BADGE_LINE] en dp, para dejar el título debajo. */
private const val BADGE_LINE_FACTOR = 1.2f
private val BADGE_SPACING = 0.04.em
private val BADGE_VERTICAL_PADDING = 1.dp

/** La tinta de la paleta de la app (G638): la letra de la insignia. */
private val INK = Color(0xFF1A1A1E)
private val BADGE_BACKGROUND = CoverArt.PAPER.copy(alpha = 0.92f)
private val BAR_TRACK = Color.Black.copy(alpha = 0.35f)
private val BAR_FILL = Color(0xFFF0B49F)
private val BAND = INK.copy(alpha = 0.78f)
