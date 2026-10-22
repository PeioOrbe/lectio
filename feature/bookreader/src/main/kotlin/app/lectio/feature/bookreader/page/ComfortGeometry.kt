package app.lectio.feature.bookreader.page

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import app.lectio.core.model.ComfortMargins
import kotlin.math.roundToInt

// El cálculo de dónde va el texto en la página del lector cómodo (G618, §4 «Ancho»). La forma,
// [ComfortGeometry], está en PageModel.kt (ajuste 3); aquí solo cómo se resuelve para unas medidas.

/**
 * Dónde va el texto en la pantalla de [spec] (G618):
 *
 * - **El renglón** es el ancho de la pantalla menos los dos márgenes del ajuste, con un tope de
 *   [lineCharsOf] caracteres —78, 65 o 54 según los márgenes sean estrechos, medios o anchos— por
 *   [averageCharWidthPx], el ancho medio de un carácter de la letra y el tamaño de ese momento. En el móvil
 *   manda el margen —unos 39 caracteres en 411 dp con los márgenes medios—; en la tableta, el tope —unos 65 en
 *   900 dp con los medios—, y por eso ahí los márgenes cambian el tope: si no, en la tableta los tres daban la
 *   misma página (lo vio el usuario el 21-10-2026).
 * - **El margen lateral resuelto** es lo que sobra a cada lado del renglón centrado, `(ancho − renglón) / 2`,
 *   en dp: el que congela `asComfort` (G588), que en la tableta no es el del ajuste.
 * - **Arriba y abajo**, 32 y 28 dp en el móvil y 56 y 48 dp 🟦 en la tableta, más lo que ocupe el recorte de
 *   la cámara; lo que queda es el alto de la página, el que reparte [PageBreaker].
 *
 * Nada baja de un píxel: en una ventana diminuta la página es estrecha, no imposible.
 */
internal fun comfortGeometry(
    spec: LayoutSpec,
    averageCharWidthPx: Float,
): ComfortGeometry {
    val density = spec.density
    val width = spec.widthPx.toFloat()
    val margins = 2 * spec.comfort.margins.dp * density
    val column = minOf(width - margins, lineCharsOf(spec.comfort.margins) * averageCharWidthPx).coerceAtLeast(MIN_PX)
    val left = ((width - column) / 2).coerceAtLeast(0f)
    val top = (if (spec.tablet) TABLET_TOP_DP else PHONE_TOP_DP) * density + spec.cutoutTopPx
    val bottom = (if (spec.tablet) TABLET_BOTTOM_DP else PHONE_BOTTOM_DP) * density + spec.cutoutBottomPx
    return ComfortGeometry(
        columnPx = column,
        leftPx = left,
        topPx = top,
        bottomPx = bottom,
        pageHeightPx = (spec.heightPx - top - bottom).coerceAtLeast(MIN_PX),
        marginDp = (left / density).roundToInt(),
    )
}

/**
 * El ancho medio de un carácter de [style], en píxeles: [GEOMETRY_SAMPLE] medida en un solo renglón y
 * repartida entre sus caracteres, espacios incluidos, que es como se cuentan los caracteres de un renglón.
 * Se mide una vez por fuente de páginas, con la letra y el tamaño que tenga.
 */
internal fun averageCharWidthPx(
    measurer: TextMeasurer,
    style: TextStyle,
): Float {
    val layout = measurer.measure(
        text = AnnotatedString(GEOMETRY_SAMPLE),
        style = style.copy(textAlign = TextAlign.Start, textIndent = null),
        softWrap = false,
        maxLines = 1,
    )
    return layout.size.width.toFloat() / GEOMETRY_SAMPLE.length
}

/** El tope del renglón, en caracteres (G618): el de una página de libro cómoda, con los márgenes medios. */
internal const val MAX_LINE_CHARS: Int = 65

/** El tope con los márgenes estrechos y con los anchos: los márgenes se notan donde manda el tope. 🟦 */
internal const val NARROW_LINE_CHARS: Int = 78
internal const val WIDE_LINE_CHARS: Int = 54

/** El tope del renglón para los márgenes [margins]. */
internal fun lineCharsOf(margins: ComfortMargins): Int = when (margins) {
    ComfortMargins.NARROW -> NARROW_LINE_CHARS
    ComfortMargins.MEDIUM -> MAX_LINE_CHARS
    ComfortMargins.WIDE -> WIDE_LINE_CHARS
}

/**
 * La muestra con que se mide el ancho medio de un carácter: unos 300 de prosa española corriente, con sus
 * tildes, su eñe y su puntuación, y sin nombres propios ni cifras que la aparten de un libro. Fija: cambiarla
 * movería el renglón de la tableta, y con él el margen que se congela.
 */
internal const val GEOMETRY_SAMPLE: String =
    "La tarde caía despacio sobre el puerto y los pescadores recogían las redes mientras el viento del " +
        "norte empujaba las nubes hacia la sierra. Nadie hablaba demasiado: el día había sido largo, la mar " +
        "no había dado casi nada y en la taberna de siempre ya esperaban el pan, el vino y alguna historia " +
        "que contar antes de dormir."

private const val PHONE_TOP_DP = 32f
private const val PHONE_BOTTOM_DP = 28f

/** Los márgenes de arriba y abajo de la tableta 🟦, hasta medirlos en la Galaxy Tab. */
private const val TABLET_TOP_DP = 56f
private const val TABLET_BOTTOM_DP = 48f

/** Lo menos que mide el renglón o la página: un píxel. */
private const val MIN_PX = 1f
