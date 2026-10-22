package app.lectio.feature.experiments

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentId
import app.lectio.core.model.ReadingMode
import app.lectio.core.ui.layout.WIDE_TWO_COLUMN_MAX_WIDTH
import app.lectio.core.ui.layout.WideGrid
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.layout.isWideWindow

/**
 * La lista de experimentos (docs/02 §4, docs/08 §2–§4), sin estado. Arriba, los cinco del catálogo con
 * lo que compara cada uno y lo que se puede hacer con él hoy; debajo, los que ya se preregistraron con
 * cuántas plazas llevan; al final, la tarjeta de la prueba de transferencia.
 *
 * Tres cosas que esta pantalla **no** hace, y son de diseño:
 *  - **no enseña ninguna medida**: de un experimento en curso dice cuántas sesiones lleva, y nada más,
 *    porque un WPM de resultado no viaja sin su comprensión (CLAUDE.md regla 2);
 *  - **no dice qué prueba es cada lectura** de una ronda de transferencia (docs/10 §134c);
 *  - **no ofrece un botón que va a decir que no**: con un experimento en curso, en lugar de
 *    «Preregistrar» sale el motivo, con el nombre del que está abierto.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExperimentsScreen(
    state: ExperimentsUiState,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        stringResource(R.string.experiments_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(ExperimentsIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = contentSideMargin(16.dp, WIDE_TWO_COLUMN_MAX_WIDTH), vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val content = state.content) {
                ExperimentsContent.Loading -> Unit
                is ExperimentsContent.Ready -> ReadyList(content, state, onIntent)
                ExperimentsContent.Failed -> FailedList(onIntent)
            }
        }
    }
}

@Composable
private fun ReadyList(
    content: ExperimentsContent.Ready,
    state: ExperimentsUiState,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    Text(stringResource(R.string.experiments_intro), style = MaterialTheme.typography.bodyMedium)
    Text(stringResource(R.string.experiments_catalog_title), style = MaterialTheme.typography.titleMedium)
    // en la tableta, los cinco de dos en dos (G900)
    WideGrid(content.catalog, isWideWindow()) { row -> CatalogCard(row, content.running, onIntent) }
    Text(stringResource(R.string.experiments_runs_title), style = MaterialTheme.typography.titleMedium)
    if (content.runs.isEmpty()) {
        Text(
            stringResource(R.string.experiments_runs_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (content.runs.isNotEmpty()) WideGrid(content.runs, isWideWindow()) { row -> RunCard(row, onIntent) }
    TransferSection(content.transfer, state, onIntent)
}

@Composable
private fun FailedList(onIntent: (ExperimentsIntent) -> Unit) {
    Text(stringResource(R.string.experiments_error), style = MaterialTheme.typography.bodyLarge)
    OutlinedButton(
        onClick = { onIntent(ExperimentsIntent.Retry) },
        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.experiments_retry))
    }
}

/**
 * Uno de los cinco: su nombre, qué compara y qué se puede hacer con él. El ejecutable ofrece
 * «Preregistrar» y dice lo que pide su reparto; con [running] abierto dice por qué hoy no, y con su
 * nombre, porque «hay otro» sin decir cuál no se puede arreglar.
 */
@Composable
private fun CatalogCard(
    row: CatalogRow,
    running: RunRow?,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(experimentName(row.id)), style = MaterialTheme.typography.titleSmall)
            Text(comparesText(row.arms), style = MaterialTheme.typography.bodyMedium)
            availabilityNote(row)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            needsNote(row)?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (row.availability == ExperimentAvailability.RUNNABLE) {
                Preregister(row, running, onIntent)
            }
        }
    }
}

