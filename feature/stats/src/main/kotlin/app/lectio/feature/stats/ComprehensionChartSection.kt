package app.lectio.feature.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.model.AdaptiveBucket
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.domain.BucketCurve
import app.lectio.domain.BucketOption
import app.lectio.domain.ComprehensionChart
import app.lectio.domain.ComprehensionTarget
import app.lectio.domain.SustainableSpeed
import kotlin.math.roundToInt

/*
 * El gráfico principal del panel (docs/07 §8.1), de arriba abajo como el dibujo: el selector de grupo con
 * su recuento, la nube con su curva, su banda, su objetivo y la marca de la sostenible, y debajo lo que el
 * gráfico **no** dibuja.
 *
 * Sin estado: recibe el `ComprehensionChart` de `:domain` tal cual y dos avisos de qué ha tocado el lector.
 * No conoce el ViewModel ni `StatsUiState`, así que se puede previsualizar sin inyección de dependencias
 * (`.claude/rules/compose.md`) y probar con capturas sin base de datos.
 *
 * **Las tres cosas que este fichero tiene que decir, y que son de P1 (docs/00, docs/07 §8.3):**
 *
 * 1. **El objetivo se enseña en las dos escalas.** El eje es la comprensión corregida por azar y el
 *    objetivo se configura en bruta: con k = 4 el 85 % bruto es el 80 % corregido, la línea va donde manda
 *    la conversión y la etiqueta lleva los dos números. Poner la línea en el 85 % del eje sería un objetivo
 *    más exigente del que el lector cree tener puesto.
 * 2. **Un grupo flaco no se disimula.** Por debajo de las observaciones que la curva necesita se enseñan
 *    los puntos, se dice cuántos hay y **no** se dibuja curva, ni banda, ni sostenible. Es la regla de §8.3
 *    sobre tendencias con el umbral que pone la curva.
 * 3. **Se dice lo que no se dibuja**, con su motivo: sin comprensión medida, fuera del análisis, del par,
 *    sin velocidad efectiva o sin velocidad en el eje. Un gráfico que calla lo que deja fuera es el
 *    silencio que §8.3 prohíbe.
 *
 * Y el error simétrico también es P1 (G315): esto **no** dice que algo no se pueda medir cuando sí se
 * puede. Lo que falta se nombra con la cifra que falta —«%1$d de las %2$d que la curva necesita»— y no con
 * un «no hay datos» que suena prudente y afirma de más.
 *
 * **Qué se reutiliza y por qué.** Los nombres de las familias y de los modos salen de `CardBucketLabels.kt`
 * (`cardModeFamilyLabel`, `cardGenreFamilyLabel`, `cardReadingModeLabel`), que es de las tarjetas de §8.2, y
 * no de una tabla propia: dos tablas con dos nombres para la misma familia harían que el selector de aquí y
 * el mapa de calor de allí llamaran distinto al mismo grupo en la misma pantalla. La casa de esas tres
 * funciones, el día que se unifiquen con las de `:core:ui`, es `:core:ui`. Se reutilizan también las cadenas
 * que el panel ya tiene escritas —la nota de por qué la curva es por grupo, la fila del menú y la etiqueta
 * de la curva superpuesta—; lo demás lleva el prefijo `stats_chart_`.
 */

/**
 * El gráfico de WPM × comprensión con su selector de grupo (docs/07 §8.1).
 *
 * @param chart lo que hay que dibujar y lo que hay que callar, de `ObserveComprehensionChart`.
 * @param previousObservations cuántas observaciones atrás se pidió la curva superpuesta; **null, ninguna**.
 *   Va aparte de [ComprehensionChart.previous] porque el número lo decide quien pide y no quien dibuja: con
 *   pocas observaciones anteriores la curva pedida puede salir [BucketCurve.NotEnoughObservations], y
 *   entonces hay que poder decir de cuántas se pidió.
 * @param onSelectBucket el grupo que el lector eligió en el selector.
 * @param onShowPreviousCurve cuántas observaciones atrás superponer, o null para quitarla.
 */
