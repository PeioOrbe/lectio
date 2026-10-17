package app.lectio.data.strength

import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.model.BodyWeightRecord
import app.lectio.domain.strength.BodyWeightSource
import kotlinx.coroutines.flow.first

/**
 * Los pesos corporales apuntados (`body_weight`, G716) para la carga de las dominadas: todos, tal como están en la base
 * al pedirlos, del más reciente al más antiguo. Cuál vale para una sesión lo decide `BodyWeights.validFor`, del motor;
 * aquí no se filtra nada.
 */
class RoomBodyWeights(private val dao: StrengthDao) : BodyWeightSource {
    override suspend fun entries(): List<BodyWeightRecord> = dao.observeBodyWeights().first().map { it.toRecord() }
}
