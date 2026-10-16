package app.lectio.feature.reader.components

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lectio.core.designsystem.theme.LectioFontFamily
import app.lectio.core.designsystem.theme.LectioMonospaceFamily
import app.lectio.core.designsystem.theme.RsvpTextStyle
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.RsvpText
import app.lectio.core.model.SessionConfigSnapshot

/** Geometría de la pantalla de lectura (docs/07 §2.1), en px. */
@Suppress("LongParameterList") // medidas ya resueltas en px, una por dato; se construye una vez por tamaño de pantalla
class ReaderGeometry(
    /** x del ancla; la palabra se coloca para que su letra ancla caiga aquí. */
    val anchorX: Float,
    /** Línea base de la palabra: ligeramente por encima del centro (≈ 42 % de la altura). */
    val baselineY: Float,
    val guideGap: Float,
    val guideLength: Float,
    val guideWidth: Float,
    val railY: Float,
    val railLeft: Float,
    val railRight: Float,
    val railHeight: Float,
    val dotRadius: Float,
    val paragraphRuleHalfWidth: Float,
    val paragraphRuleOffset: Float,
)

/**
 * La geometría de docs/07 §2.1 a partir del tamaño de la pantalla. La misma para medir y para
 * dibujar: si se calcularan por separado, el ancla de la medida y el del dibujo podrían no ser
 * el mismo píxel.
 *
 * Con ORP, el ancla va algo a la izquierda del centro (42 % del ancho): la letra ancla está al
 * 35 % de la palabra, así las palabras largas se reparten a los dos lados. Sin ORP, la palabra
 * se centra por su centro óptico en la mitad de la pantalla (docs/04 §3.1, estrategia OFF).
 */
fun readerGeometry(
    widthPx: Float,
    heightPx: Float,
    density: Density,
    orpEnabled: Boolean,
    horizontalMarginDp: Int,
): ReaderGeometry = with(density) {
    val margin = horizontalMarginDp.dp.toPx()
    ReaderGeometry(
        anchorX = if (orpEnabled) widthPx * ANCHOR_X_FRACTION else widthPx / 2f,
        baselineY = heightPx * BASELINE_Y_FRACTION,
        guideGap = GUIDE_GAP_DP.dp.toPx(),
        guideLength = GUIDE_LENGTH_DP.dp.toPx(),
        guideWidth = GUIDE_WIDTH_DP.dp.toPx(),
        railY = heightPx - RAIL_BOTTOM_DP.dp.toPx(),
        railLeft = margin,
        railRight = widthPx - margin,
        railHeight = RAIL_HEIGHT_DP.dp.toPx(),
        dotRadius = DOT_RADIUS_DP.dp.toPx(),
        paragraphRuleHalfWidth = PARAGRAPH_RULE_HALF_DP.dp.toPx(),
        paragraphRuleOffset = PARAGRAPH_RULE_OFFSET_DP.dp.toPx(),
    )
}

/** Estilo de la palabra según el snapshot: tamaño, espaciado y familia congelados (docs/07 §1.2). */
fun readerTextStyle(snapshot: SessionConfigSnapshot): TextStyle = RsvpTextStyle.copy(
    fontSize = snapshot.fontSizeSp.sp,
    // el que congela `SessionConfigSnapshot.of` (`lineHeightEm`, v12): una sola constante para los dos
    lineHeight = (snapshot.fontSizeSp * RsvpText.LINE_HEIGHT_EM).sp,
    letterSpacing = snapshot.letterSpacingEm.em,
    // la que dice el snapshot, y ninguna otra: una sesión antigua en la del sistema sigue en ella
    fontFamily = when (snapshot.fontFamily) {
        FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT -> LectioFontFamily
        FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO -> LectioMonospaceFamily
        else -> FontFamily.Default
    },
)

/** Márgenes izquierdo y derecho del área de texto, en px. */
fun textBounds(
    widthPx: Float,
    density: Density,
    horizontalMarginDp: Int,
): Pair<Float, Float> = with(density) {
    val margin = horizontalMarginDp.dp.toPx()
    margin to widthPx - margin
}

private const val ANCHOR_X_FRACTION = 0.42f
private const val BASELINE_Y_FRACTION = 0.42f
private const val GUIDE_GAP_DP = 22
private const val GUIDE_LENGTH_DP = 20
private const val GUIDE_WIDTH_DP = 2
private const val RAIL_BOTTOM_DP = 72
private const val RAIL_HEIGHT_DP = 2
private const val DOT_RADIUS_DP = 3
private const val PARAGRAPH_RULE_HALF_DP = 24
private const val PARAGRAPH_RULE_OFFSET_DP = 16