/** «Preregistrar», o el motivo por el que hoy no se puede: uno a la vez, y se dice cuál está abierto. */
@Composable
private fun Preregister(
    row: CatalogRow,
    running: RunRow?,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    if (running == null) {
        Text(
            stringResource(R.string.experiments_quality_a),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = { onIntent(ExperimentsIntent.Preregister(row.id)) },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.experiments_preregister))
        }
    } else {
        Text(
            stringResource(R.string.experiments_blocked_running, running.name),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Un experimento preregistrado: su nombre, qué compara, cuántas plazas lleva y si sigue abierto. */
@Composable
private fun RunCard(
    row: RunRow,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleSmall)
            comparesNames(row.arms)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Text(
                stringResource(R.string.experiments_run_progress, row.sessionsDone, row.sessionsPlanned),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(
                    if (row.closed) R.string.experiments_run_closed else R.string.experiments_run_open,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = { onIntent(ExperimentsIntent.OpenRun(row.id)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = TOUCH_TARGET_DP.dp),
            ) {
                Text(stringResource(R.string.experiments_run_report))
            }
        }
    }
}

/**
 * La prueba de transferencia (docs/08 §4). Dice cuántas lecturas trae la ronda y **no cuáles**
 * (docs/10 §134c).
 *
 * **Solo la ronda que toca lleva botón**: si no toca, o si no hay texto para ninguna de sus lecturas, no
 * hay nada que empezar, y un botón que no hiciera nada sería peor que la frase (docs/09 G293, G326). Una
 * ronda a medias sí se empieza: se hace con las lecturas que tienen texto, y las demás vuelven en su
 * turno siguiente.
 */
@Composable
private fun TransferSection(
    card: TransferCard,
    state: ExperimentsUiState,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    Text(stringResource(R.string.experiments_transfer_title), style = MaterialTheme.typography.titleMedium)
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.experiments_transfer_what), style = MaterialTheme.typography.bodyMedium)
            Text(transferState(card), style = MaterialTheme.typography.bodyLarge)
            missingOf(card)?.let { missing ->
                if (missing.unsigned > 0) {
                    Text(
                        pluralStringResource(
                            R.plurals.experiments_transfer_missing_unsigned,
                            missing.unsigned,
                            missing.unsigned,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (missing.noText > 0) {
                    Text(
                        pluralStringResource(
                            R.plurals.experiments_transfer_missing_no_text,
                            missing.noText,
                            missing.noText,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (card is TransferCard.Due) {
                    Text(
                        stringResource(R.string.experiments_transfer_partial),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Text(
                stringResource(R.string.experiments_transfer_hidden),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (card is TransferCard.Due) StartRound(state, onIntent)
        }
    }
}

/** «Empezar la ronda», que escribe su sesión con todas sus pruebas y lleva a su anfitrión. */
@Composable
private fun StartRound(
    state: ExperimentsUiState,
    onIntent: (ExperimentsIntent) -> Unit,
) {
    if (state.roundFailed) {
        Text(
            stringResource(R.string.experiments_transfer_start_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(
        onClick = { onIntent(ExperimentsIntent.StartRound) },
        enabled = !state.startingRound,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.experiments_transfer_start))
    }
}

/** En qué está la ronda: no toca y falta tanto, toca con tantas lecturas, o toca y no se puede hacer. */
@Composable
private fun transferState(card: TransferCard): String = when (card) {
    is TransferCard.NotDue -> pluralStringResource(
        R.plurals.experiments_transfer_not_due,
        card.sessionsLeft,
        card.sessionsLeft,
    )
    is TransferCard.Due -> pluralStringResource(
        R.plurals.experiments_transfer_due,
        card.readings,
        card.readings,
    )
    is TransferCard.Missing -> stringResource(R.string.experiments_transfer_none)
}

/** Lo que falta de la ronda, venga de una ronda parcial o de una que no se puede hacer. */
private fun missingOf(card: TransferCard): TransferMissing? = when (card) {
    is TransferCard.NotDue -> null
    is TransferCard.Due -> card.missing
    is TransferCard.Missing -> card.missing
}

/** «Descrito y fuera de esta versión», «se mide desde el Perfil»… null en el que sí se puede empezar. */
@Composable
private fun availabilityNote(row: CatalogRow): String? = when (row.availability) {
    ExperimentAvailability.RUNNABLE -> null
    ExperimentAvailability.BASELINE -> stringResource(R.string.experiments_availability_baseline)
    ExperimentAvailability.NO_DATA_SOURCE -> stringResource(R.string.experiments_availability_no_data_source)
    ExperimentAvailability.PRECONFIGURED -> stringResource(R.string.experiments_availability_preconfigured)
}

/** Lo que pide su reparto; null en la línea base, que no reparte nada entre dos condiciones. */
@Composable
private fun needsNote(row: CatalogRow): String? {
    val segments = row.segmentsNeeded
    val sessions = row.sessionsPerArm
    return if (segments == null || sessions == null) {
        null
    } else {
        stringResource(R.string.experiments_needs, segments, sessions)
    }
}

/** «Compara RSVP palabra a palabra (modo 2) con lectura convencional (modo 1).» */
@Composable
private fun comparesText(arms: List<ReadingMode>): String = if (arms.size >= COMPARED_ARMS) {
    stringResource(R.string.experiments_compares, armText(arms[0]), armText(arms[1]))
} else {
    stringResource(R.string.experiments_compares_single, armText(arms.first()))
}

/**
 * Lo mismo con los nombres que congeló el preregistro, que pueden no ser de esta versión. Null con la
 * lista vacía: de un preregistro no sale nunca, de un volcado restaurado sí puede, y entonces la fila
 * se queda sin esa línea en vez de decir que compara algo con nada.
 */
@Composable
private fun comparesNames(arms: List<String>): String? = when {
    arms.size >= COMPARED_ARMS -> stringResource(R.string.experiments_compares, armText(arms[0]), armText(arms[1]))
    arms.isEmpty() -> null
    else -> stringResource(R.string.experiments_compares_single, armText(arms[0]))
}

/** El nombre de cada uno de los cinco, con su letra: la que usan docs/08 §3 y el informe. */
@StringRes
internal fun experimentName(id: ExperimentId): Int = when (id) {
    ExperimentId.A_BASELINE -> R.string.experiments_name_a
    ExperimentId.B_RSVP_VS_CONVENTIONAL -> R.string.experiments_name_b
    ExperimentId.C_ORP_ON_VS_OFF -> R.string.experiments_name_c
    ExperimentId.D_CHUNKED_VS_WORD_BY_WORD -> R.string.experiments_name_d
    ExperimentId.E_FIXATIONS_VS_CONVENTIONAL -> R.string.experiments_name_e
}

/** El nombre de una condición de lectura. */
@Composable
internal fun armText(mode: ReadingMode): String {
    val label = armLabel(mode)
    return if (label == null) stringResource(R.string.experiments_mode_unknown, mode.name) else stringResource(label)
}

/**
 * El nombre de una condición guardada. Un nombre que esta versión no conoce se dice tal cual: una fila
 * de hace un año tiene que poder leerse, y traducirla a otro modo diría lo que no se midió.
 */
@Composable
internal fun armText(name: String): String {
    val mode = ReadingMode.entries.firstOrNull { it.name == name }
    return if (mode == null) stringResource(R.string.experiments_mode_unknown, name) else armText(mode)
}

/**
 * Los seis modos que pueden ser la condición de un experimento (docs/07 §2–§3). Los demás no presentan
 * un texto para leerlo entero —son ejercicios y pruebas—, así que ninguno puede ser un brazo: no tienen
 * nombre aquí, y si apareciera uno se diría que esta versión no lo conoce en vez de inventarle uno.
 *
 * La lectura en páginas (fase 11) es la excepción: presenta un texto entero y tampoco puede ser un brazo,
 * porque no se mide; lleva nombre, con el «no se mide» dentro, porque esta versión sí la conoce.
 *
 * Sin `@StringRes`: el nulo **es** parte de la respuesta, y una anotación de recurso sobre un nulo
 * diría que siempre hay uno.
 */
private fun armLabel(mode: ReadingMode): Int? = when (mode) {
    ReadingMode.CONVENTIONAL -> R.string.experiments_mode_conventional
    ReadingMode.CONVENTIONAL_PACED -> R.string.experiments_mode_conventional_paced
    ReadingMode.RSVP -> R.string.experiments_mode_rsvp
    ReadingMode.RSVP_ORP -> R.string.experiments_mode_rsvp_orp
    ReadingMode.CHUNKED -> R.string.experiments_mode_chunked
    ReadingMode.GUIDED_FIXATIONS -> R.string.experiments_mode_guided
    // No puede ser una condición (`armConditionOf` la deja fuera: no se mide, G576), pero esta versión sí
    // la conoce: si una fila la trajera, decir que no la conoce sería falso, así que se dice qué es.
    ReadingMode.COMFORT -> R.string.experiments_mode_comfort
    ReadingMode.PERIPHERAL_DRILL,
    ReadingMode.SPEED_TEST,
    ReadingMode.COMPREHENSION_TEST,
    ReadingMode.ADAPTIVE,
    ReadingMode.SKIMMING,
    -> null
}

/** Las condiciones que compara un experimento: dos, siempre, menos la línea base, que tiene una. */
private const val COMPARED_ARMS = 2

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48
