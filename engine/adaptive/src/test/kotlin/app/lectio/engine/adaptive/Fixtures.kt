package app.lectio.engine.adaptive

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.UserPreferences

/**
 * Lo que los tests del controlador comparten: un snapshot con los ajustes por defecto —objetivo
 * 0,85, subir con ≥ 0,90, bajar con < 0,80, +5 %, −7,5 %, tres sesiones, paso 25, tope 900,
 * cuatro opciones— y observaciones de seis ítems.
 */
internal object Fixtures {
    val snapshot: SessionConfigSnapshot = SessionConfigSnapshot.of(
        UserPreferences(),
        lexiconId = "NONE",
        orpAbSeed = null,
    )

    const val ITEMS = 6.0

    fun observation(
        wpm: Double,
        corrected: Double,
        probe: Boolean = false,
    ) = Observation(wpm, corrected, ITEMS, probe)

    fun fatigue(
        visual: Int,
        mental: Int = visual,
    ) = FatigueSample(visual, mental)
}
