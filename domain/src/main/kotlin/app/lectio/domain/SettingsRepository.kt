package app.lectio.domain

import app.lectio.core.model.UserPreferences
import kotlinx.coroutines.flow.Flow

/** Puerto de los ajustes del usuario (docs/03 §3). Lo implementa `:core:datastore`. */
interface SettingsRepository {
    val preferences: Flow<UserPreferences>

    /** Cambia los ajustes de forma atómica: [transform] recibe los vigentes. */
    suspend fun update(transform: (UserPreferences) -> UserPreferences)
}
