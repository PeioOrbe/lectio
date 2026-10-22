package app.lectio.feature.experiments

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.ClaimKind
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictedOutcome
import app.lectio.core.model.PredictionDirection
import app.lectio.core.ui.claim.ClaimNote
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.genreLabel
import app.lectio.domain.ChunkFitNote
import app.lectio.domain.ExperimentSlotProblem
import app.lectio.domain.OtherDeviceNote
import app.lectio.engine.metrics.CannotSayReason
import app.lectio.engine.metrics.PredictionVerdict
import app.lectio.engine.metrics.ScoreFormula
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Un experimento con su informe (docs/08 §3.2), sin estado.
 *
 * Cuatro cosas que son el motivo de que esta pantalla exista, y donde se pierde la honestidad si se
 * hacen mal:
 *  - **Ninguna cadena, ningún nombre y ningún color dicen cuál condición es mejor** (docs/10 §132b).
 *    Las dos columnas van en el orden que congeló el preregistro y se pintan igual.
 *  - **El veredicto de la predicción y el «estos datos no distinguen» son dos frases distintas**, y se
 *    dicen las dos: una predicción se puede cumplir con una diferencia más pequeña que tu dispersión.
 *  - **Una fila que no compara entre estas dos condiciones se enseña igual**, sin números y con su
 *    motivo. Si faltara se leería como «esa medida no se midió», que es otra cosa.
 *  - **Sin ninguna lectura medida no se finge una tabla**: se dice que no hay datos todavía, y eso no
 *    es un cero.
 *
 * **Regla 2** (CLAUDE.md): las cinco filas se pintan siempre juntas y en el orden de docs/08 §3.2, así
 * que el WPM real nunca sale sin la comprensión de esas mismas lecturas. Los únicos números que pueden
 * ir solos son el WPM **objetivo** del preregistro, que es una consigna (docs/10 §179a), y los
 * recuentos de sesiones.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunScreen(
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.run_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(RunIntent.Back) }) {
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
                .padding(horizontal = contentSideMargin(16.dp), vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (val content = state.content) {
                RunContent.Loading -> Unit
                is RunContent.Ready -> Report(content, state, onIntent)
                RunContent.NotFound -> Text(
                    stringResource(R.string.run_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                )
                RunContent.Failed -> Failed(onIntent)
            }
        }
    }
}

@Composable
private fun Failed(onIntent: (RunIntent) -> Unit) {
    Text(stringResource(R.string.run_error), style = MaterialTheme.typography.bodyLarge)
    OutlinedButton(
        onClick = { onIntent(RunIntent.Retry) },
        modifier = Modifier.heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.run_retry))
    }
}

/**
 * El informe entero, en el orden del esbozo de docs/08 §3.2: la cabecera, lo que quedó congelado, la
 * tabla, la diferencia con la dispersión, el veredicto de la predicción, lo que el informe no puede
 * prometer, la siguiente sesión, la conclusión y el cierre.
 */
@Composable
private fun Report(
    content: RunContent.Ready,
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    Header(content)
    Frozen(content)
    Table(content)
    // se enseña en cuanto hay alguna sesión medida, aunque todavía no se pueda comparar: es donde se
    // dice por qué no hay diferencia, y callarlo dejaría la ausencia sin explicación
    if (content.anySession) Comparison(content)
    Prediction(content)
    Limits(content)
    content.next?.let { NextSessionCard(it, state, onIntent) }
    Conclusion(state, onIntent)
    CloseSection(content, state, onIntent)
}

