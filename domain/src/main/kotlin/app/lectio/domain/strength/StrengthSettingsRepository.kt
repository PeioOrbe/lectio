package app.lectio.domain.strength

import app.lectio.core.model.StrengthPreferences
import kotlinx.coroutines.flow.Flow

/**
 * Puerto de los ajustes de la fuerza (fase 12, docs/03 §3). Lo implementa `:core:datastore` sobre su propio fichero,
 * `strength_settings.pb`.
 *
 * **Es un repositorio aparte de [app.lectio.domain.SettingsRepository], y a propósito** (docs/09 G702): los ajustes
 * de la fuerza no son campos de `UserSettings` sino un fichero propio, con su propio par de ajuste y congelado
 * —[StrengthPreferences] y `StrengthConfigSnapshot`—, y cada fichero de DataStore tiene un solo dueño. Nada de la
 * fuerza cambia cómo se presenta un texto, así que nada suyo tiene que pasar por el puerto de la lectura.
 *
 * **Lo que no hace**: no congela nada. Lo que decide el resultado de una sesión es el `StrengthConfigSnapshot` que
 * guarda al empezar (`StrengthPreferences.snapshot()`), y cambiar un ajuste aquí no cambia ninguna sesión abierta
 * ni grabada. Tampoco guarda el emparejamiento con el PC, que es de la capa B (G709).
 */
interface StrengthSettingsRepository {
    /** Los ajustes vigentes, ya coherentes (`StrengthPreferences.coherent()`): quien los lee no tiene que acotarlos. */
    val preferences: Flow<StrengthPreferences>

    /**
     * Cambia los ajustes de forma atómica. [transform] recibe los vigentes, ya coherentes —lo mismo que emite
     * [preferences]—, y lo que devuelve se guarda pasado por `coherent()`, como guarda Ajustes los de la lectura:
     * nada fuera de `StrengthLimits` llega al fichero.
     */
    suspend fun update(transform: (StrengthPreferences) -> StrengthPreferences)
}
