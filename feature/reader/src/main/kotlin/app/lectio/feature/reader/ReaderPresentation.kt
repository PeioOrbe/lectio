package app.lectio.feature.reader

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.UserPreferences
import app.lectio.domain.applyTo
import app.lectio.engine.adaptive.LevelDefinition
import app.lectio.feature.reader.paged.asPaged

/**
 * Con qué configuración se presenta una lectura, libre o del programa de niveles (docs/07 §6), y
 * cuándo un cambio de Ajustes obliga a reabrirla (G12). Funciones puras, como [ReaderProgram], para
 * poder probarlas sin ViewModel.
 */
internal object ReaderPresentation {
    /**
     * La presentación del nivel sobre el snapshot (docs/07 §6, `LevelPresentation.applyTo`), o nada
     * en una lectura libre.
     */
    fun adjustFor(level: LevelDefinition?): (SessionConfigSnapshot) -> SessionConfigSnapshot =
        level?.let { { snapshot: SessionConfigSnapshot -> it.presentation.applyTo(snapshot) } } ?: { it }

    /**
     * El snapshot con el que se presenta la lectura. Sobre la página (`asPaged`, G79), la letra del
     * RSVP, la guía central y las palabras por fijación no se usan; y en una sesión del programa el
     * nivel vuelve a poner **después** su guía y sus palabras por fijación, que `asPaged` había dejado
     * en una ([adjustFor]).
     */
    fun presented(
        snapshot: SessionConfigSnapshot,
        guided: Boolean,
        level: LevelDefinition?,
    ): SessionConfigSnapshot = if (guided) adjustFor(level)(snapshot.asPaged()) else snapshot

    /**
     * Si lo cambiado en Ajustes obliga a reabrir la sesión en la misma palabra (G12), que cierra la
     * abierta como incompleta. Se comparan las preferencias de la preparación ([before]) y las de
     * ahora ([now]) **como se presentarían** ([presented]): lo que no cambia lo que se ve no reabre.
     * Sobre una página no cuentan la letra del RSVP, la guía central ni las palabras por fijación
     * (revisión de E); y en una sesión del programa tampoco la guía, que la impone el nivel
     * (`ReaderProgram.lockedByLevel`): cambiarla en Ajustes perdería la medida de la sesión para
     * volver a verla igual.
     */
    @Suppress("LongParameterList") // las dos preferencias, lo que la sesión congeló aparte y cómo se presenta
    fun reopensAfterSettings(
        before: UserPreferences,
        now: UserPreferences,
        lexiconId: String,
        orpAbSeed: Long?,
        guided: Boolean,
        level: LevelDefinition?,
    ): Boolean {
        fun frozen(p: UserPreferences) = presented(SessionConfigSnapshot.of(p, lexiconId, orpAbSeed), guided, level)
        return frozen(before) != frozen(now)
    }
}
