package app.lectio.feature.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.levelLabel
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * El perfil y los niveles (docs/07 §6), sin estado: recibe el estado y devuelve intents (docs/02 §3.1).
 *
 * De arriba abajo: el nivel vigente con su criterio en palabras, la línea base, los totales del
 * perfil y la lista de los nueve niveles con su estado y «Elegir» solo en los desbloqueados
 * (docs/10 §90b). Ningún WPM de resultado (CLAUDE.md, regla 2): el mejor WPM del perfil no se
 * enseña, y la línea base, si algún día está medida, va con su comprensión.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    state: ProfileUiState,
    onIntent: (ProfileIntent) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profile_title)) },
                navigationIcon = {
                    TextButton(onClick = onBack) { Text(stringResource(I18nR.string.common_back)) }
                },
            )
        },
    ) { padding ->
        if (state.loading && !state.failed) return@Scaffold
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = contentSideMargin(16.dp), vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.failed) {
                item(key = "failure") {
                    Text(stringResource(R.string.profile_error), style = MaterialTheme.typography.bodyLarge)
                }
            }
            state.levelChangeFailed?.let { levelId ->
                item(key = "notice") { NoticeCard(levelId, onDismiss = { onIntent(ProfileIntent.DismissNotice) }) }
            }
            state.current?.let { current ->
                item(key = "current") { CurrentLevelCard(current) }
            }
            // la línea base y los totales antes de la lista, que es larga: lo corto, a la vista
            if (!state.loading) {
                item(key = "baseline") {
                    BaselineCard(state.baseline, onStart = { onIntent(ProfileIntent.StartBaseline) })
                }
            }
            state.totals?.let { totals ->
                item(key = "totals") { TotalsCard(totals) }
            }
            if (state.levels.isNotEmpty()) {
                item(key = "levels-title") {
                    Text(
                        stringResource(R.string.profile_levels_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            items(state.levels, key = { it.definition.id }) { row ->
                LevelRowView(row, onChoose = { onIntent(ProfileIntent.ChangeLevel(row.definition.id)) })
            }
            if (state.levels.isNotEmpty()) {
                item(key = "levels-note") {
                    Text(
                        stringResource(R.string.profile_levels_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Un fallo al cambiar de nivel: se dice y se puede cerrar; ningún control queda desactivado (docs/07 §8). */
@Composable
private fun NoticeCard(
    levelId: Int,
    onDismiss: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.profile_change_failed, levelId),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) { Text(stringResource(I18nR.string.common_close)) }
        }
    }
}

/** El nivel vigente con su palanca y lo que falta para el siguiente, en palabras. */
@Composable
private fun CurrentLevelCard(row: LevelRow) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.profile_current_level), style = MaterialTheme.typography.labelMedium)
            Text(levelLabel(row.definition), style = MaterialTheme.typography.headlineSmall)
            if (row.groupsNote) {
                Text(
                    stringResource(
                        R.string.profile_groups_note,
                        row.definition.presentation.wordsPerFixation,
                        row.definition.presentation.guideLevel,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Text(criterionText(row.criterion), style = MaterialTheme.typography.bodyMedium)
            row.demotion?.let { demotion ->
                Text(
                    pluralStringResource(
                        R.plurals.profile_demotion,
                        demotion.streak,
                        demotion.streak,
                        demotion.thresholdPercent,
                        demotion.toLevel,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/**
 * «Para el nivel 4: 3 sesiones con comprensión de al menos 85 %; llevas 1.» Y, si el nivel lo pide,
 * los géneros y la prueba de transferencia que no existe hasta la fase 8. Sin criterio, el nivel
 * sin final.
 */
@Composable
private fun criterionText(criterion: Criterion?): String {
    if (criterion == null) return stringResource(R.string.profile_criterion_none)
    val sessions = pluralStringResource(
        R.plurals.profile_criterion_sessions,
        criterion.sessionsNeeded,
        criterion.sessionsNeeded,
        criterion.thresholdPercent,
    )
    return buildString {
        append(stringResource(R.string.profile_criterion, criterion.nextLevel, sessions, criterion.qualifying))
        if (criterion.genresNeeded > 1) {
            append(' ')
            append(stringResource(R.string.profile_criterion_genres, criterion.genresNeeded, criterion.distinctGenres))
        }
        if (criterion.transferMissing) {
            append(' ')
            append(stringResource(R.string.profile_criterion_transfer))
        }
    }
}

/**
 * Un nivel de la lista: su palanca, su estado, lo que lleva y «Elegir» si se puede pasar a él. Si la
 * palanca son los grupos, dónde se aplican y dónde se mide la comprensión que cuenta ([LevelRow.groupsNote]).
 */
@Composable
private fun LevelRowView(
    row: LevelRow,
    onChoose: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(levelLabel(row.definition), style = MaterialTheme.typography.titleSmall)
                Text(
                    levelStatusText(row),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (row.groupsNote) {
                    Text(
                        stringResource(R.string.profile_level_groups_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (row.selectable) {
                TextButton(onClick = onChoose) { Text(stringResource(R.string.profile_choose_level)) }
            }
        }
    }
}

/** «Vigente · 1 de 3 sesiones»: el estado y, en los abiertos con final, lo que llevan. */
@Composable
private fun levelStatusText(row: LevelRow): String {
    val status = stringResource(
        when (row.state) {
            LevelState.LOCKED -> R.string.profile_level_locked
            LevelState.UNLOCKED -> R.string.profile_level_unlocked
            LevelState.COMPLETED -> R.string.profile_level_completed
            LevelState.CURRENT -> R.string.profile_level_current
        },
    )
    val criterion = row.criterion
    return if (row.state == LevelState.LOCKED || criterion == null) {
        status
    } else {
        stringResource(R.string.profile_level_progress, status, criterion.qualifying, criterion.sessionsNeeded)
    }
}

/**
 * La línea base (docs/10 §83b, §84d y §85b): qué es, si está medida —con su comprensión al lado, regla
 * 2—, qué ronda toca y «Hacer la línea base» cuando se puede; y si no, cuándo se podrá o qué falta.
 *
 * **Dice antes de empezar lo que la pasada va a poder medir.** Con el corpus sin revisar (A5) la
 * comprensión sale «sin medir» y la pasada no sirve como línea base: se dice aquí, antes, y no después.
 * Y dice que el entrenamiento no está bloqueado mientras tanto, que es la decisión de la fase 3
 * (docs/09 §10) y no un descuido.
 */
@Composable
private fun BaselineCard(
    baseline: BaselineCard,
    onStart: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.profile_baseline_title), style = MaterialTheme.typography.titleMedium)
            baselineLines(baseline).forEach { line ->
                Text(line, style = MaterialTheme.typography.bodyMedium)
            }
            if (baseline.round != null) {
                Button(
                    onClick = onStart,
                    enabled = baseline.canStart && !baseline.starting,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        stringResource(
                            if (baseline.round == FIRST_ROUND) {
                                R.string.profile_baseline_start
                            } else {
                                R.string.profile_baseline_start_second
                            },
                        ),
                    )
                }
            }
        }
    }
}

/** Lo que dice la tarjeta, en frases cortas y en orden: qué es, qué falta, qué se va a poder medir. */
@Composable
private fun baselineLines(baseline: BaselineCard): List<String> = buildList {
    baseline.measured?.let { measured ->
        add(
            stringResource(
                R.string.profile_baseline_measured,
                measured.wpm,
                measured.comprehensionPercent?.let { stringResource(R.string.profile_percent, it) }
                    ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
                measured.at.asDate(),
            ),
        )
    } ?: add(stringResource(R.string.profile_baseline_not_done))
    add(stringResource(R.string.profile_baseline_what))
    if (baseline.round == SECOND_ROUND) add(stringResource(R.string.profile_baseline_second_round))
    if (baseline.contaminated) add(stringResource(R.string.profile_baseline_contaminated))
    baseline.missing?.let { add(stringResource(R.string.profile_baseline_missing_texts, it.available, it.needed)) }
    baseline.availableAt?.let { add(stringResource(R.string.profile_baseline_available_on, it.asDate())) }
    baseline.unsigned?.let { spend ->
        add(stringResource(R.string.profile_baseline_unsigned))
        add(stringResource(R.string.profile_baseline_spends, spend.spends, spend.left))
    }
    // §83b pide bloquear el entrenamiento hasta la primera línea base y no se bloquea (docs/09 §10):
    // se dice mientras no la haya, que es cuando la pregunta tiene sentido
    if (baseline.round != null && baseline.measured == null) {
        add(stringResource(R.string.profile_baseline_not_blocking))
    }
    if (baseline.startFailed) add(stringResource(R.string.profile_baseline_start_failed))
}

/** Sesiones cerradas, minutos, palabras y la mejor comprensión medida. Ningún WPM (regla 2). */
@Composable
private fun TotalsCard(totals: ProfileTotals) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.profile_totals_title), style = MaterialTheme.typography.titleMedium)
            Figure(R.string.profile_total_sessions, totals.sessions.toString())
            Figure(R.string.profile_total_minutes, totals.minutes.toString())
            Figure(R.string.profile_total_words, INTEGER.format(totals.words))
            Figure(
                R.string.profile_best_comprehension,
                totals.bestComprehensionPercent?.let { stringResource(R.string.profile_percent, it) }
                    ?: stringResource(I18nR.string.reader_summary_comprehension_unmeasured),
            )
        }
    }
}

@Composable
private fun Figure(
    label: Int,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

private fun Instant.asDate(): String = DATE.format(atZone(ZoneId.systemDefault()))

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

/** Las dos rondas de docs/10 §85b: la primera es la referencia y la segunda mide el efecto de práctica. */
private const val FIRST_ROUND = 1
private const val SECOND_ROUND = 2

/** Con separador de miles, en la configuración regional del sistema: «3.900» o «3,900». */
private val INTEGER: NumberFormat = NumberFormat.getIntegerInstance()
