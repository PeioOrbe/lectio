// Una función de dibujo por capa de los dos gráficos del panel —rejilla, marcas, línea, puntos, barras, rayado—, y
// ninguna hace dos cosas: partirlas en dos ficheros separaría el dibujo de su geometría.
@file:Suppress("TooManyFunctions")

package app.lectio.feature.strength

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.lectio.engine.strength.DayBest
import app.lectio.engine.strength.SessionTonnage
import app.lectio.engine.strength.Tonnage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ceil

/*
 * Los dos gráficos del panel de la fuerza (maqueta «Panel A»), **con `Canvas` y no con Vico**, como el panel de la
 * lectura (`ComprehensionChartPlot`, decidido el 26-09-2026, docs/07 §8.1 y docs/02 §1): lo que piden —la etiqueta de
 * la mejor serie sobre su punto, y un tonelaje incompleto que **no es una barra baja**— son capas a medida en
 * cualquier biblioteca, y con `Canvas` son unas funciones de `DrawScope` que no dependen de la versión de ninguna.
 *
 * Qué canal lleva cada dato, que es lo que P1 mira:
 * - **La mejor serie de cada día**, un punto a la altura de su carga, unidos por una línea solo entre días seguidos
 *   con carga: un día con la carga sin medir no tiene punto —no se sabe con cuánto— y **corta la línea**, que si no
 *   diría que entre los dos de al lado no pasó nada. Ese día sí tiene su fecha en el eje, y la pantalla lo dice debajo.
 * - **El tonelaje** va en barras desde 0, y uno **incompleto** no tiene barra: tiene una columna rayada de arriba
 *   abajo con el borde de trazos, que no es un alto y no se puede leer como uno, con «incompleto» encima si cabe y en
 *   la leyenda siempre.
 *
 * Escribe texto dentro del lienzo —las marcas de los ejes, la etiqueta de la mejor serie—, medido con `TextMeasurer`,
 * así que crece con la letra del sistema. Este lienzo no presenta nada que se mida (CLAUDE.md, regla 4).
 */

/**
 * La mejor serie de cada día ([days], en orden de fecha), con la de [highlight] —la mejor del periodo— más grande y
 * con su etiqueta ([highlightLabel], «100 × 5»). [description] es lo que oye TalkBack, obligatorio como en el de la
 * lectura: un gráfico sin descripción no existe para quien no lo ve.
 */
@Composable
internal fun BestByDayChart(
    days: List<DayBest>,
    highlight: LocalDate?,
    highlightLabel: String?,
    description: String,
    modifier: Modifier = Modifier,
) {
    val loads = days.mapNotNull { it.best?.loadKg }
    val axis = StrengthPanelMapping.axis(loads, fromZero = false, minSpan = BEST_AXIS_MIN_SPAN_KG) ?: return
    val colors = chartColors()
    val labelStyle = MaterialTheme.typography.labelMedium
    val markStyle = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
    val measurer = rememberTextMeasurer()
    val dates = dayLabels(days.map { it.date })
    val yLabels = axisLabels(axis)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(chartHeight(BEST_CHART_HEIGHT))
            .clearAndSetSemantics { contentDescription = description },
    ) {
        val y = yLabels.map { (value, text) -> value to measure(measurer, text, labelStyle) }
        val x = dates.map { measure(measurer, it, labelStyle) }
        val mark = highlightLabel?.let { measure(measurer, it, markStyle) }
        val area = areaOf(y, x, top = (mark?.size?.height?.toFloat() ?: 0f) + GAP_DP.dp.toPx())
        drawGrid(area, axis, y, colors)
        drawXLabels(area, x, colors.label)
        drawBestLine(area, axis, days, colors.accent)
        val best = days.indexOfFirst { it.date == highlight && it.best != null }
        if (best >= 0 && mark != null) {
            val center = area.pointAt(best, days.size, axis.fractionOf(checkNotNull(days[best].best).loadKg))
            drawCircle(colors.accent, HIGHLIGHT_RADIUS_DP.dp.toPx(), center)
            drawText(
                mark,
                color = colors.ink,
                topLeft = Offset(
                    (center.x - mark.size.width / 2f).coerceIn(area.left, size.width - mark.size.width),
                    center.y - HIGHLIGHT_RADIUS_DP.dp.toPx() - GAP_DP.dp.toPx() - mark.size.height,
                ),
            )
        }
    }
}

