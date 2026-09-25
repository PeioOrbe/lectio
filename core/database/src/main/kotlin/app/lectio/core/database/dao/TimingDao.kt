package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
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

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSamples(samples: List<PresentationSampleEntity>): List<Long>

    /**
     * Los fragmentos que **ya tienen muestras**, para restaurar sin duplicar.
     *
     * `presentation_sample` tiene clave primaria autogenerada, así que un `IGNORE` no la deduplica:
     * hay que saber qué hay. Y no vale mirar si el fragmento existe en `lectio.db`, porque **son dos
     * ficheros con dos políticas de respaldo**: la copia en la nube se lleva `lectio.db` y deja fuera
     * `timing.db` (docs/03 §5.1), así que tras un cambio de móvil los fragmentos están y las muestras
     * no. Esa es justo la situación para la que existe la exportación.
     */
    @Query("SELECT DISTINCT blockId FROM presentation_sample")
    suspend fun blockIdsWithSamples(): List<String>
}
