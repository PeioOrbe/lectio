package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import app.lectio.core.database.entity.ExperimentRunEntity
import app.lectio.core.database.entity.ExperimentSlotEntity
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Los trozos que un experimento **en curso** tiene reservados: los de sus plazas **sin leer**
 * (`sessionId IS NULL`) mientras el experimento siga abierto (`endedAt IS NULL`). Ni uno más, y los dos
 * filtros son por lo mismo: la plaza ya cumplida no reserva nada —su trozo está leído y el plan de
 * entrenamiento lo descarta igual—, y un experimento cerrado que dejó plazas sin cumplir no puede
 * reservar sus textos para siempre.
 *
 * `DISTINCT` porque el índice único `(runId, segmentId)` solo impide el trozo repetido **dentro** de un
 * experimento: que no haya dos en curso lo garantiza [ExperimentDao.preregister], y la restauración de
 * una copia no pasa por ella. Ordenado por el trozo para que la lista no baile entre dos llamadas.
 */
private const val RESERVED_SEGMENT_IDS =
    "SELECT DISTINCT s.segmentId FROM experiment_slot AS s " +
        "JOIN experiment_run AS r ON r.id = s.runId " +
        "WHERE s.sessionId IS NULL AND r.endedAt IS NULL ORDER BY s.segmentId"

/**
 * Los experimentos preregistrados y sus plazas (docs/03 §2.9, docs/08 §2 y §3): preregistrar, repartir
 * las sesiones, cerrar y volcar.
 *
 * **Lo que decide el diseño de estas consultas es el bloqueo del preregistro** (docs/10 §129a): aquí no
 * hay **ningún `@Update` y ningún `@Insert(REPLACE)`**, y las dos únicas sentencias `UPDATE` sobre
 * `experiment_run` tocan `endedAt` ([finish]) y `conclusion` ([setConclusion]). Ninguna consulta escribe
 * `hypothesis`, `pred_*`, `design`, `arms`, `textAssignmentSeed`, `genre`, `targetWpm`,
 * `chunkWordsPerFixation`, `deviceModel`, `plannedSessionsPerArm` ni `startedAt`. Eso **es** el bloqueo:
 * no un candado que se echa al empezar, sino que no existe el camino por el que reescribir lo
 * preregistrado. Añadir aquí un `@Update` de la fila entera lo abriría de golpe, y no habría nada que
 * avisara.
 *
 * La otra decisión de fondo es que **hay un experimento en curso como máximo**, y no la puede garantizar
 * el esquema —Room no declara índices parciales—: la garantiza [preregister] mirando [runsInProgress]
 * dentro de su transacción, en un solo sitio.
 */
@Dao
// Diecisiete consultas: las dos tablas del agregado —el experimento y sus plazas— se preregistran en
// una transacción, así que van en un DAO. Partirlo no partiría el agregado y dejaría las consultas de
// una misma escritura en dos sitios donde buscarlas.
@Suppress("TooManyFunctions")
interface ExperimentDao {

    /**
     * Preregistra un experimento con **todas** sus plazas, o no escribe nada (docs/08 §2). Devuelve
     * false, sin tocar la base, si ya había un experimento en curso; true si quedó escrito.
     *
     * **Lo de «o nada» no es cosmético.** Las plazas son el reparto entero —el contrapeso ABBA y el
     * emparejamiento de textos de docs/08 §3.1—, y un experimento con la mitad de sus plazas no es un
     * experimento a medio escribir: es un contrapeso distinto del que se preregistró. Si la app muere
     * entre las dos escrituras, la transacción las echa atrás y el preregistro se vuelve a hacer igual
     * desde la semilla.
     *
     * **Por qué el «uno en curso» se comprueba aquí y no en quien llama:** mirar antes e insertar
     * después no es atómico, y dentro de la transacción sí. Dos experimentos abiertos a la vez
     * intercalarían sus condiciones —una sesión del brazo de uno entre dos del otro— y arruinarían los
     * dos, sin que ninguna fila dijera que pasó.
     *
     * Un [run] cuyo `id` ya exista **no** devuelve false: [insertRun] es `ABORT` y la inserción falla
     * con `SQLiteConstraintException`, que es lo que protege la fila original. El false es solo para «hay
     * otro en curso».
     */
    @Transaction
    suspend fun preregister(
        run: ExperimentRunEntity,
        slots: List<ExperimentSlotEntity>,
    ): Boolean {
        if (runsInProgress() > 0) return false
        insertRun(run)
        insertSlots(slots)
        return true
    }

    /**
     * **ABORT y no REPLACE**, que es la mitad del bloqueo del preregistro: un experimento con este `id`
     * ya escrito hace fallar la inserción y la fila original se queda con su hipótesis y su predicción.
     * Con `REPLACE` una segunda llamada —la pantalla que se vuelve a abrir, un caso de uso que se
     * reintenta— las sustituiría en silencio, y un preregistro que se puede sustituir no es un
     * preregistro.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertRun(run: ExperimentRunEntity)

    /**
     * **ABORT**: una plaza repetida —por `id`, o por `(runId, sessionIndex)` o `(runId, segmentId)`, sus
     * dos índices únicos— hace fallar la inserción entera, y con ella la transacción de [preregister].
     * Un reparto con un trozo dos veces no es un reparto con un error pequeño: la segunda lectura de ese
     * trozo sería una relectura.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertSlots(slots: List<ExperimentSlotEntity>)

    /**
     * Cuántos experimentos hay abiertos. Es lo que mira [preregister] dentro de su transacción, y el
     * único sitio donde se decide que no puede haber dos.
     */
    @Query("SELECT COUNT(*) FROM experiment_run WHERE endedAt IS NULL")
    suspend fun runsInProgress(): Int

