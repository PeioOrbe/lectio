package app.lectio.feature.settings

import android.content.res.Configuration
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.AppThemeMode
import app.lectio.core.model.ChunkSizeLimits
import app.lectio.core.model.EyeDistanceLimits
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.FontFamilyId
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.TimingModeId
import app.lectio.core.model.UserPreferences
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.engine.metrics.ScoreFormula
import app.lectio.engine.orp.OrpStrategyId
import app.lectio.engine.rsvp.ChunkTiming
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private typealias Change = ((UserPreferences) -> UserPreferences) -> Unit

/**
 * Ajustes (docs/07 §9): secciones plegadas con valores por defecto sensatos, una línea de
 * explicación por ajuste, el aviso de comparabilidad en cada ajuste que congela el snapshot y
 * «Restaurar» por sección, que restaura lo que la sección tiene en pantalla. Datos y avanzado llegan con
 * su fase. Los límites de velocidad, el suelo de palabra y los dos
 * tamaños de trozo se acotan entre sí, y el ViewModel guarda siempre ajustes coherentes.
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
        val change: Change = { onIntent(SettingsIntent.Change(it)) }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(stringResource(I18nR.string.settings_comparability_note), style = MaterialTheme.typography.bodySmall)
            Section(SettingsSection.SPEED, I18nR.string.settings_section_speed, state, onIntent) {
                SpeedSection(p, change)
            }
            Section(SettingsSection.TIMING, I18nR.string.settings_section_timing, state, onIntent) {
                TimingSection(p, change)
            }
            Section(SettingsSection.ORP, I18nR.string.settings_section_orp, state, onIntent) {
                OrpSection(p, change)
            }
            Section(SettingsSection.GROUPING, R.string.settings_section_grouping, state, onIntent) {
                GroupingSection(p, change)
            }
            Section(SettingsSection.APPEARANCE, I18nR.string.settings_section_appearance, state, onIntent) {
                AppearanceSection(p, change)
            }
            Section(SettingsSection.TRAINING, R.string.settings_section_training, state, onIntent) {
                TrainingSection(p, change, onIntent)
            }
            DiagnosticsSection(onIntent)
        }
    }
}

@Composable
private fun SpeedSection(
    p: UserPreferences,
    change: Change,
) {
    // el tope no pasa de donde el suelo de palabra igualaría a la duración base (docs/04 §2.2)
    val maxByFloor = (MILLIS_PER_MINUTE - 1) / p.minWordMillis
    IntRow(MIN_WPM, p.minWpm, WPM_COARSE_STEP, WPM_FLOOR..p.maxWpm - WPM_COARSE_STEP) { v ->
        change { it.copy(minWpm = v) }
    }
    IntRow(MAX_WPM, p.maxWpm, WPM_COARSE_STEP, p.minWpm + WPM_COARSE_STEP..minOf(WPM_CEILING, maxByFloor)) { v ->
        change { it.copy(maxWpm = v) }
    }
    IntRow(WPM_STEP, p.wpmStep, 5, 5..100) { v -> change { it.copy(wpmStep = v) } }
    IntRow(DEFAULT_WPM, p.defaultWpm, WPM_COARSE_STEP, p.minWpm..p.maxWpm) { v -> change { it.copy(defaultWpm = v) } }
    SwitchRow(VOLUME_KEYS, p.volumeKeysAdjustWpm) { v -> change { it.copy(volumeKeysAdjustWpm = v) } }
    SwitchRow(HAPTICS, p.hapticsEnabled) { v -> change { it.copy(hapticsEnabled = v) } }
}

@Composable
private fun TimingSection(
    p: UserPreferences,
    change: Change,
) {
    ChoiceRow(TIMING_MODE, TimingModeId.entries.map { it to stringResource(timingLabel(it)) }, p.timingMode) { v ->
        change { it.copy(timingMode = v) }
    }
    // el suelo no llega a la duración base del tope de velocidad (docs/04 §2.2)
    IntRow(MIN_WORD_MILLIS, p.minWordMillis, 10, 30..minOf(200, (MILLIS_PER_MINUTE - 1) / p.maxWpm)) { v ->
        change { it.copy(minWordMillis = v) }
    }
    DoubleRow(MAX_WORD_FACTOR, p.maxWordFactor, 0.5, 1.0..6.0) { v -> change { it.copy(maxWordFactor = v) } }
    DoubleRow(LENGTH_WEIGHT, p.lengthWeight, 0.05, 0.0..1.0) { v -> change { it.copy(lengthWeight = v) } }
    DoubleRow(SYLLABLE_WEIGHT, p.syllableWeight, 0.05, 0.0..1.0) { v -> change { it.copy(syllableWeight = v) } }
    IntRow(COMMA_EXTRA, p.commaExtraMillis, 10, 0..300) { v -> change { it.copy(commaExtraMillis = v) } }
    IntRow(SEMICOLON_EXTRA, p.semicolonExtraMillis, 10, 0..300) { v -> change { it.copy(semicolonExtraMillis = v) } }
    IntRow(PERIOD_EXTRA, p.periodExtraMillis, 10, 0..600) { v -> change { it.copy(periodExtraMillis = v) } }
    IntRow(PARAGRAPH_EXTRA, p.paragraphExtraMillis, 10, 0..1000) { v -> change { it.copy(paragraphExtraMillis = v) } }
    IntRow(RARE_EXTRA, p.rareWordExtraMillis, 5, 0..200) { v -> change { it.copy(rareWordExtraMillis = v) } }
    IntRow(NUMBER_EXTRA, p.numberExtraMillis, 10, 0..300) { v -> change { it.copy(numberExtraMillis = v) } }
}

@Composable
private fun OrpSection(
    p: UserPreferences,
    change: Change,
) {
    val strategies = STRATEGIES.map { it to stringResource(strategyLabel(it)) }
    SwitchRow(ORP_ENABLED, p.orpEnabled) { v -> change { it.copy(orpEnabled = v) } }
    ChoiceRow(
        ORP_STRATEGY,
        strategies + (OrpStrategyId.AB to stringResource(I18nR.string.orp_strategy_ab)),
        p.orpStrategyId,
    ) { v -> change { it.copy(orpStrategyId = v) } }
    DoubleRow(ORP_PROPORTION, p.orpProportion, 0.05, 0.0..1.0) { v -> change { it.copy(orpProportion = v) } }
    IntRow(ORP_OFFSET, p.orpCustomOffset, 1, -3..3) { v -> change { it.copy(orpCustomOffset = v) } }
    IntRow(ORP_MAX_INDEX, p.orpCustomMaxIndex, 1, 0..12) { v -> change { it.copy(orpCustomMaxIndex = v) } }
    ChoiceRow(ORP_AB_A, strategies, p.orpAbStrategyA) { v -> change { it.copy(orpAbStrategyA = v) } }
    ChoiceRow(ORP_AB_B, strategies, p.orpAbStrategyB) { v -> change { it.copy(orpAbStrategyB = v) } }
    SwitchRow(CENTER_GUIDE, p.centerGuideVisible) { v -> change { it.copy(centerGuideVisible = v) } }
}

/**
 * Agrupación (docs/07 §9, sección 4), que llega con la fase 4. Los cuatro ajustes que enumera el
 * documento: palabras por fijación, cómo se reparte el tiempo del grupo, fijaciones por renglón y
 * nivel de guía. Los cuatro los congela el snapshot, así que los cuatro llevan el aviso de
 * comparabilidad y cambiarlos a mitad de lectura abre sesión nueva (G12, docs/07 §2.7).
 *
 * El coste fijo de aparición —la `a` de `msGrupo = a + b·caracteres`— **no** sale aquí, aunque el
 * ajuste exista: docs/10 §49b lo deja en 80 ms como conjetura y §49d dice que se estime de los
 * propios datos a partir de la fase 7. Es un parámetro para medir, no para toquetear.
 *
 * La nota de arriba es la etiqueta de P2 que pide docs/00: agrupar por fijaciones es 🟨 una
 * propuesta del método, y lo que la aplicación aporta es la medida (docs/01 §2.1 y §2.2).
 */
