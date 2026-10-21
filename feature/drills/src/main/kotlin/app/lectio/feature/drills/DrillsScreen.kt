package app.lectio.feature.drills

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.DrillType
import app.lectio.core.ui.text.drillTypeLabel

/**
 * Los ejercicios (docs/07 §4–§5), sin estado: el calentamiento y los ocho, el campo visual y las columnas
 * primero, cada uno con su nivel y su último umbral con el nivel en que se midió. Tocar uno abre su pasada
 * en práctica libre. Tras las columnas con palabras sueltas, las columnas con texto continuo (docs/10
 * §119c): el trozo de «Seguir leyendo» en dos columnas, o, si no hay texto a medias, por qué no se puede.
 * Es una sola lista que rueda: con la letra grande no se corta nada (docs/07 §10).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DrillsScreen(
    state: DrillsUiState,
    onIntent: (DrillsIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(I18nR.string.nav_drills), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(DrillsIntent.Back) }) {
                        Text(stringResource(I18nR.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                DrillsUiState.Loading -> Unit
                DrillsUiState.Failed -> item(key = "error") {
                    Text(stringResource(R.string.drills_list_error), style = MaterialTheme.typography.bodyLarge)
                }
                is DrillsUiState.Ready -> {
                    item(key = "note") {
                        Text(
                            stringResource(R.string.drills_free_note),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    item(key = "warmup") { WarmupCard(onClick = { onIntent(DrillsIntent.OpenWarmup) }) }
                    item(key = "field-title") { SectionTitle(R.string.drills_section_field) }
                    items(state.field, key = { it.type.name }) { DrillCard(it, onIntent) }
                    item(key = "columns-text") { ColumnsTextCard(state.columnsText, onIntent) }
                    item(key = "processing-title") { SectionTitle(R.string.drills_section_processing) }
                    items(state.processing, key = { it.type.name }) { DrillCard(it, onIntent) }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier
            .padding(top = 8.dp)
            .semantics { heading() },
    )
}

@Composable
private fun WarmupCard(onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.drills_warmup_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.drills_warmup_card), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DrillCard(
    item: DrillItem,
    onIntent: (DrillsIntent) -> Unit,
) {
    Card(
        onClick = { onIntent(DrillsIntent.Open(item.type)) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(drillTypeLabel(item.type)), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(description(item.type)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(R.string.drills_level, item.levelName, item.levelCount),
                style = MaterialTheme.typography.labelLarge,
            )
            val last = item.last
            Text(
                when {
                    last != null ->
                        stringResource(R.string.drills_last_threshold, last.levelName, thresholdText(last.threshold))
                    item.hasPasses -> stringResource(R.string.drills_no_valid_passes)
                    else -> stringResource(R.string.drills_no_passes)
                },
                style = MaterialTheme.typography.bodyMedium,
            )
            if (item.stalled) {
                Text(
                    stringResource(R.string.drills_stalled_short),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/**
 * El texto continuo en dos columnas: una lectura del modo 1 cronometrada y con sus preguntas, no un
 * ejercicio con escalera, así que no lleva nivel ni umbral. Sin trozo que proponer no se abre y lo dice, con
 * la letra de siempre: una tarjeta desactivada apagaría justo la frase que explica por qué.
 */
@Composable
private fun ColumnsTextCard(
    text: ColumnsText?,
    onIntent: (DrillsIntent) -> Unit,
) {
    val modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = TOUCH_TARGET_DP.dp)
    if (text == null) {
        Card(modifier) { ColumnsTextContent(null) }
    } else {
        Card(onClick = { onIntent(DrillsIntent.OpenColumnsText(text.textId, text.segmentId)) }, modifier = modifier) {
            ColumnsTextContent(text)
        }
    }
}

@Composable
private fun ColumnsTextContent(text: ColumnsText?) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.drills_columns_text_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.drills_columns_text_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            when {
                text == null -> stringResource(R.string.drills_columns_text_none)
                text.chunkCount > 1 -> stringResource(
                    R.string.drills_columns_text_chunk,
                    text.title,
                    text.chunkNumber,
                    text.chunkCount,
                )
                else -> stringResource(R.string.drills_columns_text_whole, text.title)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

/** Qué se hace en cada ejercicio, en una línea. */
@StringRes
internal fun description(type: DrillType): Int = when (type) {
    DrillType.ODD_ONE_OUT -> R.string.drills_desc_odd_one_out
    DrillType.TARGET_DETECTION -> R.string.drills_desc_target_detection
    DrillType.NUMBER_FLASH -> R.string.drills_desc_number_flash
    DrillType.LETTER_FLASH -> R.string.drills_desc_letter_flash
    DrillType.COUNTING -> R.string.drills_desc_counting
    DrillType.WORD_GROUP_FLASH -> R.string.drills_desc_word_group_flash
    DrillType.VISUAL_FIELD -> R.string.drills_desc_visual_field
    DrillType.COLUMN_SWITCH -> R.string.drills_desc_column_switch
    DrillType.AGREEMENT -> R.string.drills_desc_agreement
    DrillType.SCATTERED_SERIES -> R.string.drills_desc_scattered_series
}

internal const val TOUCH_TARGET_DP = 48