@Composable
fun ComprehensionChartSection(
    chart: ComprehensionChart,
    previousObservations: Int?,
    onSelectBucket: (AdaptiveBucket) -> Unit,
    onShowPreviousCurve: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.stats_chart_title), style = MaterialTheme.typography.titleMedium)
            val selected = chart.selected
            if (selected == null) {
                // Sin ningún grupo no hay nada que elegir ni que dibujar. Lo que falta lo explica el
                // anfitrión una vez para el panel entero; aquí basta con no dibujar un lienzo vacío.
                ChartNote(stringResource(R.string.stats_chart_no_buckets))
                return@Column
            }
            ComprehensionBucketSelector(chart.options, selected, onSelectBucket)
            ChartNote(stringResource(R.string.stats_chart_bucket_change))
            ChartNote(stringResource(R.string.stats_dashboard_bucket_note))
            val scale = comprehensionChartScaleOf(chart)
            if (scale == null) {
                ChartNote(stringResource(R.string.stats_chart_no_points))
                // El objetivo va **también** aquí: la velocidad sostenible de debajo es el WPM en el que la
                // curva lo cruza, así que sin él el número no significa nada (docs/07 §8.1). Sin lienzo no
                // hay línea que dibujar, y eso lo dice su nota: `drawn = false`.
                ChartTarget(chart.target, drawn = false)
                ChartSustainable(chart.curve, scale = null)
                ChartLeftOut(chart)
                return@Column
            }
            ChartNote(stringResource(R.string.stats_chart_axis_y))
            ComprehensionChartPlot(chart, scale, chartDescription(chart, scale, bucketNameOf(selected)))
            ChartNote(stringResource(R.string.stats_chart_axis_x))
            ChartTarget(chart.target, drawn = true)
            ChartCurve(chart, scale)
            ChartSustainable(chart.curve, scale)
            ChartPreviousCurve(chart.previous, previousObservations, scale.hasCurveSpan, onShowPreviousCurve)
            ChartSymbolLegend(chart)
            ChartLeftOut(chart)
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_chart_shift))
        }
    }
}

/**
 * El selector de grupo: familia de modo × familia de género, las dieciséis de docs/10 §92b, con **los dos
 * recuentos de cada uno** al lado para que elegir no sea a ciegas (docs/07 §8.1).
 *
 * Los dos recuentos y no uno, porque no son el mismo número y `BucketOption` los trae separados a
 * propósito: el par de una sesión completa son **dos puntos y una sola observación**, y una lectura anterior
 * al adaptativo dejó punto y no dejó observación. El que decide si hay curva es el de la ventana del ajuste,
 * que lo dice la propia curva, y no ninguno de estos dos.
 *
 * Solo salen los grupos que [ComprehensionChart.options] ofrece —los que tienen estado, lecturas o las dos
 * cosas—, y no los dieciséis: un menú con doce filas a cero no ayuda a elegir. Quien abre por defecto el que
 * más observaciones tiene es el dominio, con un criterio determinista (G308).
 *
 * **Tiene forma de selector, y no de etiqueta.** Es un `ExposedDropdownMenuBox` con su flecha, como los de
 * importar: `menuAnchor(PrimaryNotEditable)` le pone `Role.DropdownList`, así que TalkBack lo lee como una
 * lista desplegable y no como «botón» (docs/07 §10). Con un `TextButton` que decía «Grupo: …» nadie podía
 * saber que detrás hay dieciséis nubes y no una, ni con TalkBack ni sin él.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ComprehensionBucketSelector(
    options: List<BucketOption>,
    selected: AdaptiveBucket,
    onSelectBucket: (AdaptiveBucket) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val observations = options.firstOrNull { it.bucket == selected }?.observations ?: 0
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        OutlinedTextField(
            value = bucketNameOf(selected),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.stats_chart_bucket_field)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            // Los dos recuentos del grupo elegido siguen al lado de su nombre, ahora debajo: elegir a
            // ciegas sería elegir sin saber cuántas observaciones tiene lo que se va a dibujar.
            supportingText = {
                Text(pluralStringResource(R.plurals.stats_chart_observations, observations, observations))
            },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                R.string.stats_dashboard_bucket_option,
                                stringResource(cardModeFamilyLabel(option.bucket.modeFamily)),
                                stringResource(cardGenreFamilyLabel(option.bucket.genreFamily)),
                                option.observations,
                                option.points,
                            ),
                        )
                    },
                    onClick = {
                        expanded = false
                        onSelectBucket(option.bucket)
                    },
                )
            }
        }
    }
}

/**
 * La línea de objetivo, con **los dos números**: «85 % bruto = 80 % corregido» (docs/07 §8.1).
 *
 * Los dos porque las dos escalas están en juego a la vez, y decir solo una convertiría la línea en otra
 * cosa: el eje es la corregida y el ajuste vive en ella, pero el objetivo se pone y se lee en bruta
 * (docs/10 §175a). Con la *k* mezclada se dice, y **no se promedian las k**.
 *
 * Sale **siempre que haya objetivo**, también sin lienzo, porque la velocidad sostenible se **define** como
 * el WPM en el que la curva lo cruza: enseñar «sostiene N WPM» sin decir a qué comprensión deja un número
 * que no significa nada. Lo que cambia sin lienzo es la nota: con [drawn] en `false` no hay ninguna línea
 * dibujada, y anunciar una sería el mismo error al revés.
 */
