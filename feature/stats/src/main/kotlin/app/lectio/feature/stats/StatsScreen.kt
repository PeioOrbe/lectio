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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.claim.ClaimNote
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Las estadísticas básicas (docs/08 §8, fase 3).
 *
 * Es la pantalla donde más fácil sería incumplir la **regla 2** de `CLAUDE.md`, porque una lista
 * de sesiones invita a poner una columna de WPM y ordenarla. No hay tal columna: cada fila enseña
 * su WPM **con** su comprensión al lado, y cuando no se midió lo dice. Las medias de arriba van
 * solo sobre las sesiones medidas, y debajo se dice cuántas son.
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

        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { SummaryCard(state.summary) }
            if (state.sessions.isEmpty()) {
                item { Text(stringResource(R.string.stats_empty), style = MaterialTheme.typography.bodyLarge) }
            }
            items(state.sessions, key = { it.id }) { row -> SessionCard(row) }
            item { Text(stringResource(R.string.stats_caveat), style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun SummaryCard(summary: StatsSummary) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.stats_sessions, summary.total, summary.measured),
                style = MaterialTheme.typography.titleMedium,
            )
            if (summary.measured == 0) {
                // Sin ninguna sesión medida no hay medias que enseñar, y decirlo es más útil que
                // tres guiones: explica qué falta para que las haya.
                Text(stringResource(R.string.stats_nothing_measured), style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            Figure(R.string.stats_mean_effective, summary.meanEffectiveWpm?.roundToInt()?.toString())
            // P2: la velocidad efectiva es una hipótesis de esta app, y aquí es la cifra grande.
            ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.stats_effective_note))
            Figure(R.string.stats_mean_wpm, summary.meanWpm?.roundToInt()?.toString())
            Figure(R.string.stats_mean_comprehension, summary.meanComprehension?.asPercent())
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
        }
    }
}

@Composable
private fun SessionCard(row: SessionRow) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${row.startedAt.asDate()} · ${row.title}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            Figure(I18nR.string.reader_summary_wpm_real, row.achievedWpm.roundToInt().toString())
            Figure(
                I18nR.string.reader_summary_comprehension,
                row.comprehension?.asPercent() ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
            Figure(
                R.string.stats_effective,
                row.effectiveWpm?.roundToInt()?.toString()
                    ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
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

@Composable
private fun Figure(
    label: Int,
    value: String?,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
        Text(value.orEmpty(), style = MaterialTheme.typography.titleSmall)
    }
}

@Composable
private fun Double.asPercent(): String = stringResource(R.string.stats_percent, (this * PERCENT).roundToInt())

private fun java.time.Instant.asDate(): String = DATE.format(atZone(ZoneId.systemDefault()))

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

private const val PERCENT = 100
