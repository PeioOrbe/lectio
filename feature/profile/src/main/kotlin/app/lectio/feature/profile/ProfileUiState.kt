package app.lectio.feature.profile

import app.lectio.engine.adaptive.LevelDefinition
import java.time.Instant

/*
 * El perfil y los niveles (docs/07 §6, docs/03 §2.8): valores de presentación, para que la pantalla
 * se pueda probar y capturar sin dominio (docs/02 §3.1). La definición de cada nivel entra tal cual
 * porque es una fila de la tabla de docs/07 §6, datos y nada más.
 *
 * **Ningún WPM de resultado.** El perfil guarda `maxWpmEverRecorded`, pero no se enseña: es el WPM
 * real de una sesión y su comprensión es la de *aquella* sesión, no una cifra que quepa al lado
 * (CLAUDE.md, regla 2). Lo único que se enseña de las medidas es la mejor comprensión.
 */

/** Dónde está cada nivel respecto al lector. El vigente manda sobre el resto de estados. */
enum class LevelState {
    LOCKED,
    UNLOCKED,
    COMPLETED,
    CURRENT,
}

/**
 * El criterio del nivel en datos —«para el 4: 3 sesiones con comprensión ≥ 85 %; llevas 1»—: la
 * pantalla lo dice en palabras. `null` en el nivel sin final, que se mantiene y se mide.
 *
 * @property genresNeeded géneros distintos que pide el criterio; 1 es «no se dice».
 * @property transferMissing el nivel pide una prueba de transferencia y no existe hasta la fase 8.
 */
data class Criterion(
    val nextLevel: Int,
    val sessionsNeeded: Int,
    val thresholdPercent: Int,
    val qualifying: Int,
    val genresNeeded: Int,
    val distinctGenres: Int,
    val transferMissing: Boolean,
)

/**
 * La propuesta de bajar (docs/10 §91b) con los números de la regla que la hizo (`DemotionRule`):
 * «las 3 últimas sesiones por debajo del 70 %», dichos desde la regla y no escritos en la cadena.
 * Propone; no obliga.
 */
data class DemotionProposal(
    val toLevel: Int,
    val streak: Int,
    val thresholdPercent: Int,
)

/**
 * Un nivel en la lista.
 *
 * @property selectable se puede pasar a él: está desbloqueado y no es el vigente (docs/10 §90b: no se salta).
 * @property demotion en el vigente, la racha de sesiones por debajo del umbral de la regla: se propone
 *   volver al anterior. `null` si no hay propuesta.
 * @property groupsNote la palanca del nivel son los grupos (niveles 2 y 4), que se aplican en el paso de
 *   grupos de la completa, sin preguntas, mientras la comprensión que cuenta para el nivel se mide en el
 *   texto del nivel, con fijaciones guiadas (docs/07 §6). La pantalla lo dice: «Grupos de 2» y su criterio
 *   de comprensión, juntos, harían creer que el 85 % mide la lectura en grupos.
 */
data class LevelRow(
    val definition: LevelDefinition,
    val state: LevelState,
    val criterion: Criterion?,
    val selectable: Boolean,
    val demotion: DemotionProposal?,
    val groupsNote: Boolean = false,
)

/** La línea base (docs/10 §83b): sin hacer hasta que el corpus revisado la haga posible. */
sealed interface BaselineStatus {
    data object NotDone : BaselineStatus

    /** Medida: el WPM va **con** su comprensión, o con «sin medir» si no la tiene (regla 2). */
    data class Measured(
        val wpm: Int,
        val comprehensionPercent: Int?,
        val at: Instant,
    ) : BaselineStatus
}

/** Los totales del perfil (docs/03 §2.8): sesiones cerradas, minutos, palabras y la mejor comprensión. */
data class ProfileTotals(
    val sessions: Int,
    val minutes: Long,
    val words: Long,
    /** null = ninguna sesión medida todavía. */
    val bestComprehensionPercent: Int?,
)

data class ProfileUiState(
    val loading: Boolean = true,
    val levels: List<LevelRow> = emptyList(),
    val baseline: BaselineStatus = BaselineStatus.NotDone,
    val totals: ProfileTotals? = null,
    /** El perfil entero no se pudo leer: se dice, en lugar de quedarse cargando (docs/07 §8). */
    val failed: Boolean = false,
    /** El nivel al que no se pudo pasar, en un aviso cerrable; `null` sin aviso. */
    val levelChangeFailed: Int? = null,
) {
    val current: LevelRow? get() = levels.firstOrNull { it.state == LevelState.CURRENT }
}

sealed interface ProfileIntent {
    /** Pasar a un nivel desbloqueado (`ChangeCurrentLevel`). */
    data class ChangeLevel(val levelId: Int) : ProfileIntent

    data object DismissNotice : ProfileIntent
}
