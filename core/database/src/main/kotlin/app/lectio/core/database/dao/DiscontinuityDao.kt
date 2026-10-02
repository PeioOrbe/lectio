package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.DeviceDiscontinuityEntity
import kotlinx.coroutines.flow.Flow

/**
 * Las discontinuidades por cambio de dispositivo (docs/10 §25d): marcarlas, leerlas en orden y
 * volverlas a escribir desde una copia.
 *
 * **Ninguna consulta borra ni actualiza**, y es la decisión de fondo: una marca es un hecho fechado y
 * no un estado. §25d dice que el histórico ni se descarta ni se obliga a nada, así que no hay forma de
 * «quitar» una discontinuidad: si el corte ocurrió, la línea del gráfico se queda.
 */
@Dao
interface DiscontinuityDao {
    /**
     * Marca una discontinuidad. **`IGNORE` y no `ABORT`**: la clave primaria es el instante, así que
     * una segunda marca con el mismo instante es el mismo hecho y no un error —y un `ABORT` aquí
     * echaría atrás la transacción de la restauración entera, que es mucho peor que no escribir una
     * fila redundante—. Devuelve el `rowId` escrito, o **-1 si ya había una en ese instante**.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(mark: DeviceDiscontinuityEntity): Long

    /**
     * Todas, de la más antigua a la más reciente: es lo que el panel de docs/07 §8.2 **tendría que**
     * dibujar como líneas verticales sobre las series por tiempo. **Hoy no lo hace**: ninguna pantalla la
     * lee todavía y las series del panel no se cortan; dibujarlas está pendiente. Son un puñado de filas
     * —una por cambio de móvil— y no hace falta acotarlas.
     *
     * Ordena por la clave primaria, así que no necesita índice propio.
     */
    @Query("SELECT * FROM device_discontinuity ORDER BY detectedAt")
    fun observeAll(): Flow<List<DeviceDiscontinuityEntity>>

    /**
     * La más reciente, o null si nunca se restauró nada de otro móvil.
     *
     * La lee `RoomDataImporter` para no marcar dos veces el mismo cambio: si de una restauración no
     * entra ninguna sesión y esta ya apunta a este móvil, no escribe otra.
     *
     * Existe para la otra mitad de §25d, **proponer volver a medir la línea base**: lo que decide si
     * hay que proponerlo es si la última discontinuidad es **posterior** a `user_profile.baselineMeasuredAt`,
     * es decir, si la línea base que hay se midió en el otro dispositivo. Esa comparación no vive aquí
     * —es una regla y va en `:domain`—, y hoy **nadie la hace todavía**.
     */
    @Query("SELECT * FROM device_discontinuity ORDER BY detectedAt DESC LIMIT 1")
    suspend fun latest(): DeviceDiscontinuityEntity?

    /**
     * Todas las filas, para la exportación (docs/03 §5). Como en el resto de las tablas, no filtra por
     * nada: un volcado al que le falten las marcas describiría un historial sin cortes que sí los tuvo.
     */
    @Query("SELECT * FROM device_discontinuity ORDER BY detectedAt")
    suspend fun allForExport(): List<DeviceDiscontinuityEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE`**, como el resto de las tablas que
     * se restauran: lo que ya está se queda (CLAUDE.md, regla 3). Devuelve el `rowId` de cada fila
     * escrita y **-1 por cada una que ya estaba**.
     *
     * Las marcas viajan porque son del historial y no del móvil: la discontinuidad de hace un año
     * sigue siendo verdad después de cambiar de móvil otra vez, y sin ella el gráfico dibujaría un
     * corte menos de los que hubo.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreMarks(marks: List<DeviceDiscontinuityEntity>): List<Long>
}
