package app.lectio.feature.settings

import app.lectio.core.model.UserPreferences

data class SettingsUiState(
    val loading: Boolean = true,
    val preferences: UserPreferences = UserPreferences(),
    /** Las secciones desplegadas; todas plegadas al entrar (docs/07 §9). */
    val expanded: Set<SettingsSection> = emptySet(),
)

/** Las secciones de docs/07 §9 que existen en la fase 1. */
enum class SettingsSection {
    SPEED,
    TIMING,
    ORP,
    APPEARANCE,
}

sealed interface SettingsIntent {
    /** Un cambio cualquiera, como transformación de los ajustes vigentes. */
    data class Change(val transform: (UserPreferences) -> UserPreferences) : SettingsIntent

    /** «Restaurar valores por defecto» de una sección (docs/07 §9). */
    data class Reset(val section: SettingsSection) : SettingsIntent

    data class ToggleSection(val section: SettingsSection) : SettingsIntent

    /** Abre el bloque de calibración de docs/08 §7; no es un ajuste. */
    data object OpenTimingCheck : SettingsIntent

    data object Back : SettingsIntent
}
