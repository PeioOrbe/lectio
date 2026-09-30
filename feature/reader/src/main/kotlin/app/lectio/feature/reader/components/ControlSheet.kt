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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.FixationLimits
import app.lectio.core.model.GuideLevel
import app.lectio.core.model.ReaderTheme
import app.lectio.core.model.TimingModeId
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.text.bookPlaceText
import app.lectio.core.ui.text.toLabel
import app.lectio.feature.reader.R
import app.lectio.feature.reader.ReaderIntent
import app.lectio.feature.reader.ReaderUiState
import app.lectio.feature.reader.block.PagedBlock
import app.lectio.feature.reader.wpmLabel

/**
 * El panel de control (docs/07 §2.7): deslizante desde abajo; mientras está abierto la
 * presentación está en pausa y al cerrarse hay cuenta atrás. Lo que congela el snapshot (ORP, guía
 * central, temporización, palabras por fijación, nivel de guía, tamaño y tema) abre sesión nueva
 * en el mismo punto (hueco G12), y el panel lo dice.
 *
 * Las dos filas de la fase 4 van donde las pone el dibujo del documento: palabras por fijación
 * tras la velocidad, nivel de guía tras la temporización. Junto a la primera, la etiqueta de P2:
 * agrupar es 🟨 una propuesta del método, y lo que la aplicación aporta es la medida.
 *
 * En una sesión del programa (docs/07 §6) la guía y las palabras por fijación las fija el nivel:
 * no se ofrecen, y en el sitio de la guía se dice qué nivel la fija. Cambiarlas cerraría la sesión
 * y el nivel las volvería a imponer al reabrirla.
 *
 * En un paso de una sesión con plan (docs/02 §4) no se ofrece **nada** de lo que congela
 * el snapshot —nada congelado cambia a mitad de una sesión de varios pasos—, y se dice por qué; en los
 * dos pasos del par tampoco la velocidad, que es la condición de la comparación (§3.1).
 *
 * Leyendo de corrido (fase 9), arriba del todo, dónde va la lectura en el libro: capítulo, página y
 * porcentaje en la palabra en que se pausó. Es lo que la línea del trozo dice antes de empezar cada uno, y
 * aquí se lee una vez, al abrir el panel: con él abierto la presentación no corre.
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
        ControlSheetContent(state, onIntent, onOpenSettings)
    }
}

/**
 * Lo que va dentro de la hoja, sin la hoja: se puede previsualizar y capturar sin abrir una ventana
 * modal, que Robolectric dibuja fuera de la raíz.
 */
@Composable
internal fun ControlSheetContent(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BookPlaceRow(state)
        if (state.planned) {
            PlannedStepContent(state, onIntent, onOpenSettings)
        } else {
            ReadingContent(state, onIntent, onOpenSettings)
        }
    }
}

/**
 * El lugar en el libro de una lectura de corrido, con la palabra del runner leída al componerse; nada si no
 * es de corrido. Un lugar y no un resultado: sin WPM (regla 2).
 */
@Composable
private fun BookPlaceRow(state: ReaderUiState.Reading) {
    val book = state.book?.takeIf { state.continuous } ?: return
    Text(
        bookPlaceText(book.placeAt(state.runner.currentWord).toLabel()),
        style = MaterialTheme.typography.titleSmall,
    )
}

/** El panel de una lectura de un texto, libre o del programa: todo lo que congela el snapshot, con G12. */
@Composable
private fun ReadingContent(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    SpeedRow(state, onIntent)
    val program = state.programLevel
    if (state.compiled is PagedBlock) {
        FixationsPerLineRow(state.snapshot.fixationsPerLine, onIntent)
    } else if (program == null) {
        WordsPerFixationRow(state.snapshot.wordsPerFixation, onIntent)
    }
    ClaimNote(ClaimKind.CAMPAYO_PROPOSAL, stringResource(I18nR.string.reader_panel_grouping_claim))
    SwitchRow(stringResource(I18nR.string.reader_panel_orp), state.snapshot.orpEnabled) {
        onIntent(ReaderIntent.ToggleOrp)
    }
    val paged = state.compiled is PagedBlock
    // sobre una página no hay guía central ni tamaño de letra que elegir (asPaged)
    if (state.snapshot.orpEnabled && !paged) {
        SwitchRow(stringResource(I18nR.string.reader_panel_center_guide), state.snapshot.centerGuideVisible) {
            onIntent(ReaderIntent.ToggleCenterGuide)
        }
    }
    TimingRow(state.snapshot.timingMode, onIntent)
    if (program == null) {
        GuideLevelRow(state.snapshot.guideLevel, onIntent)
    } else {
        Text(
            stringResource(R.string.reader_panel_guide_by_level, state.snapshot.guideLevel, program),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    if (!paged) FontSizeRow(state.snapshot.fontSizeSp, onIntent)
    ThemeRow(state.snapshot.readerTheme, onIntent)
    Text(stringResource(I18nR.string.reader_panel_snapshot_note), style = MaterialTheme.typography.bodySmall)
    PanelButtons(onIntent, onOpenSettings)
}

/**
 * El panel de un paso: la velocidad —o, en el par, que no se cambia y por qué—, qué fija el plan y los
 * dos botones de siempre. Ajustes sigue a mano: lo que se cambie ahí vale para la próxima sesión.
 *
 * En un bloque de un experimento no hay fila de velocidad en absoluto (docs/10 §179c): la cifra no se
 * enseña, así que una fila con su rótulo y un hueco al lado no diría nada, y los botones moverían un
 * número invisible. Queda la frase, que dice quién la fijó y por qué no está.
 */
@Composable
private fun PlannedStepContent(
    state: ReaderUiState.Reading,
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    when {
        state.experiment -> Text(
            stringResource(R.string.reader_panel_speed_experiment),
            style = MaterialTheme.typography.bodyMedium,
        )
        state.speedLocked -> {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(I18nR.string.reader_panel_speed), modifier = Modifier.weight(1f))
                wpmLabel(state)?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            }
            Text(stringResource(R.string.reader_panel_speed_locked), style = MaterialTheme.typography.bodyMedium)
        }
        else -> SpeedRow(state, onIntent)
    }
    Text(stringResource(R.string.reader_panel_plan_note), style = MaterialTheme.typography.bodySmall)
    PanelButtons(onIntent, onOpenSettings)
}

