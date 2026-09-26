package app.lectio.feature.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectio.core.model.ImportProvenance
import app.lectio.domain.LeftOutReadings
import app.lectio.engine.metrics.ScoreFormula
import kotlin.math.roundToInt

/*
 * Lo que comparten las tarjetas de docs/07 §8.2: el marco de una tarjeta, las notas de letra pequeña y
 * los tres dibujos —dispersión, serie con su ±, dos series sobre el mismo eje de tiempo—.
 *
 * Las dos decisiones que este fichero impone a todas las tarjetas, y que son de P1 (docs/00, docs/07 §8.3):
 *
 * 1. **En una dispersión la comprensión va en el punto, no en una leyenda.** [ComprehensionDot] la pide
 *    como `Double` y **no admite null**: no hay forma de dibujar un punto de una lectura sin ella, que es
 *    lo que la convertiría en «un WPM de resultado solo». Y va en la **geometría** del punto —el sector
 *    relleno—, no en su color: un punto que solo se distingue por el tono se lee sin comprensión en escala
 *    de grises o para un lector daltónico. El color acompaña; el sector es el dato.
 * 2. **Los ejes salen de cero y no se estiran entre el menor y el mayor** (docs/07 §4, el mismo criterio
 *    que la serie del resumen de un ejercicio): estirar una serie de tres umbrales convierte el ruido en
 *    una pendiente. Lo que el dibujo no hace es decir si subir es mejorar (P2): eso lo dice el texto de
 *    cada tarjeta, y en las exposiciones mejorar es bajar.
 *
 * Lo que este fichero **no** hace: escribir texto dentro del lienzo. Los ejes se nombran en `Text` encima
 * y debajo del dibujo, con sus extremos en números, para que la letra crezca con la del sistema y para que
 * TalkBack los lea (docs/07 §10); el lienzo lleva su propia descripción, que es la única forma de que un
 * dibujo diga algo sin verlo.
 */

/**
 * Un punto de una dispersión: una **lectura medida**, con su comprensión dentro.
 *
 * @property x la abscisa ya en su unidad (WPM pedido, WPM real, horas de retraso…).
 * @property y la ordenada en su unidad.
 * @property comprehension 0..1 **bruta**, la que se enseña (docs/10 §175a). Obligatoria: ver el
 *   encabezado del fichero.
 * @property marked el punto es de otra condición y se dibuja con otra forma, no con otro color: un
 *   **sondeo**, que lee por encima del techo a propósito (docs/04 §6.5), o una sonda de retención
 *   respondida **fuera de plazo** (docs/10 §95b). Ninguno se descarta; los dos se distinguen.
 */
internal data class ComprehensionDot(
    val x: Double,
    val y: Double,
    val comprehension: Double,
    val marked: Boolean = false,
) {
    init {
        require(comprehension in 0.0..1.0) { "la comprensión de un punto va de 0 a 1: $comprehension" }
    }
}

/**
 * Un punto de una serie temporal, con su ± si lo hay.
 *
 * @property plusMinus el semiancho de la banda, o **null si no se sabe**: no es un ±0 (`SustainableBand`),
 *   y sin él no se dibuja ninguna barra, porque una barra de ancho cero es una incertidumbre inventada.
 * @property limit el valor es un **límite** y no una medida —un umbral contra un extremo de la rejilla
 *   (docs/01 §2.13)—: se dibuja hueco y queda fuera de cualquier recta.
 */
internal data class SeriesDot(
    val x: Double,
    val y: Double,
    val plusMinus: Double? = null,
    val limit: Boolean = false,
)

