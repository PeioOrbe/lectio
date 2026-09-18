package app.lectio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.UserPreferences
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class SettingsViewModel @Inject constructor(private val settings: SettingsRepository) : ViewModel() {
    val uiState: StateFlow<SettingsUiState> = settings.preferences
        .map { SettingsUiState(loading = false, preferences = it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState())

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.Change -> viewModelScope.launch { settings.update(intent.transform) }
            is SettingsIntent.Reset -> viewModelScope.launch { settings.update { reset(it, intent.section) } }
            SettingsIntent.Back, SettingsIntent.OpenTimingCheck -> Unit // los resuelve la navegación
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** Vuelve a los valores por defecto de una sección y deja el resto como está. */
        fun reset(
            current: UserPreferences,
            section: SettingsSection,
        ): UserPreferences {
            val d = UserPreferences()
            return when (section) {
                SettingsSection.SPEED -> current.copy(
                    minWpm = d.minWpm,
                    maxWpm = d.maxWpm,
                    wpmStep = d.wpmStep,
                    defaultWpm = d.defaultWpm,
                    volumeKeysAdjustWpm = d.volumeKeysAdjustWpm,
                    hapticsEnabled = d.hapticsEnabled,
                )
                SettingsSection.TIMING -> current.copy(
                    timingMode = d.timingMode, minWordMillis = d.minWordMillis, maxWordFactor = d.maxWordFactor,
                    lengthWeight = d.lengthWeight, referenceChars = d.referenceChars, syllableWeight = d.syllableWeight,
                    commaExtraMillis = d.commaExtraMillis, semicolonExtraMillis = d.semicolonExtraMillis,
                    periodExtraMillis = d.periodExtraMillis, paragraphExtraMillis = d.paragraphExtraMillis,
                    rareWordExtraMillis = d.rareWordExtraMillis, numberExtraMillis = d.numberExtraMillis,
                    sentenceInitialFactor = d.sentenceInitialFactor,
                )
                SettingsSection.ORP -> current.copy(
                    orpEnabled = d.orpEnabled,
                    orpStrategyId = d.orpStrategyId,
                    orpProportion = d.orpProportion,
                    orpCustomOffset = d.orpCustomOffset,
                    orpCustomMaxIndex = d.orpCustomMaxIndex,
                    orpAbStrategyA = d.orpAbStrategyA,
                    orpAbStrategyB = d.orpAbStrategyB,
                    centerGuideVisible = d.centerGuideVisible,
                )
                SettingsSection.APPEARANCE -> current.copy(
                    fontFamily = d.fontFamily,
                    fontSizeSp = d.fontSizeSp,
                    letterSpacingEm = d.letterSpacingEm,
                    horizontalMarginDp = d.horizontalMarginDp,
                    readerTheme = d.readerTheme,
                    appThemeMode = d.appThemeMode,
                )
            }
        }
    }
}
