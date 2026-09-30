package app.lectio.data.sessions

import app.lectio.core.database.dao.TransferDao
import app.lectio.core.database.entity.TransferTestEntity
import app.lectio.core.model.TransferTestRecord
import app.lectio.domain.TransferRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [TransferRepository] sobre Room (`transfer_test`, v10): traducción entre entidad y registro, con
 * tres cosas que no lo son.
 *
 * **La primera**: [save] **no se traga** la `SQLiteConstraintException` del índice único
 * `(sessionId, stepIndex)`, al contrario que [RoomRetentionRepository.save]. Las dos tablas tienen un
 * índice parecido y el choque no significa lo mismo: una sonda repetida es el mismo hecho escrito dos
 * veces —quien la programa mira antes e inserta después, y esos dos pasos no son atómicos—, mientras
 * que una segunda prueba en el mismo paso sería **un punto de más** en la serie de docs/08 §4.3, y
 * quien la anota está apuntando un resultado que no es de esa lectura. El puerto lo dice así —«falla
 * si ya había una»—, y tragarlo aquí dejaría a quien llama sin la única señal de que su prueba no se
 * guardó. Quien reintente un cierre lo trata como «ya estaba», pero lo decide él, un piso arriba.
 *
 * **La segunda**: [all] se sirve de [TransferDao.allForExport] y no de una consulta propia.
 * [TransferDao.observeAll] **no ordena a propósito** —el eje del gráfico de §4.3 son las sesiones de
 * entrenamiento acumuladas, que no están en esta tabla, y un orden por `probe` o por `id` podría
 * tomarse por cronológico—, así que la lista estable y sin cruce con `session` es justamente la de la
 * exportación. Su nombre habla del volcado; lo que da es «todas, en un orden que no engaña».
 *
 * **La tercera**: [latestOf] hereda el `JOIN session` de su consulta, y con él que una prueba cuya
 * sesión no esté en la base **no exista para ella**: sin la fila de la sesión no hay fecha con la que
 * ordenarse, así que no puede ser «la más reciente» de nada (docs/03 §2.3). Esa misma prueba sí sale
 * en [all] y en [observeAll], y esa asimetría es a propósito: el paquete de investigación no puede
 * perder filas, y la equiparación no puede apoyarse en una prueba sin fecha.
 */
class RoomTransferRepository(private val transfers: TransferDao) : TransferRepository {

    /**
     * Sin `try`: el fallo del índice sube, y es lo que impide contar dos veces la misma lectura; el
     * motivo de que aquí no se trague, en el KDoc de la clase.
     */
    override suspend fun save(test: TransferTestRecord) {
        transfers.insert(test.toEntity())
    }

    override suspend fun of(sessionId: String): List<TransferTestRecord> = transfers.of(sessionId).map {
        it.toRecord()
    }

    override suspend fun latestOf(probe: Int): TransferTestRecord? = transfers.latestOf(probe)?.toRecord()

    override suspend fun all(): List<TransferTestRecord> = transfers.allForExport().map { it.toRecord() }

    override fun observeAll(): Flow<List<TransferTestRecord>> =
        transfers.observeAll().map { list -> list.map { it.toRecord() } }
}

/*
 * Los cuatro campos nulables van tal cual, y es lo único delicado de esta traducción: `matched` nulo
 * es «no había con qué equiparar» y no un veredicto negativo, así que un `?: false` por el camino
 * —aquí, en el CSV o en la pantalla— convertiría la primera prueba de cada número en una
 * equiparación fallida.
 */

internal fun TransferTestRecord.toEntity() = TransferTestEntity(
    id = id,
    sessionId = sessionId,
    stepIndex = stepIndex,
    probe = probe,
    textId = textId,
    segmentId = segmentId,
    referenceSegmentId = referenceSegmentId,
    difficultyDelta = difficultyDelta,
    lengthRatio = lengthRatio,
    matched = matched,
)

internal fun TransferTestEntity.toRecord() = TransferTestRecord(
    id = id,
    sessionId = sessionId,
    stepIndex = stepIndex,
    probe = probe,
    textId = textId,
    segmentId = segmentId,
    referenceSegmentId = referenceSegmentId,
    difficultyDelta = difficultyDelta,
    lengthRatio = lengthRatio,
    matched = matched,
)