/**
 * El tonelaje de cada sesión ([sessions], en orden de inicio): barras desde 0 las completas, y columnas rayadas de
 * arriba abajo las incompletas, con [incompleteLabel] encima si cabe. Sin ninguna completa, no hay eje que marcar: solo
 * la línea de abajo.
 */
@Composable
internal fun TonnageChart(
    sessions: List<SessionTonnage>,
    incompleteLabel: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val complete = sessions.mapNotNull { (it.tonnage as? Tonnage.Complete)?.kg }
    val axis = StrengthPanelMapping.axis(complete, fromZero = true)
    val colors = chartColors()
    val labelStyle = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val dates = dayLabels(sessions.map { it.date })
    val yLabels = axis?.let { axisLabels(it) }.orEmpty()
    Canvas(
        modifier
            .fillMaxWidth()
            .height(chartHeight(TONNAGE_CHART_HEIGHT))
            .clearAndSetSemantics { contentDescription = description },
    ) {
        val y = yLabels.map { (value, text) -> value to measure(measurer, text, labelStyle) }
        val x = dates.map { measure(measurer, it, labelStyle) }
        val incomplete = measure(measurer, incompleteLabel, labelStyle)
        val area = areaOf(y, x, top = incomplete.size.height + GAP_DP.dp.toPx())
        if (axis != null) drawGrid(area, axis, y, colors) else drawBaseline(area, colors)
        drawXLabels(area, x, colors.label)
        sessions.forEachIndexed { index, session ->
            drawTonnage(area, index, sessions.size, session.tonnage, axis, incomplete, colors)
        }
    }
}

/**
 * El tonelaje de la sesión [index] de [count]: una barra desde 0 si está completo; si no, una columna rayada de arriba
 * abajo, con [incomplete] —«incompleto»— encima si cabe en su hueco.
 */
@Suppress("LongParameterList") // la geometría, el dato y cómo se pinta, cada uno con su nombre
private fun DrawScope.drawTonnage(
    area: ChartArea,
    index: Int,
    count: Int,
    tonnage: Tonnage,
    axis: ChartAxis?,
    incomplete: TextLayoutResult,
    colors: ChartColors,
) {
    val slot = area.width / count.coerceAtLeast(1)
    val barWidth = (slot * BAR_FRACTION).coerceAtMost(MAX_BAR_DP.dp.toPx())
    val center = area.left + slot * (index + HALF)
    val left = center - barWidth / 2f
    if (tonnage is Tonnage.Complete && axis != null) {
        val top = area.bottom - axis.fractionOf(tonnage.kg) * area.height
        val corner = CornerRadius(BAR_CORNER_DP.dp.toPx())
        drawRoundRect(colors.bar, Offset(left, top), Size(barWidth, area.bottom - top), corner)
    } else {
        drawIncomplete(Rect(left, area.top, left + barWidth, area.bottom), colors)
        if (incomplete.size.width <= slot) {
            drawText(incomplete, colors.ink, Offset(center - incomplete.size.width / 2f, 0f))
        }
    }
}

/** Los colores de los dos gráficos, del tema: ninguno lleva un dato que no lleve también la forma. */
private data class ChartColors(
    val accent: Color,
    val bar: Color,
    val ink: Color,
    val label: Color,
    val grid: Color,
    val axis: Color,
    val hatch: Color,
)

