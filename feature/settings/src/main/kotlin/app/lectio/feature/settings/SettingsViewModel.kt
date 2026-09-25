package app.lectio.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.lectio.core.model.UserPreferences
import app.lectio.core.model.coherent
import app.lectio.core.model.withDeferredRetentionProbes
import app.lectio.domain.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.Instant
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
 *
 * El [clock] es de la fase 7 y solo lo usa la retención diferida: encender o apagar sus sondas deja
 * escrito **cuándo** y, encendiéndolas, desde cuándo cuentan las omisiones de docs/10 §96d
 * ([withDeferredRetentionProbes]). Es el único ajuste que necesita saber qué hora es, y por eso el
 * interruptor tiene su propio intent en vez de ser un [SettingsIntent.Change] más: una pantalla no
 * debería inventarse el instante que se guarda.
 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    private val clock: Clock,
) : ViewModel() {
    private val expanded = MutableStateFlow<Set<SettingsSection>>(emptySet())

    val uiState: StateFlow<SettingsUiState> = combine(settings.preferences, expanded) { prefs, open ->
        SettingsUiState(loading = false, preferences = prefs, expanded = open)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SettingsUiState())

    fun onIntent(intent: SettingsIntent) {
        when (intent) {
            is SettingsIntent.Change -> viewModelScope.launch { settings.update { intent.transform(it).coherent() } }
            is SettingsIntent.SetDeferredRetention -> viewModelScope.launch {
                settings.update { it.withDeferredRetentionProbes(intent.enabled, clock.instant()).coherent() }
            }
            is SettingsIntent.Reset -> viewModelScope.launch {
                settings.update { reset(it, intent.section, clock.instant()).coherent() }
            }
            is SettingsIntent.ToggleSection -> expanded.update { open ->
                if (intent.section in open) open - intent.section else open + intent.section
            }
            SettingsIntent.Back, SettingsIntent.OpenTimingCheck -> Unit // los resuelve la navegación
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /**
         * Vuelve a los valores por defecto de una sección y deja el resto como está. [at] es el instante
         * en que se tocó «Restaurar»: lo necesita la retención diferida de Entrenamiento, que al volver a
         * quedar encendida reinicia el recuento de omisiones desde ahí.
         */
        fun reset(
            current: UserPreferences,
            section: SettingsSection,
            at: Instant,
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
                SettingsSection.TRAINING -> resetTraining(current, d, at)
            }
        }

        /**
         * Entrenamiento: todo lo que la sección enseña (docs/07 §9, «Restaurar» restaura lo que la
         * sección tiene en pantalla) —el trozo, la comprensión, la sesión que se ofrece primero, la
         * distancia y, desde la fase 7, la retención diferida—.
         *
         * Las sondas vuelven a quedar como al instalar por el mismo camino que el interruptor de la
         * pantalla, y no por un `copy`: si estaban apagadas, encenderlas borra la constancia de quién
         * las apagó y reinicia el recuento de omisiones (docs/10 §96d). Si ya estaban encendidas no hay
         * omisiones que perdonar, y el «cuenta desde» se queda donde estaba: «Restaurar» no puede
         * inventarse que la racha empieza hoy.
         */
        fun resetTraining(
            current: UserPreferences,
            d: UserPreferences,
            at: Instant,
        ): UserPreferences {
            val restored = current.copy(
                chunkMinWords = d.chunkMinWords,
                chunkMaxWords = d.chunkMaxWords,
                scoreFormulaId = d.scoreFormulaId,
                questionsPerBlock = d.questionsPerBlock,
                confidenceRatingEnabled = d.confidenceRatingEnabled,
                defaultSessionKind = d.defaultSessionKind,
                eyeDistanceCm = d.eyeDistanceCm,
                deferredRetentionNotificationHour = d.deferredRetentionNotificationHour,
            )
            return if (current.deferredRetentionEnabled) {
                restored
            } else {
                restored.withDeferredRetentionProbes(enabled = true, at = at)
            }
        }
    }
}
