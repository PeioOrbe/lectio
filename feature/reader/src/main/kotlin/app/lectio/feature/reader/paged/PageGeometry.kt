package app.lectio.feature.reader.paged

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioTypography
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.SessionConfigSnapshot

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
    // lo de abajo es texto, y crece con la letra del sistema: con un hueco fijo, al 150 % tapaba el
    // último renglón (revisión de E)
    val bottom = heightPx - BOTTOM_DP.dp.toPx() * fontScale.coerceAtLeast(1f)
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
fun pagedTextStyle(): TextStyle = LectioTypography.bodyLarge.copy(
    fontSize = PAGED_FONT_SP.sp,
    lineHeight = LINE_HEIGHT_EM.em,
    letterSpacing = PAGED_LETTER_SPACING_EM.em,
)

/**
 * La configuración congelada de una lectura sobre página, con la letra que **de verdad** se usa: la
 * de [pagedTextStyle], no la del RSVP que traen los ajustes. Sin esto la sesión guardaría 34 sp de una
 * página pintada a 18, y la configuración congelada dejaría de describir lo que se vio (regla 6). La
 * guía central tampoco existe sobre una página, ni las palabras por fijación del modo 4. Lo encontró
 * la revisión de la fase 4, y que cambiar cualquiera de ellos en Ajustes no reabra la sesión depende
 * de que se comparen los dos snapshots ya pasados por aquí (`ReaderViewModel.syncSettings`).
 */
fun SessionConfigSnapshot.asPaged(): SessionConfigSnapshot = copy(
    fontFamily = FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT,
    fontSizeSp = PAGED_FONT_SP.toFloat(),
    letterSpacingEm = PAGED_LETTER_SPACING_EM,
    centerGuideVisible = false,
    // las zonas de una página las decide `fixationsPerLine`; las palabras por fijación son del modo 4
    wordsPerFixation = FixationLimits.MIN_WORDS_PER_FIXATION,
)

private const val PAGED_FONT_SP = 18
private const val LINE_HEIGHT_EM = 1.55

/** El espaciado de `bodyLarge` (0,5 sp a 18 sp) en em, que es como lo guarda la sesión. */
private const val PAGED_LETTER_SPACING_EM = 0.5f / PAGED_FONT_SP

/** Unos 65 caracteres a 18 sp: más allá, el ojo pierde el renglón al volver. */
private const val MEASURE_DP = 620

private const val TOP_DP = 40

/**
 * El carril de progreso y la línea del WPM, como en el RSVP (`ReaderGeometry.railY`), o la barra del
 * modo 1: su contador y «He terminado», en un solo renglón. A escala de letra 1; se multiplica por ella.
 */
private const val BOTTOM_DP = 96
