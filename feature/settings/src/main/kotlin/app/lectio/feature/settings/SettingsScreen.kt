package app.lectio.feature.settings

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.engine.orp.OrpStrategyId
import java.util.Locale

/**
 * Ajustes (docs/07 §9): secciones plegadas con valores por defecto sensatos, una línea de
 * explicación por ajuste, «Restaurar valores por defecto» por sección y el aviso de
 * comparabilidad en los que congela el snapshot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(I18nR.string.nav_settings)) },
                navigationIcon = {
                    TextButton(onClick = {
                        onIntent(SettingsIntent.Back)
                    }) { Text(stringResource(I18nR.string.common_back)) }
                },
            )
        },
    ) { padding ->
        val p = state.preferences
        val change: ((UserPreferences) -> UserPreferences) -> Unit = { onIntent(SettingsIntent.Change(it)) }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(I18nR.string.settings_comparability_note), style = MaterialTheme.typography.bodySmall)
            SpeedSection(p, change, onIntent)
            TimingSection(p, change, onIntent)
            OrpSection(p, change, onIntent)
            AppearanceSection(p, change, onIntent)
            DiagnosticsSection(onIntent)
        }
    }
}

@Composable
private fun SpeedSection(
    p: UserPreferences,
    change: ((UserPreferences) -> UserPreferences) -> Unit,
    onIntent: (SettingsIntent) -> Unit,
) {
    Section(I18nR.string.settings_section_speed, onReset = { onIntent(SettingsIntent.Reset(SettingsSection.SPEED)) }) {
        IntRow(I18nR.string.settings_min_wpm, p.minWpm, 25, 50..p.maxWpm - 25) { v -> change { it.copy(minWpm = v) } }
        IntRow(I18nR.string.settings_max_wpm, p.maxWpm, 25, p.minWpm + 25..900) { v -> change { it.copy(maxWpm = v) } }
        IntRow(I18nR.string.settings_wpm_step, p.wpmStep, 5, 5..100) { v -> change { it.copy(wpmStep = v) } }
        IntRow(I18nR.string.settings_default_wpm, p.defaultWpm, 25, p.minWpm..p.maxWpm) { v ->
            change { it.copy(defaultWpm = v) }
        }
        SwitchRow(I18nR.string.settings_volume_keys, p.volumeKeysAdjustWpm) { v ->
            change { it.copy(volumeKeysAdjustWpm = v) }
        }
        SwitchRow(I18nR.string.settings_haptics, p.hapticsEnabled) { v -> change { it.copy(hapticsEnabled = v) } }
    }
}

@Composable
private fun TimingSection(
    p: UserPreferences,
    change: ((UserPreferences) -> UserPreferences) -> Unit,
    onIntent: (SettingsIntent) -> Unit,
) {
    Section(I18nR.string.settings_section_timing, onReset = {
        onIntent(SettingsIntent.Reset(SettingsSection.TIMING))
    }) {
        ChoiceRow(
            I18nR.string.settings_timing_mode,
            TimingModeId.entries.map { it to stringResource(timingLabel(it)) },
            p.timingMode,
        ) { v -> change { it.copy(timingMode = v) } }
        IntRow(I18nR.string.settings_min_word_millis, p.minWordMillis, 10, 30..200) { v ->
            change { it.copy(minWordMillis = v) }
        }
        DoubleRow(I18nR.string.settings_max_word_factor, p.maxWordFactor, 0.5, 1.0..6.0) { v ->
            change { it.copy(maxWordFactor = v) }
        }
        DoubleRow(I18nR.string.settings_length_weight, p.lengthWeight, 0.05, 0.0..1.0) { v ->
            change { it.copy(lengthWeight = v) }
        }
        DoubleRow(I18nR.string.settings_syllable_weight, p.syllableWeight, 0.05, 0.0..1.0) { v ->
            change { it.copy(syllableWeight = v) }
        }
        IntRow(I18nR.string.settings_comma_extra, p.commaExtraMillis, 10, 0..300) { v ->
            change { it.copy(commaExtraMillis = v) }
        }
        IntRow(I18nR.string.settings_semicolon_extra, p.semicolonExtraMillis, 10, 0..300) { v ->
            change { it.copy(semicolonExtraMillis = v) }
        }
        IntRow(I18nR.string.settings_period_extra, p.periodExtraMillis, 10, 0..600) { v ->
            change { it.copy(periodExtraMillis = v) }
        }
        IntRow(I18nR.string.settings_paragraph_extra, p.paragraphExtraMillis, 10, 0..1000) { v ->
            change { it.copy(paragraphExtraMillis = v) }
        }
        IntRow(I18nR.string.settings_rare_extra, p.rareWordExtraMillis, 5, 0..200) { v ->
            change { it.copy(rareWordExtraMillis = v) }
        }
        IntRow(I18nR.string.settings_number_extra, p.numberExtraMillis, 10, 0..300) { v ->
            change { it.copy(numberExtraMillis = v) }
        }
    }
}

@Composable
private fun OrpSection(
    p: UserPreferences,
    change: ((UserPreferences) -> UserPreferences) -> Unit,
    onIntent: (SettingsIntent) -> Unit,
) {
    val strategies = STRATEGIES.map { it to stringResource(strategyLabel(it)) }
    Section(I18nR.string.settings_section_orp, onReset = { onIntent(SettingsIntent.Reset(SettingsSection.ORP)) }) {
        SwitchRow(I18nR.string.settings_orp_enabled, p.orpEnabled) { v -> change { it.copy(orpEnabled = v) } }
        ChoiceRow(
            I18nR.string.settings_orp_strategy,
            strategies + (OrpStrategyId.AB to stringResource(I18nR.string.orp_strategy_ab)),
            p.orpStrategyId,
        ) { v ->
            change { it.copy(orpStrategyId = v) }
        }
        DoubleRow(I18nR.string.settings_orp_proportion, p.orpProportion, 0.05, 0.0..1.0) { v ->
            change { it.copy(orpProportion = v) }
        }
        IntRow(I18nR.string.settings_orp_offset, p.orpCustomOffset, 1, -3..3) { v ->
            change { it.copy(orpCustomOffset = v) }
        }
        IntRow(I18nR.string.settings_orp_max_index, p.orpCustomMaxIndex, 1, 0..12) { v ->
            change { it.copy(orpCustomMaxIndex = v) }
        }
        ChoiceRow(I18nR.string.settings_orp_ab_a, strategies, p.orpAbStrategyA) { v ->
            change { it.copy(orpAbStrategyA = v) }
        }
        ChoiceRow(I18nR.string.settings_orp_ab_b, strategies, p.orpAbStrategyB) { v ->
            change { it.copy(orpAbStrategyB = v) }
        }
        SwitchRow(I18nR.string.settings_center_guide, p.centerGuideVisible) { v ->
            change { it.copy(centerGuideVisible = v) }
        }
    }
}

@Composable
private fun AppearanceSection(
    p: UserPreferences,
    change: ((UserPreferences) -> UserPreferences) -> Unit,
    onIntent: (SettingsIntent) -> Unit,
) {
    Section(I18nR.string.settings_section_appearance, onReset = {
        onIntent(SettingsIntent.Reset(SettingsSection.APPEARANCE))
    }) {
        ChoiceRow(
            I18nR.string.settings_reader_theme,
            ReaderTheme.entries.map { it to stringResource(themeLabel(it)) },
            p.readerTheme,
        ) { v -> change { it.copy(readerTheme = v) } }
        ChoiceRow(
            I18nR.string.settings_font_family,
            listOf(
                FontFamilyId.SYSTEM to stringResource(I18nR.string.font_system),
                FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO to stringResource(I18nR.string.font_mono),
            ),
            p.fontFamily,
        ) { v -> change { it.copy(fontFamily = v) } }
        FloatRow(I18nR.string.settings_font_size, p.fontSizeSp, 2f, 18f..64f) { v ->
            change { it.copy(fontSizeSp = v) }
        }
        FloatRow(I18nR.string.settings_letter_spacing, p.letterSpacingEm, 0.01f, -0.05f..0.2f) { v ->
            change { it.copy(letterSpacingEm = v) }
        }
        IntRow(I18nR.string.settings_margin, p.horizontalMarginDp, 4, 8..64) { v ->
            change { it.copy(horizontalMarginDp = v) }
        }
        ChoiceRow(
            I18nR.string.settings_app_theme,
            AppThemeMode.entries.map { it to stringResource(appThemeLabel(it)) },
            p.appThemeMode,
        ) { v -> change { it.copy(appThemeMode = v) } }
    }
}

/** Diagnóstico: el bloque de calibración de docs/08 §7, que no es un ajuste ni deja sesión. */
@Composable
private fun DiagnosticsSection(onIntent: (SettingsIntent) -> Unit) {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text(stringResource(I18nR.string.settings_section_diagnostics), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(I18nR.string.settings_timing_check_hint), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { onIntent(SettingsIntent.OpenTimingCheck) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.settings_timing_check))
    }
}

