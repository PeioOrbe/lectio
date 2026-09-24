package app.lectio.feature.drills.warmup

import app.lectio.engine.drills.warmup.WarmupScript

/**
 * El calentamiento visual (docs/07 §7.1 bloque 1, docs/10 §120 b+d y §121d): antes, su texto de higiene
 * visual con «Empezar» y «Saltar»; durante, el guion del motor ([WarmupScript]); al terminar, hecho.
 */
sealed interface WarmupUiState {
    val minutes: Int
    val inSession: Boolean

    data class Ready(
        override val minutes: Int,
        override val inSession: Boolean,
    ) : WarmupUiState

    /**
     * En marcha. [paused] mientras la app está en segundo plano: el calentamiento no mide nada, así que
     * sigue donde estaba al volver. [frozenAtNanos] fija el instante que se dibuja, sin bucle, para las
     * capturas.
     */
    data class Running(
        override val minutes: Int,
        override val inSession: Boolean,
        val script: WarmupScript,
        val paused: Boolean = false,
        val frozenAtNanos: Long? = null,
    ) : WarmupUiState

    data class Finished(
        override val minutes: Int,
        override val inSession: Boolean,
    ) : WarmupUiState

    /** No se pudo anotar el paso en la sesión: se dice, y se puede reintentar. */
    data class SaveFailed(
        override val minutes: Int,
        override val inSession: Boolean,
        val skipped: Boolean,
        /** Lo que midió el guion, para que reintentar guarde lo mismo; null si se saltó. */
        val elapsedNanos: Long? = null,
    ) : WarmupUiState
}

sealed interface WarmupIntent {
    data object Start : WarmupIntent

    data object Skip : WarmupIntent

    /**
     * El guion llegó al final, en [elapsedNanos] de reloj de fotogramas (sin lo pasado en segundo
     * plano): es lo que el paso guarda como tiempo activo, medido y no nominal. Los minutos del guion
     * son lo que se pidió; esto es lo que duró.
     */
    data class Completed(val elapsedNanos: Long) : WarmupIntent

    data object WentToBackground : WarmupIntent

    data object CameToForeground : WarmupIntent

    data object Retry : WarmupIntent

    data object Done : WarmupIntent
}

sealed interface WarmupEvent {
    data object Exit : WarmupEvent

    data class StepDone(val sessionId: String) : WarmupEvent
}
