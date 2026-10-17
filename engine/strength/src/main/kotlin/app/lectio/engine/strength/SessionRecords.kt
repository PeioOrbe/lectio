package app.lectio.engine.strength

import app.lectio.core.model.StrengthRepRecord
import app.lectio.core.model.StrengthSessionRecord
import app.lectio.core.model.StrengthSetRecord

/**
 * Una sesión de fuerza con lo suyo (G766): sus series y las reps de esas series, tal como las guarda `strength.db`. Es
 * la entrada del panel ([StrengthPanel]) y del registro de una sesión ([SessionLog]).
 *
 * El constructor rechaza una serie de otra sesión y una rep de una serie que no está, como el resto del motor: lo de
 * otra sesión no dice nada de esta, y mezclarlo daría totales que no son de nadie. Las dudas no van aquí: solo las lee
 * el registro, que las recibe aparte.
 */
data class SessionRecords(
    val session: StrengthSessionRecord,
    val sets: List<StrengthSetRecord>,
    val reps: List<StrengthRepRecord>,
) {
    init {
        require(sets.all { it.sessionId == session.id }) { "las series de otra sesión no son de ${session.id}" }
        val setIds = sets.mapTo(HashSet()) { it.id }
        require(reps.all { it.setId in setIds }) { "unas reps de una serie que no está no son de ${session.id}" }
    }
}
