package app.lectio.feature.profile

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
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.ui.layout.contentSideMargin
import app.lectio.core.ui.text.levelLabel
import app.lectio.core.ui.text.planStepName
import app.lectio.core.ui.text.planStepText
import app.lectio.domain.ReadingRequirement
import app.lectio.domain.TextRequirement
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.LevelDefinition

/**
 * «Entrenar» (docs/02 §4, docs/07 §6 y §7.1–7.2), sin estado. Arriba, la sesión completa o la corta, con
 * la racha de fatiga si la hay (docs/10 §137c), y el menú del libro con que entrenar; debajo, el plan de la
 * elegida: el nivel y su palanca y los
 * pasos en orden, cada uno con sus minutos orientativos, lo que lee y el WPM con que empieza —una
 * consigna, no un resultado (docs/10 §179a)—, y «Empezar». Sin plan, qué falta y por dónde conseguirlo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrainScreen(
    state: TrainUiState,
    onIntent: (TrainIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(stringResource(I18nR.string.nav_train), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                navigationIcon = {
                    TextButton(onClick = { onIntent(TrainIntent.Back) }) {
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
            state.choice?.let { KindChoice(it, onIntent) }
            state.book?.takeIf { it.options.isNotEmpty() }?.let { BookMenu(it, onIntent) }
            when (val content = state.content) {
                TrainContent.Loading -> Unit
                is TrainContent.Ready -> ReadyPlan(content, state, onIntent)
                is TrainContent.Missing -> MissingPlan(content, onIntent)
                TrainContent.Failed -> Text(
                    stringResource(R.string.train_error),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/**
 * La completa o la corta: la que sale elegida es la que propone el dominio, y la racha de fatiga dice
 * por qué es la corta cuando lo es. Propone, no obliga: las dos se eligen con un toque.
 */