@Composable
private fun ChartTarget(
    target: ComprehensionTarget?,
    drawn: Boolean,
) {
    if (target == null) return
    ChartFigure(
        stringResource(R.string.stats_chart_target_label),
        stringResource(R.string.stats_chart_target_value, percentOf(target.raw), percentOf(target.corrected)),
    )
    ChartNote(
        stringResource(
            if (drawn) R.string.stats_chart_target_note else R.string.stats_chart_target_no_line,
            target.optionCount,
            percentOf(target.raw),
            percentOf(target.corrected),
        ),
    )
    if (target.mixedOptionCounts) {
        ChartNote(stringResource(R.string.stats_chart_target_mixed, target.optionCount))
    }
}

/**
 * Qué se dibujó de la curva y qué no: su leyenda y su banda, o cuántas observaciones faltan.
 *
 * `when` sobre un local: [BucketCurve] es un sellado de otro módulo y una propiedad pública no se
 * estabiliza para el smart cast. Las dos ramas están escritas porque dicen cosas distintas, y la segunda es
 * la que impide que un grupo flaco parezca ajustado.
 *
 * Y con ajuste hay **dos** cosas que decir, porque la leyenda tiene que describir el dibujo: con lecturas a
 * una sola velocidad ([ComprehensionChartScale.hasCurveSpan] en `false`) no se dibuja ni curva ni banda
 * —`comprehensionCurveSamples` no tiene dónde muestrear—, y anunciarlas dejaría un punto suelto debajo de
 * la leyenda de dos cosas que no están. El ajuste sí existe, y de él sale la sostenible: eso también se
 * dice, que callarlo sería el error simétrico (G315).
 */
@Composable
private fun ChartCurve(
    chart: ComprehensionChart,
    scale: ComprehensionChartScale,
) {
    when (val curve = chart.curve) {
        is BucketCurve.Fitted -> {
            if (scale.hasCurveSpan) {
                ChartNote(stringResource(R.string.stats_chart_curve_legend, curve.observations))
                ChartNote(
                    stringResource(
                        if (curve.fit.hasErrorBand) {
                            R.string.stats_chart_band_legend
                        } else {
                            R.string.stats_chart_band_missing
                        },
                    ),
                )
                ChartNote(
                    stringResource(
                        R.string.stats_chart_curve_range,
                        scale.observedFromWpm.roundToInt(),
                        scale.observedToWpm.roundToInt(),
                    ),
                )
            } else {
                ChartNote(
                    stringResource(
                        R.string.stats_chart_curve_single_speed,
                        scale.observedFromWpm.roundToInt(),
                        curve.observations,
                    ),
                )
            }
            ChartNote(stringResource(R.string.stats_chart_curve_refit))
        }

        is BucketCurve.NotEnoughObservations ->
            ChartNote(
                pluralStringResource(R.plurals.stats_chart_few, curve.observations, curve.observations, curve.needed),
            )
    }
}

/**
 * La velocidad sostenible del grupo, que es **un WPM con su comprensión dentro de la definición**: la
 * abscisa donde la curva cruza el objetivo (docs/07 §8.2). Por eso puede ir como cifra sin incumplir la
 * regla 2, y por eso su nota lo dice donde sale.
 *
 * Los tres casos que no se pueden confundir:
 * - [SustainableSpeed.At] con banda: el número y su ±.
 * - [SustainableSpeed.At] sin banda: el número **sin** ±, y se dice que no se sabe. El tope que devuelve el
 *   motor en ese caso no es una banda ancha.
 * - [SustainableSpeed.Unreachable]: **no hay número**. El motor devuelve 0 y ese 0 es la ausencia de una
 *   velocidad; enseñarlo diría «sostiene 0 WPM».
 *
 * Con [scale] nula —ninguna lectura dibujable— la cifra sale igual si hay curva: las observaciones existen
 * aunque sus lecturas no se puedan dibujar. Lo que no se dibuja entonces es el lienzo.
 */