/** El marco de una tarjeta del panel: su título y lo que le toque debajo. */
@Composable
internal fun CardFrame(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Una línea de letra pequeña: lo que la tarjeta deja fuera, su denominador, sus avisos. */
@Composable
internal fun CardNote(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

/** Una cifra con su nombre; [value] vacío es «no hay número», y entonces no se escribe ninguno. */
@Composable
internal fun CardFigure(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

/** Un porcentaje entero: la escala en la que se enseña la comprensión (docs/10 §175a). */
@Composable
internal fun percentText(value: Double): String =
    stringResource(R.string.stats_card_percent, (value * PERCENT_SCALE).roundToInt())

/** «sin medir», que es lo que se dice de lo que no se midió (docs/00 P1): nunca un 0. */
@Composable
internal fun unmeasuredText(): String = stringResource(R.string.stats_card_unmeasured)

/**
 * Lo que un agregado no dibuja, con el motivo de cada lectura (docs/07 §8.3: un gráfico dice lo que no
 * dibuja). No escribe nada si no deja nada fuera: una línea de ceros haría ruido en las demás.
 *
 * Escribe **los cuatro huecos que `LeftOutReadings.of` rellena** y no el quinto: `noSpeedAxis` lo cuenta
 * quien dibuja el eje de velocidad del gráfico de §8.1, que tiene su propia cadena
 * (`stats_chart_left_out`), y ninguna tarjeta lo calcula. Escribirlo aquí ponía «0 sin velocidad para el
 * eje» dos líneas debajo de una frase que decía que sí las había: un 0 que no es un recuento, sino un
 * hueco que nadie llenó.
 */
@Composable
internal fun LeftOutNote(leftOut: LeftOutReadings) {
    if (leftOut.isEmpty) return
    CardNote(
        stringResource(
            R.string.stats_card_left_out,
            leftOut.notMeasured,
            leftOut.excludedFromAnalysis,
            leftOut.inCount,
            leftOut.noEffectiveSpeed,
        ),
    )
}

/**
 * Con qué fórmula se calculó la velocidad efectiva que la tarjeta enseña, y qué lecturas deja fuera por no
 * compartirla (`SameScoreFormula`, docs/04 §7.2, docs/10 §122d).
 *
 * Va en las tres tarjetas que enseñan velocidad efectiva —«Comparación de modos», «Transferencia» y la
 * segunda serie de «Ejercicios»—, porque las dos fórmulas elegibles en Ajustes dan **números distintos del
 * mismo par de velocidad y comprensión**: sin decirlo, una serie sube o baja por un ajuste y se lee como si
 * fuera del lector.
 */
@Composable
internal fun ScoreFormulaNote(
    formulaId: String?,
    otherFormula: Int,
    unknownFormula: Int,
) {
    // El **nombre** de la fórmula, no su identificador: `chance_corrected_v1` es una clave interna y
    // en pantalla no dice nada. Se nombra como la nombra Ajustes, que es donde el lector la eligió.
    if (formulaId != null) {
        CardNote(stringResource(R.string.stats_card_score_formula, stringResource(scoreFormulaLabel(formulaId))))
    }
    if (otherFormula > 0 || unknownFormula > 0) {
        CardNote(stringResource(R.string.stats_card_score_formula_left_out, otherFormula, unknownFormula))
    }
}

/**
 * El nombre de una fórmula de velocidad efectiva, el mismo que usa Ajustes (docs/10 §122d).
 *
 * Un identificador desconocido —una fila de una versión futura, o el centinela— cae en la de por defecto:
 * es la que el proyecto usa salvo que se diga lo contrario, y **no** se inventa un nombre para algo que no
 * se reconoce.
 */
/**
 * El nombre de una fórmula de dificultad, por lo mismo que [scoreFormulaLabel]: `DIFFICULTY_1` es la
 * clave con la que la fila dice con qué se midió, y en pantalla no dice nada.
 *
 * Solo hay una fórmula, así que cualquier otra clave —una fila de una versión futura— se dice
 * **desconocida** y no se disfraza de la que hay.
 */
@StringRes
internal fun difficultyFormulaLabel(formulaId: String): Int = if (formulaId == ImportProvenance.DIFFICULTY_FORMULA) {
    R.string.stats_card_difficulty_formula_app
} else {
    R.string.stats_card_formula_unknown
}

@StringRes
internal fun scoreFormulaLabel(formulaId: String): Int = when (formulaId) {
    ScoreFormula.THRESHOLDED -> R.string.stats_card_score_formula_thresholded
    else -> R.string.stats_card_score_formula_chance_corrected
}

/**
 * El tramo de comprensión de una dispersión, **para su descripción**: la comprensión de cada punto vive en
 * el sector relleno, que está dentro del lienzo y TalkBack no lee, mientras el tope del eje —a veces un WPM
 * de resultado— sí se lee en un `Text`. Sin esto, quien no ve el dibujo oye un WPM sin su comprensión, que
 * es lo que P1 prohíbe (docs/00, docs/07 §8.3); con esto, la descripción dice las dos cosas, como hace
 * `stats_chart_description` con el gráfico de §8.1.
 */
@Composable
internal fun comprehensionRangeText(dots: List<ComprehensionDot>): String {
    val from = dots.minOfOrNull { it.comprehension }
    val to = dots.maxOfOrNull { it.comprehension }
    return when {
        // sin puntos no hay tramo. No debería llegar aquí —quien describe una dispersión la ha dibujado—, y
        // se resuelve sin excepción porque este texto se calcula **antes** de entrar en el dibujo.
        from == null || to == null -> stringResource(R.string.stats_card_no_points)
        from == to -> stringResource(R.string.stats_card_dot_range_same, percentText(from))
        else -> stringResource(R.string.stats_card_dot_range, percentText(from), percentText(to))
    }
}

/**
 * La dispersión de las dos tarjetas que la piden —«Fatiga vs. velocidad» y «Retrocesos»— y de la curva de
 * olvido, con **la comprensión en cada punto**.
 *
 * Los dos ejes van de 0 al máximo de los datos, nunca del menor al mayor, y sus extremos se escriben
 * fuera del lienzo: [yAxis] encima y [xAxis] debajo. **Los dos reciben el tope que de verdad se dibuja** y
 * no el dato pelado: el eje tiene un mínimo ([MIN_AXIS_SPAN]) para que una sola medida diminuta no ocupe
 * todo el alto, y rotularlo con el dato declararía un eje que no es el del dibujo —el caso normal de la
 * retención de hoy, donde el único retraso medido son minutos—. Quien llama solo pone la unidad, que es lo
 * único que sabe. [description] es lo que oye TalkBack, y con puntos que no se pueden tocar es lo único
 * que tiene: quien llama pone ahí los recuentos y el tramo de comprensión ([comprehensionRangeText]), no
 * «gráfico».
 */
@Composable
internal fun ComprehensionScatter(
    dots: List<ComprehensionDot>,
    yAxis: @Composable (Double) -> String,
    xAxis: @Composable (Double) -> String,
    description: String,
    modifier: Modifier = Modifier,
    xTop: Double? = null,
    yTop: Double? = null,
) {
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val dotColor = MaterialTheme.colorScheme.primary
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (dots.isEmpty()) {
            // Sin puntos no se dibuja un lienzo vacío con dos ejes —parece una medida que salió plana— ni se
            // rotula el extremo de un eje que no está.
            CardNote(stringResource(R.string.stats_card_no_points))
        } else {
            // El tope de un eje con escala propia lo pone quien llama —la fatiga va de 0 a 10 y el eje lo
            // dice aunque nadie haya declarado un 10—; el de una magnitud sin tope, los datos.
            val xMax = maxOf(xTop ?: dots.maxOf { it.x }, MIN_AXIS_SPAN)
            val yMax = maxOf(yTop ?: dots.maxOf { it.y }, MIN_AXIS_SPAN)
            CardNote(yAxis(yMax))
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(PLOT_HEIGHT)
                    .semantics { contentDescription = description },
            ) {
                drawAxes(axisColor)
                dots.forEach { dot ->
                    drawComprehensionDot(
                        center = plotOffset(dot.x / xMax, dot.y / yMax),
                        comprehension = dot.comprehension,
                        color = dotColor,
                        marked = dot.marked,
                    )
                }
            }
            CardNote(xAxis(xMax))
        }
    }
}

/**
 * La clave del dibujo: tres puntos de ejemplo con su comprensión escrita al lado. Va **debajo de toda
 * dispersión**, porque un sector relleno no se lee si nadie dice qué mide, y entonces el punto volvería a
 * ser un WPM suelto.
 */
@Composable
internal fun ComprehensionDotKey() {
    val dotColor = MaterialTheme.colorScheme.primary
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KEY_EXAMPLES.forEach { value ->
                Canvas(Modifier.size(KEY_DOT_SIZE)) {
                    drawComprehensionDot(
                        center = Offset(size.width / 2f, size.height / 2f),
                        comprehension = value,
                        color = dotColor,
                        marked = false,
                        radius = size.minDimension / 2f - KEY_DOT_INSET_DP.dp.toPx(),
                    )
                }
                Text(percentText(value), style = MaterialTheme.typography.labelSmall)
            }
        }
        CardNote(stringResource(R.string.stats_card_dot_key))
    }
}