/** El nombre que le puso el lector, de cuál de los cinco salió, «12 + 12 sesiones» y cuántas van. */
@Composable
private fun Header(content: RunContent.Ready) {
    Text(content.name, style = MaterialTheme.typography.titleLarge)
    Text(stringResource(experimentName(content.templateId)), style = MaterialTheme.typography.bodyMedium)
    comparesArms(content.arms)?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    Text(
        stringResource(R.string.run_sessions_plan, content.perArm.first, content.perArm.second),
        style = MaterialTheme.typography.bodyMedium,
    )
    Text(
        stringResource(R.string.run_sessions_done, content.done, content.planned),
        style = MaterialTheme.typography.titleSmall,
    )
    Text(
        stringResource(if (content.closed) R.string.experiments_run_closed else R.string.experiments_run_open),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    content.endedAt?.let { Note(stringResource(R.string.run_closed_on, it.asDate())) }
}

/** Lo que se escribió antes de la primera sesión y ya no se puede cambiar. */
@Composable
private fun Frozen(content: RunContent.Ready) {
    val frozen = content.frozen
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.run_frozen_title))
            Text(stringResource(R.string.run_frozen_hypothesis), style = MaterialTheme.typography.titleSmall)
            Text(frozen.hypothesis, style = MaterialTheme.typography.bodyLarge)
            Figure(stringResource(R.string.run_frozen_genre), stringResource(genreLabel(frozen.genre)))
            Figure(
                stringResource(R.string.run_frozen_wpm),
                stringResource(R.string.run_target_wpm_value, frozen.targetWpm),
            )
            frozen.chunkWordsPerFixation?.let { words ->
                Figure(
                    stringResource(R.string.run_frozen_chunk),
                    pluralStringResource(R.plurals.run_frozen_chunk_value, words, words),
                )
            }
            Figure(stringResource(R.string.run_frozen_device), frozen.deviceModel)
            Note(stringResource(R.string.run_frozen_device_note))
            Note(stringResource(R.string.run_frozen_locked))
        }
    }
}

/**
 * La tabla de docs/08 §3.2: las cinco medidas, cada una con su valor por condición.
 *
 * **Las cinco van siempre y juntas**: es lo que hace que el WPM real no pueda pintarse sin la
 * comprensión de esas mismas lecturas (regla 2). Sin ninguna lectura medida no se pinta ninguna: se
 * dice que no hay datos todavía, que no es un cero.
 */
@Composable
private fun Table(content: RunContent.Ready) {
    SectionTitle(stringResource(R.string.run_table_title))
    if (!content.anySession) {
        Text(stringResource(R.string.run_no_data), style = MaterialTheme.typography.bodyLarge)
    } else {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content.rows.forEach { MetricRow(it) }
            }
        }
        // hay sesiones medidas y ninguna fila tiene las dos condiciones: decir «no hay datos» de unas
        // lecturas que sí se midieron sería el error simétrico de P1 (docs/09 G315)
        if (!content.hasData) {
            Text(stringResource(R.string.run_one_arm_only), style = MaterialTheme.typography.bodyMedium)
        }
        ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.run_effective_note))
    }
    Text(stringResource(R.string.run_no_winner), style = MaterialTheme.typography.bodyMedium)
}

/**
 * Una medida con sus dos condiciones. Una que no compara nada entre **estas** —los retrocesos contra la
 * lectura convencional, que no los cuenta— se enseña igual, sin números y con su motivo.
 */
@Composable
private fun MetricRow(row: ReportRow) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(reportMetricLabel(row.metric)), style = MaterialTheme.typography.titleSmall)
        if (row.comparable) {
            Figure(armText(row.first.arm), cellText(row.metric, row.first.mean))
            Figure(armText(row.second.arm), cellText(row.metric, row.second.mean))
            Note(stringResource(R.string.run_row_sessions, row.first.sessions, row.second.sessions))
        } else {
            Text(stringResource(notComparableText(row.metric)), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/**
 * La diferencia de la medida predicha y la dispersión propia, con el aviso de docs/08 §3.2.
 *
 * **La dispersión se enseña siempre al lado de «distinguen»**, y no es adorno: con dispersión cero
 * cualquier diferencia la alcanza, incluida la nula (KDoc de `ExperimentComparison.distinguishes`).
 */
@Composable
private fun Comparison(content: RunContent.Ready) {
    val row = content.predicted
    val difference = row.difference
    val dispersion = row.dispersion
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.run_comparison_title))
            Note(
                stringResource(
                    R.string.run_comparison_metric,
                    stringResource(reportMetricLabel(row.metric)),
                ),
            )
            if (difference == null) {
                Text(stringResource(noDifferenceText(row)), style = MaterialTheme.typography.bodyMedium)
            } else {
                Figure(
                    stringResource(R.string.run_difference_label),
                    amountText(row.metric, difference, signed = true),
                )
                Note(stringResource(R.string.run_difference_order, armText(row.first.arm), armText(row.second.arm)))
            }
            if (dispersion == null) {
                // Dos motivos distintos para el mismo hueco, y decir el equivocado es el error simétrico
                // de P1 (docs/09 G315): con una medida que no compara nada entre estos brazos, mandar a
                // leer más sesiones prometería que con datos habría cifra, y no la va a haber nunca.
                val why = if (row.comparable) {
                    R.string.run_dispersion_none
                } else {
                    R.string.run_dispersion_not_comparable
                }
                Text(stringResource(why), style = MaterialTheme.typography.bodyMedium)
            } else {
                Figure(
                    stringResource(R.string.run_dispersion_label),
                    stringResource(R.string.run_amount_plus_minus, amountText(row.metric, dispersion, signed = false)),
                )
                ClaimNote(ClaimKind.APP_HYPOTHESIS, stringResource(R.string.run_dispersion_what))
            }
            Distinguishes(row, difference, dispersion)
        }
    }
}

