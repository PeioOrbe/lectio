package app.lectio.data.strength

import app.lectio.core.database.dao.StrengthDao
import app.lectio.core.model.BodyWeightRecord
import app.lectio.domain.strength.BodyWeightLog
import app.lectio.domain.strength.BodyWeightSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * Los pesos corporales apuntados (`body_weight`, G716): **el único lector de la tabla**, para los dos puertos que la
 * leen. Para la carga de las dominadas ([BodyWeightSource]), todos tal como están al pedirlos; para la pantalla de los
 * discos y el registro ([BodyWeightLog], capa E, G769), al día. Siempre del más reciente al más antiguo, y sin filtrar
 * nada: cuál vale para una sesión lo decide `BodyWeights.validFor`, del motor.
 *
 * **Apuntar uno nunca reescribe otro**: es una inserción **ABORT**, y uno con un id que ya está lanza y no cambia nada.
 * Si el peso está en su rango lo decide quien lo apunta (`RecordBodyWeight`): aquí se escribe lo que llega.
 */
class RoomBodyWeights(private val dao: StrengthDao) :
    BodyWeightSource,
    BodyWeightLog {
    override suspend fun entries(): List<BodyWeightRecord> = observe().first()

    override fun observe(): Flow<List<BodyWeightRecord>> =
        dao.observeBodyWeights().map { rows -> rows.map { it.toRecord() } }

    override suspend fun record(entry: BodyWeightRecord) = dao.insertBodyWeight(entry.toEntity())
}
