@file:UseSerializers(InstantSerializer::class)

package app.lectio.core.model

import java.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers

/*
 * Los tipos de la cola del modelo del PC (fase 9, docs/10 §145–§148): una fila por unidad de un
 * libro —trozo, capítulo o libro entero— que es **a la vez la cola y el resultado**. Son el espejo en
 * Kotlin puro de `text_summary` (v11): `:domain`, el trabajador y el volcado de docs/03 §5 hablan de
 * esto y no de Room.
 *
 * Lo que manda aquí es la promesa de docs/10 §145 y docs/06 §4: **un trozo se envía una sola vez**.
 * Por eso el id es determinista y la tabla tiene un índice único (texto, nivel, orden): encolar y
 * restaurar son idempotentes con un `IGNORE`, sin mirar antes. Y por eso una fila [SummaryStatus.DONE]
 * no se reescribe nunca: releer un trozo no lo reenvía.
 *
 * Como el resto de enumeraciones del módulo, las de este fichero se guardan por su nombre en la base,
 * en el volcado y en el paquete de investigación: renombrar una constante invalida los datos
 * históricos, así que se añade al final y no se reordena.
 */

/**
 * De qué unidad de un libro es un resumen, o una pregunta del cuestionario del libro. Es la misma
 * enumeración en las dos tablas —`text_summary.level` y `book_quiz_item.level`—, porque una pregunta
 * del libro es del nivel del resumen que la produjo, y dos enumeraciones iguales se separan sin que
 * nadie lo note.
 *
 * El orden de las constantes es el de la cola (docs/10 §148b): un capítulo solo se resume con sus
 * trozos ya terminados y el libro con sus capítulos, así que dentro de un texto van primero los trozos.
 * Ese orden no es un dato que se guarde —las filas llevan el nombre—; lo aplican `SummaryQueueOrder` y
 * las consultas del DAO, cada una con su rango explícito.
 */
enum class SummaryLevel {
    /**
     * Un trozo de lectura (`SegmentKind.CHUNK`). Es la única unidad a la que se envía **texto**: el
     * cuerpo del trozo y los resúmenes de los anteriores de su capítulo, nunca el libro (docs/10 §148b).
     */
    CHUNK,

    /**
     * Un capítulo (`SegmentKind.CHAPTER`), resumido **solo desde los resúmenes** de sus trozos. Existe
     * con dos capítulos o más: con uno, el capítulo y el libro son lo mismo y las preguntas saldrían
     * repetidas.
     */
    CHAPTER,

    /**
     * El libro entero, resumido desde los resúmenes de sus capítulos, o de sus trozos si no hay nivel
     * de capítulo. Existe con dos unidades o más: un texto de un solo trozo solo tiene preguntas de
     * trozo.
     */
    BOOK,
}

/**
 * En qué punto de la cola está una fila. Tres estados y **ninguno «en curso»**, a propósito: un proceso
 * que muere a mitad de una llamada no deja filas colgadas que alguien tenga que liberar, y la exclusión
 * mutua ya la da el nombre único del trabajo de WorkManager.
 */
enum class SummaryStatus {
    /**
     * Encolada y sin terminar. Sigue aquí mientras el PC no conteste —apagado, fuera de la red, un
     * tiempo agotado o un 5xx—, porque un fallo de **transporte** no gasta intento: con el PC apagado,
     * los trozos esperan y no caducan.
     */
    PENDING,

    /**
     * Terminada, con su resumen, y **inmutable**: nada la vuelve a enviar. Puede haber terminado sin
     * ninguna pregunta utilizable, y entonces `lastError` dice por qué se descartaron.
     */
    DONE,

    /**
     * Abandonada: se gastaron los intentos de **contenido** que admite la cola
     * (`ProcessSummaryQueue.MAX_ATTEMPTS`) —JSON roto, resumen vacío, un 400—, o el trozo no cabe en el
     * contexto del modelo. Un capítulo con un trozo así se resume con los que sí terminaron.
     */
    FAILED,
}

/**
 * Una fila de `text_summary`: una unidad de un libro en la cola del modelo del PC, y lo que dejó.
 *
 * No va a `SessionConfigSnapshot` ni depende de ningún ajuste leído después: la procedencia queda
 * congelada **en la propia fila** ([model] y [promptVersion]), que es lo que hace falta para saber dos
 * años después quién escribió un resumen y con qué plantilla.
 *
 * `null` en [summary], [model], [promptVersion] y [completedAt] significa «todavía no ha terminado» y
 * nada más: una fila [SummaryStatus.FAILED] los conserva a `null` porque no hubo ningún resumen, no
 * porque se perdiera.
 */
@Serializable
data class TextSummaryRecord(
    /**
     * `"$textId/$level/$orderIndex"` (`SummaryPlanner.idOf`). Determinista para que la misma unidad
     * tenga siempre la misma clave y encolarla dos veces no cree dos filas.
     */
    val id: String,
    val textId: String,
    val level: SummaryLevel,
    /** El trozo o el capítulo; `null` en [SummaryLevel.BOOK], que no es ningún segmento. */
    val segmentId: String?,
    /** El `orderIndex` del segmento entre los de su tipo; 0 en [SummaryLevel.BOOK]. */
    val orderIndex: Int,
    /**
     * El `contentHash` del segmento, y el de `text` en [SummaryLevel.BOOK]. Es la semilla del muestreo y
     * del barajado de la verificación (junto con el nivel y el intento), así que la aleatoriedad se
     * reconstruye desde la fila sin una columna más.
     */
    val segmentHash: String,
    val status: SummaryStatus,
    /**
     * Intentos de **contenido** gastados. El transporte no cuenta: un PC apagado no es una respuesta
     * mala, y contarlo dejaría en FAILED un trozo que el modelo nunca llegó a ver.
     */
    val attempts: Int,
    /**
     * El último motivo de un intento que no terminó, o, en una fila [SummaryStatus.DONE] sin preguntas,
     * por qué se descartaron todas (`"NO_QUESTIONS: KEY_MISMATCH=1, ..."`). `null` = nada que contar.
     */
    val lastError: String?,
    /** El resumen que escribió el modelo; `null` hasta [SummaryStatus.DONE]. */
    val summary: String?,
    /** El modelo que contestó, tal como lo nombra la respuesta del servidor; `null` hasta DONE. */
    val model: String?,
    /** La versión de la plantilla del prompt (`"ollama-p1"`); `null` hasta DONE. */
    val promptVersion: String?,
    val enqueuedAt: Instant,
    /** El último intento, llegara o no al servidor; `null` si todavía no se ha intentado. */
    val lastAttemptAt: Instant?,
    val completedAt: Instant?,
    /** El conjunto de preguntas que dejó; `null` si no quedó ninguna pregunta utilizable o no terminó. */
    val questionSetId: String?,
)
