// Una función de dibujo por capa del gráfico de docs/07 §8.1 —rejilla, curvas, banda, objetivo, nube,
// marcas, flecha— y ninguna hace dos cosas: partirlas en dos ficheros separaría el dibujo de su geometría.
@file:Suppress("TooManyFunctions")

package app.lectio.feature.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.lectio.domain.BucketCurve
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.SustainableSpeed

/*
 * El dibujo de docs/07 §8.1: la nube del bucket, la curva ajustada con su banda, la línea de objetivo y la
 * marca de la velocidad sostenible en el eje.
 *
 * **Se dibuja con `Canvas` y no con Vico**, decidido el 26-09-2026. El motivo: de las cinco capas que este
 * gráfico necesita —nube con un símbolo por modo, curva, banda entre dos series, línea de objetivo y marca
 * bajo el eje— Vico trae hecha una, la línea, y las otras cuatro serían una capa cartesiana propia; con
 * `Canvas` son cinco funciones de `DrawScope` que no dependen de la versión de ninguna biblioteca. Vico se
 * queda en el catálogo sin usar. Lo que manda es el dibujo de §8.1, no la biblioteca.
 *
 * **Qué canal lleva cada dato, que es lo que P1 y docs/07 §10 miran:**
 * - La **comprensión va en la ordenada**, que es el eje entero: un punto no puede dibujarse sin ella,
 *   porque `DashboardReading.Measured` no se construye sin comprensión. Aquí no hay forma de pintar un WPM
 *   de resultado solo.
 * - **El modo va en la forma** del punto (● y ○ de §8.1, más un cuadrado para el texto en dos columnas):
 *   nunca en el color. En escala de grises o para un lector daltónico el color no distingue nada.
 * - El **sondeo** va en un anillo alrededor del punto, no en otro color: lee por encima del techo a
 *   propósito (docs/04 §6.5) y su comprensión no describe el punto de operación.
 * - La **curva de hace N observaciones** va en línea de trazos, y la de ahora en línea continua: si solo
 *   las separara el color, superpuestas no se distinguirían.
 *
 * **Escribe texto dentro del lienzo**, a diferencia de las dispersiones de `CardCharts.kt`, que ponen los
 * extremos de sus ejes en `Text` encima y debajo. Aquí no alcanza: §8.1 pide un eje con sus marcas —el
 * «100 % 95 % 90 %…» y el «250 350 450…» del dibujo—, y una marca tiene que quedar **a la altura de su
 * línea**. Se mide con `TextMeasurer`, así que la letra sigue creciendo con la del sistema. Se mide al
 * dibujar y no antes: este lienzo no presenta nada ni mide ningún tiempo —no es el lector ni un
 * ejercicio—, así que medir en el fotograma no puede estropear ninguna medida (CLAUDE.md, regla 4).
 */

/**
 * El lienzo del gráfico principal. Sin estado y sin más entrada que los tipos de `:domain`.
 *
 * @param scale el tramo de los dos ejes, ya calculado ([comprehensionChartScaleOf]): el eje vertical es la
 *   comprensión **corregida por azar** y la línea de objetivo va en `target.corrected`, nunca en `raw`.
 * @param description lo que oye TalkBack. Un gráfico sin descripción **no existe** para quien no lo ve
 *   (docs/07 §10), y por eso es un parámetro obligatorio y no un `null` por defecto: el lienzo borra la
 *   semántica de todo lo que dibuja y deja solo esta frase.
 */
@Composable
internal fun ComprehensionChartPlot(
    chart: ComprehensionChart,
    scale: ComprehensionChartScale,
    description: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors = PlotColors(
        point = scheme.primary,
        band = scheme.primary.copy(alpha = BAND_ALPHA),
        previous = scheme.tertiary,
        target = scheme.secondary,
        grid = scheme.outlineVariant,
        axis = scheme.outline,
        label = scheme.onSurfaceVariant,
    )
    val labelStyle = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val yLabels = comprehensionAxisTicks(scale).map { it to comprehensionPercentText(it) }
    val xLabels = comprehensionWpmTicks(scale).map { it to it.toString() }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(CHART_PLOT_HEIGHT)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        val measuredY = yLabels.map { (value, text) ->
            value to measurer.measure(AnnotatedString(text), labelStyle, softWrap = false, maxLines = 1)
        }
        val measuredX = xLabels.map { (value, text) ->
            value to measurer.measure(AnnotatedString(text), labelStyle, softWrap = false, maxLines = 1)
        }
        val area = areaOf(measuredY, measuredX)
        drawGrid(area, scale, measuredY.map { it.first }, measuredX.map { it.first }, colors)
        // Arriba se recorta en 0 y no en `area.top`: un punto con la comprensión en el extremo del eje
        // cae justo en el borde, y recortarlo ahí le cortaría media circunferencia.
        clipRect(left = area.left, top = 0f, right = size.width, bottom = area.bottom) {
            drawCurves(chart, area, scale, colors)
            drawTargetLine(area, scale, chart.target?.corrected, colors.target)
            drawCloud(chart, area, scale, colors.point)
        }
        drawLabels(area, scale, measuredY, measuredX, colors.label)
        drawSustainableMark(area, scale, chart.curve, colors)
    }
}