@Composable
private fun GroupingSection(
    p: UserPreferences,
    change: Change,
) {
    ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(R.string.settings_grouping_claim))
    IntRow(
        WORDS_PER_FIXATION,
        p.wordsPerFixation,
        1,
        FixationLimits.MIN_WORDS_PER_FIXATION..FixationLimits.MAX_WORDS_PER_FIXATION,
    ) { v -> change { it.copy(wordsPerFixation = v) } }
    ChoiceRow(CHUNK_TIMING, CHUNK_TIMINGS.map { (id, label) -> id to stringResource(label) }, p.chunkTimingId) { v ->
        change { it.copy(chunkTimingId = v) }
    }
    IntRow(
        FIXATIONS_PER_LINE,
        p.fixationsPerLine,
        1,
        FixationLimits.MIN_FIXATIONS_PER_LINE..FixationLimits.MAX_FIXATIONS_PER_LINE,
    ) { v -> change { it.copy(fixationsPerLine = v) } }
    ChoiceRow(
        GUIDE_LEVEL,
        GuideLevel.entries.map { it.level to stringResource(guideLevelLabel(it)) },
        GuideLevel.of(p.guideLevel).level,
    ) { v -> change { it.copy(guideLevel = v) } }
}

@Composable
private fun AppearanceSection(
    p: UserPreferences,
    change: Change,
) {
    ChoiceRow(READER_THEME, ReaderTheme.entries.map { it to stringResource(themeLabel(it)) }, p.readerTheme) { v ->
        change { it.copy(readerTheme = v) }
    }
    // Solo las fuentes que están empaquetadas: la sesión congela el id de la fuente, y ofrecer una
    // sin su fichero guardaría una fuente que no se dibujó (regla 6). Con una sola, la fila no sale.
    val fonts = PACKAGED_FONTS.map { (id, label) -> id to stringResource(label) }
    if (fonts.size > 1) {
        ChoiceRow(FONT_FAMILY, fonts, p.fontFamily) { v -> change { it.copy(fontFamily = v) } }
    }
    FloatRow(FONT_SIZE, p.fontSizeSp, 2f, 18f..64f) { v -> change { it.copy(fontSizeSp = v) } }
    FloatRow(LETTER_SPACING, p.letterSpacingEm, 0.01f, -0.05f..0.2f) { v -> change { it.copy(letterSpacingEm = v) } }
    IntRow(MARGIN, p.horizontalMarginDp, 4, 8..64) { v -> change { it.copy(horizontalMarginDp = v) } }
    ChoiceRow(APP_THEME, AppThemeMode.entries.map { it to stringResource(appThemeLabel(it)) }, p.appThemeMode) { v ->
        change { it.copy(appThemeMode = v) }
    }
}

