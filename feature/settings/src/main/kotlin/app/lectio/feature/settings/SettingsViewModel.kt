package app.lectio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Los ajustes se guardan siempre coherentes ([coherent]): mínimo por debajo del máximo, el WPM
 * inicial entre los dos y el tope de velocidad por debajo de lo que deja el suelo de palabra.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(private val settings: SettingsRepository) : ViewModel() {
    private val expanded = MutableStateFlow<Set<SettingsSection>>(emptySet())

    val uiState: StateFlow<SettingsUiState> = combine(settings.preferences, expanded) { prefs, open ->
        SettingsUiState(loading = false, preferences = prefs, expanded = open)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState())

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.Change -> viewModelScope.launch { settings.update { intent.transform(it).coherent() } }
            is SettingsIntent.Reset -> viewModelScope.launch {
                settings.update { reset(it, intent.section).coherent() }
            }
            is SettingsIntent.ToggleSection -> expanded.update { open ->
                if (intent.section in open) open - intent.section else open + intent.section
            }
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
                SettingsSection.GROUPING -> current.copy(
                    wordsPerFixation = d.wordsPerFixation,
                    chunkTimingId = d.chunkTimingId,
                    fixationsPerLine = d.fixationsPerLine,
                    guideLevel = d.guideLevel,
                )
                SettingsSection.APPEARANCE -> current.copy(
                    fontFamily = d.fontFamily,
                    fontSizeSp = d.fontSizeSp,
                    letterSpacingEm = d.letterSpacingEm,
                    horizontalMarginDp = d.horizontalMarginDp,
                    readerTheme = d.readerTheme,
                    appThemeMode = d.appThemeMode,
                )
                // todo lo que la sección enseña (docs/07 §9: «Restaurar» restaura lo que la sección tiene
                // en pantalla): el trozo, la comprensión, la sesión que se ofrece primero y la distancia
                SettingsSection.TRAINING -> current.copy(
                    chunkMinWords = d.chunkMinWords,
                    chunkMaxWords = d.chunkMaxWords,
                    scoreFormulaId = d.scoreFormulaId,
                    questionsPerBlock = d.questionsPerBlock,
                    confidenceRatingEnabled = d.confidenceRatingEnabled,
                    defaultSessionKind = d.defaultSessionKind,
                    eyeDistanceCm = d.eyeDistanceCm,
                )
            }
        }
    }
}