/**
 * Una serie temporal con su ± por punto: la de «Velocidad sostenible».
 *
 * Las barras son **por punto** y no una banda continua a propósito: un punto sin ± (`SustainableBand.
 * Unknown`) no tiene banda, y una banda continua tendría que inventar su ancho para pasar por encima de
 * él. Los puntos van igualmente espaciados por **orden** y no por fecha, como la recta de
 * `DashboardTrend`: con un parón de tres semanas, el calendario se lleva todo el ancho.
 *
 * [yAxis] recibe el tope **que se dibuja**, por lo mismo que en [ComprehensionScatter]: quien llamaba lo
 * calculaba otra vez por su cuenta y sin el mínimo del eje, así que las dos cuentas podían no coincidir.
 */
@Composable
internal fun BandedSeriesPlot(
    dots: List<SeriesDot>,
    yAxis: @Composable (Double) -> String,
    xAxis: String,
    description: String,
    modifier: Modifier = Modifier,
) {
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val lineColor = MaterialTheme.colorScheme.primary
    val top = maxOf(dots.maxOfOrNull { it.y + (it.plusMinus ?: 0.0) } ?: 0.0, MIN_AXIS_SPAN)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CardNote(yAxis(top))
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(PLOT_HEIGHT)
                .semantics { contentDescription = description },
        ) {
            drawAxes(axisColor)
            val width = LINE_WIDTH_DP.dp.toPx()
            val centers = dots.mapIndexed { index, dot ->
                plotOffset(fraction(index, dots.size), dot.y / top)
            }
            centers.zipWithNext { from, to ->
                drawLine(color = lineColor, start = from, end = to, strokeWidth = width)
            }
            dots.forEachIndexed { index, dot ->
                val band = dot.plusMinus
                if (band != null) {
                    drawLine(
                        color = lineColor,
                        start = plotOffset(fraction(index, dots.size), (dot.y - band) / top),
                        end = plotOffset(fraction(index, dots.size), (dot.y + band) / top),
                        strokeWidth = BAND_WIDTH_DP.dp.toPx(),
                    )
                }
                drawCircle(color = lineColor, radius = DOT_RADIUS_DP.dp.toPx(), center = centers[index])
            }
        }
        CardNote(xAxis)
    }
}