/**
 * «Estos datos no distinguen las dos condiciones», o su contraria, con los dos números delante.
 *
 * Con dispersión cero se dice lo que eso significa: cualquier diferencia, incluso la nula, la alcanza.
 */
@Composable
private fun Distinguishes(
    row: ReportRow,
    difference: Double?,
    dispersion: Double?,
) {
    val distinguishes = row.distinguishes
    if (difference == null || dispersion == null || distinguishes == null) return
    Text(
        stringResource(
            if (distinguishes) R.string.run_distinguishing else R.string.run_not_distinguishing,
            amountText(row.metric, difference, signed = true),
            amountText(row.metric, dispersion, signed = false),
        ),
        style = MaterialTheme.typography.bodyLarge,
    )
    if (dispersion == 0.0) {
        Note(stringResource(R.string.run_dispersion_zero))
    }
}

/**
 * La predicción redactada delante y su veredicto detrás, con la frase que los separa del «distinguen»:
 * son dos cosas distintas y no colapsarlas es la mitad del valor del informe (docs/08 §3.2, G351).
 *
 * La prosa se redacta con **las mismas cadenas que el preregistro** y no con una copia: la frase que se
 * lee al decidir y la que el informe juzga tienen que ser la misma (docs/09 G309).
 */
@Composable
private fun Prediction(content: RunContent.Ready) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.run_prediction_title))
            Text(predictionProse(content.prediction, content.arms), style = MaterialTheme.typography.bodyLarge)
            // las notas, en el color de la tarjeta: el gris de la superficie no se lee encima (G638)
            val onCard = MaterialTheme.colorScheme.onSecondaryContainer
            Note(
                stringResource(
                    R.string.run_prediction_metric,
                    stringResource(reportMetricLabel(content.prediction.metric)),
                ),
                onCard,
            )
            Text(stringResource(verdictText(content.predicted.verdict)), style = MaterialTheme.typography.bodyLarge)
            Note(stringResource(R.string.run_verdict_and_dispersion), onCard)
        }
    }
}

/** Lo que el informe no puede prometer, todo contado por quien ya lo sabe: `ExperimentReport`. */
@Composable
private fun Limits(content: RunContent.Ready) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.run_limits_title))
            OtherDevice(content.otherDevice)
            LeftOut(content)
            ScoreFormulaNote(content)
            Divergence(content)
            FramePeriod(content)
            content.chunkFit?.let { ChunkFit(it) }
        }
    }
}

/**
 * Las lecturas hechas en otro móvil que el del preregistro (docs/10 §14a), que no entran en ninguna fila.
 * Va la primera porque cambia lo que significan todas las demás cuentas: ninguna las incluye. Sin ninguna
 * no se dice nada, porque el móvil del preregistro ya está escrito arriba, con lo que congeló.
 */
@Composable
private fun OtherDevice(note: OtherDeviceNote) {
    if (!note.any) return
    Note(
        pluralStringResource(
            R.plurals.run_other_device,
            note.count,
            note.count,
            note.models.joinToString(MODELS_SEPARATOR),
        ),
    )
}

