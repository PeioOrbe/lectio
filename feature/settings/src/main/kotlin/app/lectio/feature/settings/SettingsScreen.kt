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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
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
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.domain.ExportFormat
import app.lectio.domain.RestoreNotice
import app.lectio.domain.RestoreReport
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
 * «Restaurar» por sección, que restaura lo que la sección tiene en pantalla. «Datos» llega con la fase 7 y
 * «Avanzado / experimental», con el modelo del PC, con la fase 9. Los límites de velocidad, el suelo de
 * palabra y los dos tamaños de trozo se acotan entre sí, y el ViewModel guarda siempre ajustes coherentes.
 *
 * El aviso de docs/10 §147b se pinta aquí y no dentro de su sección, porque es un diálogo: vive en su
 * propia ventana y tiene que salir aunque la sección esté plegada. El registro de fallos de Diagnóstico,
 * por lo mismo.
 *
 * [notifications] **no tiene valor por defecto a propósito**: cada quien que pinte esta pantalla tiene
 * que decir qué sabe del permiso de avisar. Un defecto como «no hace falta» se quedaría puesto el día que
 * alguien olvidara pasarlo, y la pantalla callaría que ningún aviso va a llegar (docs/00 P1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    notifications: NotificationAccess,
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
                .padding(horizontal = contentSideMargin(16.dp), vertical = 8.dp),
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
                TrainingSection(p, change, notifications, onIntent)
            }
            Section(SettingsSection.DATA, R.string.settings_section_data, state, onIntent) {
                DataSection(state.data, onIntent)
            }
            Section(SettingsSection.ADVANCED, R.string.settings_section_advanced, state, onIntent) {
                AdvancedSection(state.advanced, onIntent)
            }
            DiagnosticsSection(onIntent)
        }
    }
    state.advanced.confirmation?.let { RemoteHostDialog(it, onIntent) }
    state.failureLog?.let { FailureLogDialog(it, onIntent) }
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
    notifications: NotificationAccess,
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
    RetentionSettings(p, change, notifications, onIntent)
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
 * **Lo que en esta versión sí ocurre y lo que no, dicho por separado** (docs/00 P1). Sí: cerrar una
 * lectura de un texto propio anota sus dos citas, la cola del sistema las despierta y hay dónde
 * responderlas, así que las dos descripciones vuelven a indicativo. **No**: nadie cuenta las sondas que
 * se quedan sin responder, así que **no se apagan solas tras tres seguidas**, y eso lo sigue diciendo
 * `settings_retention_no_auto_off`. El apagado automático de docs/10 §96d tiene su sitio en el modelo
 * —`withDeferredRetentionProbesDisabledByApp` y `RetentionSwitch.OFF_AFTER_MISSES`— y **nadie lo llama**:
 * decir que se apagan solas sería prometer algo que no pasa, y callar que no se apagan dejaría al lector
 * esperando que la aplicación dejara de preguntar.
 *
 * Ese aviso no lleva bandera en [SettingsUiState] y no se puede ocultar: no es un estado del lector, es
 * un hecho de esta versión, y una bandera es algo que puede quedarse en `false` y dejar la promesa en
 * pantalla. Tampoco es un [ClaimNote]: las categorías de P2 clasifican afirmaciones sobre la lectura
 * —evidencia, propuesta, hipótesis—, y «esto no está hecho» no es ninguna de las tres.
 *
 * **Y el permiso de avisar** ([notifications]): se pide al **encender** el interruptor, que es cuando
 * significa algo, y lo pide la Route, que es quien tiene actividad. Si se deniega, el interruptor se queda
 * encendido —el lector quiere las sondas— y lo que cambia es que no llegará ningún aviso y la sonda
 * esperará a que abra la aplicación; eso se dice, en vez de fingir que avisará. Con
 * [NotificationAccess.BLOCKED] ya no se ofrece conceder, porque Android no volvería a preguntar: se ofrece
 * ir a los ajustes del sistema. Y en la API 26–32 ([NotificationAccess.NOT_NEEDED]) no se dice nada,
 * porque no hay permiso que conceder y un aviso sobre un permiso que no existe sería un estado inventado.
 */