/**
 * Dos series sobre el mismo eje de tiempo, cada una con **su** escala: la tarjeta «Ejercicios».
 *
 * Que las escalas sean dos es lo que hay que decir en voz alta, y la tarjeta lo dice: se puede comparar
 * la **forma**, no los valores, y **no hay coeficiente ni valor p** (docs/07 §8.2, docs/10 §131). Las dos
 * se distinguen por el trazo —continuo y discontinuo— y no por el color, por lo mismo que la comprensión
 * va en la geometría del punto.
 *
 * [invertFirst] pone lo mejor arriba cuando lo mejor es lo más bajo, que es lo que pasa con una
 * exposición: sin eso, una serie que mejora bajaría. La tarjeta escribe cuál es cuál; el dibujo no
 * afirma que bajar sea mejorar (P2).
 */
@Composable
internal fun TwoSeriesPlot(
    first: List<SeriesDot>,
    second: List<SeriesDot>,
    invertFirst: Boolean,
    description: String,
    modifier: Modifier = Modifier,
) {
    val axisColor = MaterialTheme.colorScheme.onSurfaceVariant
    val firstColor = MaterialTheme.colorScheme.primary
    val secondColor = MaterialTheme.colorScheme.tertiary
    val xFrom = minOf(first.minOfOrNull { it.x } ?: 0.0, second.minOfOrNull { it.x } ?: 0.0)
    val xTo = maxOf(first.maxOfOrNull { it.x } ?: 0.0, second.maxOfOrNull { it.x } ?: 0.0)
    Canvas(
        modifier
            .fillMaxWidth()
            .height(PLOT_HEIGHT)
            .semantics { contentDescription = description },
    ) {
        drawAxes(axisColor)
        // el mismo tramo de tiempo para las dos: es el único eje que comparten
        val time = xFrom..xTo
        drawSeries(dots = first, color = firstColor, xRange = time, invert = invertFirst, dashed = false)
        drawSeries(dots = second, color = secondColor, xRange = time, invert = false, dashed = true)
    }
}

