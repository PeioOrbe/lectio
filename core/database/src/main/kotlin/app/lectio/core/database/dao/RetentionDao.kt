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
 * Lo que decide el diseño de estas consultas es que **una sonda no respondida no es un fallo**
 * (docs/06 §7): nada aquí escribe un cero por una prueba que se saltó, y por eso «pendiente» es
 * `completedAt IS NULL` y no un estado aparte que alguien tendría que mantener.
 */
@Dao
// Trece consultas: las cuatro escrituras, las ocho lecturas que la app necesita y la de la
// exportación. Partir un DAO en dos no parte la tabla, y dejaría las consultas de una misma tabla
// en dos sitios donde buscarlas.
@Suppress("TooManyFunctions")
interface RetentionDao {

    /**
     * Programa una sonda. **ABORT y no REPLACE**: el índice único de `(originSessionId, delayBucket)`
     * rechaza la segunda del mismo par y esta inserción **falla** con `SQLiteConstraintException`,
     * como [AdaptiveDao.insertUpdate]. Si el cierre de la sesión se repite —la app muere entre
     * programar y volver—, `REPLACE` borraría el `completedAt` y el `score` de una sonda que quizá ya
     * se respondió, y la curva perdería un punto medido.
     *
     * **No es idempotente por sí sola**: quien programa mira antes con [probeFor] e inserta solo si no
     * hay nada, y esa pareja mirar-e-insertar **no es atómica**. Lo que garantiza «una sonda por sesión
     * y ventana» es el índice, no la comprobación previa: si dos programaciones se cruzan, la segunda
     * falla aquí, y quien llama tiene que tratar ese fallo como «ya estaba» y no como un error.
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

    /** Todas las de una sesión, de la cita más cercana a la más lejana. */
    @Query("SELECT * FROM retention_probe WHERE originSessionId = :sessionId ORDER BY scheduledFor")
    suspend fun probesOf(sessionId: String): List<RetentionProbeEntity>

    /**
     * Las pendientes cuya cita ya pasó, la más antigua primero: lo que el `Worker` recoge al
     * despertar. Pendiente es sin responder, aunque ya se avisara: avisar no cierra nada.
     *
     * Dónde se ofrecen para responderlas no lo fija ningún documento todavía: la lista de tarjetas del
     * inicio de docs/07 §8 no las incluye, y la pantalla es de esta fase.
     */
    @Query("SELECT * FROM retention_probe WHERE completedAt IS NULL AND scheduledFor <= :now ORDER BY scheduledFor")
    suspend fun due(now: Instant): List<RetentionProbeEntity>

