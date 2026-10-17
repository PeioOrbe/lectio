package app.lectio.domain.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.engine.strength.SessionLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * El registro de una sesión de fuerza, para su pantalla (fase 12, capa E, G767; docs/07 §11): lo arma el motor
 * ([SessionLog.of]) con la sesión, sus series, sus reps, sus dudas y **todos** los pesos corporales apuntados, de los
 * que él elige el vigente. Se vuelve a emitir cuando cambia lo que lee: el registro enseña la corrección de una serie
 * en cuanto se guarda.
 *
 * Si el motor **no puede** armarlo con lo que hay escrito —dos series que se solapan, o un orden que no es el de su
 * inicio, que él rechaza—, se dice [SessionLogState.Unreadable] en vez de romper la pantalla, y la emisión siguiente,
 * tras una corrección, vuelve a intentarlo: una pantalla que se cierra sola cada vez que se abre no deja ver nada, y
 * decir «esa sesión no está» sería falso.
 */
class ObserveSessionLog(
    private val history: StrengthHistory,
    private val bodyWeights: BodyWeightLog,
) {
    operator fun invoke(sessionId: String): Flow<SessionLogState> =
        combine(history.observeSession(sessionId), bodyWeights.observe()) { detail, weights ->
            if (detail == null) SessionLogState.NotFound else stateOf(detail, weights)
        }

    private fun stateOf(
        detail: SessionDetail,
        weights: List<BodyWeightRecord>,
    ): SessionLogState = try {
        SessionLogState.Ready(SessionLog.of(detail.records, detail.doubts, weights))
    } catch (rejected: IllegalArgumentException) {
        SessionLogState.Unreadable(reason = rejected.message.orEmpty())
    }
}

/** Lo que hay del registro de una sesión ([ObserveSessionLog]). */
sealed interface SessionLogState {
    data class Ready(val log: SessionLog) : SessionLogState

    /** No hay ninguna sesión con ese id. */
    data object NotFound : SessionLogState

    /**
     * La sesión está, y el motor no puede armar su registro con lo escrito. [reason] es para el registro de fallos,
     * nunca para la pantalla.
     */
    data class Unreadable(val reason: String) : SessionLogState
}