@Composable
private fun chartColors(): ChartColors {
    val scheme = MaterialTheme.colorScheme
    return ChartColors(
        accent = scheme.primary,
        bar = scheme.onSurface.copy(alpha = BAR_ALPHA),
        ink = scheme.onSurface,
        label = scheme.onSurfaceVariant,
        grid = scheme.outlineVariant,
        axis = scheme.outline,
        // Con el texto secundario y no con `outline`: desde la paleta de la fase 11, `outline` es el gris claro de los
        // bordes, y la columna que dice «aquí falta un número» casi no se veía sobre el fondo (G890).
        hatch = scheme.onSurfaceVariant.copy(alpha = HATCH_ALPHA),
    )
}

/** Las marcas del eje de [axis], en kilos: «100 kg», «4.000 kg». */
@Composable
private fun axisLabels(axis: ChartAxis): List<Pair<Double, String>> {
    val locale = screenLocale()
    return axis.ticks.map { it to stringResource(R.string.strength_kg, kgAmount(it, locale)) }
}

/**
 * El alto de un lienzo, que crece con la letra del sistema hasta el doble: con la letra grande, las marcas ocupan más,
 * y sin crecer el dibujo se quedaría en una franja.
 */
@Composable
private fun chartHeight(base: Dp): Dp = base * LocalDensity.current.fontScale.coerceIn(1f, MAX_CHART_SCALE)

/** Las fechas del eje: «14 oct», «Oct 14», con el idioma de la pantalla. */
@Composable
private fun dayLabels(dates: List<LocalDate>): List<String> {
    val locale = screenLocale()
    val format = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, DAY_SKELETON), locale)
    return dates.map { it.format(format) }
}

/** El rectángulo del dibujo, en píxeles del lienzo. */
private data class ChartArea(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    /** Dónde empieza la fila de fechas. */
    val labelsTop: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /** El centro del hueco [index] de [count], a la altura [fraction] (0 abajo, 1 arriba). */
    fun pointAt(
        index: Int,
        count: Int,
        fraction: Float,
    ): Offset {
        val slot = width / count.coerceAtLeast(1)
        return Offset(left + slot * (index + HALF), bottom - fraction * height)
    }
}

/** A la izquierda cabe la marca más ancha; abajo, la fila de fechas; arriba, [top] para lo que va encima. */
private fun DrawScope.areaOf(
    yLabels: List<Pair<Double, TextLayoutResult>>,
    xLabels: List<TextLayoutResult>,
    top: Float,
): ChartArea {
    val gap = GAP_DP.dp.toPx()
    val yWidth = yLabels.maxOfOrNull { it.second.size.width.toFloat() } ?: 0f
    val xHeight = xLabels.maxOfOrNull { it.size.height.toFloat() } ?: 0f
    val bottom = size.height - gap - xHeight
    return ChartArea(left = yWidth + gap, top = top, right = size.width, bottom = bottom, labelsTop = bottom + gap)
}

/** La rejilla, con cada marca del eje a la altura de su línea, y la línea de abajo. */
private fun DrawScope.drawGrid(
    area: ChartArea,
    axis: ChartAxis,
    yLabels: List<Pair<Double, TextLayoutResult>>,
    colors: ChartColors,
) {
    val gap = GAP_DP.dp.toPx()
    yLabels.forEach { (value, layout) ->
        val y = area.bottom - axis.fractionOf(value) * area.height
        drawLine(colors.grid, Offset(area.left, y), Offset(area.right, y), GRID_DP.dp.toPx())
        drawText(layout, colors.label, Offset(area.left - gap - layout.size.width, y - layout.size.height / 2f))
    }
    drawBaseline(area, colors)
}

private fun DrawScope.drawBaseline(
    area: ChartArea,
    colors: ChartColors,
) {
    drawLine(colors.axis, Offset(area.left, area.bottom), Offset(area.right, area.bottom), AXIS_DP.dp.toPx())
}

/**
 * Las fechas bajo cada hueco, saltando las que no caben: una de cada tantas, empezando por la primera, de modo que
 * ninguna pise a la siguiente.
 */
