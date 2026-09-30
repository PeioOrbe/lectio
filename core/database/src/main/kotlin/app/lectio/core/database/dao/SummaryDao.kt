package app.lectio.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import app.lectio.core.database.entity.TextSummaryEntity
import app.lectio.core.model.SummaryStatus
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * El orden de los niveles dentro de un texto: trozos, capítulos y libro, que es también el orden en que
 * dependen unos de otros —un capítulo se resume desde los resúmenes de sus trozos y el libro desde los
 * de sus capítulos—. Va por los **nombres** de `SummaryLevel` porque Room guarda un enum por su nombre;
 * lo que no sea ni trozo ni capítulo cae al final, con el libro.
 */
private const val LEVEL_RANK = "CASE level WHEN 'CHUNK' THEN 0 WHEN 'CHAPTER' THEN 1 ELSE 2 END"

/** Por texto, por nivel y por orden dentro del nivel: un orden total, porque el índice único es ese trío. */
private const val BY_UNIT = "ORDER BY textId, " + LEVEL_RANK + ", orderIndex"

/**
 * La cola de resúmenes del libro y lo que deja (`text_summary`, v11, docs/10 §145–§148): encolar las
 * unidades, apuntar cada intento y cerrar cada una con su resumen, más el volcado y la restauración.
 *
 * Lo que decide el diseño de estas consultas es que **una fila DONE no se toca**: cada trozo se envía
 * al PC una sola vez (docs/10 §145). Por eso las cuatro escrituras —[markDone], [markAttempt],
 * [markWaiting] y [markBlocked]— actúan **solo sobre filas PENDING** y devuelven cuántas cambiaron, que es
 * 0 si la fila ya estaba cerrada; no hay ningún `@Update`, y las dos inserciones son `IGNORE`. Una fila FAILED
 * tampoco vuelve a PENDING: en la fase 9 no hay ninguna consulta que lo haga.
 *
 * **Ninguna consulta decide el orden de la cola**: [withStatus] da las pendientes y `SummaryQueueOrder`,
 * en `:domain`, elige la siguiente. Los agregados —cuántos trozos faltan, si un capítulo ya se puede
 * encolar— tampoco se calculan aquí: son reglas de `SummaryPlanner` y `ObserveBookGeneration`.
 */
@Dao
@Suppress("TooManyFunctions") // una consulta o escritura por cosa que la cola sabe hacer, cada una con su nombre
interface SummaryDao {

    /**
     * Encola unidades. **`IGNORE`**: una unidad que ya tiene fila —por su id o por su trío (`textId`,
     * `level`, `orderIndex`)— se queda como está, en el estado que esté. Así encolar es idempotente y
     * releer un trozo ya resumido no lo vuelve a poner en la cola.
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, de donde sale cuántas
     * son nuevas sin leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueue(rows: List<TextSummaryEntity>): List<Long>

    /** Las filas de un texto: trozos, capítulos y libro, y dentro de cada nivel por `orderIndex`. */
    @Query("SELECT * FROM text_summary WHERE textId = :textId ORDER BY " + LEVEL_RANK + ", orderIndex")
    suspend fun ofText(textId: String): List<TextSummaryEntity>

    /** [ofText] como `Flow`: lo que mira quien enseña cómo va la generación de las preguntas de un libro. */
    @Query("SELECT * FROM text_summary WHERE textId = :textId ORDER BY " + LEVEL_RANK + ", orderIndex")
    fun observeOfText(textId: String): Flow<List<TextSummaryEntity>>

    /**
     * Las filas en [status], las pendientes por defecto: lo que la pasada de la cola tiene por delante.
     * Salen en un orden estable, por texto y por unidad, pero **no** en el de la cola, que es de
     * `SummaryQueueOrder`: este solo existe para que dos lecturas de la misma tabla den lo mismo.
     */
    @Query("SELECT * FROM text_summary WHERE status = :status " + BY_UNIT)
    suspend fun withStatus(status: SummaryStatus = SummaryStatus.PENDING): List<TextSummaryEntity>

    /** Los textos que tienen alguna fila, sin repetir y ordenados. */
    @Query("SELECT DISTINCT textId FROM text_summary ORDER BY textId")
    suspend fun textIds(): List<String>