/** «Ajustes completos» y «Terminar», que pide la misma confirmación que el botón atrás. */
@Composable
private fun PanelButtons(
    onIntent: (ReaderIntent) -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        OutlinedButton(onClick = onOpenSettings, modifier = Modifier.weight(1f)) {
            Text(stringResource(I18nR.string.reader_panel_full_settings))
        }
        OutlinedButton(onClick = { onIntent(ReaderIntent.RequestExit) }, modifier = Modifier.weight(1f)) {
            Text(stringResource(I18nR.string.reader_panel_finish))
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
            // aquí siempre hay cifra —un bloque de experimento no llega a esta fila—, pero el corte de
            // docs/10 §179c se lee en un solo sitio y no se copia con un `!!`
            wpmLabel(state)?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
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

/** «Palabras/fijación ◀ n ▶» (docs/07 §2.7). Los extremos no hacen nada: el ViewModel acota. */
@Composable
private fun WordsPerFixationRow(
    words: Int,
    onIntent: (ReaderIntent) -> Unit,
) {
    val fewer = stringResource(I18nR.string.reader_panel_fewer_words)
    val more = stringResource(I18nR.string.reader_panel_more_words)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.reader_panel_words_per_fixation), modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onIntent(ReaderIntent.SetWordsPerFixation(words - 1)) },
            enabled = words > FixationLimits.MIN_WORDS_PER_FIXATION,
            modifier = Modifier.semantics { contentDescription = fewer },
        ) { Text(stringResource(I18nR.string.reader_panel_arrow_fewer)) }
        Text(words.toString())
        TextButton(
            onClick = { onIntent(ReaderIntent.SetWordsPerFixation(words + 1)) },
            enabled = words < FixationLimits.MAX_WORDS_PER_FIXATION,
            modifier = Modifier.semantics { contentDescription = more },
        ) { Text(stringResource(I18nR.string.reader_panel_arrow_more)) }
    }
}

/** «Fijaciones/renglón ◀ n ▶» en el modo 5: de 3 a 1 (docs/07 §2.3). El ViewModel acota. */
@Composable
private fun FixationsPerLineRow(
    fixations: Int,
    onIntent: (ReaderIntent) -> Unit,
) {
    val fewer = stringResource(I18nR.string.reader_panel_fewer_fixations)
    val more = stringResource(I18nR.string.reader_panel_more_fixations)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.reader_panel_fixations_per_line), modifier = Modifier.weight(1f))
        TextButton(
            onClick = { onIntent(ReaderIntent.SetFixationsPerLine(fixations - 1)) },
            enabled = fixations > FixationLimits.MIN_FIXATIONS_PER_LINE,
            modifier = Modifier.semantics { contentDescription = fewer },
        ) { Text(stringResource(I18nR.string.reader_panel_arrow_fewer)) }
        Text(fixations.toString())
        TextButton(
            onClick = { onIntent(ReaderIntent.SetFixationsPerLine(fixations + 1)) },
            enabled = fixations < FixationLimits.MAX_FIXATIONS_PER_LINE,
            modifier = Modifier.semantics { contentDescription = more },
        ) { Text(stringResource(I18nR.string.reader_panel_arrow_more)) }
    }
}

/** El nivel de guía de docs/04 §4.4, de 0 a 3. Qué es cada uno lo explica Ajustes. */
@Composable
private fun GuideLevelRow(
    level: Int,
    onIntent: (ReaderIntent) -> Unit,
) {
    val current = GuideLevel.of(level)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(I18nR.string.reader_panel_guide_level), modifier = Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow {
            GuideLevel.entries.forEachIndexed { index, g ->
                SegmentedButton(
                    selected = g == current,
                    onClick = { if (g != current) onIntent(ReaderIntent.SetGuideLevel(g.level)) },
                    shape = SegmentedButtonDefaults.itemShape(index, GuideLevel.entries.size),
                ) { Text(g.level.toString()) }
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
