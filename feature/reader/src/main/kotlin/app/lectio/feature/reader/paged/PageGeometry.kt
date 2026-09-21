package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioTypography

/**
 * Dónde va la página en la pantalla, en px: la columna de texto y la franja vertical que ocupa.
 * Debajo quedan, como en el RSVP, el carril de progreso y la línea del WPM.
 */
class PageGeometry(
    /** Borde izquierdo de la columna. */
    val columnLeft: Float,
    /** Ancho de la columna: la pantalla menos los márgenes, con un tope para tablets. */
    val columnWidth: Float,
    /** Dónde empieza la página. */
    val pageTop: Float,
    /** Cuánto mide la página: los renglones enteros que caben aquí forman una. */
    val pageHeight: Float,
)

/**
 * La geometría de la página para una pantalla de [widthPx] × [heightPx]. La columna se centra y
 * no pasa de unos 65 caracteres (docs/10 §56b): en un móvil manda el ancho de la pantalla y salen
 * unos 45, que es lo que ya decía el modo 1 de la fase 3; el tope es para tablets.
 */
fun pageGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Density,
    horizontalMarginDp: Int,
): PageGeometry = with(density) {
    val margin = horizontalMarginDp.dp.toPx()
    val width = minOf(widthPx - 2 * margin, MEASURE_DP.dp.toPx())
    val top = TOP_DP.dp.toPx()
    val bottom = heightPx - BOTTOM_DP.dp.toPx()
    PageGeometry(
        columnLeft = (widthPx - width) / 2f,
        columnWidth = width,
        pageTop = top,
        pageHeight = (bottom - top).coerceAtLeast(1f),
    )
}

/**
 * La letra de la lectura sobre página: la misma con que el modo 1 pinta desde la fase 3 —el cuerpo
 * de texto de la app a 18 sp y con un interlineado de 1,55—, y no otra. El modo 5 con una fijación
 * por renglón y guía 0 **es** lectura convencional con marcapasos (docs/07 §2.3), y eso solo es
 * cierto si la página es la misma. No va al snapshot porque no es un ajuste: es una constante del
 * código, congelada por construcción.
 */
fun pagedTextStyle(): TextStyle = LectioTypography.bodyLarge.copy(fontSize = FONT_SP.sp, lineHeight = LINE_HEIGHT_EM.em)

private const val FONT_SP = 18
private const val LINE_HEIGHT_EM = 1.55

/** Unos 65 caracteres a 18 sp: más allá, el ojo pierde el renglón al volver. */
private const val MEASURE_DP = 620

private const val TOP_DP = 40

/** El carril de progreso y la línea del WPM, como en el RSVP (`ReaderGeometry.railY`). */
private const val BOTTOM_DP = 96