/** Los dos ejes: el de la izquierda y el de abajo, sin rejilla ni marco. */
private fun DrawScope.drawAxes(color: Color) {
    val inset = PLOT_INSET_DP.dp.toPx()
    val width = AXIS_WIDTH_DP.dp.toPx()
    val bottom = size.height - inset
    drawLine(color = color, start = Offset(inset, 0f), end = Offset(inset, bottom), strokeWidth = width)
    drawLine(
        color = color,
        start = Offset(inset, bottom),
        end = Offset(size.width, bottom),
        strokeWidth = width,
    )
}

/**
 * Un punto con su comprensión dentro: el círculo entero es el 100 % y el sector relleno, lo que se
 * comprendió. [marked] le añade un cuadro alrededor —otra **forma**, no otro color—.
 */
private fun DrawScope.drawComprehensionDot(
    center: Offset,
    comprehension: Double,
    color: Color,
    marked: Boolean,
    radius: Float = DOT_RADIUS_DP.dp.toPx(),
) {
    drawCircle(color = color, radius = radius, center = center, style = Stroke(width = LINE_WIDTH_DP.dp.toPx()))
    drawArc(
        color = color,
        startAngle = SECTOR_START,
        sweepAngle = (SECTOR_FULL * comprehension).toFloat(),
        useCenter = true,
        topLeft = Offset(center.x - radius, center.y - radius),
        size = Size(radius * 2f, radius * 2f),
    )
    if (marked) {
        val side = radius * MARK_SIDE
        drawRect(
            color = color,
            topLeft = Offset(center.x - side, center.y - side),
            size = Size(side * 2f, side * 2f),
            style = Stroke(width = LINE_WIDTH_DP.dp.toPx()),
        )
    }
}

/**
 * Una de las dos series de [TwoSeriesPlot]: su línea y sus puntos, los límites huecos.
 *
 * [xRange] es el tramo de tiempo **de las dos series juntas** y va como un solo parámetro, no como dos
 * extremos: dos series sobre el mismo eje comparten ese tramo, y separarlo en `xFrom` y `xTo` permitía
 * pasarle a cada una el suyo, que es exactamente lo que este dibujo no hace.
 */
/**
 * El tope que una serie usa **de verdad** en su eje, con el suelo aplicado.
 *
 * Existe para que quien rotula y quien dibuja no puedan discrepar: con datos por debajo del suelo, el eje
 * se dibuja hasta [MIN_AXIS_SPAN] y un rótulo construido con el máximo pelado declararía un eje que no es.
 * Vale 0 con la serie vacía, y entonces no hay eje que rotular.
 */
internal fun seriesAxisTop(dots: List<SeriesDot>): Double =
    dots.maxOfOrNull { it.y }?.let { maxOf(it, MIN_AXIS_SPAN) } ?: 0.0

