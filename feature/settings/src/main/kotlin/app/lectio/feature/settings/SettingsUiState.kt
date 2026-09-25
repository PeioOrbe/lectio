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
     * §68d), la comprensión (fase 3: la fórmula, las preguntas por bloque y la seguridad), en la fase
     * 6, la sesión que «Entrenar» ofrece primero y la distancia a la pantalla (docs/07 §9), y en la fase
     * 7, las pruebas de retención diferidas y la hora de su aviso (docs/10 §94b y §141b). Las de
     * retención van aquí y no en «Datos», que es de exportar e importar: son parte de cómo se mide la
     * comprensión, como las preguntas por bloque.
     */
    TRAINING,
}

sealed interface SettingsIntent {
    /** Un cambio cualquiera, como transformación de los ajustes vigentes. */
    data class Change(val transform: (UserPreferences) -> UserPreferences) : SettingsIntent

    /**
     * El interruptor de las sondas diferidas (docs/10 §141b), que no es un [Change] cualquiera: además
     * del ajuste mueve la constancia de **quién** las apagó y el instante desde el que cuentan las
     * omisiones de §96d, y eso necesita un reloj, que vive en el ViewModel.
     */
    data class SetDeferredRetention(val enabled: Boolean) : SettingsIntent

    /** «Restaurar valores por defecto» de una sección (docs/07 §9). */
    data class Reset(val section: SettingsSection) : SettingsIntent

    data class ToggleSection(val section: SettingsSection) : SettingsIntent

    /** Abre el bloque de calibración de docs/08 §7; no es un ajuste. */
    data object OpenTimingCheck : SettingsIntent

    data object Back : SettingsIntent
}
