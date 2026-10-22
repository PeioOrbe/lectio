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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.ExperimentAvailability
import app.lectio.core.model.ExperimentDesign
import app.lectio.core.model.ExperimentMetric
import app.lectio.core.model.PredictionDirection
import app.lectio.core.model.TextGenre
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.genreLabel
import app.lectio.domain.PreregisterResult

/**
 * El preregistro (docs/08 §2), sin estado: el formulario del esbozo de §2 con el aviso con sus palabras
 * y «Empezar».
 *
 * Tres cosas que son el motivo de que esta pantalla exista:
 *  - **la predicción no tiene campo de texto**: se arma con controles y se **redacta debajo**, y esa
 *    frase es lo que se lee antes de decidir (docs/09 G334);
 *  - **el aviso de §2 va con sus palabras**, y es verdad: la fila nace bloqueada;
 *  - **cada negativa dice qué falta**, ninguna dice «error», y ninguna escribió nada.
 *
 * El único WPM que sale aquí es el **objetivo**, que es una consigna y no un resultado (docs/10 §179a).
 * La condición «con el valor más alto» se llama así y no «mejor»: la app no declara ganador
 * (docs/10 §132b), y en los retrocesos y en la fatiga el valor más alto es el peor.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(
    state: SetupUiState,
    onIntent: (SetupIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(R.string.setup_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(SetupIntent.Back) }) {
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
            state.form?.let { form -> Form(form, state, onIntent) }
        }
    }
}

@Composable
private fun Form(
    form: SetupForm,
    state: SetupUiState,
    onIntent: (SetupIntent) -> Unit,
) {
    Text(stringResource(experimentName(form.templateId)), style = MaterialTheme.typography.titleMedium)
    OutlinedTextField(
        value = form.name,
        onValueChange = { onIntent(SetupIntent.ChangeName(it)) },
        label = { Text(stringResource(R.string.setup_name_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    Hypothesis(form, onIntent)
    Prediction(form, onIntent)
    Design(form)
    Sessions(form, onIntent)
    Genre(form, onIntent)
    TargetWpm(form, onIntent)
    form.chunkWordsPerFixation?.let { ChunkWords(it, onIntent) }
    Warning()
    state.rejection?.let { RejectionNote(it) }
    if (state.failed) {
        Text(
            stringResource(R.string.setup_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    // Sin predicción elegida no hay nada que comprobar, y sin nombre el aviso de «hay otro en curso» no
    // podría decir cuál es. La hipótesis en blanco la rechaza el caso de uso, con su propia negativa.
    Button(
        onClick = { onIntent(SetupIntent.Start) },
        enabled = !state.submitting && form.prediction.chosen && form.name.isNotBlank(),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.setup_start))
    }
}

@Composable
private fun Hypothesis(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    OutlinedTextField(
        value = form.hypothesis,
        onValueChange = { onIntent(SetupIntent.ChangeHypothesis(it)) },
        label = { Text(stringResource(R.string.setup_hypothesis_label)) },
        minLines = HYPOTHESIS_LINES,
        modifier = Modifier.fillMaxWidth(),
    )
    Hint(stringResource(R.string.setup_hypothesis_help))
}

/**
 * La predicción, por sus partes y redactada debajo. No hay campo de texto para ella: lo que se guarda
 * es la estructura, y la frase se vuelve a redactar desde ella cada vez que se lee.
 */
@Composable
private fun Prediction(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    Text(stringResource(R.string.setup_prediction_label), style = MaterialTheme.typography.titleMedium)
    Hint(stringResource(R.string.setup_prediction_help))
    Text(stringResource(R.string.setup_metric_label), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        ExperimentMetric.entries.forEach { metric ->
            Option(
                selected = metric == form.prediction.metric,
                text = stringResource(metricLabel(metric)),
                onSelect = { onIntent(SetupIntent.ChangeMetric(metric)) },
            )
        }
    }
    if (form.prediction.metric == ExperimentMetric.ACHIEVED_WPM) {
        Hint(stringResource(R.string.setup_metric_achieved_note))
    }
    Text(stringResource(R.string.setup_direction_label), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        Option(
            selected = form.prediction.direction == PredictionDirection.FAVORS_ARM,
            text = stringResource(R.string.setup_direction_favors),
            onSelect = { onIntent(SetupIntent.ChangeDirection(PredictionDirection.FAVORS_ARM)) },
        )
        Option(
            selected = form.prediction.direction == PredictionDirection.NO_DIFFERENCE,
            text = stringResource(R.string.setup_direction_no_difference),
            onSelect = { onIntent(SetupIntent.ChangeDirection(PredictionDirection.NO_DIFFERENCE)) },
        )
    }
    if (form.prediction.direction == PredictionDirection.FAVORS_ARM) {
        FavoredArm(form, onIntent)
    }
    Stepper(
        label = stringResource(R.string.setup_difference_label),
        value = differenceText(form.prediction.metric, form.prediction.differenceSteps),
        onChange = { onIntent(SetupIntent.ChangeDifference(it)) },
    )
    PredictionProse(form)
}