/**
 * Entrenamiento (docs/07 §9, sección 6, que llega por partes): el tamaño del trozo de lectura (fase 2,
 * docs/10 §68d), la comprensión (fase 3) y, en la fase 6, la sesión que «Entrenar» ofrece primero y la
 * distancia a la pantalla (docs/07 §9), y en la fase 7 la retención diferida. El trozo no lleva el aviso
 * de comparabilidad: no
 * cambia la presentación y no va al snapshot, porque cada trozo guarda sus palabras y es eso lo que el
 * análisis compara. Los dos límites se acotan entre sí con la separación mínima de [ChunkSizeLimits],
 * que es la condición para que algún final de párrafo caiga dentro del intervalo (docs/10 §69b).
 */
@Composable
private fun TrainingSection(
    p: UserPreferences,
    change: Change,
    onIntent: (SettingsIntent) -> Unit,
) {
    Text(
        stringResource(R.string.settings_chunk_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val minCeiling = minOf(ChunkSizeLimits.MIN_WORDS_CEILING, p.chunkMaxWords - ChunkSizeLimits.MIN_SPAN)
    IntRow(CHUNK_MIN, p.chunkMinWords, CHUNK_STEP, ChunkSizeLimits.MIN_WORDS_FLOOR..minCeiling) { v ->
        change { it.copy(chunkMinWords = v) }
    }
    val maxFloor = p.chunkMinWords + ChunkSizeLimits.MIN_SPAN
    IntRow(CHUNK_MAX, p.chunkMaxWords, CHUNK_STEP, maxFloor..ChunkSizeLimits.MAX_WORDS_CEILING) { v ->
        change { it.copy(chunkMaxWords = v) }
    }
    ComprehensionSettings(p, change)
    SessionSettings(p, change)
    RetentionSettings(p, change, onIntent)
}

/**
 * La retención diferida (fase 7, docs/10 §94b, §96d y §141b): el interruptor de las sondas de 24 h y 7
 * días, y la hora a la que avisarían. Ninguno lleva el aviso de comparabilidad, y tampoco por descuido:
 * **no van a `SessionConfigSnapshot`**, como la sesión y la distancia de la fase 6 (docs/07 §8.3). No
 * cambian cómo se presenta un texto; deciden si después se vuelve a medir, y cada sonda guarda ya su
 * ventana, su cita y cuándo se respondió.
 *
 * El interruptor va por [SettingsIntent.SetDeferredRetention] y no por un cambio cualquiera: al
 * encenderlas hay que borrar la constancia del apagado automático y reiniciar el recuento de omisiones,
 * y eso lleva un instante que la pantalla no debe inventarse.
 *
 * Si las apagó la app, se dice **cuándo y que fue ella**: §96d pide que la desactivación no desaparezca
 * en silencio, y con el interruptor apagado y sin más texto no habría forma de saber quién lo apagó.
 *
 * **Y se dice que esto todavía no funciona**, que es lo que P1 (docs/00) obliga a decir aquí: en esta
 * versión nadie llama a `ScheduleRetention`, así que cerrar una lectura no anota ninguna cita en
 * `retention_probe`, no se encola nada y no llega ningún aviso —ni con el interruptor encendido, que de
 * fábrica lo está—. No es un olvido que se arregle cableándolo: docs/08 §8 («Por qué las sondas no se
 * cablean todavía») lo deja por escrito, porque sin el trabajador de WorkManager las filas se
 * escribirían para no dispararse nunca y `probes.csv` perdería la señal con la que distingue «avisó y no
 * contestó» de «nunca avisó». Lo que se arregla, entonces, es **lo que la pantalla dice**.
 *
 * El aviso no lleva bandera en [SettingsUiState] y no se puede ocultar: no es un estado del lector, es
 * un hecho de esta versión, y una bandera es algo que puede quedarse en `false` y dejar la promesa en
 * pantalla. Cuando las sondas se cableen, lo que se borra es esta línea y el condicional de las dos
 * descripciones. Tampoco es un [ClaimNote]: las categorías de P2 clasifican afirmaciones sobre la
 * lectura —evidencia, propuesta, hipótesis—, y «esto no está hecho» no es ninguna de las tres.
 */
@Composable
private fun RetentionSettings(
    p: UserPreferences,
    change: Change,
    onIntent: (SettingsIntent) -> Unit,
) {
    SwitchRow(DEFERRED_RETENTION, p.deferredRetentionEnabled) { v ->
        onIntent(SettingsIntent.SetDeferredRetention(v))
    }
    Text(
        stringResource(R.string.settings_retention_probes_not_wired),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    val autoDisabledAt = p.deferredRetentionAutoDisabledAt
    if (autoDisabledAt != null) {
        Text(
            stringResource(R.string.settings_retention_auto_disabled, appDate(autoDisabledAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.tertiary,
        )
    }
    NotificationHourRow(p.deferredRetentionNotificationHour) { v ->
        change { it.copy(deferredRetentionNotificationHour = v) }
    }
}

/**
 * La hora del aviso, o «sin aviso», que es el valor de fábrica (docs/10 §94b). Sin aviso no hay número
 * que enseñar, como en la distancia a la pantalla: «+» lleva a la primera hora del día y sube de hora en
 * hora; «−» en la primera vuelve a dejarlo sin aviso ([SettingsSteps.notificationHourDown] y
 * [SettingsSteps.notificationHourUp]).
 */
@Composable
private fun NotificationHourRow(
    value: Int?,
    onChange: (Int?) -> Unit,
) {
    StepperRow(
        RETENTION_HOUR,
        if (value == null) {
            stringResource(R.string.settings_retention_hour_none)
        } else {
            stringResource(R.string.settings_retention_hour_value, value)
        },
        onDown = { onChange(SettingsSteps.notificationHourDown(value)) },
        onUp = { onChange(SettingsSteps.notificationHourUp(value)) },
    )
}

/**
 * Una fecha con el idioma **de la app** y la zona del dispositivo, como en la biblioteca: el de la JVM
 * es el mismo en el móvil, pero no lo elige el usuario.
 */
@Composable
private fun appDate(at: Instant): String = DateTimeFormatter
    .ofLocalizedDate(FormatStyle.MEDIUM)
    .withLocale(LocalContext.current.resources.configuration.locales[0])
    .format(at.atZone(ZoneId.systemDefault()))

/**
 * La sesión de entrenamiento y la distancia a la pantalla (fase 6, docs/07 §9). Ninguna
 * lleva el aviso de comparabilidad, y no por descuido: no van al snapshot. La sesión guarda su propio
 * `planKind`, y la distancia no cambia cómo se presenta un texto: cada resultado de campo visual guarda
 * la suya (`drill_result.eyeDistanceCm`).
 */
@Composable
private fun SessionSettings(
    p: UserPreferences,
    change: Change,
) {
    ChoiceRow(
        SESSION_KIND,
        listOf(
            SessionPlanKind.FULL to stringResource(R.string.settings_session_kind_full),
            SessionPlanKind.SHORT to stringResource(R.string.settings_session_kind_short),
        ),
        p.defaultSessionKind,
    ) { v -> change { it.copy(defaultSessionKind = v) } }
    EyeDistanceRow(p.eyeDistanceCm) { v -> change { it.copy(eyeDistanceCm = v) } }
}

/**
 * La distancia ojo-pantalla, a mano (docs/10 §115: la cámara frontal espera a la fase 10). Sin introducir
 * no hay número que enseñar: una distancia por defecto sería inventada. Desde ahí, «+» lleva al mínimo
 * de [EyeDistanceLimits] y sube de centímetro en centímetro; «−» en el mínimo la deja otra vez sin
 * introducir, y el campo visual la volverá a pedir ([SettingsSteps.eyeDistanceDown] y
 * [SettingsSteps.eyeDistanceUp]).
 */
@Composable
private fun EyeDistanceRow(
    value: Int,
    onChange: (Int) -> Unit,
) {
    val entered = value != EyeDistanceLimits.NOT_ENTERED
    StepperRow(
        EYE_DISTANCE,
        if (entered) {
            stringResource(R.string.settings_eye_distance_value, value)
        } else {
            stringResource(R.string.settings_eye_distance_not_entered)
        },
        onDown = { onChange(SettingsSteps.eyeDistanceDown(value)) },
        onUp = { onChange(SettingsSteps.eyeDistanceUp(value)) },
    )
}

/**
 * La comprensión (docs/10 §122d, §77d, §79b). Ninguno reescribe el histórico, pero por razones
 * distintas: las preguntas por bloque y la escala de seguridad van al `SessionConfigSnapshot` y
 * llevan el aviso de los congelados; la fórmula va en `session.scoreFormulaId` y **se puede
 * recalcular**, así que no lo lleva.
 */
@Composable
private fun ComprehensionSettings(
    p: UserPreferences,
    change: Change,
) {
    Text(
        stringResource(R.string.settings_score_formula_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChoiceRow(
        SCORE_FORMULA,
        ScoreFormula.SELECTABLE.map { it.id to stringResource(formulaLabel(it.id)) },
        p.scoreFormulaId,
    ) { v -> change { it.copy(scoreFormulaId = v) } }
    IntRow(QUESTIONS_PER_BLOCK, p.questionsPerBlock, 1, QUESTIONS_MIN..QUESTIONS_MAX) { v ->
        change { it.copy(questionsPerBlock = v) }
    }
    SwitchRow(CONFIDENCE, p.confidenceRatingEnabled) { v -> change { it.copy(confidenceRatingEnabled = v) } }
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

/** Una sección plegable con su «Restaurar» (docs/07 §9). */
@Composable
private fun Section(
    section: SettingsSection,
    title: Int,
    state: SettingsUiState,
    onIntent: (SettingsIntent) -> Unit,
    content: @Composable () -> Unit,
) {
    val open = section in state.expanded
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onIntent(SettingsIntent.ToggleSection(section)) },
    ) {
        val action = stringResource(if (open) I18nR.string.settings_collapse else I18nR.string.settings_expand)
        Text(
            stringResource(if (open) I18nR.string.settings_chevron_open else I18nR.string.settings_chevron_closed),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { contentDescription = action },
        )
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
        )
        TextButton(onClick = { onIntent(SettingsIntent.Reset(section)) }) {
            Text(stringResource(I18nR.string.settings_reset_section))
        }
    }
    if (open) content()
}

/** Un ajuste: su etiqueta, su línea de explicación y si lo congela el snapshot (docs/07 §9). */
private class Setting(
    val label: Int,
    val description: Int,
    val frozen: Boolean = false,
)

@Composable
private fun SettingLabel(
    setting: Setting,
    modifier: Modifier = Modifier,
) {
    Column(modifier.padding(vertical = 4.dp)) {
        Text(stringResource(setting.label), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(setting.description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (setting.frozen) {
            Text(
                stringResource(I18nR.string.settings_frozen_warning),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

@Composable
private fun IntRow(
    setting: Setting,
    value: Int,
    step: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    val r = range.orSingle()
    StepperRow(
        setting,
        value.toString(),
        onDown = { onChange((value - step).coerceIn(r)) },
        onUp = { onChange((value + step).coerceIn(r)) },
    )
}

@Composable
private fun DoubleRow(
    setting: Setting,
    value: Double,
    step: Double,
    range: ClosedFloatingPointRange<Double>,
    onChange: (Double) -> Unit,
) {
    StepperRow(
        setting,
        String.format(Locale.getDefault(), "%.2f", value),
        onDown = { onChange(SettingsSteps.stepped(value, step, -1, range)) },
        onUp = { onChange(SettingsSteps.stepped(value, step, +1, range)) },
    )
}

@Composable
private fun FloatRow(
    setting: Setting,
    value: Float,
    step: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    StepperRow(
        setting,
        String.format(Locale.getDefault(), "%.2f", value),
        onDown = { onChange(SettingsSteps.stepped(value, step, -1, range)) },
        onUp = { onChange(SettingsSteps.stepped(value, step, +1, range)) },
    )
}

@Composable
private fun StepperRow(
    setting: Setting,
    value: String,
    onDown: () -> Unit,
    onUp: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        SettingLabel(setting, Modifier.weight(1f))
        TextButton(onClick = onDown) { Text(stringResource(I18nR.string.settings_minus)) }
        Text(value, style = MaterialTheme.typography.bodyLarge)
        TextButton(onClick = onUp) { Text(stringResource(I18nR.string.settings_plus)) }
    }
}

@Composable
private fun SwitchRow(
    setting: Setting,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        SettingLabel(setting, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Una fila con un botón que cicla las opciones: bastante para pocas opciones y sin menús. */
@Composable
private fun <T> ChoiceRow(
    setting: Setting,
    options: List<Pair<T, String>>,
    selected: T,
    onChange: (T) -> Unit,
) {
    val index = options.indexOfFirst { it.first == selected }.coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        SettingLabel(setting, Modifier.weight(1f))
        TextButton(onClick = { onChange(options[(index + 1) % options.size].first) }) { Text(options[index].second) }
    }
}

/** Un rango que los ajustes vecinos hayan dejado vacío se reduce a su primer valor, para no lanzar al recortar. */
private fun IntRange.orSingle(): IntRange = if (isEmpty()) first..first else this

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

private fun formulaLabel(id: String): Int = when (id) {
    ScoreFormula.LINEAR -> R.string.settings_score_formula_linear
    ScoreFormula.THRESHOLDED -> R.string.settings_score_formula_thresholded
    else -> R.string.settings_score_formula_chance_corrected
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

/** Las fuentes del lector que hay de verdad en el APK (`THIRD_PARTY.md`), y la del sistema. */
private val PACKAGED_FONTS = listOf(
    FontFamilyId.ATKINSON_HYPERLEGIBLE_NEXT to I18nR.string.font_atkinson_next,
    FontFamilyId.ATKINSON_HYPERLEGIBLE_MONO to I18nR.string.font_mono,
    FontFamilyId.SYSTEM to I18nR.string.font_system,
)

private val STRATEGIES = listOf(
    OrpStrategyId.GEOMETRIC,
    OrpStrategyId.LEFT_OF_CENTER,
    OrpStrategyId.PROPORTIONAL,
    OrpStrategyId.CUSTOM,
)

private const val MILLIS_PER_MINUTE = 60_000
private const val WPM_FLOOR = 50
private const val WPM_CEILING = 900
private const val WPM_COARSE_STEP = 25

/** El trozo se mide en palabras y se ajusta de 50 en 50: afinar más no cambia dónde cae el corte. */
private const val CHUNK_STEP = 50

// --- velocidad y controles: tope, paso y vibración van al snapshot; mínimo, inicial y teclas, no ---
private val MIN_WPM = Setting(I18nR.string.settings_min_wpm, I18nR.string.settings_min_wpm_desc)
private val MAX_WPM = Setting(I18nR.string.settings_max_wpm, I18nR.string.settings_max_wpm_desc, frozen = true)
private val WPM_STEP = Setting(I18nR.string.settings_wpm_step, I18nR.string.settings_wpm_step_desc, frozen = true)
private val DEFAULT_WPM = Setting(I18nR.string.settings_default_wpm, I18nR.string.settings_default_wpm_desc)
private val VOLUME_KEYS = Setting(I18nR.string.settings_volume_keys, I18nR.string.settings_volume_keys_desc)
private val HAPTICS = Setting(I18nR.string.settings_haptics, I18nR.string.settings_haptics_desc, frozen = true)

// --- temporización: todo va al snapshot ---
private val TIMING_MODE =
    Setting(I18nR.string.settings_timing_mode, I18nR.string.settings_timing_mode_desc, frozen = true)
private val MIN_WORD_MILLIS =
    Setting(I18nR.string.settings_min_word_millis, I18nR.string.settings_min_word_millis_desc, frozen = true)
private val MAX_WORD_FACTOR =
    Setting(I18nR.string.settings_max_word_factor, I18nR.string.settings_max_word_factor_desc, frozen = true)
private val LENGTH_WEIGHT =
    Setting(I18nR.string.settings_length_weight, I18nR.string.settings_length_weight_desc, frozen = true)
private val SYLLABLE_WEIGHT =
    Setting(I18nR.string.settings_syllable_weight, I18nR.string.settings_syllable_weight_desc, frozen = true)
private val COMMA_EXTRA =
    Setting(I18nR.string.settings_comma_extra, I18nR.string.settings_comma_extra_desc, frozen = true)
private val SEMICOLON_EXTRA =
    Setting(I18nR.string.settings_semicolon_extra, I18nR.string.settings_semicolon_extra_desc, frozen = true)
private val PERIOD_EXTRA =
    Setting(I18nR.string.settings_period_extra, I18nR.string.settings_period_extra_desc, frozen = true)
private val PARAGRAPH_EXTRA =
    Setting(I18nR.string.settings_paragraph_extra, I18nR.string.settings_paragraph_extra_desc, frozen = true)
private val RARE_EXTRA = Setting(I18nR.string.settings_rare_extra, I18nR.string.settings_rare_extra_desc, frozen = true)
private val NUMBER_EXTRA =
    Setting(I18nR.string.settings_number_extra, I18nR.string.settings_number_extra_desc, frozen = true)

// --- ORP: todo va al snapshot ---
private val ORP_ENABLED =
    Setting(I18nR.string.settings_orp_enabled, I18nR.string.settings_orp_enabled_desc, frozen = true)
private val ORP_STRATEGY =
    Setting(I18nR.string.settings_orp_strategy, I18nR.string.settings_orp_strategy_desc, frozen = true)
private val ORP_PROPORTION =
    Setting(I18nR.string.settings_orp_proportion, I18nR.string.settings_orp_proportion_desc, frozen = true)
private val ORP_OFFSET = Setting(I18nR.string.settings_orp_offset, I18nR.string.settings_orp_offset_desc, frozen = true)
private val ORP_MAX_INDEX =
    Setting(I18nR.string.settings_orp_max_index, I18nR.string.settings_orp_max_index_desc, frozen = true)
private val ORP_AB_A = Setting(I18nR.string.settings_orp_ab_a, I18nR.string.settings_orp_ab_a_desc, frozen = true)
private val ORP_AB_B = Setting(I18nR.string.settings_orp_ab_b, I18nR.string.settings_orp_ab_b_desc, frozen = true)
private val CENTER_GUIDE =
    Setting(I18nR.string.settings_center_guide, I18nR.string.settings_center_guide_desc, frozen = true)

// --- apariencia: todo menos el tema fuera del lector va al snapshot ---
private val READER_THEME =
    Setting(I18nR.string.settings_reader_theme, I18nR.string.settings_reader_theme_desc, frozen = true)
private val FONT_FAMILY =
    Setting(I18nR.string.settings_font_family, I18nR.string.settings_font_family_desc, frozen = true)
private val FONT_SIZE = Setting(I18nR.string.settings_font_size, I18nR.string.settings_font_size_desc, frozen = true)
private val LETTER_SPACING =
    Setting(I18nR.string.settings_letter_spacing, I18nR.string.settings_letter_spacing_desc, frozen = true)
private val MARGIN = Setting(I18nR.string.settings_margin, I18nR.string.settings_margin_desc, frozen = true)
private val APP_THEME = Setting(I18nR.string.settings_app_theme, I18nR.string.settings_app_theme_desc)

// --- entrenamiento: el tamaño del trozo no va al snapshot (docs/10 §68d), así que no lleva aviso ---
private val WORDS_PER_FIXATION =
    Setting(R.string.settings_words_per_fixation, R.string.settings_words_per_fixation_desc, frozen = true)
private val CHUNK_TIMING =
    Setting(R.string.settings_chunk_timing, R.string.settings_chunk_timing_desc, frozen = true)
private val FIXATIONS_PER_LINE =
    Setting(R.string.settings_fixations_per_line, R.string.settings_fixations_per_line_desc, frozen = true)
private val GUIDE_LEVEL =
    Setting(R.string.settings_guide_level, R.string.settings_guide_level_desc, frozen = true)

/** Las dos variantes de docs/04 §4.3, con el id que se guarda en la sesión. */
private val CHUNK_TIMINGS = listOf(
    ChunkTiming.Proportional.id to R.string.settings_chunk_timing_proportional,
    ChunkTiming.FixedPlusLinear().id to R.string.settings_chunk_timing_fixed_linear,
)

private fun guideLevelLabel(level: GuideLevel): Int = when (level) {
    GuideLevel.NONE -> R.string.settings_guide_level_none
    GuideLevel.POINT -> R.string.settings_guide_level_point
    GuideLevel.ZONE -> R.string.settings_guide_level_zone
    GuideLevel.ZONE_AND_DIM -> R.string.settings_guide_level_zone_dim
}

private val CHUNK_MIN = Setting(R.string.settings_chunk_min, R.string.settings_chunk_min_desc)
private val CHUNK_MAX = Setting(R.string.settings_chunk_max, R.string.settings_chunk_max_desc)

// --- comprensión ---
// La fórmula **no** lleva el aviso de los congelados, y no por descuido: cada sesión guarda en
// `scoreFormulaId` con cuál se midió, así que cambiarla **recalcula** el histórico en vez de
// invalidarlo (docs/04 §7.2). Ponerle el aviso diría lo contrario de la nota de la sección.
private val SCORE_FORMULA = Setting(R.string.settings_score_formula, R.string.settings_score_formula_desc)
private val QUESTIONS_PER_BLOCK =
    Setting(R.string.settings_questions_per_block, R.string.settings_questions_per_block_desc, frozen = true)
private val CONFIDENCE = Setting(R.string.settings_confidence, R.string.settings_confidence_desc, frozen = true)

// --- la sesión y la distancia (fase 6): no van al snapshot, así que no llevan aviso ---
private val SESSION_KIND = Setting(R.string.settings_session_kind, R.string.settings_session_kind_desc)
private val EYE_DISTANCE = Setting(R.string.settings_eye_distance, R.string.settings_eye_distance_desc)

// --- la retención diferida (fase 7): tampoco van al snapshot, así que tampoco llevan aviso ---
private val DEFERRED_RETENTION =
    Setting(R.string.settings_retention_probes, R.string.settings_retention_probes_desc)
private val RETENTION_HOUR =
    Setting(R.string.settings_retention_hour, R.string.settings_retention_hour_desc)

/** Con menos de cuatro ítems la escala bruta va de 25 en 25 puntos y no distingue nada. */
private const val QUESTIONS_MIN = 4

/** Con más de ocho, responder cuesta más que leer el trozo. */
private const val QUESTIONS_MAX = 8

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    LectioTheme(dynamicColor = false) {
        SettingsScreen(SettingsUiState(loading = false, expanded = setOf(SettingsSection.SPEED)), onIntent = {})
    }
}