/** Cuántas lecturas se quedaron fuera de las medias, y por qué cada una (docs/09 G57). */
@Composable
private fun LeftOut(content: RunContent.Ready) {
    val leftOut = content.leftOut
    if (leftOut.isEmpty) {
        Note(stringResource(R.string.run_left_out_none))
    } else {
        Note(
            stringResource(
                R.string.run_left_out,
                leftOut.notMeasured,
                leftOut.excludedFromAnalysis,
                leftOut.inCount,
                leftOut.noEffectiveSpeed,
            ),
        )
    }
}

/** Con qué fórmula de velocidad efectiva están hechas las medias, y qué dejó fuera por no compartirla. */
@Composable
private fun ScoreFormulaNote(content: RunContent.Ready) {
    content.scoreFormulaId?.let { id ->
        Note(stringResource(R.string.run_score_formula, stringResource(scoreFormulaLabel(id))))
    }
    if (content.otherScoreFormula > 0 || content.unknownScoreFormula > 0) {
        Note(
            stringResource(
                R.string.run_score_formula_left_out,
                content.otherScoreFormula,
                content.unknownScoreFormula,
            ),
        )
    }
}

/**
 * Cuántas lecturas se presentaron con otra configuración que la primera de su condición (G336).
 *
 * Con cero **no se dice que todo fuera igual**: la sesión congela 56 columnas y el tamaño de la
 * pantalla o el brillo no están entre ellas.
 */
@Composable
private fun Divergence(content: RunContent.Ready) {
    val divergence = content.divergence
    if (divergence.any) {
        Note(
            stringResource(
                R.string.run_divergence,
                divergence.divergentFirst,
                armText(content.predicted.first.arm),
                divergence.divergentSecond,
                armText(content.predicted.second.arm),
            ),
        )
    } else {
        Note(stringResource(R.string.run_divergence_none))
    }
}

/**
 * Lo que se sabe del periodo de fotograma **medido** (G172, docs/08 §3.2): **no se filtra y no se inventa
 * ningún umbral**. Con ninguna lectura medida no se dice que fueran bien, se dice que no se midió.
 *
 * La desviación va **con un decimal**: redondeada a entero, una de 0,3 % se leería «0 %», que diría que se
 * midió y cuadró exacto (P1). Por lo mismo, una que redondea a «0,0 %» sin ser cero sale «menos de 0,1 %».
 */
@Composable
private fun FramePeriod(content: RunContent.Ready) {
    val frame = content.framePeriod
    if (frame.measured == 0) {
        Note(stringResource(R.string.run_frame_period_unknown, frame.readings))
    } else {
        Note(stringResource(R.string.run_frame_period, frame.measured, frame.readings))
    }
    frame.worstRelativeDeviation?.let { deviation ->
        Note(stringResource(R.string.run_frame_period_deviation, deviationText(deviation)))
    }
}

/**
 * La desviación relativa [deviation] como porcentaje con un decimal. Una que no es cero y redondea a
 * «0,0 %» se escribe «menos de 0,1 %»: el declarado es `1e9 / hz`, que casi nunca es un número entero de
 * nanosegundos, así que una pantalla sana da justo eso, y un «0,0 %» diría que cuadró exacto (P1). Solo
 * una desviación de verdad nula se escribe «0,0 %».
 */
@Composable
private fun deviationText(deviation: Double): String {
    val percent = deviation * PERCENT_SCALE
    return if (percent > 0.0 && percent < ROUNDS_TO_ZERO_PERCENT) {
        stringResource(R.string.run_cell_percent_below, decimalText(SMALLEST_SHOWN_PERCENT))
    } else {
        stringResource(R.string.run_cell_percent_decimal, decimalText(percent))
    }
}

/**
 * Por qué el informe no filtra por la precondición de duración de la condición agrupada (G63, G93).
 *
 * **No le atribuye la comprobación al preregistro**: la temporización de los grupos no se congela en la
 * fila (docs/08 §3.1), y lo que se presentó de verdad lo dice cada lectura. Cuenta las que fueron con la
 * temporización proporcional, para las que el tope no aplica, y avisa si el objetivo pasa del tope y hay
 * lecturas con coste fijo. **No declara ganador** (docs/10 §132b): habla de cómo se presentó una de las dos
 * condiciones, no de cuál fue mejor.
 */