@Composable
private fun KindChoice(
    choice: SessionChoice,
    onIntent: (TrainIntent) -> Unit,
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.train_kind_title), style = MaterialTheme.typography.titleMedium)
        KindOption(
            selected = choice.selected == SessionPlanKind.FULL,
            title = stringResource(R.string.train_kind_full),
            description = stringResource(R.string.train_kind_full_desc),
            onSelect = { onIntent(TrainIntent.Choose(SessionPlanKind.FULL)) },
        )
        KindOption(
            selected = choice.selected == SessionPlanKind.SHORT,
            title = stringResource(R.string.train_kind_short),
            description = stringResource(R.string.train_kind_short_desc),
            onSelect = { onIntent(TrainIntent.Choose(SessionPlanKind.SHORT)) },
        )
        fatigueText(choice)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
        }
        Text(
            stringResource(R.string.train_kind_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun KindOption(
    selected: Boolean,
    title: String,
    description: String,
    onSelect: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
    ) {
        // el toque es de la fila entera: el botón solo pinta, para no anunciar dos controles
        RadioButton(selected = selected, onClick = null)
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Con qué libro entrenar: «sin elegir», que es el de «Seguir leyendo», o uno de los textos con que se puede
 * entrenar, cada uno con los trozos que le quedan sin leer. Es una preferencia: lo dice la nota de debajo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookMenu(
    book: BookChoice,
    onIntent: (TrainIntent) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = book.selected?.title ?: stringResource(R.string.train_book_auto),
                onValueChange = {},
                readOnly = true,
                singleLine = true,
                label = { Text(stringResource(R.string.train_book_title)) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier
                    .fillMaxWidth()
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable),
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.train_book_auto)) },
                    onClick = {
                        onIntent(TrainIntent.ChooseBook(null))
                        expanded = false
                    },
                )
                book.options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(option.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    pluralStringResource(
                                        R.plurals.train_book_option,
                                        option.unreadChunks,
                                        option.unreadChunks,
                                        option.chunkCount,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = {
                            onIntent(TrainIntent.ChooseBook(option.textId))
                            expanded = false
                        },
                    )
                }
            }
        }
        if (book.selected != null) {
            Text(
                stringResource(R.string.train_book_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** El consejo de la racha de fatiga visual (docs/10 §137c, escalando a d), con los números de la regla. */
@Composable
private fun fatigueText(choice: SessionChoice): String? = when (choice.fatigueAdvice) {
    FatigueAdvice.NONE -> null
    FatigueAdvice.SHORTEN_SESSION -> pluralStringResource(
        R.plurals.train_fatigue_shorten,
        choice.fatigueStreak,
        choice.fatigueStreak,
        choice.fatigueAbove,
    )
    FatigueAdvice.REST_TWO_DAYS -> pluralStringResource(
        R.plurals.train_fatigue_rest,
        choice.fatigueStreak,
        choice.fatigueStreak,
        choice.fatigueAbove,
    )
}

@Composable
private fun ReadyPlan(
    plan: TrainContent.Ready,
    state: TrainUiState,
    onIntent: (TrainIntent) -> Unit,
) {
    LevelCard(plan.level)
    if (plan.leverOutsidePlan) {
        Text(
            stringResource(R.string.train_lever_outside_plan, plan.level.presentation.wordsPerFixation),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    val book = state.book?.selected
    if (plan.stepsOutsideBook > 0 && book != null) {
        Text(
            pluralStringResource(
                R.plurals.train_book_outside,
                plan.stepsOutsideBook,
                plan.stepsOutsideBook,
                book.title,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Text(stringResource(R.string.train_steps_title), style = MaterialTheme.typography.titleMedium)
    plan.steps.forEach { StepRow(it) }
    Text(
        stringResource(R.string.train_wpm_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.train_minutes_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.startFailed) {
        Text(
            stringResource(R.string.train_start_error),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
    Button(
        onClick = { onIntent(TrainIntent.Start) },
        enabled = !state.starting,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.train_start))
    }
}

/** Un paso: «4 · RSVP sin ORP», sus minutos, y lo que lee y a qué WPM empieza, si lee. */
@Composable
private fun StepRow(step: TrainStep) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Text(
                    stringResource(R.string.train_step_title, step.number, stepName(step)),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    duration(step.plannedSeconds),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            step.text?.let { text ->
                Text(
                    stringResource(R.string.train_step_text, text.title, material(text)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            stepNotes(step).forEach { note ->
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * El nombre del paso, el mismo que el anfitrión de la sesión y el resumen (`planStepName`, en :core:ui).
 * Estaba escrito aquí otra vez, y el bloque 6 salía «Grupos de 1 palabra»: con una palabra por fijación
 * no hay grupo, se presenta palabra a palabra. Lo que este plan añade —la guía, cuántas preguntas y
 * sobre qué paso— va en sus notas ([stepNotes]), que es detalle del paso y no otro nombre.
 */
@Composable
private fun stepName(step: TrainStep): String {
    val name = planStepName(
        kind = step.kind.blockKind,
        drillType = step.drillType,
        forLevel = step.kind == TrainStepKind.LEVEL_TEXT,
        retention = step.kind == TrainStepKind.RETENTION,
        wordsPerFixation = step.wordsPerFixation,
    )
    return planStepText(name)
}

/**
 * Lo que se dice debajo de un paso: el WPM con su procedencia, el par, el sondeo, el nivel, el salto. El WPM de
 * un sondeo es el que anunció el último ajuste, no el objetivo del bucket, y el paso del nivel que es un sondeo
 * no cuenta para el nivel (docs/07 §6): se dice, en vez de las frases del paso que sí cuenta.
 */
@Composable
private fun stepNotes(step: TrainStep): List<String> = buildList {
    if (step.kind == TrainStepKind.WARMUP) add(stringResource(R.string.train_step_warmup_note))
    step.guideLevel?.let { add(stringResource(R.string.train_step_guide, it)) }
    step.questionCount?.let { count ->
        val plural = if (step.kind == TrainStepKind.RETENTION) {
            R.plurals.train_step_questions_kept
        } else {
            R.plurals.train_step_questions_about
        }
        add(pluralStringResource(plural, count, count, step.aboutNumber ?: 0))
    }
    step.pace?.let { pace ->
        val source = when {
            pace.probe -> R.string.train_step_wpm_probe
            pace.fromAdaptive -> R.string.train_step_wpm_adaptive
            else -> R.string.train_step_wpm_settings
        }
        add(stringResource(source, pace.wpm))
        if (pace.fixedInPair) add(stringResource(R.string.train_step_pair))
        if (pace.probe) add(stringResource(R.string.train_step_probe))
    }
    if (step.forLevel) {
        add(
            stringResource(
                if (step.countsForLevel) R.string.train_step_level_note else R.string.train_step_level_probe_note,
            ),
        )
    }
}

/** «Capítulo 3 · trozo 2 de 5», «Trozo 2 de 12» o «Texto completo, en un solo trozo · 720 palabras». */
@Composable
private fun material(text: StepText): String {
    val chunk = text.chunk
    return when {
        chunk == null -> stringResource(
            R.string.train_whole_text,
            pluralStringResource(I18nR.plurals.common_words, text.wordCount, text.wordCount),
        )
        chunk.chapter.isBlank() -> stringResource(R.string.train_chunk, chunk.number, chunk.of)
        else -> stringResource(R.string.train_chunk_chapter, chunk.chapter, chunk.number, chunk.of)
    }
}

/** «2 min», «3 min 20 s» o «40 s». */
@Composable
private fun duration(seconds: Long): String {
    val minutes = (seconds / SECONDS_PER_MINUTE).toInt()
    val rest = (seconds % SECONDS_PER_MINUTE).toInt()
    return when {
        minutes == 0 -> stringResource(R.string.train_seconds, rest)
        rest == 0 -> stringResource(R.string.train_minutes, minutes)
        else -> stringResource(R.string.train_minutes_seconds, minutes, rest)
    }
}

@Composable
private fun MissingPlan(
    missing: TrainContent.Missing,
    onIntent: (TrainIntent) -> Unit,
) {
    LevelCard(missing.level)
    missing.levelText?.let { requirement ->
        Text(requirementText(requirement, missing.levelTextAfterOthers), style = MaterialTheme.typography.bodyMedium)
        if (!requirement.chunk) {
            Text(stringResource(R.string.train_no_text_whole_note), style = MaterialTheme.typography.bodySmall)
        }
    }
    missing.reading?.let { Text(readingText(it), style = MaterialTheme.typography.bodyMedium) }
    Button(
        onClick = { onIntent(TrainIntent.OpenLibrary) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.train_go_library))
    }
    OutlinedButton(
        onClick = { onIntent(TrainIntent.ImportFile) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.train_import))
    }
}

/**
 * Qué falta para el texto del nivel, con los números del nivel: la pantalla no inventa un texto. Un
 * texto completo es uno de un solo trozo, y la nota de debajo dice cómo se consigue uno propio. Si hay
 * trozos sin leer pero los demás pasos se los llevan ([afterOthers]), se dice cuántos lee la sesión: los
 * suyos y el del nivel.
 */
@Composable
private fun requirementText(
    requirement: TextRequirement,
    afterOthers: ReadingRequirement?,
): String {
    val difficultyAbove = requirement.difficultyAbove
    val maxWords = requirement.maxWords
    return when {
        requirement.chunk && afterOthers != null ->
            stringResource(R.string.train_no_text_chunk_after, afterOthers.chunks + 1)
        requirement.chunk -> stringResource(R.string.train_no_text_chunk)
        difficultyAbove != null -> stringResource(R.string.train_no_text_complex, requirement.minWords, difficultyAbove)
        maxWords == null -> stringResource(R.string.train_no_text_long, requirement.minWords)
        else -> stringResource(R.string.train_no_text_range, requirement.minWords, maxWords)
    }
}

/**
 * Qué falta para los demás pasos de lectura: en la completa, los trozos seguidos de un texto propio que
 * lee el par, que es lo que hoy solo da un texto propio (el corpus es de un trozo por texto); en la
 * corta, el trozo de las fijaciones.
 */
@Composable
private fun readingText(requirement: ReadingRequirement): String = if (requirement.consecutive > 1) {
    stringResource(R.string.train_no_chunks_pair, requirement.chunks, requirement.consecutive)
} else {
    stringResource(R.string.train_no_chunks_single)
}

/** El nivel y su palanca: «Nivel 2 · Grupos de 2». */
@Composable
private fun LevelCard(level: LevelDefinition) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(levelLabel(level), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(16.dp))
    }
}

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48

private const val SECONDS_PER_MINUTE = 60L
