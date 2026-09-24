package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioTypography
import app.lectio.core.model.PagedText

/**
 * Dónde va la página en la pantalla, en px: sus columnas de texto y la franja vertical que ocupan.
 * Debajo quedan, como en el RSVP, el carril de progreso y la línea del WPM.
 */
class PageGeometry(
    /** Borde izquierdo de la primera columna. */
    val columnLeft: Float,
    /** Ancho de cada columna: la pantalla menos los márgenes, con un tope para tablets, entre las columnas. */
    val columnWidth: Float,
    /** Dónde empieza la página. */
    val pageTop: Float,
    /** Cuánto mide la página: los renglones enteros que caben aquí forman una columna. */
    val pageHeight: Float,
    /** Las columnas de la página: una, o dos estrechas en el modo 1 en columnas (docs/10 §119c). */
    val columns: Int = 1,
    /** El hueco entre dos columnas; 0 con una. */
    val gutter: Float = 0f,
) {
    /** El borde izquierdo de la columna [column] de la página, desde 0 a la izquierda. */
    fun leftOf(column: Int): Float = columnLeft + column * (columnWidth + gutter)
}

/**
 * La geometría de la página para una pantalla de [widthPx] × [heightPx]. La medida se centra y no
 * pasa de unos 65 caracteres (docs/10 §56b): en un móvil manda el ancho de la pantalla y salen unos
 * 45, que es lo que ya decía el modo 1 de la fase 3; el tope es para tablets.
 *
 * Con [columns] = 2 esa misma medida se parte en dos columnas estrechas separadas por un cuadratín de la
 * letra de la página (🟦 [GUTTER_EM]): en vertical, unos 18 caracteres por renglón en un móvil, que es lo
 * que da de sí la maquetación de periódico con la pantalla de pie (docs/07 §4.1, docs/10 §8a).
 */
fun pageGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Density,
    horizontalMarginDp: Int,
    columns: Int = 1,
): PageGeometry = with(density) {
    val margin = horizontalMarginDp.dp.toPx()
    val measure = minOf(widthPx - 2 * margin, MEASURE_DP.dp.toPx())
    val n = columns.coerceAtLeast(1)
    val gutter = if (n > 1) (PagedText.FONT_SP * GUTTER_EM).dp.toPx() else 0f
    val top = TOP_DP.dp.toPx()
    // fijo: dentro del lector la letra no sigue la escala del sistema (ReaderDensity), así que la barra
    // de abajo mide siempre lo mismo. Con la escala, al 150 % tapaba el último renglón (revisión de E)
    val bottom = heightPx - BOTTOM_DP.dp.toPx()
    PageGeometry(
        columnLeft = (widthPx - measure) / 2f,
        columnWidth = (measure - gutter * (n - 1)) / n,
        pageTop = top,
        pageHeight = (bottom - top).coerceAtLeast(1f),
        columns = n,
        gutter = gutter,
    )
}

/**
 * La letra de la lectura sobre página: la de [PagedText], que es también la que congela `asPaged`, las
 * dos de `:core:model` para que la página pintada y la configuración guardada digan lo mismo desde un
 * solo sitio. Es el cuerpo de texto de la app con el tamaño, el interlineado y el espaciado de la página.
 */
fun pagedTextStyle(): TextStyle = LectioTypography.bodyLarge.copy(
    fontSize = PagedText.FONT_SP.sp,
    lineHeight = PagedText.LINE_HEIGHT_EM.em,
    letterSpacing = PagedText.LETTER_SPACING_EM.em,
)

/** Unos 65 caracteres a 18 sp: más allá, el ojo pierde el renglón al volver. */
private const val MEASURE_DP = 620

/** El hueco entre dos columnas, en cuadratines de la letra de la página: uno, 18 dp a 18 sp. 🟦 */
private const val GUTTER_EM = 1f

private const val TOP_DP = 40

/**
 * El carril de progreso y la línea del WPM, como en el RSVP (`ReaderGeometry.railY`), o la barra del
 * modo 1: su contador y «He terminado», en un solo renglón.
 */
private const val BOTTOM_DP = 96
