package app.lectio.feature.stats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.text.DrillThresholdBound
import app.lectio.core.ui.text.drillThresholdText
import app.lectio.core.ui.text.drillThresholdValueText
import app.lectio.core.ui.text.drillTypeLabel
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Las estadísticas básicas (docs/08 §8, fase 3; por pasos desde la fase 6).
 *
 * Es la pantalla donde más fácil sería incumplir la **regla 2** de `CLAUDE.md`, porque una lista
 * de sesiones invita a poner una columna de WPM y ordenarla. No hay tal columna: cada fila enseña
 * su WPM **con** su comprensión al lado, y cuando no se midió lo dice. Las medias de arriba van
 * solo sobre las lecturas medidas, **una por modo**, y cada una dice sobre cuántas; las de menos de cuatro
 * preguntas —el par de la completa— van aparte, en recuento y sin WPM (G51). Debajo, los ejercicios con
 * su último umbral en su unidad —el de las columnas en ms por salto, nunca en WPM—.
 */
@Composable
fun StatsScreen(
    state: StatsUiState,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onBack) { Text(stringResource(I18nR.string.common_back)) }
            Text(
                stringResource(R.string.stats_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (state.loading) return@Column
        if (state.failed) {
            Text(
                stringResource(R.string.stats_failed),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            return@Column
        }

        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SummaryCard(state.summary, state.showsEffectiveWpm) }
            if (state.drills.isNotEmpty()) item { DrillsCard(state.drills) }
            if (state.sessions.isEmpty()) {
                item { Text(stringResource(R.string.stats_empty), style = MaterialTheme.typography.bodyLarge) }
            }
            items(state.sessions, key = { it.id }) { row -> SessionCard(row) }
            item { Text(stringResource(R.string.stats_caveat), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun SummaryCard(
    summary: StatsSummary,
    showsEffectiveWpm: Boolean,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.stats_sessions, summary.total, summary.sessions, summary.measured),
                style = MaterialTheme.typography.titleMedium,
            )
            // P2: la velocidad efectiva es una hipótesis de esta app. Va **antes** del retorno de abajo:
            // sin medias, las filas pueden enseñarla igual (una lectura medida pero fuera del análisis la
            // conserva), y el número salía sin su etiqueta en ninguna parte de la pantalla.
            if (showsEffectiveWpm) ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_effective_note))
            if (summary.measured == 0) {
                // Sin ninguna sesión medida no hay medias que enseñar, y decirlo es más útil que
                // tres guiones: explica qué falta para que las haya.
                Text(stringResource(R.string.stats_nothing_measured), style = MaterialTheme.typography.bodyMedium)
                CountedNote(summary)
                return@Column
            }
            summary.byMode.forEach { ModeFigures(it) }
            Text(
                stringResource(R.string.stats_by_mode_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (summary.hasPlans) {
                Text(
                    stringResource(R.string.stats_plans_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (summary.unmeasured > 0) {
                Text(
                    stringResource(
                        R.string.stats_unmeasured_note,
                        summary.unmeasured - summary.excluded,
                        summary.excluded,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            CountedNote(summary)
        }
    }
}

/**
 * Las lecturas de menos de cuatro preguntas —las del par de la completa—, fuera de las medias y en
 * recuento por modo (G51): «RSVP, 2 de 3 · RSVP con ORP, 3 de 3». Sin WPM: un recuento no es la
 * comprensión que la regla 2 pide al lado de una velocidad, y la de cada una está en su resumen.
 */
@Composable
private fun CountedNote(summary: StatsSummary) {
    if (summary.counted.isEmpty()) return
    val tallies = summary.counted.map {
        stringResource(R.string.stats_counted_mode, stringResource(it.mode.label(it.inColumns)), it.correct, it.items)
    }
    Text(
        pluralStringResource(
            R.plurals.stats_counted_note,
            summary.fewItems,
            summary.fewItems,
            tallies.joinToString(" · "),
        ),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SessionCard(row: SessionRow) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                listOfNotNull(
                    row.startedAt.asDate(),
                    row.planKind.label()?.let { stringResource(it) },
                    stringResource(row.mode.label(row.inColumns)),
                    row.title.takeIf { it.isNotEmpty() },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            val wpm = row.achievedWpm
            if (wpm == null) {
                // Una sesión con plan sin lectura que la resuma: ni un «0 WPM» que parezca medida. La
                // **línea base** está siempre aquí, y no porque se cerrara antes: lee dos textos y
                // ninguno de los dos resume la sesión (docs/fase-6-diseno.md §3.3).
                Text(
                    stringResource(
                        if (row.planKind == SessionPlanKind.BASELINE) {
                            R.string.stats_baseline_row
                        } else {
                            R.string.stats_plan_row_not_read
                        },
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                return@Column
            }
            Figure(I18nR.string.reader_summary_wpm_real, wpm.roundToInt().toString())
            Figure(
                I18nR.string.reader_summary_comprehension,
                row.comprehension?.asPercent() ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            Figure(
                R.string.stats_effective,
                row.effectiveWpm?.roundToInt()?.toString()
                    ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            if (row.planKind != SessionPlanKind.READING) {
                Text(
                    stringResource(R.string.stats_plan_row_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (row.excluded) {
                Text(
                    stringResource(R.string.stats_excluded),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * «Ejercicios»: de cada uno, sus pasadas, su último umbral con su nivel y, con cinco umbrales comparables
 * o más, la recta ajustada; con menos, que aún no hay datos para una tendencia (docs/07 §8.3). Debajo, el
 * aviso de docs/01 §2.6 con su etiqueta de evidencia: lo que mejora en un ejercicio suele quedarse en él.
 * La relación con la lectura no se enseña aquí: es de la tarjeta del panel de la fase 7.
 */
@Composable
private fun DrillsCard(drills: List<DrillStat>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.stats_drills_title), style = MaterialTheme.typography.titleMedium)
            drills.forEach { DrillFigures(it) }
            Text(
                stringResource(R.string.stats_drills_levels),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ClaimNote(ClaimKind.EVIDENCE, stringResource(R.string.stats_drills_evidence))
        }
    }
}

@Composable
private fun DrillFigures(drill: DrillStat) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(top = 4.dp)) {
        Text(
            pluralStringResource(
                R.plurals.stats_drill_heading,
                drill.passes,
                stringResource(drillTypeLabel(drill.type)),
                drill.passes,
            ),
            style = MaterialTheme.typography.titleSmall,
        )
        val last = drill.last
        if (last == null) {
            Text(stringResource(R.string.stats_drill_none_counted), style = MaterialTheme.typography.bodyMedium)
            return@Column
        }
        Text(
            stringResource(R.string.stats_drill_last, last.levelName, drillThresholdText(last.label)),
            style = MaterialTheme.typography.bodyMedium,
        )
        val trend = drill.trend
        // la recta va sobre medidas, nunca sobre límites: sus extremos se escriben como números
        val plain = last.label.copy(bound = DrillThresholdBound.NONE)
        Text(
            if (trend == null) {
                stringResource(R.string.stats_drill_no_trend, MIN_TREND_POINTS, drill.measures)
            } else {
                stringResource(
                    R.string.stats_drill_trend,
                    trend.points,
                    last.levelName,
                    drillThresholdValueText(plain, trend.from),
                    drillThresholdValueText(plain, trend.to),
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * Las tres medias de un modo, con sobre cuántas sesiones van: en cada modo, no en el total, porque
 * es a cada modo a lo que se refieren.
 */
@Composable
private fun ModeFigures(mode: ModeSummary) {
    Text(
        pluralStringResource(
            R.plurals.stats_mode_heading,
            mode.measured,
            stringResource(mode.mode.label(mode.inColumns)),
            mode.measured,
        ),
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 8.dp),
    )
    Figure(R.string.stats_mean_effective, mode.meanEffectiveWpm?.roundToInt()?.toString())
    Figure(R.string.stats_mean_wpm, mode.meanWpm.roundToInt().toString())
    Figure(R.string.stats_mean_comprehension, mode.meanComprehension.asPercent())
}

/** La clase de una sesión con plan; null en una lectura de un texto, que no necesita decirlo. */
private fun SessionPlanKind.label(): Int? = when (this) {
    SessionPlanKind.READING -> null
    SessionPlanKind.FULL -> R.string.stats_plan_full
    SessionPlanKind.SHORT -> R.string.stats_plan_short
    SessionPlanKind.BASELINE -> R.string.stats_plan_baseline
}

/**
 * El nombre de cada modo de docs/07 §3, con el marcapasos aparte (docs/10 §54d) y el modo 1 partido en dos
 * por [inColumns]: el texto continuo en dos columnas se guarda con el modo 1 y no es la condición de
 * control, así que no se llama como ella (docs/10 §119c).
 */
private fun ReadingMode.label(inColumns: Boolean = false): Int = when (this) {
    ReadingMode.CONVENTIONAL ->
        if (inColumns) R.string.stats_mode_conventional_columns else R.string.stats_mode_conventional
    ReadingMode.CONVENTIONAL_PACED -> R.string.stats_mode_conventional_paced
    ReadingMode.RSVP -> R.string.stats_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.stats_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.stats_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.stats_mode_guided
    ReadingMode.PERIPHERAL_DRILL -> R.string.stats_mode_peripheral
    ReadingMode.SPEED_TEST -> R.string.stats_mode_speed_test
    ReadingMode.COMPREHENSION_TEST -> R.string.stats_mode_comprehension_test
    ReadingMode.ADAPTIVE -> R.string.stats_mode_adaptive
    ReadingMode.SKIMMING -> R.string.stats_mode_skimming
}

@Composable
private fun Figure(
    label: Int,
    value: String?,
) {
    // la etiqueta se parte en renglones antes que tocar el número: con la letra al 200 % se juntaban
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FIGURE_GAP)) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value.orEmpty(), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Double.asPercent(): String = stringResource(R.string.stats_percent, (this * PERCENT).roundToInt())

private fun java.time.Instant.asDate(): String = DATE.format(atZone(ZoneId.systemDefault()))

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

private const val PERCENT = 100

private val FIGURE_GAP = 12.dp
