package app.lectio.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onOpenTimingCheck: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    SettingsScreen(state) { intent ->
        when (intent) {
            SettingsIntent.Back -> onBack()
            SettingsIntent.OpenTimingCheck -> onOpenTimingCheck()
            else -> viewModel.onIntent(intent)
        }
    }
}
