package app.lectio.feature.reader.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.TimingModeId
import app.lectio.feature.reader.ReaderIntent
import app.lectio.feature.reader.ReaderUiState
import app.lectio.feature.reader.wpmLabel

/**
 * El panel de control (docs/07 §2.7): deslizante desde abajo; mientras está abierto la
 * presentación está en pausa y al cerrarse hay cuenta atrás. Palabras por fijación y nivel de
 * guía llegan en la fase 4. Lo que congela el snapshot (ORP, guía, temporización, tamaño, tema)
 * abre sesión nueva en el mismo punto (hueco G12), y el panel lo dice.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ControlSheet(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onIntent(ReaderIntent.ClosePanel) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SpeedRow(state, onIntent)
            SwitchRow(stringResource(I18nR.string.reader_panel_orp), state.snapshot.orpEnabled) {
                onIntent(ReaderIntent.ToggleOrp)
            }
            if (state.snapshot.orpEnabled) {
                SwitchRow(stringResource(I18nR.string.reader_panel_center_guide), state.snapshot.centerGuideVisible) {
                    onIntent(ReaderIntent.ToggleCenterGuide)
                }
            }
            TimingRow(state.snapshot.timingMode, onIntent)
            FontSizeRow(state.snapshot.fontSizeSp, onIntent)
            ThemeRow(state.snapshot.readerTheme, onIntent)
            Text(stringResource(I18nR.string.reader_panel_snapshot_note), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) {
                    Text(stringResource(I18nR.string.reader_panel_full_settings))
                }
                OutlinedButton(onClick = { onIntent(ReaderIntent.RequestExit) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(I18nR.string.reader_panel_finish))
                }
            }
        }
    }
}

@Composable
private fun SpeedRow(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(I18nR.string.reader_panel_speed), modifier = Modifier.weight(1f))
            TextButton(onClick = {
                onIntent(ReaderIntent.SpeedDown)
            }) { Text(stringResource(I18nR.string.reader_panel_slower, state.wpmStep)) }
            Text(wpmLabel(state), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                onIntent(ReaderIntent.SpeedUp)
            }) { Text(stringResource(I18nR.string.reader_panel_faster, state.wpmStep)) }
        }
        // el deslizador solo enseña dónde está la velocidad: se cambia a pasos, como con los gestos
        Slider(
            value = state.wpm.toFloat(),
            onValueChange = {},
            enabled = false,
            valueRange = state.minWpm.toFloat()..state.maxWpm.toFloat(),
        )
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimingRow(
    mode: TimingModeId,
    onIntent: (ReaderIntent) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.reader_panel_timing), modifier = Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow {
            TimingModeId.entries.forEachIndexed { index, m ->
                SegmentedButton(
                    selected = m == mode,
                    onClick = { if (m != mode) onIntent(ReaderIntent.SetTimingMode(m)) },
                    shape = SegmentedButtonDefaults.itemShape(index, TimingModeId.entries.size),
                ) {
                    Text(
                        stringResource(
                            if (m ==
                                TimingModeId.CONSTANT
                            ) {
                                I18nR.string.reader_timing_constant
                            } else {
                                I18nR.string.reader_timing_natural
                            },
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun FontSizeRow(
    sp: Float,
    onIntent: (ReaderIntent) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.reader_panel_font_size), modifier = Modifier.weight(1f))
        TextButton(onClick = { onIntent(ReaderIntent.SetFontSize(sp - FONT_STEP)) }) {
            Text(stringResource(I18nR.string.reader_panel_font_smaller))
        }
        Text(stringResource(I18nR.string.reader_font_size_sp, sp.toInt()))
        TextButton(onClick = { onIntent(ReaderIntent.SetFontSize(sp + FONT_STEP)) }) {
            Text(stringResource(I18nR.string.reader_panel_font_larger))
        }
    }
}

@Composable
private fun ThemeRow(
    theme: ReaderTheme,
    onIntent: (ReaderIntent) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ReaderTheme.entries.forEach { t ->
            FilterChip(
                selected = t == theme,
                onClick = { if (t != theme) onIntent(ReaderIntent.SetTheme(t)) },
                label = { Text(stringResource(themeLabel(t))) },
            )
        }
    }
}

fun themeLabel(theme: ReaderTheme): Int = when (theme) {
    ReaderTheme.DARK -> I18nR.string.reader_theme_dark
    ReaderTheme.LIGHT -> I18nR.string.reader_theme_light
    ReaderTheme.SEPIA -> I18nR.string.reader_theme_sepia
    ReaderTheme.HIGH_CONTRAST -> I18nR.string.reader_theme_high_contrast
}

private const val FONT_STEP = 2f