private fun DrawScope.drawSeries(
    dots: List<SeriesDot>,
    color: Color,
    xRange: ClosedFloatingPointRange<Double>,
    invert: Boolean,
    dashed: Boolean,
) {
    if (dots.isEmpty()) return
    val top = seriesAxisTop(dots)
    val span = (xRange.endInclusive - xRange.start).takeIf { it > 0.0 }
    val line = LINE_WIDTH_DP.dp.toPx()
    val radius = DOT_RADIUS_DP.dp.toPx()
    val effect = if (dashed) {
        PathEffect.dashPathEffect(floatArrayOf(DASH_ON_DP.dp.toPx(), DASH_OFF_DP.dp.toPx()))
    } else {
        null
    }
    val centers = dots.map { dot ->
        val x = span?.let { (dot.x - xRange.start) / it } ?: MIDDLE
        val y = dot.y / top
        plotOffset(x, if (invert) 1.0 - y else y)
    }
    centers.zipWithNext { from, to ->
        drawLine(color = color, start = from, end = to, strokeWidth = line, pathEffect = effect)
    }
    dots.forEachIndexed { index, dot ->
        if (dot.limit) {
            drawCircle(color = color, radius = radius, center = centers[index], style = Stroke(line))
        } else {
            drawCircle(color = color, radius = radius, center = centers[index])
        }
    }
}

/**
 * Dónde cae una fracción `0..1` de los dos ejes dentro del lienzo, con el margen de los ejes.
 *
 * El margen se reserva **también arriba**: un punto en el extremo del eje se dibuja centrado en el borde, y
 * el lienzo le recortaría media circunferencia —justo la mitad en la que se lee su sector—.
 */
private fun DrawScope.plotOffset(
    x: Double,
    y: Double,
): Offset {
    val inset = PLOT_INSET_DP.dp.toPx()
    val bottom = size.height - inset
    val width = (size.width - inset).coerceAtLeast(1f)
    val height = (bottom - inset).coerceAtLeast(1f)
    return Offset(
        x = inset + (x.coerceIn(0.0, 1.0) * width).toFloat(),
        y = bottom - (y.coerceIn(0.0, 1.0) * height).toFloat(),
    )
}

/** La posición de un punto por su orden, repartida por igual: con uno solo, en medio. */
private fun fraction(
    index: Int,
    count: Int,
): Double = if (count <= 1) MIDDLE else index.toDouble() / (count - 1)

private const val PERCENT_SCALE = 100
private const val MIDDLE = 0.5
private const val SECTOR_START = -90f
private const val SECTOR_FULL = 360.0
private const val MARK_SIDE = 1.7f
private const val MIN_AXIS_SPAN = 1.0

/** Los ejemplos de la clave: un cuarto, la mitad y el círculo entero. */
private val KEY_EXAMPLES = listOf(0.25, 0.5, 1.0)

private val PLOT_HEIGHT = 140.dp
private val KEY_DOT_SIZE = 20.dp

/*
 * Todas las medidas del dibujo van en **dp** y se convierten con `.dp.toPx()` dentro del `DrawScope`, que
 * trabaja en píxeles. Como números crudos, un radio de 7 eran 2,7 dp en la densidad de las capturas: en un
 * círculo de 5 dp no se distingue un sector del 25 % de uno del 100 %, y el sector es el único canal que
 * lleva la comprensión (docs/00 P1). El radio es además el mismo del gráfico de §8.1
 * (`ComprehensionChartPlot`), para que los dos dibujos del panel tengan el mismo punto.
 */
private const val KEY_DOT_INSET_DP = 1f
private const val PLOT_INSET_DP = 8f
private const val AXIS_WIDTH_DP = 1.5f
private const val LINE_WIDTH_DP = 2f
private const val BAND_WIDTH_DP = 1.5f
private const val DOT_RADIUS_DP = 4f
private const val DASH_ON_DP = 5f
private const val DASH_OFF_DP = 4f