@Composable
private fun FavoredArm(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    Text(stringResource(R.string.setup_favored_label), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        form.arms.forEach { arm ->
            Option(
                selected = arm == form.prediction.favoredArm,
                text = armText(arm),
                onSelect = { onIntent(SetupIntent.ChangeFavoredArm(arm)) },
            )
        }
    }
    Hint(stringResource(R.string.setup_favored_help))
}

/** La frase que se lee antes de decidir, redactada desde la estructura y desde nada más. */
@Composable
private fun PredictionProse(form: SetupForm) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.setup_prediction_reads), style = MaterialTheme.typography.labelMedium)
            Text(predictionProse(form), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun Design(form: SetupForm) {
    Text(stringResource(R.string.setup_design_label), style = MaterialTheme.typography.titleSmall)
    Text(designText(form), style = MaterialTheme.typography.bodyMedium)
    Hint(stringResource(R.string.setup_design_fixed))
}

@Composable
private fun Sessions(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    Stepper(
        label = stringResource(R.string.setup_sessions_label),
        value = pluralStringResource(R.plurals.setup_sessions_value, form.sessionsPerArm, form.sessionsPerArm),
        onChange = { onIntent(SetupIntent.ChangeSessions(it)) },
    )
    Hint(stringResource(R.string.setup_sessions_note))
}

@Composable
private fun Genre(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    Text(stringResource(R.string.setup_genre_label), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.selectableGroup()) {
        TextGenre.entries.forEach { genre ->
            Option(
                selected = genre == form.genre,
                text = stringResource(genreLabel(genre)),
                onSelect = { onIntent(SetupIntent.ChangeGenre(genre)) },
            )
        }
    }
    Hint(stringResource(R.string.setup_genre_note))
}

@Composable
private fun TargetWpm(
    form: SetupForm,
    onIntent: (SetupIntent) -> Unit,
) {
    Stepper(
        label = stringResource(R.string.setup_wpm_label),
        value = stringResource(R.string.setup_wpm_value, form.targetWpm),
        onChange = { onIntent(SetupIntent.ChangeTargetWpm(it)) },
    )
    Hint(stringResource(R.string.setup_wpm_note))
}

@Composable
private fun ChunkWords(
    words: Int,
    onIntent: (SetupIntent) -> Unit,
) {
    Stepper(
        label = stringResource(R.string.setup_chunk_label),
        value = pluralStringResource(R.plurals.setup_chunk_value, words, words),
        onChange = { onIntent(SetupIntent.ChangeChunkWords(it)) },
    )
    Hint(stringResource(R.string.setup_chunk_note))
}

/** El aviso de docs/08 §2, con sus palabras. No es una advertencia de riesgo: es lo que va a pasar. */
@Composable
private fun Warning() {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            stringResource(R.string.setup_warning),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(12.dp),
        )
    }
}

/**
 * La negativa que devolvió el caso de uso. Ninguna dice «error» y ninguna escribió nada: dicen qué
 * falta, con el dato que hace falta para arreglarlo, y el formulario sigue en pie.
 */
