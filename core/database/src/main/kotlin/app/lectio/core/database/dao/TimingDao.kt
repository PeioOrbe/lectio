package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.lectio.core.database.entity.PresentationSampleEntity
import java.time.Instant

/**
 * Las muestras de timing, en `timing.db` ([app.lectio.core.database.TimingDatabase]). Quien las
 * escribe lo hace después de guardar su bloque en `lectio.db` (`RoomSessionRepository.saveBlock`):
 * puede quedar un bloque sin muestras, pero no muestras de un bloque que no exista.
 */
@Dao
interface TimingDao {
    @Insert
    suspend fun insertSamples(samples: List<PresentationSampleEntity>)

    @Query("SELECT * FROM presentation_sample WHERE blockId = :blockId ORDER BY segmentIndex, itemIndex")
    suspend fun samplesOf(blockId: String): List<PresentationSampleEntity>

    /**
     * Poda de docs/10 §29b: las muestras de los bloques cerrados antes de [cutoff] se borran (a los
     * 6 meses); los agregados de `lectio.db` se quedan. Devuelve cuántas filas borró.
     */
    @Query("DELETE FROM presentation_sample WHERE recordedAt < :cutoff")
    suspend fun pruneRecordedBefore(cutoff: Instant): Int

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM presentation_sample ORDER BY blockId, segmentIndex, itemIndex")
    suspend fun allForExport(): List<PresentationSampleEntity>
}