private fun DrawScope.drawXLabels(
    area: ChartArea,
    labels: List<TextLayoutResult>,
    color: Color,
) {
    if (labels.isEmpty()) return
    val slot = area.width / labels.size
    val widest = labels.maxOf { it.size.width } + GAP_DP.dp.toPx()
    val every = ceil(widest / slot).toInt().coerceAtLeast(1)
    labels.forEachIndexed { index, layout ->
        if (index % every != 0) return@forEachIndexed
        val center = area.left + slot * (index + HALF)
        val x = (center - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
        drawText(layout, color, Offset(x, area.labelsTop))
    }
}

/** La línea y los puntos de la mejor serie, cortada en cada día sin carga. */
private fun DrawScope.drawBestLine(
    area: ChartArea,
    axis: ChartAxis,
    days: List<DayBest>,
    color: Color,
) {
    val points = days.mapIndexed { index, day ->
        day.best?.let { area.pointAt(index, days.size, axis.fractionOf(it.loadKg)) }
    }
    clipRect(left = area.left, top = 0f, right = size.width, bottom = area.bottom + POINT_RADIUS_DP.dp.toPx()) {
        points.zipWithNext().forEach { (from, to) ->
            if (from != null && to != null) drawLine(color, from, to, LINE_DP.dp.toPx())
        }
        points.filterNotNull().forEach { drawCircle(color, POINT_RADIUS_DP.dp.toPx(), it) }
    }
}

/** Una columna incompleta: rayada de arriba abajo y con el borde de trazos, que no es un alto. */
private fun DrawScope.drawIncomplete(
    rect: Rect,
    colors: ChartColors,
) {
    val step = HATCH_STEP_DP.dp.toPx()
    clipRect(rect.left, rect.top, rect.right, rect.bottom) {
        var offset = -rect.height
        while (offset < rect.width) {
            drawLine(
                colors.hatch,
                Offset(rect.left + offset, rect.bottom),
                Offset(rect.left + offset + rect.height, rect.top),
                HATCH_DP.dp.toPx(),
            )
            offset += step
        }
    }
    drawRoundRect(
        colors.axis,
        rect.topLeft,
        rect.size,
        CornerRadius(BAR_CORNER_DP.dp.toPx()),
        style = Stroke(
            width = OUTLINE_DP.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(DASH_ON_DP.dp.toPx(), DASH_OFF_DP.dp.toPx())),
        ),
    )
}

private fun measure(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
): TextLayoutResult = measurer.measure(AnnotatedString(text), style, softWrap = false, maxLines = 1)

/** El esqueleto de la fecha del eje: el día y el mes abreviado, en el orden de cada idioma. */
private const val DAY_SKELETON = "dMMM"

/** Alto de los lienzos con la letra de fábrica; con la grande crecen ([chartHeight]). */
private val BEST_CHART_HEIGHT: Dp = 230.dp
private val TONNAGE_CHART_HEIGHT: Dp = 200.dp

/** Lo más que crecen los lienzos con la letra del sistema: el doble. */
private const val MAX_CHART_SCALE = 2f

/**
 * Lo que abarca como poco el eje de la mejor serie 🟦: diez kilos, lo que va de una carga a la siguiente con los discos
 * del usuario. Con menos, medio kilo de peso corporal llenaría el gráfico entero.
 */
private const val BEST_AXIS_MIN_SPAN_KG = 10.0

private const val HALF = 0.5f
private const val GAP_DP = 6f
private const val GRID_DP = 1f
private const val AXIS_DP = 1.5f
private const val LINE_DP = 3f
private const val POINT_RADIUS_DP = 6f
private const val HIGHLIGHT_RADIUS_DP = 8f
private const val BAR_FRACTION = 0.62f
private const val MAX_BAR_DP = 56f
private const val BAR_CORNER_DP = 4f
private const val HATCH_STEP_DP = 8f
private const val HATCH_DP = 3f
private const val OUTLINE_DP = 1.5f
private const val DASH_ON_DP = 5f
private const val DASH_OFF_DP = 4f

/** Las barras, del color del texto pero sin su fuerza: el acento es para la mejor serie. */
private const val BAR_ALPHA = 0.8f
private const val HATCH_ALPHA = 0.55f