    /**
     * Todas las pendientes, con cita cumplida o no, la más cercana primero: es **lo que repone la
     * cola del sistema** al arrancar (`RescheduleRetention`). La cola no se respalda —la de otro
     * móvil no significa nada en este— y estas filas sí viajan, así que son la fuente de la verdad.
     */
    @Query("SELECT * FROM retention_probe WHERE completedAt IS NULL ORDER BY scheduledFor")
    suspend fun pending(): List<RetentionProbeEntity>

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
     * [score] es nulable a propósito: una sonda que se respondió sin que nada puntuara se cierra
     * **sin** puntuación, y eso es «sin medir» y no un cero (docs/00 P1). Cuándo pasa eso y por qué no
     * lleva identificador de fórmula al lado, en el KDoc de [RetentionProbeEntity.score].
     */
    @Query("UPDATE retention_probe SET completedAt = :at, score = :score WHERE id = :id AND completedAt IS NULL")
    suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ): Int

    /**
     * Los puntos diferidos de la curva de olvido de la tarjeta «Retención» (docs/07 §8.2), el más
     * reciente primero: las sondas **respondidas** de sesiones que entran en el análisis, **hayan
     * medido algo o no**.
     *
     * **No filtra por `score IS NOT NULL`, y esa es la corrección de la fase 7.** Lo hacía, y así una
     * sonda respondida cuyos ítems no puntuaron se caía de la tarjeta por los dos lados: no era un punto
     * de la curva, y tampoco entraba en el recuento de las no respondidas, porque `completedAt` estaba
     * puesto. `score = null` con `completedAt` puesto es un caso real —se respondió y no salió nada que
     * puntuar, ver el KDoc de [RetentionProbeEntity.score]—, es «sin medir» y no un cero, y lo que
     * docs/00 P1 prohíbe es justo que desaparezca sin decirlo. Quien la lee la reparte en dos casos
     * (`RetentionCurvePoint`, en `:domain`), que es lo que impide volver a perderla: aquí, en SQL, no hay
     * tipo con el que obligar a nadie.
     *
     * Devuelve una fila por sonda y no una media por ventana, por dos motivos. El primero es docs/06
     * §7: una sonda de 24 h respondida a las 40 h «se agrupa aparte», y esa decisión es del retraso
     * efectivo —[RetentionProbeEntity.completedAt] menos su cita, más el nominal de la ventana; la
     * derivación entera y el contrato del que depende, en el KDoc de
     * [RetentionProbeEntity.scheduledFor]—, que en SQL no se puede repartir sin meter aquí la tabla de
     * nominales. El segundo es la regla de la casa: los agregados se calculan fuera de SQL. La curva
     * la arma quien la pinta, con estos puntos y con el de la ventana inmediata, que no está en esta
     * tabla. **Y tampoco está en `session.retentionImmediate`**, que es una columna muerta: nadie la
     * escribe. La inmediata es un paso con `delayBucket = MIN_10` y sus respuestas están en `answer`
     * con el `stepIndex` de la lectura por la que preguntan (docs/03 §2.3).
     *
     * El filtro de `excludedFromAnalysis` sigue el criterio de docs/09 G57, que lo escribió para las
     * medias de las estadísticas: el campo significa «esta no entra en las series que se analizan», y
     * si entrara en la curva de olvido no significaría eso.
     */
    @Query(
        """
        SELECT p.* FROM retention_probe AS p
        JOIN session AS s ON s.id = p.originSessionId
        WHERE p.completedAt IS NOT NULL AND s.excludedFromAnalysis = 0
        ORDER BY p.completedAt DESC
        """,
    )
    fun observeCurvePoints(): Flow<List<RetentionProbeEntity>>

    /**
     * Las [limit] sondas **cuya cita ya había llegado a [asOf]**, la más reciente primero, respondidas y
     * sin responder. Es el cimiento del umbral de tres omisiones seguidas de docs/10 §96d y de la
     * tarjeta de retención, que dice cuántas quedaron sin responder.
     *
     * **El filtro por tiempo es la corrección de la fase 7, y sin él la consulta era una trampa.** Antes
     * ordenaba por la cita y no miraba el reloj: las tres sondas que una tarde de lectura acababa de
     * programar —citas de mañana y de la semana que viene, todas con `completedAt` nulo— eran las tres
     * primeras que devolvía, y quien contara omisiones con eso apagaría las pruebas diferidas el mismo
     * día por tres citas que aún no habían llegado. Una cita pendiente no es una omisión.
     *
     * **No es [due]**, la otra consulta con un instante: [due] da lo que se puede responder ahora
     * —vencidas y **sin responder**, de la más antigua a la más nueva— y esto da lo que ya se pidió,
     * respondido o no, de lo más reciente hacia atrás, que es el orden en el que se lee una racha.
     * `completedAt` no aparece en el `WHERE` justamente por eso: las respondidas son las que la rompen.
     *
     * **Ordena por `scheduledFor` y no por `completedAt`**: «seguidas» es el orden en que las sondas se
     * pidieron, no el orden en que se contestaron, y una respondida tarde no reordena a las de después.
     *
     * **[since] acota el recuento** y es lo que hace reversible el apagado de §96d
     * (`UserPreferences.deferredRetentionSkipsCountedFrom`): sin acotar, la racha derivada de las filas
     * viejas seguiría valiendo tres al volver a encender las sondas y se apagarían otra vez en la
     * siguiente. `null` es «desde el principio», el valor de fábrica, y el `:since IS NULL` de aquí es lo
     * que lo admite sin centinela: una fecha inventada no se podría distinguir de una elegida. Compara
     * contra la cita, inclusive, y no contra `notifiedAt`, que es nulo en las que nadie avisó.
     *
     * **Lo que esta consulta no puede decir** es cuál de las filas sin responder es una omisión del
     * lector: una sonda con `notifiedAt` nulo no se saltó, no se pidió. Eso lo reparte quien la lee
     * (`ElapsedProbe`, en `:domain`), que es donde hay un tipo con el que obligar a distinguirlo.
     *
     * **No filtra por `excludedFromAnalysis`**, al contrario que [observeCurvePoints]: una sonda de una
     * sesión excluida del análisis se pidió igual, y si se saltó es una omisión igual. El filtro de G57
     * es de las series que se analizan, y contar omisiones no es analizar el olvido.
     *
     * Va acotada porque ningún uso necesita la tabla entera —el umbral mira tres—; quien sí la necesita
     * es [allForExport]. Quien llama pone un límite positivo: `LIMIT -1` en SQLite son **todas** las
     * filas, y el repositorio lo comprueba antes de llegar aquí.
     */
    @Query(
        """
        SELECT * FROM retention_probe
        WHERE scheduledFor <= :asOf AND (:since IS NULL OR scheduledFor >= :since)
        ORDER BY scheduledFor DESC
        LIMIT :limit
        """,
    )
    suspend fun elapsedProbes(
        asOf: Instant,
        since: Instant?,
        limit: Int,
    ): List<RetentionProbeEntity>

    /**
     * Todas las filas, para la exportación (docs/03 §5). Es la única consulta que no filtra por nada:
     * un paquete de investigación que se dejara filas fuera describiría otro entrenamiento.
     */
    @Query("SELECT * FROM retention_probe ORDER BY scheduledFor")
    suspend fun allForExport(): List<RetentionProbeEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE` y no `REPLACE`**: una fila que
     * vuelve de una copia no es más reciente que la que hay, es más vieja, y los datos del usuario
     * son meses de entrenamiento irreemplazables (CLAUDE.md, regla 3). Lo que ya está se queda.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreProbes(probes: List<RetentionProbeEntity>): List<Long>
}
