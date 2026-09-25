package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import app.lectio.core.database.entity.DrillResultEntity
import app.lectio.core.database.entity.DrillTrialEntity
import app.lectio.core.database.entity.SessionBlockEntity
import app.lectio.core.database.entity.SessionStepEntity
import app.lectio.core.model.DrillType
import app.lectio.core.model.StepStatus
import kotlinx.coroutines.flow.Flow

/**
 * Los ejercicios independientes del texto (v7, docs/04 §8.1). Una pasada se escribe
 * entera al terminar ([saveRun]) y no se toca después: es el registro de lo que se midió.
 */
@Suppress("TooManyFunctions") // un DAO por agregado: la pasada, sus ensayos y lo que toca de su sesión
@Dao
interface DrillDao {
    @Insert
    suspend fun insertResult(result: DrillResultEntity)

    @Insert
    suspend fun insertTrials(trials: List<DrillTrialEntity>)

    @Insert
    suspend fun insertBlock(block: SessionBlockEntity)

    @Query("SELECT * FROM session_step WHERE sessionId = :sessionId AND stepIndex = :stepIndex")
    suspend fun step(
        sessionId: String,
        stepIndex: Int,
    ): SessionStepEntity?

    @Update
    suspend fun updateStep(step: SessionStepEntity): Int

    /**
     * Una pasada entera, o nada: el resultado, sus ensayos y, si es un paso de una sesión, su
     * fragmento y el paso al día. Devuelve false sin escribir nada si el paso ya no está pendiente
     * —guardar dos veces la misma pasada dejaría dos resultados de un solo ejercicio— y falla si el
     * paso no existe. [block] y [step] van juntos o ninguno: quien llama lo comprueba.
     */
    @Transaction
    suspend fun saveRun(
        result: DrillResultEntity,
        trials: List<DrillTrialEntity>,
        block: SessionBlockEntity?,
        step: SessionStepEntity?,
    ): Boolean {
        if (step != null) {
            val stored = step(step.sessionId, step.stepIndex)
                ?: error("el paso ${step.stepIndex} de ${step.sessionId} no existe")
            if (stored.status != StepStatus.PENDING) return false
        }
        insertResult(result)
        insertTrials(trials)
        block?.let { insertBlock(it) }
        step?.let { check(updateStep(it) == 1) }
        return true
    }

    @Query("SELECT * FROM drill_result WHERE id = :id")
    suspend fun get(id: String): DrillResultEntity?

    /** El historial de un ejercicio, del más antiguo al más reciente: la serie que se dibuja. */
    @Query("SELECT * FROM drill_result WHERE drillType = :type ORDER BY completedAt, id")
    suspend fun historyOf(type: DrillType): List<DrillResultEntity>

    /** [historyOf], al día. */
    @Query("SELECT * FROM drill_result WHERE drillType = :type ORDER BY completedAt, id")
    fun observeHistoryOf(type: DrillType): Flow<List<DrillResultEntity>>

    /** Los ejercicios de una sesión con plan, en el orden en que se terminaron. */
    @Query("SELECT * FROM drill_result WHERE sessionId = :sessionId ORDER BY completedAt, id")
    suspend fun resultsOfSession(sessionId: String): List<DrillResultEntity>

    @Query("SELECT * FROM drill_trial WHERE drillResultId = :resultId ORDER BY trialIndex")
    suspend fun trialsOf(resultId: String): List<DrillTrialEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM drill_result ORDER BY startedAt")
    suspend fun allForExport(): List<DrillResultEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM drill_trial ORDER BY drillResultId, trialIndex")
    suspend fun allTrialsForExport(): List<DrillTrialEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreResults(results: List<DrillResultEntity>): List<Long>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreTrials(trials: List<DrillTrialEntity>): List<Long>
}
