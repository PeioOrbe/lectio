package app.lectio.data.sessions

import app.lectio.core.database.dao.SummaryDao
import app.lectio.core.database.entity.TextSummaryEntity
import app.lectio.core.model.SummaryStatus
import app.lectio.core.model.TextSummaryRecord
import app.lectio.domain.SummaryRepository
import java.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * [SummaryRepository] sobre Room (`text_summary`, v11, docs/10 §145–§148): una traducción, sin criterio
 * propio salvo tres cosas, y las tres son de forma.
 *
 * **La primera**: [enqueue] cuenta las filas nuevas con lo que devuelve el `IGNORE` —el `rowId` de cada
 * una escrita y -1 por cada una que ya estaba, por su id o por su trío (texto, nivel, orden)—, sin leer
 * la tabla antes. Mirar-antes e insertar-después no sería atómico, y la cuenta podría decir «nueva» de
 * una unidad que otra llamada acababa de encolar.
 *
 * **La segunda**: las cuatro escrituras devuelven `filas == 1`, y `false` significa que la fila **ya estaba
 * cerrada** —DONE o FAILED— o que no existe. No se traga ninguna excepción: que una fila cerrada no se
 * toque lo garantiza el `AND status = :pending` de cada consulta de `SummaryDao`, no un `try` aquí.
 *
 * **La tercera**: [markAttempt] recibe `failed` y no un estado. La consulta del DAO admite cualquiera,
 * y con un estado en el puerto una pasada podría cerrar como DONE una fila **sin resumen**, que
 * `SummaryPlanner` contaría como terminada al decidir si su capítulo ya se puede encolar. Con el booleano
 * solo caben las dos salidas de un intento de contenido: seguir PENDING o quedar FAILED, que es final en
 * la fase 9.
 *
 * Los traductores de abajo son **la única copia**: los usan también el volcado y la restauración de
 * docs/03 §5 (`RoomDataExporter` y `RoomDataImporter`), porque una segunda copia en otro fichero es la
 * forma más segura de que las dos se separen sin que nadie lo note.
 *
 * No lleva `@Inject`: lo provee `SummaryModule`, como el resto de repositorios de este módulo.
 */
class RoomSummaryRepository(private val summaries: SummaryDao) : SummaryRepository {

    override suspend fun enqueue(rows: List<TextSummaryRecord>): Int =
        summaries.enqueue(rows.map { it.toEntity() }).count { it != SKIPPED_ROW }

    override suspend fun ofText(textId: String): List<TextSummaryRecord> = summaries.ofText(textId).map {
        it.toRecord()
    }

    override fun observeOfText(textId: String): Flow<List<TextSummaryRecord>> =
        summaries.observeOfText(textId).map { list -> list.map { it.toRecord() } }

    /**
     * El estado va escrito y no se deja al valor por defecto de `withStatus`: lo que la pasada tiene por
     * delante no puede cambiar porque alguien cambie un argumento por defecto en otro módulo.
     */
    override suspend fun pending(): List<TextSummaryRecord> =
        summaries.withStatus(SummaryStatus.PENDING).map { it.toRecord() }

    override suspend fun textIds(): List<String> = summaries.textIds()

    @Suppress("LongParameterList") // la firma del puerto: todo lo que cierra la unidad, en una escritura
    override suspend fun markDone(
        id: String,
        summary: String,
        model: String,
        promptVersion: String,
        questionSetId: String?,
        note: String?,
        at: Instant,
    ): Boolean = summaries.markDone(
        id = id,
        summary = summary,
        model = model,
        promptVersion = promptVersion,
        questionSetId = questionSetId,
        note = note,
        at = at,
    ) == 1

    override suspend fun markAttempt(
        id: String,
        attempts: Int,
        failed: Boolean,
        error: String,
        at: Instant,
    ): Boolean = summaries.markAttempt(
        id = id,
        attempts = attempts,
        status = if (failed) SummaryStatus.FAILED else SummaryStatus.PENDING,
        error = error,
        at = at,
    ) == 1

    override suspend fun markWaiting(
        id: String,
        error: String,
        at: Instant,
    ): Boolean = summaries.markWaiting(id = id, error = error, at = at) == 1

    override suspend fun markBlocked(
        id: String,
        error: String,
    ): Boolean = summaries.markBlocked(id = id, error = error) == 1

    private companion object {
        /** Lo que devuelve un `INSERT … ON CONFLICT IGNORE` por cada fila que no escribió. */
        const val SKIPPED_ROW = -1L
    }
}

/*
 * Las dieciséis columnas van tal cual, y lo único delicado son los ocho nulos, porque cada uno es un
 * hecho y no un hueco. `segmentId` a null es el libro entero, que no es ningún segmento; `lastError`, que
 * no hay nada que contar; `summary`, `model`, `promptVersion` y `completedAt` a null dicen que no hubo
 * resumen —la fila no ha terminado, o terminó FAILED—; `questionSetId` a null en una fila DONE dice que
 * el modelo contestó y no quedó ninguna pregunta utilizable, y `lastError` cuenta entonces por qué; y
 * `lastAttemptAt` a null dice que **nunca** se intentó, que es de donde `ObserveBookGeneration` saca su
 * «sin intentos» en vez de un «no se pudo conectar». Un `?: ""` o un instante por defecto por el camino
 * convertiría «no hubo» en «hubo uno vacío», y tras pasar por el volcado ya no se podrían distinguir.
 *
 * Los dos enumerados son los mismos a los dos lados (`:core:model`), así que no hay tabla de equivalencias
 * que se pueda quedar corta al añadir un valor.
 */

internal fun TextSummaryRecord.toEntity() = TextSummaryEntity(
    id = id,
    textId = textId,
    level = level,
    segmentId = segmentId,
    orderIndex = orderIndex,
    segmentHash = segmentHash,
    status = status,
    attempts = attempts,
    lastError = lastError,
    summary = summary,
    model = model,
    promptVersion = promptVersion,
    enqueuedAt = enqueuedAt,
    lastAttemptAt = lastAttemptAt,
    completedAt = completedAt,
    questionSetId = questionSetId,
)

internal fun TextSummaryEntity.toRecord() = TextSummaryRecord(
    id = id,
    textId = textId,
    level = level,
    segmentId = segmentId,
    orderIndex = orderIndex,
    segmentHash = segmentHash,
    status = status,
    attempts = attempts,
    lastError = lastError,
    summary = summary,
    model = model,
    promptVersion = promptVersion,
    enqueuedAt = enqueuedAt,
    lastAttemptAt = lastAttemptAt,
    completedAt = completedAt,
    questionSetId = questionSetId,
)