/** Los colores del dibujo, juntos: ninguno lleva un dato, todos salen del tema (docs/07 §1.1). */
@Suppress("LongParameterList") // un color por capa, cada uno con su nombre
private data class PlotColors(
    val point: Color,
    val band: Color,
    val previous: Color,
    val target: Color,
    val grid: Color,
    val axis: Color,
    val label: Color,
)

/** El rectángulo en el que caben los dos ejes, en píxeles del lienzo. */
private data class PlotArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Dónde empieza la fila de marcas del eje horizontal, y dónde la flecha de la sostenible. */
    val labelsTop: Float,
    val arrowTop: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * El rectángulo del dibujo: a la izquierda cabe la marca vertical más ancha, abajo la fila de marcas
 * horizontales y la flecha de la sostenible, y a la derecha media marca, para que la última no se corte.
 */
private fun DrawScope.areaOf(
    yLabels: List<Pair<Double, TextLayoutResult>>,
    xLabels: List<Pair<Int, TextLayoutResult>>,
): PlotArea {
    val gap = LABEL_GAP_DP.dp.toPx()
    val arrow = ARROW_HEIGHT_DP.dp.toPx()
    val yWidth = yLabels.maxOfOrNull { it.second.size.width.toFloat() } ?: 0f
    val xHeight = xLabels.maxOfOrNull { it.second.size.height.toFloat() } ?: 0f
    val halfLast = (xLabels.lastOrNull()?.second?.size?.width?.toFloat() ?: 0f) / 2f
    val bottom = size.height - gap - xHeight - gap - arrow
    return PlotArea(
        left = yWidth + gap,
        top = POINT_RADIUS_DP.dp.toPx(),
        right = size.width - halfLast,
        bottom = bottom,
        labelsTop = bottom + gap,
        arrowTop = bottom + gap + xHeight + gap,
    )
}

private fun PlotArea.xOf(
    scale: ComprehensionChartScale,
    wpm: Double,
): Float = left + scale.xFractionOf(wpm) * width

private fun PlotArea.yOf(
    scale: ComprehensionChartScale,
    comprehensionCorrected: Double,
): Float = top + scale.yFractionOf(comprehensionCorrected) * height

/** La rejilla y los dos ejes. */
private fun DrawScope.drawGrid(
    area: PlotArea,
    scale: ComprehensionChartScale,
    yTicks: List<Double>,
    xTicks: List<Int>,
    colors: PlotColors,
) {
    val thin = GRID_WIDTH_DP.dp.toPx()
    yTicks.forEach { tick ->
        val y = area.yOf(scale, tick)
        drawLine(colors.grid, Offset(area.left, y), Offset(area.right, y), thin)
    }
    xTicks.forEach { tick ->
        val x = area.xOf(scale, tick.toDouble())
        drawLine(colors.grid, Offset(x, area.top), Offset(x, area.bottom), thin)
    }
    val axis = AXIS_WIDTH_DP.dp.toPx()
    drawLine(colors.axis, Offset(area.left, area.top), Offset(area.left, area.bottom), axis)
    drawLine(colors.axis, Offset(area.left, area.bottom), Offset(area.right, area.bottom), axis)
}

/**
 * La curva del bucket y, si se pidió, la de hace [PREVIOUS_OBSERVATIONS] observaciones.
 *
 * Las dos **solo dentro del tramo con lecturas** (`scale.observedFromWpm..observedToWpm`), y la anterior
 * sin banda: dos bandas superpuestas no se leen, y la incertidumbre de entonces no es lo que se compara.
 *
 * `is` sobre un local y no sobre `chart.previous`: una propiedad pública de otro módulo no se estabiliza
 * para el smart cast.
 */
private fun DrawScope.drawCurves(
    chart: ComprehensionChart,
    area: PlotArea,
    scale: ComprehensionChartScale,
    colors: PlotColors,
) {
    val previous = chart.previous
    if (previous is BucketCurve.Fitted) {
        val samples = comprehensionCurveSamples(previous.fit, scale.observedFromWpm, scale.observedToWpm)
        drawCurveLine(samples, area, scale, colors.previous, dashed = true)
    }
    val curve = chart.curve
    if (curve !is BucketCurve.Fitted) return
    val samples = comprehensionCurveSamples(curve.fit, scale.observedFromWpm, scale.observedToWpm)
    drawBand(samples, area, scale, colors.band)
    drawCurveLine(samples, area, scale, colors.point, dashed = false)
}

