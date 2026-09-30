package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.SummaryLevel
import app.lectio.core.model.SummaryStatus
import java.time.Instant

/**
 * Una unidad del libro —un trozo, un capítulo o el libro entero— que el modelo del PC resume y de la
 * que saca preguntas (docs/10 §145–§148). Nace en la **v11** (fase 9), vacía.
 *
 * **Es a la vez la cola y el resultado.** Una fila [SummaryStatus.PENDING] es trabajo por hacer; la
 * misma fila en [SummaryStatus.DONE] es lo que salió: el resumen, quién lo escribió y el conjunto de
 * preguntas que dejó. No hay una tabla de trabajos aparte que se pudiera desincronizar de la de
 * resultados, y por eso encolar es insertar y terminar es actualizar la misma fila. El orden en que
 * se procesa no vive aquí: lo decide `SummaryQueueOrder`, en `:domain`.
 *
 * **Una fila por unidad, por partida doble.** El [id] es determinista —`"$textId/$level/$orderIndex"`,
 * que construye `SummaryPlanner.idOf`— y además hay un índice **único** sobre (`textId`, `level`,
 * `orderIndex`). Con los dos, encolar y restaurar son idempotentes con un `IGNORE` y sin mirar antes:
 * volver a encolar un trozo que ya está no hace nada, y una copia de seguridad cuyas filas se
 * construyeran con otro formato de id choca igual con el índice en vez de duplicar la unidad.
 *
 * **Tres estados y ningún RUNNING.** Un estado «en curso» lo dejaría colgado un proceso que muere a
 * mitad de una llamada, y habría que inventar cuándo se da por muerto. La exclusión mutua ya la da el
 * nombre único del trabajo de WorkManager (`lectio-book-questions`): una sola pasada procesa la cola
 * a la vez, así que una fila que se está procesando sigue siendo PENDING y, si el proceso muere, la
 * pasada siguiente la retoma sin que nadie tenga que limpiar nada.
 *
 * **Una fila DONE no se reescribe nunca**, porque docs/10 §145 y docs/06 §4 prometen que cada trozo
 * se envía al PC una sola vez. Lo garantizan las consultas y no una bandera: las tres escrituras de
 * `SummaryDao` —`markDone`, `markAttempt` y `markWaiting`— llevan `AND status = :pending`, no hay
 * ningún `@Update` ni ninguna inserción que reemplace, y encolar es `IGNORE`. Releer un trozo no lo
 * reenvía. Una fila [SummaryStatus.FAILED] también es final en la fase 9: la consulta que la devolvía
 * a PENDING se quedó fuera porque ninguna pantalla ofrece reintentar, y una escritura sin quien la use
 * es un camino más por el que reescribir la cola.
 *
 * **Sin claves ajenas**, como el resto de tablas que apuntan a `text`, a `session` o a un conjunto de
 * preguntas: la fila guarda lo que se envió y lo que volvió aunque el texto se quite después, y la
 * restauración puede escribirla sin depender del orden de las demás tablas. Que un texto quitado no
 * se encole más lo decide `SummaryPlanner.isEligible`, no la base.
 *
 * **Va al volcado `lectio-full.json` y no al paquete de investigación** (docs/03 §5): no es una
 * medida, es la salida de un modelo más el estado de una cola, y las preguntas ya viajan en
 * `questions.csv` con su generador. Sin ella en el volcado, una restauración reenviaría al PC todos
 * los trozos ya resumidos.
 */
@Entity(
    tableName = "text_summary",
    indices = [Index(value = ["textId", "level", "orderIndex"], unique = true)],
)
data class TextSummaryEntity(
    /** `"$textId/$level/$orderIndex"`, con el nivel por su nombre (`SummaryPlanner.idOf`). */
    @PrimaryKey val id: String,
    /** El texto al que pertenece la unidad. No es clave ajena; ver el KDoc de la clase. */
    val textId: String,
    /**
     * Trozo, capítulo o libro. Room lo guarda por su **nombre**, y `SummaryDao` ordena con un `CASE`
     * sobre esos nombres (`'CHUNK'`, `'CHAPTER'`): renombrar un valor del enum rompe ese orden.
     */
    val level: SummaryLevel,
    /** El trozo o el capítulo resumido (`text_segment.id`); null en [SummaryLevel.BOOK], el texto entero. */
    val segmentId: String?,
    /** El `orderIndex` del segmento entre los de su tipo; 0 en [SummaryLevel.BOOK], que solo hay uno. */
    val orderIndex: Int,
    /**
     * El `contentHash` del segmento, o el `text.contentHash` en [SummaryLevel.BOOK]. Fija **qué
     * contenido** se resumió, y de él salen las semillas del modelo junto con el nivel, el intento y el
     * índice: así la semilla se reconstruye desde la fila sin columna propia. Es también el
     * `segmentHash` del conjunto de preguntas que deja.
     */
    val segmentHash: String,
    /** PENDING, DONE o FAILED; ver el KDoc de la clase sobre por qué no hay un estado «en curso». */
    val status: SummaryStatus,
    /**
     * Los intentos de **contenido** gastados: JSON roto, resumen vacío o demasiado largo, HTTP 400. Un
     * fallo de transporte —el PC apagado, la conexión rechazada, un timeout, un 5xx— **no** gasta
     * intento: con el PC apagado los trozos esperan y no caducan. El tope (`MAX_ATTEMPTS`) vive en
     * `ProcessSummaryQueue`, en `:domain`.
     */
    val attempts: Int,
    /**
     * El último motivo por el que no salió, o null. En una fila DONE sin preguntas dice por qué se
     * descartaron todas (`"NO_QUESTIONS: KEY_MISMATCH=1, …"`), porque «el modelo contestó y no quedó
     * ninguna pregunta» no es lo mismo que «no llegó a contestar». Cómo se escribe el motivo es cosa
     * de `:domain`: aquí es texto.
     */
    val lastError: String?,
    /** El resumen que escribió el modelo; null hasta DONE. */
    val summary: String?,
    /**
     * El modelo **que contestó**, tal como lo nombra la respuesta del servidor; null hasta DONE. Es la
     * procedencia congelada: el ajuste del modelo puede cambiar después y esta fila sigue diciendo
     * quién la escribió, que es por lo que ese ajuste no va a `SessionConfigSnapshot`.
     */
    val model: String?,
    /** La versión de los prompts con que se escribió (`ollama-p1`); null hasta DONE. */
    val promptVersion: String?,
    /** Cuándo se encoló. La cola atiende primero el texto con la fila pendiente más antigua. */
    val enqueuedAt: Instant,
    /** El último intento, llegara o no al servidor; null si todavía no se intentó nunca. */
    val lastAttemptAt: Instant?,
    /** Cuándo pasó a DONE; null en PENDING y también en FAILED, que no se completó. */
    val completedAt: Instant?,
    /**
     * El conjunto de preguntas que dejó (`question_set.id`, con `generatorId = REMOTE_LLM`); null si no
     * quedó ninguna pregunta utilizable, que en una fila DONE es un resultado y no un error. No es clave
     * ajena.
     */
    val questionSetId: String?,
)
