package app.lectio.feature.home

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.lectio.core.designsystem.theme.LectioTheme
import app.lectio.core.i18n.R as I18nR
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSource
import app.lectio.core.ui.text.difficultyLabel
import app.lectio.core.ui.text.genreLabel
import java.time.Instant

/** Sin estado: recibe el estado y devuelve intents (docs/02 §3.1). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: HomeUiState,
    onIntent: (HomeIntent) -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(I18nR.string.app_name)) },
                actions = {
                    TextButton(onClick = { onIntent(HomeIntent.OpenSettings) }) {
                        Text(stringResource(I18nR.string.nav_settings))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.resumable?.let { session ->
                item(key = "resumable") {
                    ResumeCard(
                        title = state.resumableTitle ?: stringResource(I18nR.string.home_untitled),
                        wordsRead = session.wordsPresented,
                        onResume = { onIntent(HomeIntent.Resume) },
                    )
                }
            }
            item(key = "paste") {
                OutlinedButton(onClick = { onIntent(HomeIntent.PasteText) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(I18nR.string.home_paste_text))
                }
            }
            if (!state.loading && state.texts.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(I18nR.string.home_empty),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(state.texts, key = { it.id }) { text ->
                TextCard(text, onClick = { onIntent(HomeIntent.OpenText(text.id)) })
            }
        }
    }
}

@Composable
private fun ResumeCard(
    title: String,
    wordsRead: Int,
    onResume: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(I18nR.string.home_resume_title), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(I18nR.string.home_resume_body, title, wordsRead),
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            Button(onClick = onResume) { Text(stringResource(I18nR.string.home_resume_action)) }
        }
    }
}

@Composable
private fun TextCard(
    text: TextRecord,
    onClick: () -> Unit,
) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(text.title, style = MaterialTheme.typography.titleMedium)
            text.author?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(genreLabel(text.genre)), style = MaterialTheme.typography.labelMedium)
                Text(
                    pluralStringResource(I18nR.plurals.common_words, text.wordCount, text.wordCount),
                    style = MaterialTheme.typography.labelMedium,
                )
                Text(
                    stringResource(difficultyLabel(text.difficultyScore)),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Preview(name = "es", locale = "es", showBackground = true)
@Preview(name = "en, oscuro", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true)
@Composable
private fun HomeScreenPreview() {
    LectioTheme(dynamicColor = false) {
        HomeScreen(
            state = HomeUiState(
                loading = false,
                texts = listOf(
                    sampleText("1", "El aprendizaje rápido", 1_240, 0.35),
                    sampleText("2", "Sobre la memoria", 4_800, 0.7),
                ),
            ),
            onIntent = {},
        )
    }
}

private fun sampleText(
    id: String,
    title: String,
    words: Int,
    difficulty: Double,
) = TextRecord(
    id = id, title = title, author = "Autor", source = TextSource.PASTED, originalUri = null,
    contentPath = "", contentHash = id, language = "es", genre = TextGenre.DIVULGACION,
    genreAssignedBy = AssignedBy.USER, wordCount = words, charCount = words * 5, syllableCount = words * 2,
    sentenceCount = words / 15, paragraphCount = words / 80, inflesz = 60.0, fernandezHuerta = null,
    meanWordLength = 5.0, meanSentenceLength = 15.0, rareWordRatio = null, lexiconId = "NONE",
    difficultyScore = difficulty,
    ocrUsed = false, extractionQuality = 1.0, importedAt = Instant.EPOCH, lastOpenedAt = null,
    isCurated = false,
)