@Composable
private fun ChartSustainable(
    curve: BucketCurve,
    scale: ComprehensionChartScale?,
) {
    val fitted = curve as? BucketCurve.Fitted ?: return
    when (val speed = fitted.sustainable) {
        is SustainableSpeed.At -> {
            ChartFigure(
                stringResource(R.string.stats_chart_sustainable_label),
                if (speed.hasErrorBand) {
                    stringResource(
                        R.string.stats_chart_sustainable_value_band,
                        speed.wpm.roundToInt(),
                        (CONFIDENCE_Z * speed.errorWpm).roundToInt(),
                    )
                } else {
                    stringResource(R.string.stats_chart_sustainable_value, speed.wpm.roundToInt())
                },
            )
            ChartNote(stringResource(R.string.stats_chart_sustainable_note))
            if (!speed.hasErrorBand) ChartNote(stringResource(R.string.stats_chart_sustainable_no_band))
            if (scale != null && scale.isOutsideObserved(speed.wpm)) {
                ChartNote(
                    stringResource(
                        R.string.stats_chart_sustainable_outside,
                        scale.observedFromWpm.roundToInt(),
                        scale.observedToWpm.roundToInt(),
                    ),
                )
            }
        }

        is SustainableSpeed.Unreachable ->
            ChartNote(stringResource(R.string.stats_chart_unreachable, percentOf(speed.asymptote)))
    }
}

/**
 * La curva de hace N observaciones, que es lo que §8.1 pide para ver el desplazamiento, **siempre del mismo
 * grupo**: dos grupos no son dos momentos de lo mismo.
 *
 * El botón dice lo que va a hacer, no lo que hay: así TalkBack lo lee entero sin depender de un estado que
 * no se ve. Y cuando se pidió y no salió, se dice de cuántas se pidió y cuántas hay, en vez de quitar el
 * dibujo en silencio.
 *
 * [hasCurveSpan] es la misma condición que en [ChartCurve]: con lecturas a una sola velocidad esta curva
 * tampoco se dibuja, y su leyenda de trazos anunciaría una línea que no está.
 */
@Composable
private fun ChartPreviousCurve(
    previous: BucketCurve?,
    previousObservations: Int?,
    hasCurveSpan: Boolean,
    onShowPreviousCurve: (Int?) -> Unit,
) {
    val asked = previousObservations ?: PREVIOUS_OBSERVATIONS
    TextButton(onClick = { onShowPreviousCurve(if (previousObservations == null) PREVIOUS_OBSERVATIONS else null) }) {
        Text(
            stringResource(
                if (previousObservations == null) {
                    R.string.stats_dashboard_previous
                } else {
                    R.string.stats_chart_previous_hide
                },
                asked,
            ),
        )
    }
    when (previous) {
        null -> Unit
        is BucketCurve.Fitted -> ChartNote(
            stringResource(
                if (hasCurveSpan) R.string.stats_chart_previous_legend else R.string.stats_chart_previous_flat,
                asked,
            ),
        )

        is BucketCurve.NotEnoughObservations ->
            ChartNote(stringResource(R.string.stats_chart_previous_few, asked, previous.needed, previous.observations))
    }
}

/**
 * La leyenda de las formas: una entrada por cada modo que hay en la nube, con la forma que le toca.
 *
 * **La forma y no el color** es lo que dice qué modo produjo cada punto (docs/07 §8.1 usa ● y ○ justo por
 * eso), así que la leyenda nombra la forma: un lector que no distingue los colores, o una captura en escala
 * de grises, tienen que poder emparejarla con el dibujo. El sondeo va aparte, con su anillo, y solo se
 * nombra si hay alguno: una leyenda que explica algo que no está en el dibujo hace dudar de lo que sí está.
 */
@Composable
private fun ChartSymbolLegend(chart: ComprehensionChart) {
    val kinds = comprehensionPointKindsOf(chart)
    if (kinds.isEmpty()) return
    Text(
        stringResource(R.string.stats_chart_legend_title),
        style = MaterialTheme.typography.titleSmall,
    )
    kinds.forEach { kind ->
        ChartNote(
            stringResource(
                chartSymbolLabel(kind.symbol),
                stringResource(cardReadingModeLabel(kind.mode, kind.inColumns)),
            ),
        )
    }
    ChartNote(stringResource(R.string.stats_chart_symbol_note))
    if (chart.cloud.any { it.context.isProbe }) ChartNote(stringResource(R.string.stats_chart_probe_legend))
}

