package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.RetentionProbeEntity
import app.lectio.core.model.DelayBucket
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Las pruebas de retención diferida (docs/03 §2.5, docs/06 §7): programarlas, avisar, recoger lo que
 * se respondió y dar los puntos diferidos de la curva de olvido.
 *
 * TODO(fase 7, v8): `RetentionProbeEntity` todavía no cuelga de `LectioDatabase`, así que este DAO
 * tampoco, y **Room no ha validado ninguna de estas consultas**. Al registrar la tabla en la v8 hay
 * que compilar esto antes de darlo por bueno: los nombres de columna de `session` que usa la curva
 * (`id` y `excludedFromAnalysis`) y los de la propia tabla están copiados a mano.
 *
 * Lo que decide el diseño de estas consultas es que **una sonda no respondida no es un fallo**
 * (docs/06 §7): nada aquí escribe un cero por una prueba que se saltó, y por eso «pendiente» es
 * `completedAt IS NULL` y no un estado aparte que alguien tendría que mantener.
 */
@Dao
interface RetentionDao {

    /**
     * Programa una sonda. **ABORT y no REPLACE**: el índice único de `(originSessionId, delayBucket)`
     * rechaza la segunda del mismo par y esta inserción **falla** con `SQLiteConstraintException`,
     * como [AdaptiveDao.insertUpdate]. **No es idempotente por sí sola**: quien programa mira antes
     * con [probeFor] e inserta solo si no hay nada. Si el cierre de la sesión se repite —la app muere
     * entre programar y volver—, `REPLACE` borraría el `completedAt` y el `score` de una sonda que
     * quizá ya se respondió, y la curva perdería un punto medido.
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(probe: RetentionProbeEntity)

    @Query("SELECT * FROM retention_probe WHERE id = :id")
    suspend fun get(id: String): RetentionProbeEntity?

    /**
     * La sonda de una sesión en una ventana: hay una como mucho, por el índice único. Es la consulta
     * que ata una respuesta diferida a su sonda —`answer` guarda `sessionId` y `delayBucket`, y su
     * `blockId` va nulo en las diferidas (docs/03 §2.5)— y la que hay que mirar antes de [insert],
     * que falla si el par ya existe.
     */
    @Query("SELECT * FROM retention_probe WHERE originSessionId = :sessionId AND delayBucket = :bucket")
    suspend fun probeFor(
        sessionId: String,
        bucket: DelayBucket,
    ): RetentionProbeEntity?

    /** Todas las de una sesión, de la ventana más cercana a la más lejana: lo que el resumen enseña. */
    @Query("SELECT * FROM retention_probe WHERE originSessionId = :sessionId ORDER BY scheduledFor")
    suspend fun probesOf(sessionId: String): List<RetentionProbeEntity>

    /**
     * Las pendientes cuya cita ya pasó, la más antigua primero: lo que el `Worker` recoge al
     * despertar y lo que la pantalla de inicio ofrece responder. Pendiente es sin responder, aunque
     * ya se avisara: avisar no cierra nada.
     */
    @Query("SELECT * FROM retention_probe WHERE completedAt IS NULL AND scheduledFor <= :now ORDER BY scheduledFor")
    suspend fun due(now: Instant): List<RetentionProbeEntity>

    /**
     * Todas las pendientes, con cita cumplida o no, la más cercana primero. **Sin parámetro de
     * tiempo**, a diferencia de [due]: un `Flow` vive abierto mientras la pantalla lo mire y un
     * `:now` fijado al suscribirse envejecería sin que la consulta se volviera a ejecutar, así que
     * las sondas se harían visibles tarde. Quien lo pinta compara con su reloj.
     */
    @Query("SELECT * FROM retention_probe WHERE completedAt IS NULL ORDER BY scheduledFor")
    fun observePending(): Flow<List<RetentionProbeEntity>>

    /** Deja constancia de que se avisó, solo si no se había avisado ya; devuelve las filas cambiadas. */
    @Query("UPDATE retention_probe SET notifiedAt = :at WHERE id = :id AND notifiedAt IS NULL")
    suspend fun markNotified(
        id: String,
        at: Instant,
    ): Int

    /**
     * Cierra la sonda con lo que salió, **solo si seguía sin responder**: una respuesta no se pisa
     * con otra, porque la segunda ya no mediría retención sino la prueba anterior. Devuelve las filas
     * cambiadas, 0 si alguien se adelantó.
     *
     * [score] es nulable a propósito: una sonda respondida por debajo del suelo de cuatro ítems que
     * puntúen (docs/09 G51) se cierra **sin** puntuación, y eso es «sin medir» y no un cero
     * (docs/00 P1).
     */
    @Query("UPDATE retention_probe SET completedAt = :at, score = :score WHERE id = :id AND completedAt IS NULL")
    suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ): Int

    /**
     * Los puntos diferidos de la curva de olvido de la tarjeta «Retención» (docs/07 §8.2), el más
     * reciente primero: las sondas **medidas** de sesiones que entran en el análisis.
     *
     * Devuelve una fila por sonda y no una media por ventana, por dos motivos. El primero es docs/06
     * §7: una sonda de 24 h respondida a las 40 h «se agrupa aparte», y esa decisión es del retraso
     * efectivo —[RetentionProbeEntity.completedAt] menos su cita, más el nominal de la ventana—, que
     * en SQL no se puede repartir sin meter aquí la tabla de nominales. El segundo es la regla de la
     * casa: los agregados se calculan fuera de SQL. La curva la arma quien la pinta, con estos puntos
     * y con el de la ventana inmediata, que no está en esta tabla (`session.retentionImmediate`).
     *
     * El filtro de `excludedFromAnalysis` es G57: `excludedFromAnalysis` significa «esta no entra en
     * las series que se analizan», y si entrara en la curva el campo no significaría eso.
     */
    @Query(
        """
        SELECT p.* FROM retention_probe AS p
        JOIN session AS s ON s.id = p.originSessionId
        WHERE p.completedAt IS NOT NULL AND p.score IS NOT NULL AND s.excludedFromAnalysis = 0
        ORDER BY p.completedAt DESC
        """,
    )
    fun observeCurvePoints(): Flow<List<RetentionProbeEntity>>
}