@Composable
private fun RejectionNote(rejection: PreregisterResult.Rejected) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.setup_rejected_title), style = MaterialTheme.typography.labelMedium)
            Text(rejectionText(rejection), style = MaterialTheme.typography.bodyMedium)
            if (rejection is PreregisterResult.NotEnoughTexts) {
                Text(stringResource(R.string.setup_rejected_texts_a5), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Cada negativa con su frase: las ocho de `PreregisterExperiment`, cada una con lo suyo. */
@Composable
private fun rejectionText(rejection: PreregisterResult.Rejected): String = when (rejection) {
    is PreregisterResult.NotRunnable -> stringResource(notRunnableText(rejection.availability))
    is PreregisterResult.AnotherInProgress ->
        rejection.run
            ?.let { stringResource(R.string.setup_rejected_another, it.name) }
            ?: stringResource(R.string.setup_rejected_another_unknown)
    is PreregisterResult.NotEnoughTexts -> stringResource(
        R.string.setup_rejected_texts,
        rejection.needed,
        rejection.available,
        stringResource(genreLabel(rejection.genre)),
    )
    PreregisterResult.IncoherentPrediction -> stringResource(R.string.setup_rejected_prediction)
    PreregisterResult.EmptyHypothesis -> stringResource(R.string.setup_rejected_hypothesis)
    is PreregisterResult.OddSessionsPerArm ->
        stringResource(R.string.setup_rejected_sessions, rejection.sessionsPerArm)
    is PreregisterResult.WpmTooHighForGroups -> stringResource(
        R.string.setup_rejected_wpm,
        rejection.targetWpm,
        rejection.maxWpm,
        rejection.fixedCostMillis,
    )
    PreregisterResult.MissingChunkSize -> stringResource(R.string.setup_rejected_chunk_size)
}

/** Por qué ese experimento no se puede empezar: no es una propiedad suya, es del proyecto. */
@StringRes
private fun notRunnableText(availability: ExperimentAvailability): Int = when (availability) {
    ExperimentAvailability.BASELINE -> R.string.setup_rejected_not_runnable_baseline
    ExperimentAvailability.NO_DATA_SOURCE -> R.string.setup_rejected_not_runnable_no_data
    ExperimentAvailability.PRECONFIGURED -> R.string.setup_rejected_not_runnable_preconfigured
    // no sale de aquí: el caso de uso solo devuelve esta negativa cuando no es ejecutable
    ExperimentAvailability.RUNNABLE -> R.string.setup_rejected_not_runnable
}

/**
 * La predicción en prosa. «Más» es literal, como lo es la comprobación del informe: con los retrocesos
 * o la fatiga, la condición que da el valor más alto es la que sale peor parada, y quien la escribe lo
 * sabe porque lo dice el control.
 */
@Composable
private fun predictionProse(form: SetupForm): String {
    val difference = differenceText(form.prediction.metric, form.prediction.differenceSteps)
    val first = form.arms.first()
    val second = form.arms.getOrElse(1) { first }
    return when (form.prediction.direction) {
        // Sin dirección no hay predicción que leer, y **no se inventa una**: lo que se dice es que falta
        // elegirla. Es el estado de partida de D y de E, que docs/08 §3 deja abiertas a propósito.
        null -> stringResource(R.string.setup_prediction_unchosen)
        PredictionDirection.NO_DIFFERENCE -> stringResource(
            R.string.setup_prediction_no_difference,
            armText(first),
            armText(second),
            difference,
        )
        PredictionDirection.FAVORS_ARM -> {
            val favored = form.prediction.favoredArm ?: first
            val other = form.arms.firstOrNull { it != favored } ?: second
            stringResource(R.string.setup_prediction_favors, armText(favored), difference, armText(other))
        }
    }
}

/** «20 WPM efectivos», «10 puntos de comprensión», «2 retrocesos por cada 100 palabras». */
@Composable
private fun differenceText(
    metric: ExperimentMetric,
    steps: Int,
): String {
    val shown = SetupMapping.shownDifference(metric, steps)
    return when (metric) {
        ExperimentMetric.EFFECTIVE_WPM -> stringResource(R.string.setup_difference_effective_wpm, shown)
        ExperimentMetric.ACHIEVED_WPM -> stringResource(R.string.setup_difference_achieved_wpm, shown)
        ExperimentMetric.COMPREHENSION_RAW ->
            pluralStringResource(R.plurals.setup_difference_comprehension, shown, shown)
        ExperimentMetric.BACKTRACKS_PER_100_WORDS ->
            pluralStringResource(R.plurals.setup_difference_backtracks, shown, shown)
        ExperimentMetric.VISUAL_FATIGUE -> pluralStringResource(R.plurals.setup_difference_fatigue, shown, shown)
    }
}

/** El diseño, que no se elige: sale del catálogo y hoy solo hay uno. */
@Composable
private fun designText(form: SetupForm): String = when (form.design) {
    ExperimentDesign.WITHIN_SUBJECT_COUNTERBALANCED -> stringResource(R.string.setup_design_abba)
}

@StringRes
private fun metricLabel(metric: ExperimentMetric): Int = when (metric) {
    ExperimentMetric.EFFECTIVE_WPM -> R.string.setup_metric_effective_wpm
    ExperimentMetric.ACHIEVED_WPM -> R.string.setup_metric_achieved_wpm
    ExperimentMetric.COMPREHENSION_RAW -> R.string.setup_metric_comprehension
    ExperimentMetric.BACKTRACKS_PER_100_WORDS -> R.string.setup_metric_backtracks
    ExperimentMetric.VISUAL_FATIGUE -> R.string.setup_metric_fatigue
}

/** Una opción de un grupo: el toque es de la fila entera, para no anunciar dos controles. */
@Composable
private fun Option(
    selected: Boolean,
    text: String,
    onSelect: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        )
    }
}

/**
 * Un control de subir y bajar. Los dos botones llevan su descripción con el nombre del campo dentro:
 * «Subir» a secas no dice nada si es lo único que se oye (docs/07 §10).
 */
@Composable
private fun Stepper(
    label: String,
    value: String,
    onChange: (Int) -> Unit,
) {
    val down = stringResource(R.string.setup_step_down, label)
    val up = stringResource(R.string.setup_step_up, label)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = { onChange(-1) },
                modifier = Modifier
                    .heightIn(min = TOUCH_TARGET_DP.dp)
                    .semantics { contentDescription = down },
            ) {
                Text(stringResource(R.string.setup_step_down_symbol))
            }
            Text(value, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 4.dp))
            OutlinedButton(
                onClick = { onChange(1) },
                modifier = Modifier
                    .heightIn(min = TOUCH_TARGET_DP.dp)
                    .semantics { contentDescription = up },
            ) {
                Text(stringResource(R.string.setup_step_up_symbol))
            }
        }
    }
}

/** Un texto explicativo: lo que dice por qué el control es así, debajo de él. */
@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Cuántas líneas se ven de la hipótesis sin rodar: es prosa, y una sola línea invita a una frase. */
private const val HYPOTHESIS_LINES = 3

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48