    /**
     * Cierra una unidad con lo que devolvió el modelo, **solo si seguía PENDING**. Escribe el resumen,
     * el modelo que contestó, la versión de los prompts y el conjunto de preguntas (null si no quedó
     * ninguna), con [at] como último intento y como cierre; [note] va a `lastError` y dice, en una fila
     * sin preguntas, por qué se descartaron todas. Devuelve las filas cambiadas: 0 si ya estaba DONE o
     * FAILED, y entonces el resumen de antes se queda.
     *
     * [done] y [pending] son parámetros y no literales para que los nombres de los estados salgan del
     * enum y no de una cadena copiada en el SQL. Quien llama no los pasa.
     */
    @Suppress("LongParameterList") // todo lo que cierra la unidad, en una sola sentencia
    @Query(
        """
        UPDATE text_summary
        SET status = :done, summary = :summary, model = :model, promptVersion = :promptVersion,
            questionSetId = :questionSetId, lastError = :note, lastAttemptAt = :at, completedAt = :at
        WHERE id = :id AND status = :pending
        """,
    )
    suspend fun markDone(
        id: String,
        summary: String,
        model: String,
        promptVersion: String,
        questionSetId: String?,
        note: String?,
        at: Instant,
        done: SummaryStatus = SummaryStatus.DONE,
        pending: SummaryStatus = SummaryStatus.PENDING,
    ): Int

    /**
     * Apunta un intento de **contenido** fallido, **solo si la fila seguía PENDING**: [attempts] es el
     * total ya gastado —no un incremento— y [status] es PENDING si queda otro intento o FAILED si no.
     * Devuelve las filas cambiadas, 0 si ya estaba cerrada.
     */
    @Suppress("LongParameterList") // el intento, su resultado y la condición de que la fila siga abierta
    @Query(
        """
        UPDATE text_summary
        SET attempts = :attempts, status = :status, lastError = :error, lastAttemptAt = :at
        WHERE id = :id AND status = :pending
        """,
    )
    suspend fun markAttempt(
        id: String,
        attempts: Int,
        status: SummaryStatus,
        error: String,
        at: Instant,
        pending: SummaryStatus = SummaryStatus.PENDING,
    ): Int

    /**
     * Apunta un intento que falló por algo que no es de la fila —el PC no contestó o contestó con un error,
     * no tiene el modelo o no entiende la petición—, **solo si la fila seguía PENDING**: el motivo y el
     * instante, y **no** `attempts`, porque con el PC apagado los trozos esperan y no caducan. Devuelve las
     * filas cambiadas, 0 si ya estaba cerrada.
     */
    @Query(
        """
        UPDATE text_summary
        SET lastError = :error, lastAttemptAt = :at
        WHERE id = :id AND status = :pending
        """,
    )
    suspend fun markWaiting(
        id: String,
        error: String,
        at: Instant,
        pending: SummaryStatus = SummaryStatus.PENDING,
    ): Int

    /**
     * Apunta por qué una fila **no se ha podido pedir**, sin que haya habido intento —el cuerpo del texto
     * falta tras una restauración—, **solo si seguía PENDING**: el motivo y nada más. Ni `attempts` ni
     * `lastAttemptAt`: no salió nada hacia el PC, y el instante de un intento que no hubo haría pasar esta
     * fila por el último intento del libro. Devuelve las filas cambiadas, 0 si ya estaba cerrada.
     */
    @Query(
        """
        UPDATE text_summary
        SET lastError = :error
        WHERE id = :id AND status = :pending
        """,
    )
    suspend fun markBlocked(
        id: String,
        error: String,
        pending: SummaryStatus = SummaryStatus.PENDING,
    ): Int

    /**
     * Todas las filas, para el volcado `lectio-full.json` (docs/03 §5), en un orden estable: por texto,
     * por nivel y por orden dentro del nivel. No van al paquete de investigación: no son una medida.
     */
    @Query("SELECT * FROM text_summary " + BY_UNIT)
    suspend fun allForExport(): List<TextSummaryEntity>

    /**
     * Inserta desde una copia de seguridad (docs/03 §5). **`IGNORE`**: una fila que vuelve de una copia
     * no es más reciente que la que hay, es más vieja, y una fila DONE que ya está no se pisa con otra
     * versión de sí misma (CLAUDE.md, regla 3).
     *
     * Devuelve el `rowId` de cada fila escrita y **-1 por cada una que ya estaba**, que es de donde
     * sale el recuento de saltadas sin tener que leer la tabla antes.
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun restoreSummaries(rows: List<TextSummaryEntity>): List<Long>
}