@Composable
private fun RetentionSettings(
    p: UserPreferences,
    change: Change,
    notifications: NotificationAccess,
    onIntent: (SettingsIntent) -> Unit,
) {
    SwitchRow(DEFERRED_RETENTION, p.deferredRetentionEnabled) { v ->
        onIntent(SettingsIntent.SetDeferredRetention(v))
    }
    Text(
        stringResource(R.string.settings_retention_no_auto_off),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    if (p.deferredRetentionEnabled) NotificationAccessNote(notifications, onIntent)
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
 * La sesión de entrenamiento, el corpus primero y la distancia a la pantalla (fase 6 y G934, docs/07 §9).
 * Ninguna lleva el aviso de comparabilidad, y no por descuido: no van al snapshot. La sesión guarda su propio
 * `planKind`, cada paso guarda el texto y el trozo que leyó, y la distancia no cambia cómo se presenta un
 * texto: cada resultado de campo visual guarda la suya (`drill_result.eyeDistanceCm`).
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
    SwitchRow(CORPUS_FIRST, p.trainingCorpusFirst) { v -> change { it.copy(trainingCorpusFirst = v) } }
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

/**
 * Lo que la falta del permiso de avisar cambia, y qué se puede hacer con ello.
 *
 * Con [NotificationAccess.NOT_NEEDED] —API 26–32, donde el permiso no existe— y con
 * [NotificationAccess.GRANTED] **no se dice nada**: un aviso sobre un permiso que no hace falta, o que ya
 * está dado, sería un estado inventado (docs/00 P1).
 *
 * Los dos «no» se dicen distinto porque se arreglan distinto: denegado una vez se puede volver a pedir, y
 * con dos negativas Android ya no pregunta y lo único que queda es ir a los ajustes del sistema. Ofrecer
 * «conceder» en ese caso sería un botón que no hace nada.
 *
 * Lo que **no** dice: que las sondas dejen de funcionar. Sin permiso la cita se anota igual y se pregunta
 * al abrir la aplicación; lo que se pierde es el aviso.
 */
@Composable
private fun NotificationAccessNote(
    access: NotificationAccess,
    onIntent: (SettingsIntent) -> Unit,
) {
    if (access == NotificationAccess.NOT_NEEDED || access == NotificationAccess.GRANTED) return
    Text(
        stringResource(R.string.settings_retention_no_notice_permission),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    if (access == NotificationAccess.BLOCKED) {
        Text(
            stringResource(R.string.settings_retention_notice_blocked),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = { onIntent(SettingsIntent.OpenSystemNotificationSettings) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.settings_retention_open_system_settings)) }
    } else {
        OutlinedButton(
            onClick = { onIntent(SettingsIntent.RequestNotificationAccess) },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(R.string.settings_retention_grant_notice)) }
    }
}

/**
 * Datos (docs/07 §9, sección 7; docs/03 §5): los tres formatos de exportación y la restauración de un
 * volcado. Hasta la fase 7 la maquinaria estaba escrita y probada y **no tenía botón**.
 *
 * **Los tres formatos son tres cosas distintas y se dicen por separado** (docs/03 §5): el paquete de
 * investigación es para analizar fuera, el volcado es la copia de seguridad —y el único que se puede
 * restaurar— y el CSV de sesiones es para una hoja de cálculo. Un solo botón de «exportar» haría elegir a
 * ciegas y confundir la copia de seguridad con el fichero de análisis.
 *
 * **No hay «Borrar»**, aunque el punto 7 de docs/07 §9 lo enumere: es la única operación capaz de destruir
 * los meses de entrenamiento de la regla 3 y ningún documento describe qué borraría (docs/08 §8, decisión 3
 * al abrir la fase). **Ni tasa de muestreo del timing**: ese ajuste no existe en `UserPreferences`, y una
 * fila que no cambia nada sería peor que no tenerla.
 *
 * Mientras una operación corre, los cuatro botones quedan apagados: el ViewModel descartaría el segundo
 * toque de todas formas, y un botón que se puede pulsar y no hace nada no se distingue de uno roto.
 */
@Composable
private fun DataSection(
    state: DataUiState,
    onIntent: (SettingsIntent) -> Unit,
) {
    Text(
        stringResource(R.string.settings_data_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val busy = state.running != null
    ExportRow(EXPORT_BUNDLE, ExportFormat.RESEARCH_BUNDLE, R.string.settings_data_export_bundle_button, busy, onIntent)
    ExportRow(EXPORT_FULL, ExportFormat.FULL_JSON, R.string.settings_data_export_full_button, busy, onIntent)
    ExportRow(
        EXPORT_SESSIONS,
        ExportFormat.SESSIONS_CSV,
        R.string.settings_data_export_sessions_button,
        busy,
        onIntent,
    )
    SettingLabel(RESTORE)
    OutlinedButton(
        onClick = { onIntent(SettingsIntent.RestoreRequested) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.settings_data_restore_button)) }
    DailyBackupNote(state.dailyBackup)
    val running = state.running
    if (running != null) RunningNote(running)
    val result = state.lastResult
    if (result != null) DataResultNote(result, onIntent)
}

/** Un formato de exportación: su explicación de una línea y su botón, que abre el selector del sistema. */
@Composable
private fun ExportRow(
    setting: Setting,
    format: ExportFormat,
    button: Int,
    busy: Boolean,
    onIntent: (SettingsIntent) -> Unit,
) {
    SettingLabel(setting)
    OutlinedButton(
        onClick = { onIntent(SettingsIntent.ExportRequested(format)) },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(button)) }
}

/**
 * La copia diaria automática (docs/03 §5.1 punto 2 y §5.2): dónde escribe y qué ha escrito.
 *
 * Con [DailyBackupStatus.Unknown] **no se dice nada**: todavía no se ha leído la marca, y «no lo sé» no es
 * «nunca».
 *
 * Donde la copia **no** se escribe no sale nada más que eso. En la API 26–28 no se escribe —no existe
 * `RELATIVE_PATH` de MediaStore y el manifiesto no declara `WRITE_EXTERNAL_STORAGE`— y eso hay que decirlo
 * (docs/03 §5.2: una copia que se cree hecha es peor que ninguna). Ni la carpeta ni «todavía no se ha
 * escrito ninguna»: la primera diría que ahí **se escribe**, que es falso, y la segunda haría esperar que
 * alguna llegue. Decir el «no» que no es hace creer que la aplicación hace algo que no hace (docs/00 P1).
 */
@Composable
private fun DailyBackupNote(status: DailyBackupStatus) {
    val known = status as? DailyBackupStatus.Known ?: return
    if (!known.writable) {
        Text(
            stringResource(R.string.settings_data_daily_not_supported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
        return
    }
    Text(
        stringResource(R.string.settings_data_daily_folder, known.folder),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    val last = known.lastAt
    Text(
        if (last == null) {
            stringResource(R.string.settings_data_daily_never)
        } else {
            stringResource(R.string.settings_data_daily_last, appDate(last))
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * Lo que está pasando, como región activa cortés (docs/07 §10): una exportación de meses de datos tarda, y
 * una barra muda no dice nada a quien no la ve.
 */
@Composable
private fun RunningNote(running: DataOperation) {
    Text(
        when (running) {
            is DataOperation.Exporting -> stringResource(
                R.string.settings_data_exporting,
                stringResource(formatName(running.format)),
            )
            DataOperation.Restoring -> stringResource(R.string.settings_data_restoring)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.tertiary,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/**
 * El resultado de la última operación, hasta que el lector lo cierra.
 *
 * Región activa cortés por lo mismo que [RunningNote]: aparece sin que nadie toque nada.
 */
@Composable
private fun DataResultNote(
    result: DataResult,
    onIntent: (SettingsIntent) -> Unit,
) {
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        when (result) {
            is DataResult.Exported -> Text(
                stringResource(R.string.settings_data_exported, stringResource(formatName(result.format))),
                style = MaterialTheme.typography.bodySmall,
            )
            is DataResult.Restored -> RestoreReportNote(result.report)
            is DataResult.Refused -> Text(
                refusalText(result.refusal),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
            is DataResult.Failed -> FailedNote(result)
        }
        TextButton(onClick = { onIntent(SettingsIntent.DismissDataResult) }) {
            Text(stringResource(I18nR.string.common_close))
        }
    }
}

/**
 * Qué pasó con una restauración (docs/03 §5): **qué entró, qué ya estaba y qué se dejó fuera con su
 * motivo**, los tres por separado. No se resume en «listo»: los datos del lector son meses de
 * entrenamiento irreemplazables (regla 3) y tiene derecho a saber qué pasó con ellos.
 *
 * «Ya estaba» **no es un error**: es lo normal al restaurar sobre datos, y es la prueba de que una
 * restauración no pisa nada.
 *
 * Los nombres de las tablas van **sin traducir** y a propósito: son los mismos identificadores que llevan
 * los ficheros del paquete y las tablas del volcado, así que traducirlos separaría lo que el lector ve de
 * lo que encontraría en el fichero. Los recuentos sí llevan el separador de miles del idioma.
 *
 * Los avisos van uno por línea y **sin resumirlos en un recuento**: cada uno dice un hecho distinto, y
 * «3 avisos» no diría ninguno. Llegan como casos de [RestoreNotice] y la frase se escribe **aquí**
 * ([noticeText]), que es el único sitio del proyecto donde hay dos idiomas con la misma clave; antes eran
 * cadenas en español compuestas en `:data:sessions` y con la interfaz en inglés se leían en español.
 *
 * **No todos son «lo que se dejó fuera»**: [RestoreNotice.DiscontinuityMarked] es una fila que esta
 * restauración **escribió**. Por eso el «no se ha dejado nada fuera» es del caso vacío y no de este bloque.
 */
@Composable
private fun RestoreReportNote(report: RestoreReport) {
    val locale = uiLocale()
    Text(
        stringResource(
            R.string.settings_data_restored,
            formatCount(report.totalWritten, locale),
            formatCount(report.totalSkipped, locale),
        ),
        style = MaterialTheme.typography.bodySmall,
    )
    if (report.written.isNotEmpty()) {
        Text(
            stringResource(R.string.settings_data_restored_written, tableCounts(report.written, locale)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (report.skipped.isNotEmpty()) {
        Text(
            stringResource(R.string.settings_data_restored_skipped, tableCounts(report.skipped, locale)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (report.notices.isEmpty()) {
        Text(
            stringResource(R.string.settings_data_restored_nothing_left_out),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        report.notices.forEach { notice ->
            Text(
                noticeText(notice, locale),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

/**
 * Los doce casos de [RestoreNotice], cada uno con su cadena en los dos idiomas (docs/03 §5).
 *
 * **El `when` es exhaustivo y eso es el mecanismo, no un detalle de estilo**: el día que la capa de datos
 * tenga algo nuevo que contar de una restauración, esto no compila hasta que ese hecho tenga su frase en
 * `values/` y en `values-en/`. Una cadena escrita en Kotlin no la ve la guarda del build que exige las
 * mismas claves en los dos idiomas, porque no hay clave que comparar.
 *
 * Lo que cada frase tiene que decir y lo que no puede decir está en el KDoc de cada caso. Dos que se
 * pierden fácil:
 *  - **el cuerpo de un texto no está a salvo en ningún respaldo** (docs/03 §5.1), así que la frase manda a
 *    reimportar el documento original, que es lo único que lo repone;
 *  - **una discontinuidad marcada no excluye ni borra nada** del histórico, y volver a medir la línea base
 *    es lo que §25d **propone**. La frase lo dice y añade lo que hoy es cierto y no se puede callar (P1 en
 *    las dos direcciones, G315): esta versión **no** sustituye la línea base —`RecordBaseline` la escribe
 *    solo la primera vez y los textos reservados se gastan al leerlos—, así que la propuesta es para el
 *    lector y no una oferta de la aplicación.
 *
 * @param locale el idioma de la interfaz, que entra por parámetro porque quien pinta el informe ya lo
 *  tiene: leerlo diez veces en el `when` no lo haría más cierto.
 */
@Composable
private fun noticeText(
    notice: RestoreNotice,
    locale: Locale,
): String = when (notice) {
    is RestoreNotice.DuplicateTexts -> stringResource(
        R.string.settings_data_notice_duplicate_texts,
        formatCount(notice.count, locale),
    )
    // Dice también lo que no se ha hecho: la ficha del texto es la de aquí y no se funde con la de la copia
    // (ver el KDoc del caso). Lo que sale de las lecturas sí queda bien, y eso no hace falta decirlo.
    is RestoreNotice.TextsRelinked -> stringResource(
        R.string.settings_data_notice_texts_relinked,
        formatCount(notice.count, locale),
    )
    is RestoreNotice.Orphans -> stringResource(
        R.string.settings_data_notice_orphans,
        tableCounts(notice.byTable, locale),
    )
    is RestoreNotice.AlreadyPresent -> stringResource(
        R.string.settings_data_notice_already_present,
        tableCounts(notice.byTable, locale),
    )
    // No dice que esas filas ya estuvieran —no están, por eso no van en el aviso de arriba— ni que la copia sea la más
    // nueva, que puede ser al revés (ver el KDoc del caso): dice que no se han escrito y qué versión se queda.
    is RestoreNotice.StrengthRowsNotApplied -> stringResource(
        R.string.settings_data_notice_strength_rows_not_applied,
        formatCount(notice.sessions, locale),
        tableCounts(notice.byTable, locale),
    )
    // Los modelos vienen ya ordenados (ver el KDoc del caso) y pueden ser varios: se enumeran tal cual,
    // que es lo que el lector reconoce, y el suyo de ahora va aparte para que se vea cuál es cuál.
    is RestoreNotice.DifferentDevice -> stringResource(
        R.string.settings_data_notice_different_device,
        notice.inBackup.joinToString(", "),
        notice.current,
    )
    is RestoreNotice.MissingTextBodies -> stringResource(
        R.string.settings_data_notice_missing_text_bodies,
        formatCount(notice.count, locale),
    )
    RestoreNotice.ProfileNotOverwritten -> stringResource(R.string.settings_data_notice_profile_not_overwritten)
    // Solo la fecha: la marca se guarda con su instante, pero lo que el lector necesita para encontrarla
    // en una serie por días es el día, como en el resto de la aplicación.
    is RestoreNotice.DiscontinuityMarked -> stringResource(
        R.string.settings_data_notice_discontinuity_marked,
        appDate(notice.at),
    )
    RestoreNotice.DiscontinuityNotMarked -> stringResource(R.string.settings_data_notice_discontinuity_not_marked)
    // No promete que cerrándolos se pueda preregistrar otro: este caso cuenta los que **entran**, y esta
    // base puede tener además el suyo (el KDoc del caso lo dice). Y no ofrece cerrarlos, porque cerrar un
    // experimento es afirmar que terminó, y eso no lo sabe una restauración.
    is RestoreNotice.ExperimentsInProgress -> stringResource(
        R.string.settings_data_notice_experiments_in_progress,
        formatCount(notice.count, locale),
    )
    // Tampoco ofrece volver a leerlas: nada en la aplicación libera una plaza cumplida, y ofrecerlo
    // prometería una operación que no existe.
    is RestoreNotice.SlotsWithMissingSession -> stringResource(
        R.string.settings_data_notice_slots_without_session,
        formatCount(notice.count, locale),
    )
}

/** No se pudo, con lo que dijera el sistema si dijo algo. Si no dijo nada, no se inventa un motivo. */
@Composable
private fun FailedNote(failed: DataResult.Failed) {
    Text(
        when (val operation = failed.operation) {
            is DataOperation.Exporting -> stringResource(
                R.string.settings_data_export_failed,
                stringResource(formatName(operation.format)),
            )
            DataOperation.Restoring -> stringResource(R.string.settings_data_restore_failed)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
    val detail = failed.detail
    if (!detail.isNullOrBlank()) {
        Text(
            stringResource(R.string.settings_data_failed_detail, detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Los tres motivos de [RestoreRefusal], cada uno con lo que hay que hacer para arreglarlo. */
@Composable
private fun refusalText(refusal: RestoreRefusal): String = when (refusal) {
    RestoreRefusal.NotABackup -> stringResource(R.string.settings_data_refusal_not_a_backup)
    is RestoreRefusal.WrongSchema -> stringResource(
        R.string.settings_data_refusal_wrong_schema,
        refusal.fileVersion,
        refusal.appVersion,
    )
    is RestoreRefusal.BrokenTable -> stringResource(
        R.string.settings_data_refusal_broken_table,
        refusal.table,
        refusal.detail,
    )
}

/**
 * Diagnóstico: el bloque de calibración de docs/08 §7, que no es un ajuste ni deja sesión, y el registro
 * local de fallos (docs/10 §30b: «los fallos a un fichero local», sin telemetría), que se abre en su
 * diálogo.
 */
@Composable
private fun DiagnosticsSection(onIntent: (SettingsIntent) -> Unit) {
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text(stringResource(I18nR.string.settings_section_diagnostics), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(I18nR.string.settings_timing_check_hint), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { onIntent(SettingsIntent.OpenTimingCheck) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.settings_timing_check))
    }
    Text(stringResource(R.string.settings_failure_log_desc), style = MaterialTheme.typography.bodySmall)
    OutlinedButton(onClick = { onIntent(SettingsIntent.OpenFailureLog) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.settings_failure_log))
    }
}

/**
 * El registro de fallos, en su ventana: el texto en un área que rueda —puede ocupar 128 KiB—, o la frase de
 * que no hay nada registrado.
 *
 * «Compartir» solo sale con algo que compartir: un registro vacío no dice nada a nadie, y el botón
 * mandaría un mensaje en blanco. Compartir lo inicia siempre el lector, y lo que sale son instantes,
 * etiquetas, tipos de excepción y marcos de pila, nunca el mensaje de un fallo (lo garantiza quien escribe
 * el registro).
 */
@Composable
private fun FailureLogDialog(
    log: FailureLogView,
    onIntent: (SettingsIntent) -> Unit,
) {
    val dismiss = { onIntent(SettingsIntent.DismissFailureLog) }
    val close: @Composable () -> Unit = {
        TextButton(onClick = dismiss) { Text(stringResource(I18nR.string.common_close)) }
    }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.settings_failure_log)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when (log) {
                    FailureLogView.Empty -> Text(stringResource(R.string.settings_failure_log_empty))
                    is FailureLogView.Recorded -> Text(log.text, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            when (log) {
                FailureLogView.Empty -> close()
                is FailureLogView.Recorded ->
                    TextButton(onClick = { onIntent(SettingsIntent.ShareFailureLog(log.text)) }) {
                        Text(stringResource(R.string.settings_failure_log_share))
                    }
            }
        },
        dismissButton = if (log is FailureLogView.Recorded) close else null,
    )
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
        // Solo las secciones con ajustes: «Datos» son acciones, y un «Restaurar» que no restaura nada
        // sería un botón que miente (`SettingsSection.resettable`).
        if (section.resettable) {
            TextButton(onClick = { onIntent(SettingsIntent.Reset(section)) }) {
                Text(stringResource(I18nR.string.settings_reset_section))
            }
        }
    }
    if (open) content()
}

/**
 * Un ajuste: su etiqueta, su línea de explicación y si lo congela el snapshot (docs/07 §9). Interno, como
 * [SwitchRow], porque la sección «Avanzado / experimental» vive en su propio fichero y usa los dos.
 */
internal class Setting(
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
internal fun SwitchRow(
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
private val CORPUS_FIRST = Setting(R.string.settings_corpus_first, R.string.settings_corpus_first_desc)
private val EYE_DISTANCE = Setting(R.string.settings_eye_distance, R.string.settings_eye_distance_desc)

// --- la retención diferida (fase 7): tampoco van al snapshot, así que tampoco llevan aviso ---
private val DEFERRED_RETENTION =
    Setting(R.string.settings_retention_probes, R.string.settings_retention_probes_desc)
private val RETENTION_HOUR =
    Setting(R.string.settings_retention_hour, R.string.settings_retention_hour_desc)

// --- Datos (fase 7): no son ajustes, son acciones, así que ninguno lleva aviso de comparabilidad ---
//
// Tres formatos con tres públicos (docs/03 §5), cada uno con la línea que dice para qué es y qué no
// lleva. El volcado es el único que se restaura; el paquete es el único que lleva el diccionario de
// variables y las respuestas correctas, y su línea dice lo que eso implica con N = 1.
private val EXPORT_BUNDLE = Setting(R.string.settings_data_export_bundle, R.string.settings_data_export_bundle_desc)
private val EXPORT_FULL = Setting(R.string.settings_data_export_full, R.string.settings_data_export_full_desc)
private val EXPORT_SESSIONS =
    Setting(R.string.settings_data_export_sessions, R.string.settings_data_export_sessions_desc)
private val RESTORE = Setting(R.string.settings_data_restore, R.string.settings_data_restore_desc)

/** Con menos de cuatro ítems la escala bruta va de 25 en 25 puntos y no distingue nada. */
private const val QUESTIONS_MIN = 4

/** Con más de ocho, responder cuesta más que leer el trozo. */
private const val QUESTIONS_MAX = 8

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun SettingsScreenPreview() {
    LectioTheme(dynamicColor = false) {
        SettingsScreen(
            SettingsUiState(loading = false, expanded = setOf(SettingsSection.SPEED)),
            // La vista previa corre sin DI y sin actividad: no sabe nada del permiso, y por eso dice lo
            // único cierto en ella, que es que aquí no hace falta pedir nada.
            notifications = NotificationAccess.NOT_NEEDED,
            onIntent = {},
        )
    }
}
