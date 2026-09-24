package app.lectio.feature.settings

import app.lectio.core.model.UserPreferences

data class SettingsUiState(
    val loading: Boolean = true,
    val preferences: UserPreferences = UserPreferences(),
    /** Las secciones desplegadas; todas plegadas al entrar (docs/07 §9). */
    val expanded: Set<SettingsSection> = emptySet(),
)

/** Las secciones de docs/07 §9 que ya existen; las demás llegan con su fase. */
enum class SettingsSection {
    SPEED,
    TIMING,
    ORP,

    /**
     * La sección 4 de docs/07 §9, que llega con la fase 4: palabras por fijación, cómo se reparte
     * el tiempo del grupo, fijaciones por renglón y nivel de guía.
     */
    GROUPING,
    APPEARANCE,

    /**
     * La sección 6 de docs/07 §9, que llega por partes: el tamaño del trozo de lectura (fase 2, docs/10
     * §68d), la comprensión (fase 3: la fórmula, las preguntas por bloque y la seguridad) y, en la fase
     * 6, la sesión que «Entrenar» ofrece primero y la distancia a la pantalla (docs/fase-6-diseno.md §8).
     */
    TRAINING,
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
