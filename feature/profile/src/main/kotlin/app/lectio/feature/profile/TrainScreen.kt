package app.lectio.feature.profile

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
import androidx.compose.ui.unit.dp
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.ui.text.genreLabel
import app.lectio.core.ui.text.levelLabel
import app.lectio.domain.TextRequirement
import app.lectio.engine.adaptive.LevelDefinition

/**
 * «Entrenar» (docs/02 §4, docs/07 §6): el plan de la próxima sesión del programa, sin estado. Con
 * texto, el nivel y su palanca, el modo 5 con la guía del nivel, el texto y su trozo, el WPM de
 * partida con su procedencia —una consigna, no un resultado (docs/10 §179a)— y «Empezar». Sin
 * texto, qué pide el nivel y por dónde conseguirlo.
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
                title = { Text(stringResource(I18nR.string.nav_train)) },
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
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (state) {
                TrainUiState.Loading -> Unit
                is TrainUiState.Ready -> ReadyPlan(state, onIntent)
                is TrainUiState.NoText -> NoTextPlan(state, onIntent)
                is TrainUiState.Failed -> Text(
                    stringResource(R.string.train_error, state.reason),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

@Composable
private fun ReadyPlan(
    state: TrainUiState.Ready,
    onIntent: (TrainIntent) -> Unit,
) {
    LevelCard(state.level) {
        Text(
            stringResource(
                R.string.train_mode,
                state.level.presentation.guideLevel,
                pluralStringResource(R.plurals.train_fixations, state.fixationsPerLine, state.fixationsPerLine),
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(state.title, style = MaterialTheme.typography.titleMedium)
            Text(
                materialLabel(state),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(stringResource(genreLabel(state.genre)), style = MaterialTheme.typography.labelMedium)
        }
    }
    Text(
        stringResource(
            if (state.startFromAdaptive) R.string.train_start_wpm_adaptive else R.string.train_start_wpm_settings,
            state.startWpm,
        ),
        style = MaterialTheme.typography.bodyMedium,
    )
    if (state.probe) {
        Text(stringResource(R.string.train_probe), style = MaterialTheme.typography.bodySmall)
    }
    Text(
        stringResource(R.string.train_questionnaire_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button(
        onClick = { onIntent(TrainIntent.Start) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = TOUCH_TARGET_DP.dp),
    ) {
        Text(stringResource(R.string.train_start))
    }
}

/** «Capítulo 3 · trozo 2 de 5», «Trozo 2 de 12» o «Texto entero · 720 palabras». */
@Composable
private fun materialLabel(state: TrainUiState.Ready): String {
    val chunk = state.chunk
    return when {
        chunk == null -> stringResource(
            R.string.train_whole_text,
            pluralStringResource(I18nR.plurals.common_words, state.wordCount, state.wordCount),
        )
        chunk.chapter.isBlank() -> stringResource(R.string.train_chunk, chunk.number, chunk.of)
        else -> stringResource(R.string.train_chunk_chapter, chunk.chapter, chunk.number, chunk.of)
    }
}

@Composable
private fun NoTextPlan(
    state: TrainUiState.NoText,
    onIntent: (TrainIntent) -> Unit,
) {
    LevelCard(state.level) {
        Text(requirementText(state.requirement), style = MaterialTheme.typography.bodyMedium)
    }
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

/** Qué falta, con los números del nivel: la pantalla no inventa un texto. */
@Composable
private fun requirementText(requirement: TextRequirement): String {
    val minDifficulty = requirement.minDifficulty
    val maxWords = requirement.maxWords
    return when {
        requirement.chunk -> stringResource(R.string.train_no_text_chunk)
        minDifficulty != null -> stringResource(R.string.train_no_text_complex, requirement.minWords, minDifficulty)
        maxWords == null -> stringResource(R.string.train_no_text_long, requirement.minWords)
        else -> stringResource(R.string.train_no_text_range, requirement.minWords, maxWords)
    }
}

/** El nivel y su palanca, con lo que cada estado añade debajo. */
@Composable
private fun LevelCard(
    level: LevelDefinition,
    body: @Composable () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(levelLabel(level), style = MaterialTheme.typography.headlineSmall)
            body()
        }
    }
}

/** Tamaño táctil mínimo (docs/07 §10). */
private const val TOUCH_TARGET_DP = 48