/**
 * Lo que el gráfico **no** dibuja, con el motivo de cada lectura (docs/07 §8.3). No escribe nada si no deja
 * nada fuera: una línea de ceros haría ruido y no informaría de nada.
 */
@Composable
private fun ChartLeftOut(chart: ComprehensionChart) {
    val leftOut = chart.leftOut
    if (leftOut.isEmpty) return
    ChartNote(
        stringResource(
            R.string.stats_chart_left_out,
            leftOut.notMeasured,
            leftOut.excludedFromAnalysis,
            leftOut.inCount,
            leftOut.noEffectiveSpeed,
            leftOut.noSpeedAxis,
        ),
    )
}

/**
 * Lo que oye TalkBack del lienzo, que es lo único que tiene: un gráfico sin descripción no existe para
 * quien no lo ve (docs/07 §10). Dice el grupo, cuántas lecturas hay, los dos tramos y **qué pasa con la
 * curva**, que es lo que el dibujo contesta.
 *
 * No dice «gráfico de comprensión» y se queda ahí: sin las cifras, la descripción afirmaría que hay algo
 * medido sin decir qué, y con un grupo flaco haría creer que hay curva.
 *
 * Los dos tramos que dice son **los de las lecturas**, no los del eje: el eje se redondea y se estira para
 * que quepan la marca de la sostenible y la banda, y leer sus extremos como si fueran los datos diría que se
 * ha leído a velocidades a las que no se ha leído.
 */
@Composable
private fun chartDescription(
    chart: ComprehensionChart,
    scale: ComprehensionChartScale,
    bucketName: String,
): String {
    val curveText = when (val curve = chart.curve) {
        is BucketCurve.NotEnoughObservations ->
            stringResource(R.string.stats_chart_description_few, curve.needed, curve.observations)

        is BucketCurve.Fitted -> when (val speed = curve.sustainable) {
            is SustainableSpeed.At -> stringResource(
                R.string.stats_chart_description_curve,
                curve.observations,
                percentOf(speed.target.corrected),
                speed.wpm.roundToInt(),
            )

            is SustainableSpeed.Unreachable -> stringResource(
                R.string.stats_chart_description_unreachable,
                curve.observations,
                percentOf(speed.asymptote),
            )
        }
    }
    val comprehensions = chart.cloud.map { it.comprehensionCorrected }
    return pluralStringResource(
        R.plurals.stats_chart_description,
        chart.cloud.size,
        bucketName,
        chart.cloud.size,
        scale.observedFromWpm.roundToInt(),
        scale.observedToWpm.roundToInt(),
        percentOf(comprehensions.minOrNull() ?: scale.minComprehension),
        percentOf(comprehensions.maxOrNull() ?: scale.maxComprehension),
        curveText,
    )
}

/** «Palabra a palabra · informativo»: el nombre de un grupo, sus dos familias (docs/10 §92b). */
@Composable
private fun bucketNameOf(bucket: AdaptiveBucket): String = stringResource(
    R.string.stats_chart_bucket_name,
    stringResource(cardModeFamilyLabel(bucket.modeFamily)),
    stringResource(cardGenreFamilyLabel(bucket.genreFamily)),
)

/** Una cifra con su nombre. */
@Composable
private fun ChartFigure(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

/** Una línea de letra pequeña: lo que el gráfico deja fuera, sus denominadores y sus avisos. */
@Composable
private fun ChartNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Cómo se nombra cada forma, que es el canal que distingue los modos (docs/07 §8.1 y §10). */
@StringRes
private fun chartSymbolLabel(symbol: ComprehensionPointSymbol): Int = when (symbol) {
    ComprehensionPointSymbol.FILLED -> R.string.stats_chart_symbol_filled
    ComprehensionPointSymbol.HOLLOW -> R.string.stats_chart_symbol_hollow
    ComprehensionPointSymbol.SQUARE -> R.string.stats_chart_symbol_square
    ComprehensionPointSymbol.CROSS -> R.string.stats_chart_symbol_cross
}

/** Un porcentaje entero, que es la escala en la que se enseña una comprensión (docs/10 §175a). */
private fun percentOf(value: Double): Int = (value * PERCENT_SCALE).roundToInt()

/** El porcentaje de una comprensión 0..1, ya con su signo, para las marcas del eje. */
@Composable
internal fun comprehensionPercentText(value: Double): String =
    stringResource(R.string.stats_chart_percent, percentOf(value))

private const val PERCENT_SCALE = 100