@Composable
private fun ChunkFit(note: ChunkFitNote) {
    Note(stringResource(R.string.run_chunk_fit, note.targetWpm, note.maxWpm, note.fixedCostMillis))
    if (note.overCeiling && note.fixedCostReadings > 0) {
        Note(stringResource(R.string.run_chunk_fit_over))
    }
    if (note.proportionalReadings > 0) {
        Note(
            pluralStringResource(
                R.plurals.run_chunk_fit_proportional,
                note.proportionalReadings,
                note.proportionalReadings,
            ),
        )
    }
    note.wordsPerFixation?.let { words ->
        Note(pluralStringResource(R.plurals.run_chunk_fit_words, words, words))
    }
}

/**
 * La plaza que toca, y **empezarla**, que es lo único que se escribe de aquí además de la conclusión y
 * del cierre.
 *
 * **Solo la plaza lista lleva botón**: con todas leídas, con una plaza que no se puede leer o sin plan
 * que preparar no hay nada que empezar, y un botón que no hiciera nada sería peor que la frase
 * (docs/09 G293, G325, G326). Y si la plaza ya la cumplió otra lectura, el botón **desaparece** en lugar
 * de ofrecer un reintento que volvería a la misma plaza.
 */
@Composable
private fun NextSessionCard(
    next: NextSession,
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionTitle(stringResource(R.string.run_next_title))
            when (next) {
                is NextSession.Ready -> {
                    Text(
                        stringResource(
                            R.string.run_next_ready,
                            next.sessionNumber,
                            next.totalSessions,
                            armText(next.arm),
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    next.drift?.let { drift ->
                        Text(
                            stringResource(R.string.run_next_drift, drift.readAt.asDate(), armText(drift.arm)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    StartSession(next, state, onIntent)
                }
                is NextSession.AllRead -> Text(
                    stringResource(R.string.run_next_all_read, next.totalSessions),
                    style = MaterialTheme.typography.bodyLarge,
                )
                is NextSession.Blocked -> {
                    Text(stringResource(R.string.run_next_problem_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(slotProblemLabel(next.problem)),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                NextSession.Failed -> Text(
                    stringResource(R.string.run_next_failed),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/**
 * «Empezar la sesión N», o el aviso de que esa plaza ya está cumplida.
 *
 * Con [RunUiState.slotTaken] **no hay botón**: no se escribió nada, la plaza la tiene otra lectura y
 * esta no contaría, así que reintentar sobre ella no arregla nada. Lo que arregla es volver a abrir la
 * pantalla, que planifica la plaza siguiente, y eso es lo que dice la frase.
 */
@Composable
private fun StartSession(
    next: NextSession.Ready,
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    if (state.slotTaken) {
        Text(
            stringResource(R.string.run_next_slot_taken),
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        if (state.startFailed) {
            Text(
                stringResource(R.string.run_next_start_error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Button(
            onClick = { onIntent(RunIntent.StartSession) },
            enabled = !state.starting,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = TOUCH_TARGET_DP.dp),
        ) {
            Text(stringResource(R.string.run_next_start, next.sessionNumber))
        }
    }
}

/** La conclusión, que la escribe el lector: la app pone los números y no interpreta ninguno. */
@Composable
private fun Conclusion(
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    SectionTitle(stringResource(R.string.run_conclusion_title))
    OutlinedTextField(
        value = state.conclusion,
        onValueChange = { onIntent(RunIntent.ChangeConclusion(it)) },
        label = { Text(stringResource(R.string.run_conclusion_label)) },
        minLines = CONCLUSION_LINES,
        modifier = Modifier.fillMaxWidth(),
    )
    Note(stringResource(R.string.run_conclusion_help))
    if (state.conclusionSaved) {
        Text(stringResource(R.string.run_conclusion_saved), style = MaterialTheme.typography.bodyMedium)
    }
    if (state.conclusionFailed) {
        Text(
            stringResource(R.string.run_conclusion_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(
        onClick = { onIntent(RunIntent.SaveConclusion) },
        enabled = !state.savingConclusion,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.run_conclusion_save))
    }
}

/** «Cerrar el experimento», con confirmación: cerrar es decir que terminó. */
@Composable
private fun CloseSection(
    content: RunContent.Ready,
    state: RunUiState,
    onIntent: (RunIntent) -> Unit,
) {
    if (content.closed) return
    if (state.closeFailed) {
        Text(
            stringResource(R.string.run_close_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    OutlinedButton(
        onClick = { onIntent(RunIntent.AskClose) },
        enabled = !state.closing,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.run_close))
    }
    if (state.confirmingClose) {
        CloseDialog(content, onIntent)
    }
}

/**
 * La confirmación. Dice **cuántas sesiones quedan sin leer**, porque cerrar antes de tiempo compara
 * menos sesiones de las que el preregistro planificó, y eso queda escrito en la fila.
 */
@Composable
private fun CloseDialog(
    content: RunContent.Ready,
    onIntent: (RunIntent) -> Unit,
) {
    val pending = content.planned - content.done
    AlertDialog(
        onDismissRequest = { onIntent(RunIntent.CancelClose) },
        title = { Text(stringResource(R.string.run_close_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.run_close_confirm))
                Text(
                    if (pending > 0) {
                        pluralStringResource(R.plurals.run_close_confirm_pending, pending, pending)
                    } else {
                        stringResource(R.string.run_close_confirm_all)
                    },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onIntent(RunIntent.ConfirmClose) }) {
                Text(stringResource(R.string.run_close_yes))
            }
        },
        dismissButton = {
            TextButton(onClick = { onIntent(RunIntent.CancelClose) }) {
                Text(stringResource(R.string.run_close_cancel))
            }
        },
    )
}

// --- Piezas pequeñas y textos -----------------------------------------------------------------------

/** Una cifra con su nombre: el nombre a la izquierda, el valor a la derecha. */
@Composable
private fun Figure(
    label: String,
    value: String,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
    }
}

/**
 * Una línea de letra pequeña: el denominador, lo que queda fuera, los avisos. [color] cambia solo dentro de una
 * tarjeta con fondo propio, donde el gris de la superficie no se lee.
 */
@Composable
private fun Note(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium)
}

/** «Compara RSVP palabra a palabra (modo 2) con lectura convencional (modo 1).» */
@Composable
private fun comparesArms(arms: List<String>): String? = when {
    arms.size >= COMPARED_ARMS -> stringResource(R.string.experiments_compares, armText(arms[0]), armText(arms[1]))
    arms.isEmpty() -> null
    else -> stringResource(R.string.experiments_compares_single, armText(arms[0]))
}

/**
 * El valor de una celda, con la unidad que su medida necesita. **null es «sin sesiones»** y nunca un
 * cero: un cero se leería como un WPM de cero o una comprensión de cero, y aquí no se midió nada.
 */
@Composable
private fun cellText(
    metric: ExperimentMetric,
    value: Double?,
): String = if (value == null) {
    stringResource(R.string.run_cell_no_sessions)
} else {
    when (metric) {
        ExperimentMetric.EFFECTIVE_WPM, ExperimentMetric.ACHIEVED_WPM ->
            stringResource(R.string.run_cell_wpm, value.roundToInt())
        ExperimentMetric.COMPREHENSION_RAW -> percentText(value)
        ExperimentMetric.BACKTRACKS_PER_100_WORDS -> decimalText(value)
        ExperimentMetric.VISUAL_FATIGUE -> stringResource(R.string.run_cell_fatigue, decimalText(value))
    }
}

/**
 * Una cantidad con su unidad, para la diferencia, la dispersión y la predicción redactada: «−6 WPM
 * efectivos», «±34 WPM efectivos», «10 puntos de comprensión». Con [signed] lleva el signo delante, que
 * es lo que da la dirección; sin él no, porque una dispersión no tiene dirección.
 *
 * Las dos velocidades y la comprensión se leen en **enteros**, como en el resto de la aplicación
 * (docs/10 §175a); los retrocesos y la fatiga, con un decimal, que es como los escribe docs/08 §3.2.
 * La comprensión se guarda en 0..1 y se lee en **puntos**, que es la escala en que se preregistró.
 */
@Composable
private fun amountText(
    metric: ExperimentMetric,
    value: Double,
    signed: Boolean,
): String = when (metric) {
    ExperimentMetric.EFFECTIVE_WPM ->
        stringResource(R.string.run_amount_effective_wpm, integerText(value, signed))
    ExperimentMetric.ACHIEVED_WPM ->
        stringResource(R.string.run_amount_achieved_wpm, integerText(value, signed))
    // Las tres contables van en plural: la misma predicción se escribió en el preregistro con sus
    // plurales, y «1 puntos de comprensión» aquí sería la misma cifra leyéndose distinto en dos
    // pantallas. La cantidad es el valor redondeado, que es lo que se ve escrito.
    ExperimentMetric.COMPREHENSION_RAW -> pluralStringResource(
        R.plurals.run_amount_points,
        (value * PERCENT_SCALE).roundToInt(),
        integerText(value * PERCENT_SCALE, signed),
    )
    ExperimentMetric.BACKTRACKS_PER_100_WORDS -> pluralStringResource(
        R.plurals.run_amount_backtracks,
        value.roundToInt(),
        decimalText(value, signed),
    )
    ExperimentMetric.VISUAL_FATIGUE -> pluralStringResource(
        R.plurals.run_amount_fatigue,
        value.roundToInt(),
        decimalText(value, signed),
    )
}

/** Un porcentaje entero: la escala en la que se enseña la comprensión (docs/10 §175a). */
@Composable
private fun percentText(value: Double): String =
    stringResource(R.string.run_cell_percent, (value * PERCENT_SCALE).roundToInt())

/**
 * Un número con un decimal, en el idioma de la app y no en el de la JVM: son el mismo en el móvil, pero
 * el segundo no lo elige quien lee, y el separador decimal del español es la coma.
 */
@Composable
private fun decimalText(
    value: Double,
    signed: Boolean = false,
): String = String.format(appLocale(), if (signed) "%+.1f" else "%.1f", value)

/** Lo mismo, redondeado a entero: las dos medidas de velocidad no se leen con decimales. */
@Composable
private fun integerText(
    value: Double,
    signed: Boolean,
): String = String.format(appLocale(), if (signed) "%+d" else "%d", value.roundToInt())

@Composable
private fun appLocale(): Locale = LocalContext.current.resources.configuration.locales[0]

/**
 * La predicción en prosa, redactada desde su estructura y desde nada más (G334). Las cadenas son las
 * del preregistro: la frase que se leyó al decidir y la que se juzga aquí tienen que ser la misma.
 */
@Composable
private fun predictionProse(
    prediction: PredictedOutcome,
    arms: List<String>,
): String {
    // sin `abs`: `coherentWith` no admite una diferencia mínima negativa, así que una que lo fuera
    // viene de un volcado restaurado, y enseñarla en positivo taparía justo lo que la hace incoherente
    val difference = amountText(prediction.metric, prediction.minimumDifference, signed = false)
    val first = arms.firstOrNull().orEmpty()
    val second = arms.getOrNull(1) ?: first
    return when (prediction.direction) {
        PredictionDirection.NO_DIFFERENCE ->
            stringResource(R.string.setup_prediction_no_difference, armText(first), armText(second), difference)
        PredictionDirection.FAVORS_ARM -> {
            val favored = prediction.favoredArm ?: first
            val other = arms.firstOrNull { it != favored } ?: second
            stringResource(R.string.setup_prediction_favors, armText(favored), difference, armText(other))
        }
    }
}

/** El nombre de cada una de las cinco medidas, el mismo que ofrece el preregistro. */
@StringRes
private fun reportMetricLabel(metric: ExperimentMetric): Int = when (metric) {
    ExperimentMetric.EFFECTIVE_WPM -> R.string.setup_metric_effective_wpm
    ExperimentMetric.ACHIEVED_WPM -> R.string.setup_metric_achieved_wpm
    ExperimentMetric.COMPREHENSION_RAW -> R.string.setup_metric_comprehension
    ExperimentMetric.BACKTRACKS_PER_100_WORDS -> R.string.setup_metric_backtracks
    ExperimentMetric.VISUAL_FATIGUE -> R.string.setup_metric_fatigue
}

/**
 * Por qué esa fila no compara nada entre estas dos condiciones. Hoy solo los retrocesos pueden llegar
 * aquí —contra un modo de página no hay ← que contar—; las otras cuatro las miden los seis modos de
 * lectura, y para ellas se dice el hecho a secas en vez de inventarles un motivo.
 */
@StringRes
private fun notComparableText(metric: ExperimentMetric): Int =
    if (metric == ExperimentMetric.BACKTRACKS_PER_100_WORDS) {
        R.string.run_row_not_comparable_backtracks
    } else {
        R.string.run_row_not_comparable
    }

/**
 * Por qué no hay diferencia que dar, que son dos cosas distintas: que la medida no compare nada entre
 * estas dos condiciones —y entonces no se arregla leyendo— o que a una de ellas todavía no le quede
 * ninguna sesión medida, que sí.
 */
@StringRes
private fun noDifferenceText(row: ReportRow): Int =
    if (row.comparable) R.string.run_difference_none else R.string.run_difference_not_comparable

/** El veredicto de la predicción, con su motivo cuando no se puede decir. */
@StringRes
private fun verdictText(verdict: PredictionVerdict?): Int = when (verdict) {
    PredictionVerdict.Holds -> R.string.run_verdict_holds
    PredictionVerdict.Fails -> R.string.run_verdict_fails
    is PredictionVerdict.CannotSay -> when (verdict.reason) {
        CannotSayReason.ARM_WITHOUT_DATA -> R.string.run_verdict_no_data
        CannotSayReason.PREDICTION_NOT_COMPARABLE -> R.string.run_verdict_not_comparable
    }
    // el informe pone el veredicto en la fila que la predicción nombra, así que no sale de aquí
    null -> R.string.run_verdict_no_data
}

/** Por qué la plaza que toca no se puede leer. Ninguno es el caso normal: el preregistro los comprobó. */
@StringRes
private fun slotProblemLabel(problem: ExperimentSlotProblem): Int = when (problem) {
    ExperimentSlotProblem.UNKNOWN_ARM -> R.string.run_next_problem_unknown_arm
    ExperimentSlotProblem.NO_CHUNK_SIZE -> R.string.run_next_problem_no_chunk_size
    ExperimentSlotProblem.TEXT_GONE -> R.string.run_next_problem_text_gone
    ExperimentSlotProblem.NO_UNUSED_CURATED_VARIANT -> R.string.run_next_problem_no_variant
}

/**
 * El nombre de la fórmula de velocidad efectiva, no su identificador: `chance_corrected_v1` es una
 * clave interna y en pantalla no dice nada. Una que esta versión no reconozca se dice **desconocida**,
 * y no se disfraza de la de por defecto: el número saldría de otra fórmula y nadie lo sabría.
 */
@StringRes
private fun scoreFormulaLabel(formulaId: String): Int = when (formulaId) {
    ScoreFormula.CHANCE_CORRECTED -> R.string.run_score_formula_chance_corrected
    ScoreFormula.THRESHOLDED -> R.string.run_score_formula_thresholded
    ScoreFormula.LINEAR -> R.string.run_score_formula_linear
    else -> R.string.run_score_formula_unknown
}

/** Una fecha corta y estable: la del reloj de pared de quien leyó. */
private fun Instant.asDate(): String = DATE.format(atZone(ZoneId.systemDefault()))

private val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT)

/** Las condiciones que compara un experimento: dos, siempre, menos la línea base, que tiene una. */
private const val COMPARED_ARMS = 2

/** De 0..1 a porcentaje y a puntos de comprensión, que es como se leen las dos. */
private const val PERCENT_SCALE = 100.0

/** El porcentaje más pequeño que se escribe con un decimal: por debajo, la desviación sale «menos de 0,1 %». */
private const val SMALLEST_SHOWN_PERCENT = 0.1

/** Por debajo de esto, un porcentaje con un decimal redondea a «0,0». */
private const val ROUNDS_TO_ZERO_PERCENT = 0.05

/**
 * Entre los nombres de dos móviles distintos del del preregistro. Son nombres propios («Google Pixel 6»),
 * no se traducen, y la coma separa igual en los dos idiomas de la app.
 */
private const val MODELS_SEPARATOR = ", "

/** Cuántas líneas se ven de la conclusión sin rodar: es prosa, y una sola línea invita a una frase. */
private const val CONCLUSION_LINES = 3

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48
