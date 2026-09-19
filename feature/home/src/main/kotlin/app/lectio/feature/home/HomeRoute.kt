package app.lectio.feature.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Entrada de navegación: recoge el ViewModel y traduce los intents en navegación. */
@Composable
fun HomeRoute(
    onReadText: (textId: String) -> Unit,
    onResumeSession: (sessionId: String, textId: String) -> Unit,
    onPasteText: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refreshResumable() }
    HomeScreen(state) { intent ->
        when (intent) {
            is HomeIntent.OpenText -> onReadText(intent.textId)
            HomeIntent.PasteText -> onPasteText()
            HomeIntent.OpenSettings -> onOpenSettings()
            HomeIntent.Resume -> state.resumable?.let { s -> s.textId?.let { onResumeSession(s.id, it) } }
        }
    }
}