    @Query("SELECT * FROM experiment_run WHERE id = :id")
    suspend fun run(id: String): ExperimentRunEntity?

    /** Todos, el más reciente primero: la lista de experimentos, al día. */
    @Query("SELECT * FROM experiment_run ORDER BY startedAt DESC")
    fun observeRuns(): Flow<List<ExperimentRunEntity>>

    /**
     * El experimento abierto, o null si no hay ninguno: de él salen la plaza siguiente ([nextSlot]) y
     * los trozos reservados. El `LIMIT 1` no elige entre varios —[preregister] impide que haya dos—:
     * está para que una base que llegara con dos, restaurada de una copia, devuelva el más antiguo y no
     * uno cualquiera.
     */
    @Query("SELECT * FROM experiment_run WHERE endedAt IS NULL ORDER BY startedAt LIMIT 1")
    suspend fun runInProgress(): ExperimentRunEntity?

    /** Las plazas de un experimento, en el orden del contrapeso: es el plan tal como se preregistró. */
    @Query("SELECT * FROM experiment_slot WHERE runId = :runId ORDER BY sessionIndex")
    suspend fun slotsOf(runId: String): List<ExperimentSlotEntity>

    /**
     * La primera plaza sin cumplir, en el orden del contrapeso: la sesión que toca ahora. El orden es lo
     * que hace que sea ABBA y no una bolsa de sesiones, así que va por [ExperimentSlotEntity.sessionIndex]
     * y nunca por lo que quede libre.
     */
    @Query(
        "SELECT * FROM experiment_slot WHERE runId = :runId AND sessionId IS NULL " +
            "ORDER BY sessionIndex LIMIT 1",
    )
    suspend fun nextSlot(runId: String): ExperimentSlotEntity?

    /**
     * Cumple una plaza con la sesión que la leyó; devuelve las filas tocadas, **0 si ya estaba
     * cumplida**, que es como quien llama distingue «hecho» de «ya estaba».
     *
     * El `AND sessionId IS NULL` **no reasigna**: repetir el cierre de una sesión —la app muere entre
     * guardar y volver— no mueve la plaza a otra sesión ni corre el contrapeso. Y el índice único de
     * `sessionId` impide lo simétrico: una misma sesión no puede cumplir dos plazas, así que no puede
     * contar en los dos brazos; intentarlo falla con `SQLiteConstraintException` y no devuelve 0.
     */
    @Query("UPDATE experiment_slot SET sessionId = :sessionId WHERE id = :slotId AND sessionId IS NULL")
    suspend fun linkSession(
        slotId: String,
        sessionId: String,
    ): Int

    /**
     * Los trozos que los experimentos en curso tienen reservados, sin repetir y en orden: lo que el plan
     * de entrenamiento **no puede gastar** (docs/08 §4.2 y docs/06 §1 piden material nunca usado, y un
     * trozo leído antes ya no lo es). El detalle de los dos filtros, en el KDoc de [RESERVED_SEGMENT_IDS].
     */
    @Query(RESERVED_SEGMENT_IDS)
    suspend fun reservedSegmentIds(): List<String>

    /**
     * Cierra un experimento, **solo si seguía abierto**; devuelve las filas tocadas, 0 si ya estaba
     * cerrado. El `AND endedAt IS NULL` es lo que impide refecharlo: reabrir un experimento para
     * añadirle sesiones, o correrle el final, sería decidir dónde para mirando los datos, que es lo que
     * el preregistro existe para impedir (docs/08 §2). Sin parada anticipada tampoco hay nada que
     * decidir: son 12 sesiones por brazo (docs/10 §130b).
     */
    @Query("UPDATE experiment_run SET endedAt = :endedAt WHERE id = :id AND endedAt IS NULL")
    suspend fun finish(
        id: String,
        endedAt: Instant,
    ): Int

    /**
     * Escribe la conclusión del usuario, **y sí la reescribe**: es la única sentencia de esta tabla sin
     * una condición que la frene, y tiene motivo. La conclusión es una **interpretación** y no una
     * medida (docs/10 §132b: la app pone los números y no declara ganador), así que cambiar de opinión
     * sobre lo que significan unos datos es legítimo. Cambiar la predicción después de verlos, no, y por
     * eso no hay ninguna consulta que la toque.
     *
     * Devuelve las filas cambiadas: 0 si el experimento no existe. No exige que esté cerrado: escribir
     * la conclusión a mitad no adelanta ningún resultado, porque el informe se recalcula desde las
     * sesiones.
     */
    @Query("UPDATE experiment_run SET conclusion = :text WHERE id = :id")
    suspend fun setConclusion(
        id: String,
        text: String,
    ): Int

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es una de las consultas que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento. Y aquí pesa
     * el doble: un experimento que no viaje en el volcado se queda sin su preregistro, que es lo único
     * que distingue una predicción de un comentario escrito después.
     */
    @Query("SELECT * FROM experiment_run ORDER BY startedAt")
    suspend fun allRunsForExport(): List<ExperimentRunEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento. Van en el
     * orden del contrapeso, que es el que hace legible el reparto.
     */
    @Query("SELECT * FROM experiment_slot ORDER BY runId, sessionIndex")
    suspend fun allSlotsForExport(): List<ExperimentSlotEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda, y con
     * ello la hipótesis y la predicción de este móvil: restaurar no es una vía por la que reescribir un
     * preregistro.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreRuns(runs: List<ExperimentRunEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     *
     * Una plaza no entra sin su experimento: la clave ajena la rechaza. Quien restaura las escribe
     * después de [restoreRuns], como el resto de lo que cuelga de algo.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSlots(slots: List<ExperimentSlotEntity>): List<Long>
}