@Composable
private fun Section(
    title: Int,
    onReset: () -> Unit,
    content: @Composable () -> Unit,
) {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        TextButton(onClick = onReset) { Text(stringResource(I18nR.string.settings_reset_section)) }
    }
    content()
}

@Composable
private fun IntRow(
    label: Int,
    value: Int,
    step: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    StepperRow(label, value.toString(), onDown = { onChange((value - step).coerceIn(range)) }, onUp = {
        onChange(
            (
                value +
                    step
                ).coerceIn(range),
        )
    })
}

@Composable
private fun DoubleRow(
    label: Int,
    value: Double,
    step: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
) {
    StepperRow(
        label,
        String.format(Locale.getDefault(), "%.2f", value),
        onDown = { onChange((value - step).coerceIn(range)) },
        onUp = { onChange((value + step).coerceIn(range)) },
    )
}

@Composable
private fun FloatRow(
    label: Int,
    value: Float,
    step: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    StepperRow(
        label,
        String.format(Locale.getDefault(), "%.2f", value),
        onDown = { onChange((value - step).coerceIn(range)) },
        onUp = { onChange((value + step).coerceIn(range)) },
    )
}

@Composable
private fun StepperRow(
    label: Int,
    value: String,
    onDown: () -> Unit,
    onUp: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = onDown) { Text(stringResource(I18nR.string.settings_minus)) }
        Text(value, style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = onUp) { Text(stringResource(I18nR.string.settings_plus)) }
    }
}