private fun DrawScope.drawCurveLine(
    samples: List<ComprehensionCurveSample>,
    area: PlotArea,
    scale: ComprehensionChartScale,
    color: Color,
    dashed: Boolean,
) {
    if (samples.size < 2) return
    val path = Path()
    samples.forEachIndexed { i, sample ->
        val x = area.xOf(scale, sample.wpm)
        val y = area.yOf(scale, sample.value)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    val stroke = Stroke(width = CURVE_WIDTH_DP.dp.toPx(), pathEffect = if (dashed) dashEffect() else null)
    drawPath(path, color, style = stroke)
}

/**
 * La banda de la curva, solo cuando el ajuste trae con qué calcularla: con `hasErrorBand` en `false`
 * [ComprehensionCurveSample.low] y [ComprehensionCurveSample.high] son null, y aquí no se dibuja nada.
 * Pintar el tope de `predictError` como banda sería enseñar una incertidumbre inventada.
 */
private fun DrawScope.drawBand(
    samples: List<ComprehensionCurveSample>,
    area: PlotArea,
    scale: ComprehensionChartScale,
    color: Color,
) {
    val band = samples.filter { it.low != null && it.high != null }
    if (band.size < 2) return
    val path = Path()
    band.forEachIndexed { i, sample ->
        val x = area.xOf(scale, sample.wpm)
        val y = area.yOf(scale, checkNotNull(sample.high))
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    band.reversed().forEach { sample ->
        path.lineTo(area.xOf(scale, sample.wpm), area.yOf(scale, checkNotNull(sample.low)))
    }
    path.close()
    drawPath(path, color)
}

/**
 * La línea de objetivo, **donde manda la conversión**: en la comprensión corregida que el objetivo bruto da
 * con la *k* del bucket (docs/07 §8.1). Su etiqueta, con los dos números, va fuera del lienzo.
 */
private fun DrawScope.drawTargetLine(
    area: PlotArea,
    scale: ComprehensionChartScale,
    targetCorrected: Double?,
    color: Color,
) {
    if (targetCorrected == null) return
    val y = area.yOf(scale, targetCorrected)
    drawLine(
        color,
        Offset(area.left, y),
        Offset(area.right, y),
        strokeWidth = TARGET_WIDTH_DP.dp.toPx(),
        pathEffect = dashEffect(),
    )
}

/** La nube: un punto por lectura medida, con la forma de su modo y un anillo si fue un sondeo. */
private fun DrawScope.drawCloud(
    chart: ComprehensionChart,
    area: PlotArea,
    scale: ComprehensionChartScale,
    color: Color,
) {
    val radius = POINT_RADIUS_DP.dp.toPx()
    val stroke = Stroke(width = POINT_STROKE_DP.dp.toPx())
    chart.cloud.forEach { reading ->
        val wpm = reading.context.axisWpm ?: return@forEach
        val center = Offset(area.xOf(scale, wpm), area.yOf(scale, reading.comprehensionCorrected))
        when (ComprehensionPointKind(reading.context.mode, reading.context.inColumns).symbol) {
            ComprehensionPointSymbol.FILLED -> drawCircle(color, radius, center)
            ComprehensionPointSymbol.HOLLOW -> drawCircle(color, radius, center, style = stroke)
            ComprehensionPointSymbol.SQUARE -> drawSquare(center, radius, color, stroke)
            ComprehensionPointSymbol.CROSS -> drawCross(center, radius, color, stroke)
        }
        if (reading.context.isProbe) drawCircle(color, radius * PROBE_RING, center, style = stroke)
    }
}

private fun DrawScope.drawSquare(
    center: Offset,
    radius: Float,
    color: Color,
    stroke: Stroke,
) {
    val side = radius * SQUARE_SIDE
    drawRect(color, Offset(center.x - side / 2f, center.y - side / 2f), Size(side, side), style = stroke)
}

private fun DrawScope.drawCross(
    center: Offset,
    radius: Float,
    color: Color,
    stroke: Stroke,
) {
    drawLine(
        color,
        Offset(center.x - radius, center.y - radius),
        Offset(center.x + radius, center.y + radius),
        stroke.width,
    )
    drawLine(
        color,
        Offset(center.x - radius, center.y + radius),
        Offset(center.x + radius, center.y - radius),
        stroke.width,
    )
}

/** Las marcas de los dos ejes, cada una a la altura o a la vertical de su línea. */
private fun DrawScope.drawLabels(
    area: PlotArea,
    scale: ComprehensionChartScale,
    yLabels: List<Pair<Double, TextLayoutResult>>,
    xLabels: List<Pair<Int, TextLayoutResult>>,
    color: Color,
) {
    val gap = LABEL_GAP_DP.dp.toPx()
    yLabels.forEach { (value, layout) ->
        val y = area.yOf(scale, value) - layout.size.height / 2f
        drawText(layout, color = color, topLeft = Offset(area.left - gap - layout.size.width, y))
    }
    xLabels.forEach { (value, layout) ->
        val x = area.xOf(scale, value.toDouble()) - layout.size.width / 2f
        drawText(layout, color = color, topLeft = Offset(x, area.labelsTop))
    }
}

/**
 * La marca de la velocidad sostenible: la flecha del dibujo de §8.1, bajo el eje y apuntando a su valor,
 * con su vertical dentro del gráfico y la banda del ± cuando el ajuste la trae.
 *
 * No se dibuja nada con [SustainableSpeed.Unreachable]: ahí el objetivo queda por encima de la asíntota y
 * **no hay velocidad**, así que no hay dónde poner una flecha. El motor devuelve 0 en ese caso y ese 0 es
 * la ausencia de una velocidad, no una velocidad de cero: una flecha en el origen diría «sostiene 0 WPM».
 *
 * Tampoco si el cruce cae fuera del eje, que es lo que pasa con una sostenible extrapolada muy lejos
 * (`ComprehensionChartScale` topa cuánto se estira el eje por ella): una flecha pegada al borde señalaría
 * un valor que no es el suyo. El número sigue saliendo como cifra, y con su aviso de extrapolación.
 */
private fun DrawScope.drawSustainableMark(
    area: PlotArea,
    scale: ComprehensionChartScale,
    curve: BucketCurve,
    colors: PlotColors,
) {
    // Las dos comprobaciones de tipo en una sola salida: dicen lo mismo —no hay abscisa que señalar— y
    // `ReturnCount` admite dos. La tercera, la del eje, sí dice otra cosa y se queda aparte.
    val at = (curve as? BucketCurve.Fitted)?.sustainable as? SustainableSpeed.At ?: return
    if (at.wpm < scale.minWpm || at.wpm > scale.maxWpm) return
    val x = area.xOf(scale, at.wpm)
    if (at.hasErrorBand) {
        val half = CONFIDENCE_Z * at.errorWpm
        val from = area.xOf(scale, at.wpm - half).coerceAtLeast(area.left)
        val to = area.xOf(scale, at.wpm + half).coerceAtMost(area.right)
        drawRect(colors.band, Offset(from, area.top), Size((to - from).coerceAtLeast(0f), area.height))
    }
    val width = AXIS_WIDTH_DP.dp.toPx()
    drawLine(colors.axis, Offset(x, area.top), Offset(x, area.bottom), width, pathEffect = dashEffect())
    val head = ARROW_HEAD_DP.dp.toPx()
    drawLine(colors.axis, Offset(x, area.arrowTop), Offset(x, size.height), width)
    drawLine(colors.axis, Offset(x, area.arrowTop), Offset(x - head, area.arrowTop + head), width)
    drawLine(colors.axis, Offset(x, area.arrowTop), Offset(x + head, area.arrowTop + head), width)
}

private fun DrawScope.dashEffect(): PathEffect =
    PathEffect.dashPathEffect(floatArrayOf(DASH_ON_DP.dp.toPx(), DASH_OFF_DP.dp.toPx()))

/** Alto del lienzo. Con la letra al 200 % las marcas ocupan más y el dibujo se estrecha, no se parte. */
private val CHART_PLOT_HEIGHT = 240.dp

private const val LABEL_GAP_DP = 4f
private const val ARROW_HEIGHT_DP = 10f
private const val ARROW_HEAD_DP = 4f
private const val POINT_RADIUS_DP = 4f
private const val POINT_STROKE_DP = 1.5f
private const val GRID_WIDTH_DP = 1f
private const val AXIS_WIDTH_DP = 1.5f
private const val CURVE_WIDTH_DP = 2f
private const val TARGET_WIDTH_DP = 2f
private const val DASH_ON_DP = 4f
private const val DASH_OFF_DP = 4f

/** El anillo del sondeo y el lado del cuadrado, en radios del punto. */
private const val PROBE_RING = 2f
private const val SQUARE_SIDE = 1.8f

/** La banda de la curva, translúcida: por debajo se tienen que seguir viendo los puntos. */
private const val BAND_ALPHA = 0.18f