@Composable
private fun SwitchRow(
    label: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Una fila con un botón que cicla las opciones: bastante para pocas opciones y sin menús. */
@Composable
private fun <T> ChoiceRow(
    label: Int,
    options: List<Pair<T, String>>,
    selected: T,
    onChange: (T) -> Unit,
) {
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        TextButton(onClick = { onChange(options[(index + 1) % options.size].first) }) { Text(options[index].second) }
    }
}

private fun timingLabel(mode: TimingModeId): Int = when (mode) {
    TimingModeId.CONSTANT -> I18nR.string.reader_timing_constant
    TimingModeId.NATURAL -> I18nR.string.reader_timing_natural
}

private fun strategyLabel(id: String): Int = when (id) {
    OrpStrategyId.GEOMETRIC -> I18nR.string.orp_strategy_geometric
    OrpStrategyId.LEFT_OF_CENTER -> I18nR.string.orp_strategy_left_of_center
    OrpStrategyId.PROPORTIONAL -> I18nR.string.orp_strategy_proportional
    else -> I18nR.string.orp_strategy_custom
}

private fun themeLabel(theme: ReaderTheme): Int = when (theme) {
    ReaderTheme.DARK -> I18nR.string.reader_theme_dark
    ReaderTheme.LIGHT -> I18nR.string.reader_theme_light
    ReaderTheme.SEPIA -> I18nR.string.reader_theme_sepia
    ReaderTheme.HIGH_CONTRAST -> I18nR.string.reader_theme_high_contrast
}

private fun appThemeLabel(mode: AppThemeMode): Int = when (mode) {
    AppThemeMode.SYSTEM -> I18nR.string.app_theme_system
    AppThemeMode.LIGHT -> I18nR.string.reader_theme_light
    AppThemeMode.DARK -> I18nR.string.reader_theme_dark
    AppThemeMode.HIGH_CONTRAST -> I18nR.string.reader_theme_high_contrast
}

private val STRATEGIES = listOf(
    OrpStrategyId.GEOMETRIC,
    OrpStrategyId.LEFT_OF_CENTER,
    OrpStrategyId.PROPORTIONAL,
    OrpStrategyId.CUSTOM,
)

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    LectioTheme(dynamicColor = false) {
        SettingsScreen(SettingsUiState(loading = false), onIntent = {})
    }
}
